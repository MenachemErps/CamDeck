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
 * Self-update from GitHub releases: finds the newest release with an APK attached,
 * downloads it and hands it to Android's PackageInstaller.
 * Private repositories need a fine-grained token with read access to the repo contents.
 */
object UpdateManager {
    data class Release(
        val tag: String,
        val versionCode: Int,
        val assetName: String,
        val assetApiUrl: String,
        val downloadUrl: String,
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

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val busy = AtomicBoolean(false)
    private val API_HOST = listOf("api", "github", "com").joinToString(".")

    fun setState(s: State) {
        _state.value = s
    }

    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun permissionIntent(context: Context) =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    fun startCheck(s: AppSettings) {
        scope.launch { check(s) }
    }

    fun startInstall(context: Context, s: AppSettings, rel: Release) {
        val app = context.applicationContext
        scope.launch { downloadAndInstall(app, s, rel) }
    }

    private fun versionFromTag(tag: String): Int =
        Regex("([0-9]+)[^0-9]*$").find(tag)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun latestReleaseUrl(repo: String): String =
        URI("https", API_HOST, "/repos/$repo/releases/latest", null).toString()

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

    /** Returns the newer release, or null when up to date / on error. */
    suspend fun check(s: AppSettings, quiet: Boolean = false): Release? = withContext(Dispatchers.IO) {
        if (busy.get()) return@withContext null
        val repo = s.updateRepo.trim().trim('/')
        if (!repo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) {
            if (!quiet) _state.value = State.Error("Repository must look like owner/name")
            return@withContext null
        }
        if (!quiet) _state.value = State.Checking
        try {
            val c = open(latestReleaseUrl(repo), s.updateToken, "application/vnd.github+json", true)
            try {
                val code = c.responseCode
                if (code == 404) throw IOException(
                    if (s.updateToken.isBlank()) "No release found. If the repository is private, add an access token."
                    else "No release found. Check the repository name and that the token can read it."
                )
                if (code == 401 || code == 403) throw IOException("GitHub refused the request (HTTP $code). Check the token.")
                if (code !in 200..299) throw IOException("GitHub returned HTTP $code")
                val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val tag = o.optString("tag_name")
                val assets = o.optJSONArray("assets")
                var asset: JSONObject? = null
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                            asset = a
                            break
                        }
                    }
                }
                if (asset == null) throw IOException("Release $tag has no APK attached")
                val rel = Release(
                    tag = tag,
                    versionCode = versionFromTag(tag),
                    assetName = asset.optString("name"),
                    assetApiUrl = asset.optString("url"),
                    downloadUrl = asset.optString("browser_download_url"),
                )
                if (rel.versionCode > BuildConfig.VERSION_CODE) {
                    EventLog.log("Update", "Update available: $tag (installed build ${BuildConfig.VERSION_CODE})")
                    _state.value = State.Available(rel)
                    rel
                } else {
                    _state.value = State.UpToDate(tag)
                    null
                }
            } finally {
                c.disconnect()
            }
        } catch (e: Exception) {
            EventLog.log("Update", "Check failed: ${e.message}")
            if (!quiet) _state.value = State.Error(e.message ?: "Check failed")
            null
        }
    }

    private suspend fun downloadAndInstall(context: Context, s: AppSettings, rel: Release) {
        if (!busy.compareAndSet(false, true)) return
        try {
            val file = download(context, s, rel)
            _state.value = State.Installing("Installing ${rel.tag}…")
            install(context, file)
        } catch (e: Exception) {
            EventLog.log("Update", "Update failed: ${e.message}")
            _state.value = State.Error(e.message ?: "Update failed")
        } finally {
            busy.set(false)
        }
    }

    private fun download(context: Context, s: AppSettings, rel: Release): File {
        val out = File(context.cacheDir, "camdeck-update.apk")
        _state.value = State.Downloading(rel, 0f)
        var c: HttpURLConnection
        if (s.updateToken.isNotBlank()) {
            // Private repo: ask the API for the asset; it redirects to a signed storage URL,
            // which must be fetched WITHOUT the GitHub token.
            c = open(rel.assetApiUrl, s.updateToken, "application/octet-stream", false)
            val code = c.responseCode
            if (code in 300..399) {
                val location = c.getHeaderField("Location") ?: throw IOException("Download redirect had no location")
                c.disconnect()
                c = open(location, "", "application/octet-stream", true)
            }
        } else {
            c = open(rel.downloadUrl, "", "application/octet-stream", true)
        }
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IOException("Download failed (HTTP $code)")
            val total = c.contentLengthLong
            var done = 0L
            var lastPct = -1
            c.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) {
                                lastPct = pct
                                _state.value = State.Downloading(rel, pct / 100f)
                            }
                        }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        if (out.length() < 100_000) throw IOException("The downloaded file is too small to be an APK")
        EventLog.log("Update", "Downloaded ${rel.assetName} (${out.length() / 1024} KB)")
        return out
    }

    private fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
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
        }
        EventLog.log("Update", "Install session committed")
    }
}

/** Receives PackageInstaller results; shows Android's confirm screen when it's needed. */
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
                    } catch (e: Exception) {
                        EventLog.log("Update", "Could not show install prompt: ${e.message}")
                    }
                    UpdateManager.setState(UpdateManager.State.Installing("Tap Update on the Android prompt to finish."))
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
