package app.camdeck.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.camdeck.AppState
import app.camdeck.BuildConfig
import app.camdeck.data.AppSettings
import app.camdeck.util.EventLog
import app.camdeck.util.NetBudget
import app.camdeck.util.NetRead
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * GitHub release updater. A tag v1.0.N corresponds to Android versionCode N.
 *
 * Network use: the check is one small request. An automatic update downloads the APK at the
 * shared background pace ([NetBudget.bulk]) after the cameras are settled, so a 30 MB download
 * doesn't crowd out the live video; an update started from Settings downloads at full speed.
 *
 * [Release.notes] is the release's text: the build writes the list of changes since the previous release there, and
 * Settings \u2192 Updates shows it as "What's new". The old placeholder text "Automated build." counts as no notes.
 *
 * Before installing, the download's signing key is compared with the installed app's ([UpdateSigner], review SEC-5).
 *
 * Dec 17: the download has a size limit ([MAX_APK_BYTES], 200 MB; the app is about 30 MB). A file the server says is bigger is refused
 * before any of it is fetched, and one that grows past the limit while it downloads (a server that doesn't say, or says wrong) stops there.
 * The partial file is deleted either way. Before, a misconfigured or tampered release source could fill the tablet's storage before the
 * checks after the download got to say no.
 */
object UpdateManager {
    data class Release(
        val tag: String,
        val versionCode: Int,
        val assetName: String,
        val assetApiUrl: String,
        val downloadUrl: String,
        val notes: String = "",
    )

    sealed class State {
        data object Idle : State()
        data object Checking : State()
        data class UpToDate(val latestTag: String) : State()
        data class Available(val release: Release) : State()
        data class Downloading(val release: Release, val progress: Float) : State()
        data class Installing(val message: String) : State()
        data class Error(val message: String) : State()
    }

    private const val APK_NAME = "camdeck-update.apk"
    private const val PLACEHOLDER_NOTES = "Automated build."
    private const val MAX_NOTES = 6000
    /** The release description answer is small; anything past this is refused (review BUG-5). */
    private const val MAX_RELEASE_TEXT = 2 * 1024 * 1024
    /** The most of an update file that is downloaded, in bytes. The app is about 30 MB. */
    private const val MAX_APK_BYTES = 200L * 1024 * 1024
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)
    private val checking = AtomicBoolean(false)
    // Built from pieces: some upload tools rewrite anything that looks like a host name in a string.
    private val API_HOST = listOf("api", "github", "com").joinToString(".")
    private val repoPattern = Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
    private val tagPattern = Regex("^v?\\d+\\.\\d+\\.(\\d+)$", RegexOption.IGNORE_CASE)

    fun setState(s: State) { _state.value = s }
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()
    fun permissionIntent(context: Context) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    fun startCheck(s: AppSettings) { scope.launch { check(s) } }

    /** [background] = automatic update: paced download, after the cameras settle. */
    fun startInstall(context: Context, s: AppSettings, rel: Release, background: Boolean = false) {
        scope.launch { downloadAndInstall(context.applicationContext, s, rel, background) }
    }

    private fun versionFromTag(tag: String): Int =
        tagPattern.matchEntire(tag.trim())?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun latestReleaseUrl(repo: String): String =
        URI("https", API_HOST, "/repos/$repo/releases/latest", null).toString()

    private fun notesOf(o: JSONObject): String {
        val body = if (o.isNull("body")) "" else o.optString("body").trim()
        return if (body == PLACEHOLDER_NOTES) "" else body.take(MAX_NOTES)
    }

    private fun open(url: String, token: String, accept: String, follow: Boolean): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 60_000
        c.instanceFollowRedirects = follow
        c.setRequestProperty("User-Agent", "CamDeck-Updater")
        c.setRequestProperty("Accept", accept)
        if (token.isNotBlank()) c.setRequestProperty("Authorization", "Bearer ${token.trim()}")
        return c
    }

    /** Reject concurrent checks, invalid tags, missing APKs, and older versions. */
    suspend fun check(s: AppSettings, quiet: Boolean = false): Release? = withContext(Dispatchers.IO) {
        if (busy.get() || !checking.compareAndSet(false, true)) return@withContext null
        try {
            val repo = s.updateRepo.trim().trim('/')
            if (!repo.matches(repoPattern)) {
                if (!quiet) _state.value = State.Error("Repository must look like owner/name")
                return@withContext null
            }
            if (!quiet) _state.value = State.Checking
            EventLog.log("Update", "Checking release source $repo (installed build ${BuildConfig.VERSION_CODE})")
            val c = open(latestReleaseUrl(repo), s.updateToken, "application/vnd.github+json", true)
            try {
                val code = c.responseCode
                if (code == 404) throw IOException(if (s.updateToken.isBlank())
                    "No release found. If the repository is private, add an access token."
                    else "No release found. Check repository name and token access.")
                if (code == 401 || code == 403) throw IOException("GitHub refused the request (HTTP $code). Check the token.")
                if (code !in 200..299) throw IOException("GitHub returned HTTP $code")
                val o = JSONObject(NetRead.readCapped(c.inputStream, MAX_RELEASE_TEXT))
                val tag = o.optString("tag_name")
                val version = versionFromTag(tag)
                if (version <= 0) throw IOException("Release tag $tag does not contain a valid vMajor.Minor.Build version")
                val assets = o.optJSONArray("assets")
                var asset: JSONObject? = null
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    if (a.optString("name").endsWith(".apk", ignoreCase = true)) { asset = a; break }
                }
                if (asset == null) throw IOException("Release $tag has no APK attached")
                val rel = Release(tag, version, asset.optString("name"), asset.optString("url"), asset.optString("browser_download_url"), notesOf(o))
                if (version > BuildConfig.VERSION_CODE) {
                    EventLog.log("Update", "Update available from $repo: $tag (installed build ${BuildConfig.VERSION_CODE})")
                    _state.value = State.Available(rel)
                    rel
                } else {
                    EventLog.log("Update", "Up to date on $repo: release $tag, installed ${BuildConfig.VERSION_CODE}")
                    _state.value = State.UpToDate(tag)
                    null
                }
            } finally { c.disconnect() }
        } catch (e: Exception) {
            EventLog.log("Update", "Check failed: ${e.message}")
            if (!quiet) _state.value = State.Error(e.message ?: "Check failed")
            null
        } finally { checking.set(false) }
    }

    private suspend fun downloadAndInstall(context: Context, s: AppSettings, rel: Release, background: Boolean) {
        if (!busy.compareAndSet(false, true)) return
        try {
            val repo = s.updateRepo.trim().trim('/')
            if (!repo.matches(repoPattern)) throw IOException("Invalid update repository")
            if (versionFromTag(rel.tag) != rel.versionCode || rel.versionCode <= BuildConfig.VERSION_CODE)
                throw IOException("Refusing invalid, older, or already installed update ${rel.tag}")
            if (background) NetBudget.awaitQuiet(5 * 60_000L)
            // An available release may be stale after a repository setting change or another update.
            EventLog.log("Update", "Downloading ${rel.tag} from $repo" + if (background) " (in the background, paced)" else "")
            val file = download(context, s, rel, background)
            _state.value = State.Installing("Installing ${rel.tag}\u2026")
            install(context, file)
        } catch (e: Exception) {
            EventLog.log("Update", "Update failed: ${e.message}")
            _state.value = State.Error(e.message ?: "Update failed")
        } finally {
            // Either the APK is already copied into the install session or the attempt failed
            // (possibly half-way through the download): the ~30 MB file isn't needed any more.
            try { File(context.cacheDir, APK_NAME).delete() } catch (_: Exception) {}
            busy.set(false)
        }
    }

    private fun tooBig(): IOException = IOException("The update file is bigger than ${MAX_APK_BYTES / (1024 * 1024)} MB, so it was refused.")

    private fun download(context: Context, s: AppSettings, rel: Release, paced: Boolean): File {
        val out = File(context.cacheDir, APK_NAME)
        _state.value = State.Downloading(rel, 0f)
        var c: HttpURLConnection
        if (s.updateToken.isNotBlank()) {
            c = open(rel.assetApiUrl, s.updateToken, "application/octet-stream", false)
            if (c.responseCode in 300..399) {
                val location = c.getHeaderField("Location")
                c.disconnect()
                if (location == null) throw IOException("Download redirect had no location")
                c = open(location, "", "application/octet-stream", true)
            }
        } else c = open(rel.downloadUrl, "", "application/octet-stream", true)
        try {
            if (c.responseCode !in 200..299) throw IOException("Download failed (HTTP ${c.responseCode})")
            val total = c.contentLengthLong
            // A server that says how big the file is can be refused before a byte of it is fetched.
            if (total > MAX_APK_BYTES) throw tooBig()
            var done = 0L
            var lastPct = -1
            c.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(NetBudget.CHUNK)
                    while (true) {
                        if (paced) NetBudget.bulk.acquireBlocking(buf.size)
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        // One that doesn't say, or says wrong, is stopped here.
                        if (done > MAX_APK_BYTES) throw tooBig()
                        if (total > 0) {
                            val pct = ((done.toDouble() / total.toDouble()) * 100).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                _state.value = State.Downloading(rel, pct / 100f)
                            }
                        }
                    }
                }
            }
            // A connection cut part-way can end the stream early without an error.
            if (total > 0 && done != total) throw IOException("Download was cut off ($done of $total bytes)")
        } finally { c.disconnect() }
        if (out.length() < 100_000) throw IOException("Downloaded file is too small to be an APK")
        val info = context.packageManager.getPackageArchiveInfo(out.absolutePath, 0)
            ?: throw IOException("Downloaded file is not a valid APK")
        if (info.packageName != context.packageName) throw IOException("APK package mismatch: ${info.packageName}")
        val apkCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
            @Suppress("DEPRECATION") val oldCode = info.versionCode
            oldCode.toLong()
        }
        if (apkCode <= BuildConfig.VERSION_CODE || apkCode != rel.versionCode.toLong())
            throw IOException("APK version $apkCode does not match release ${rel.versionCode} or is not newer")
        // SEC-5: the same signing key as the installed app, checked before the installer ever sees it.
        UpdateSigner.require(context, out)
        EventLog.log("Update", "Downloaded ${rel.assetName} (${out.length() / 1024} KB); verified APK build $apkCode")
        return out
    }

    private fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        // Sessions left open by an earlier attempt that died part-way (the app was killed while
        // writing) count against Android's per-app limit; once it is reached, no update can start.
        try {
            installer.mySessions.forEach { old ->
                try { installer.abandonSession(old.sessionId) } catch (_: Exception) {}
            }
        } catch (_: Exception) {
        }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val sessionId = installer.createSession(params)
        var committed = false
        try {
            installer.openSession(sessionId).use { session ->
                session.openWrite("camdeck.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(context, 7701, Intent(context, UpdateReceiver::class.java), flags)
                AppState.suppressAutoReturn(10 * 60_000L)
                session.commit(pending.intentSender)
                committed = true
            }
        } finally {
            // A session that failed before commit would otherwise stay open for good.
            if (!committed) try { installer.abandonSession(sessionId) } catch (_: Exception) {}
        }
        EventLog.log("Update", "Install session committed")
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = confirmIntent(intent)
                if (confirm != null) {
                    AppState.suppressAutoReturn(10 * 60_000L)
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        context.startActivity(confirm)
                        UpdateManager.setState(UpdateManager.State.Installing("Tap Update on the Android prompt to finish."))
                    } catch (e: Exception) {
                        EventLog.log("Update", "Could not show install prompt: ${e.message}")
                        UpdateManager.setState(UpdateManager.State.Error("Android's install prompt couldn't be shown. Try Update again."))
                    }
                } else {
                    // Without the prompt nothing more will happen; don't leave the screen on "Installing".
                    EventLog.log("Update", "Android asked to confirm the update but sent no prompt")
                    UpdateManager.setState(UpdateManager.State.Error("Android asked to confirm the update but sent no prompt. Try Update again."))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                EventLog.log("Update", "Update installed")
                UpdateManager.setState(UpdateManager.State.Idle)
            }
            else -> {
                EventLog.log("Update", "Install failed ($status): $message")
                UpdateManager.setState(UpdateManager.State.Error("Install failed: ${message.ifBlank { "status $status" }}"))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun confirmIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_INTENT)
}
