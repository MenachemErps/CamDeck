package app.camdeck.spotify

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import app.camdeck.data.Secrets
import app.camdeck.util.EventLog
import app.camdeck.util.Opened
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The sign-in to Spotify (Authorization Code with PKCE, so there is no client secret anywhere) and the tokens that come out of it.
 *
 * The refresh token is the only thing kept on the tablet. It lives in its own preferences file `spotify_auth` (left out of Android's
 * backups), locked with the tablet's key store the way the UniFi key is, and a locked token that can't be unlocked is held and left
 * as it is, never overwritten with a blank (see `docs/secrets.md`). The access token only lives in memory.
 *
 * Nothing in here logs, shows or puts into an exception message a token, a code, a state value or a verifier. The only log lines are
 * the fixed sentences of the plan's section 5. Nothing in here throws, apart from [CancellationException] inside the suspend
 * functions.
 */
object SpotifyAuth {
    /** Where the person stands. [ERROR] is a sign-in that was started and failed while nobody was signed in. */
    enum class Login { SIGNED_OUT, SIGNED_IN, ERROR }

    private const val FILE = "spotify_auth"
    private const val KEY_REFRESH = "refresh"
    private const val KEY_VERIFIER = "pend_verifier"
    private const val KEY_STATE = "pend_state"
    private const val KEY_PENDING_AT = "pend_at"

    /** Path of the locked refresh token in [Secrets.fields] while it is held. */
    private const val HELD_KEY = "spotify:refresh"

    private const val REDIRECT_SCHEME = "camdeck-spotify"
    private const val TOKEN_PATH = "/api/token"

    /** A sign-in that was started more than this long ago is refused when the browser comes back. */
    private const val PENDING_MAX_MS = 15 * 60_000L

    /** After a failed quiet refresh, wait this long before trying the quiet one again (a tap that needs a token still tries at once). */
    private const val AHEAD_RETRY_MS = 10_000L

    private const val LOG_TAG = "Spotify"
    private const val LOG_SIGNED_IN = "Spotify: signed in"
    private const val LOG_SIGNED_OUT = "Spotify: signed out"
    private const val LOG_FAILED = "Spotify: login failed"
    private const val UNSAVED_RETRY_MS = 30_000L
    private const val LOG_UNSAVED = "Spotify: couldn't lock the new login to save it, will try again"

    private const val MSG_NO_CLIENT_ID = "Enter the Spotify Client ID first."
    private const val MSG_NOT_STARTED = "Couldn't start the sign-in. Try again."

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshLock = Mutex()
    /** Held while the saved token is written or removed, so a slow save can't land after a sign-out. */
    private val saveLock = Any()

    @Volatile private var appContext: Context? = null

    /** The refresh token in plain form, once it was read or received. Memory only. */
    @Volatile private var refreshInMemory: String? = null
    /** True while [refreshInMemory] is a rotated token the key store could not lock yet: the saved one is the older token. */
    @Volatile private var refreshUnsaved = false
    @Volatile private var nextUnsavedTryAt = 0L

    @Volatile private var accessTokenValue: String? = null

    /** When the access token stops being good, in [SystemClock.elapsedRealtime] terms. */
    @Volatile private var accessExpiresAtMs = 0L

    @Volatile private var nextAheadAt = 0L

    /** Counts sign-outs, so an answer that arrives after "Sign out" was pressed is thrown away instead of signing the person in again. */
    @Volatile private var loginEpoch = 0

    private val _login = MutableStateFlow(Login.SIGNED_OUT)
    val login: StateFlow<Login> = _login

    private val _problem = MutableStateFlow(Problem.NONE)
    /** The latest setup problem, as a fixed category only; no Spotify answer text is retained. */
    val problem: StateFlow<Problem> = _problem

    /** Records a setup action's result for the guide, without storing or logging any network data. */
    fun reportProblem(p: Problem) { _problem.value = p }

    /**
     * Remembers the application context (every later call needs it) and, in the background, works out whether a login is saved.
     * Called by every function that gets a context; calling it again does nothing. Reads nothing on the calling thread.
     */
    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        scope.launch {
            try {
                if (currentRefresh() != null && _login.value != Login.SIGNED_IN) _login.value = Login.SIGNED_IN
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** True when a refresh token is saved (and can be opened). Reads it again each time until it was read once, so a key store that wasn't ready yet is tried again. */
    fun hasLogin(): Boolean = currentRefresh() != null

    /**
     * Starts the sign-in: opens Spotify's page in the browser. Returns a message when it couldn't, else null. The browser comes
     * back through [handleRedirect]. CamDeck is unpinned for the browser by [SpotifyApp.openExternal], the same way as for Zemer.
     */
    fun begin(context: Context): String? {
        init(context)
        val clientId = SpotifyPrefs.current().clientId.trim()
        if (clientId.isBlank()) return MSG_NO_CLIENT_ID
        reportProblem(Problem.NONE)
        val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val verifier = SpotifyPkce.newVerifier()
        val state = SpotifyPkce.newState()
        sp.edit()
            .putString(KEY_VERIFIER, verifier)
            .putString(KEY_STATE, state)
            .putLong(KEY_PENDING_AT, System.currentTimeMillis())
            .apply()
        val url = SpotifyRules.authorizeUrl(clientId, SpotifyPkce.challenge(verifier), state)
        val intent = try {
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } catch (_: Exception) {
            return MSG_NOT_STARTED
        }
        return SpotifyApp.openExternal(context, intent)
    }

    /**
     * The browser came back with the sign-in's answer (the address `camdeck-spotify://callback?code=...&state=...`). Does nothing for any
     * other address, and nothing when no sign-in was started. The state value must be the one saved by [begin] and not older than
     * 15 minutes, else the answer is refused.
     * The exchange of the code for tokens runs in the background.
     */
    fun handleRedirect(context: Context, data: Uri?) {
        try {
            init(context)
            if (data == null || data.scheme != REDIRECT_SCHEME) return
            val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            val savedState = sp.getString(KEY_STATE, "").orEmpty()
            val verifier = sp.getString(KEY_VERIFIER, "").orEmpty()
            val age = System.currentTimeMillis() - sp.getLong(KEY_PENDING_AT, 0L)
            val gotState = data.getQueryParameter("state").orEmpty()
            // No sign-in was started (an old answer delivered again, or a stray one): nothing to do, nothing to exchange.
            if (savedState.isEmpty() || verifier.isEmpty()) return
            if (gotState != savedState || age < 0L || age > PENDING_MAX_MS) {
                loginFailed()
                return
            }
            sp.edit().remove(KEY_VERIFIER).remove(KEY_STATE).remove(KEY_PENDING_AT).apply()
            val code = data.getQueryParameter("code").orEmpty()
            val error = data.getQueryParameter("error")
            if (error != null || code.isBlank()) {
                loginFailed(if (error == "access_denied") Problem.CANCELLED else Problem.NONE)
                return
            }
            val epoch = loginEpoch
            scope.launch {
                try {
                    exchange(code, verifier, epoch)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (epoch == loginEpoch) loginFailed(Problem.NETWORK)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loginFailed()
        }
    }

    /** Trades the code for tokens. A sign-in that gives no refresh token is a failed one: nothing could keep it going. */
    private suspend fun exchange(code: String, verifier: String, epoch: Int) {
        val r = SpotifyHttp.postForm(
            SpotifyHosts.ACCOUNTS + TOKEN_PATH,
            mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to SpotifyHosts.REDIRECT,
                "client_id" to SpotifyPrefs.current().clientId.trim(),
                "code_verifier" to verifier,
            ),
        )
        // An answer from a signed-out session must not replace its setup status either.
        if (epoch != loginEpoch) return
        val t = if (r.code in 200..299) SpotifyRules.parseTokens(r.body) else null
        val refresh = t?.refresh
        if (t == null || refresh == null) {
            loginFailed(SpotifySetup.problemFromCode("token", r.code, r.body))
            return
        }
        saveRefresh(refresh)
        keepAccess(t)
        reportProblem(Problem.NONE)
        _login.value = Login.SIGNED_IN
        EventLog.log(LOG_TAG, LOG_SIGNED_IN)
    }

    /**
     * A token to put in the `Authorization` header, or null when nobody is signed in or Spotify can't be reached. Uses the one in
     * memory while it has more than a minute left, else refreshes (one refresh at a time; a caller that waited for another one's
     * refresh uses its result). A refresh answered with `invalid_grant` means the login is gone: it is cleared and null is returned.
     * Any other failure returns null and keeps the login.
     */
    suspend fun accessToken(): String? {
        freshToken()?.let { return it }
        return refreshLock.withLock {
            freshToken() ?: refreshNow()
        }
    }

    /**
     * Spotify answered 401 to [rejected]: gets another token. The refresh happens at most once for any number of callers that were
     * refused with the same token (one refresh at a time; a caller that waited uses the token the first one got). The rejected token is
     * forgotten first, so a refresh that fails doesn't leave it in memory to be used again. Returns null when nobody is signed in, the
     * login is gone or Spotify can't be reached.
     */
    suspend fun refreshAfterRejected(rejected: String): String? =
        refreshLock.withLock {
            if (accessTokenValue == rejected) {
                accessTokenValue = null
                accessExpiresAtMs = 0L
            }
            freshToken() ?: refreshNow()
        }

    /**
     * Refreshes the token quietly when less than five minutes are left, so a tap never waits for a refresh. The poll loop calls this
     * every cycle. After a failure it does nothing for a few seconds. Does nothing when nobody is signed in.
     */
    suspend fun refreshAheadIfNeeded() {
        // A rotated token that could not be locked is tried again here, so the saved (older) one doesn't outlive a restart.
        if (refreshUnsaved && SystemClock.elapsedRealtime() >= nextUnsavedTryAt) {
            nextUnsavedTryAt = SystemClock.elapsedRealtime() + UNSAVED_RETRY_MS
            val epoch = loginEpoch
            refreshInMemory?.let { persistRefresh(it, epoch) }
        }
        if (SystemClock.elapsedRealtime() < nextAheadAt) return
        if (!hasLogin()) return
        if (!SpotifyRules.shouldRefreshAhead(accessExpiresAtMs, SystemClock.elapsedRealtime())) return
        refreshLock.withLock {
            if (!SpotifyRules.shouldRefreshAhead(accessExpiresAtMs, SystemClock.elapsedRealtime())) return@withLock
            if (refreshNow() == null) {
                nextAheadAt = SystemClock.elapsedRealtime() + AHEAD_RETRY_MS
            }
        }
    }

    /** Signs out: the saved and the remembered tokens are gone, and so is any locked token that was being held. */
    fun signOut(context: Context) {
        init(context)
        synchronized(saveLock) {
            loginEpoch++
            refreshInMemory = null
            refreshUnsaved = false
            accessTokenValue = null
            accessExpiresAtMs = 0L
            nextAheadAt = 0L
            context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
                .remove(KEY_REFRESH).remove(KEY_VERIFIER).remove(KEY_STATE).remove(KEY_PENDING_AT)
                .apply()
        }
        Secrets.fields.release(HELD_KEY)
        reportProblem(Problem.NONE)
        _login.value = Login.SIGNED_OUT
        EventLog.log(LOG_TAG, LOG_SIGNED_OUT)
    }

    /** The access token in memory when it still has more than a minute left, else null. */
    private fun freshToken(): String? {
        val t = accessTokenValue ?: return null
        return if (SpotifyRules.isFresh(accessExpiresAtMs, SystemClock.elapsedRealtime())) t else null
    }

    /** One refresh. Call it only while holding [refreshLock]. Returns the new access token, or null. */
    private suspend fun refreshNow(): String? {
        val refresh = currentRefresh() ?: return null
        val epoch = loginEpoch
        try {
            val r = SpotifyHttp.postForm(
                SpotifyHosts.ACCOUNTS + TOKEN_PATH,
                mapOf(
                    "grant_type" to "refresh_token",
                    "refresh_token" to refresh,
                    "client_id" to SpotifyPrefs.current().clientId.trim(),
                ),
            )
            if (epoch != loginEpoch) return null
            if (r.code in 200..299) {
                val t = SpotifyRules.parseTokens(r.body) ?: return null
                t.refresh?.let { saveRefresh(it) }
                keepAccess(t)
                if (_login.value != Login.SIGNED_IN) _login.value = Login.SIGNED_IN
                return t.access
            }
            if (r.code == 400 && r.body.contains("invalid_grant")) {
                clearLogin()
                reportProblem(Problem.LOGIN_EXPIRED)
                EventLog.log(LOG_TAG, LOG_FAILED)
            }
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
    }

    /** Remembers an access token and when it stops being good. */
    private fun keepAccess(t: Tokens) {
        accessTokenValue = t.access
        accessExpiresAtMs = SystemClock.elapsedRealtime() + t.expiresInSec.toLong() * 1000L
    }

    /** The login is gone for good (Spotify said so): forget the tokens. Unlike [signOut] this isn't announced as a sign-out. */
    private fun clearLogin() {
        synchronized(saveLock) {
            loginEpoch++
            refreshInMemory = null
            refreshUnsaved = false
            accessTokenValue = null
            accessExpiresAtMs = 0L
            appContext?.getSharedPreferences(FILE, Context.MODE_PRIVATE)?.edit()?.remove(KEY_REFRESH)?.apply()
        }
        Secrets.fields.release(HELD_KEY)
        _login.value = Login.SIGNED_OUT
    }

    /** A sign-in failed. Someone already signed in stays signed in. */
    private fun loginFailed(p: Problem = Problem.NONE) {
        reportProblem(p)
        EventLog.log(LOG_TAG, LOG_FAILED)
        if (_login.value != Login.SIGNED_IN) _login.value = Login.ERROR
    }

    /**
     * The refresh token in plain form, or null when there is none or it can't be unlocked right now. Copied from the UniFi key
     * handling: a locked token that can't be opened is held and stays exactly as saved, never overwritten with a blank.
     */
    private fun currentRefresh(): String? {
        refreshInMemory?.let { return it }
        val ctx = appContext ?: return null
        val saved = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_REFRESH, "").orEmpty()
        if (saved.isEmpty()) return null
        return when (val k = Secrets.fields.openValue(saved)) {
            is Opened.Value -> {
                Secrets.fields.release(HELD_KEY)
                val text = k.text.ifBlank { null }
                refreshInMemory = text
                text
            }
            Opened.Unreadable -> {
                Secrets.fields.hold(HELD_KEY, saved)
                null
            }
        }
    }

    /**
     * Saves a new refresh token, locked. When the key store can't lock it (after one more try) the token is kept in memory only
     * (never saved as plain text), so sign-in still works until the app restarts, and it is flagged so the poll loop tries to save it
     * again ([refreshAheadIfNeeded]). Until then the saved token is the older one.
     */
    private fun saveRefresh(token: String) {
        val epoch = loginEpoch
        refreshInMemory = token
        persistRefresh(token, epoch)
    }

    /**
     * Locks and saves [token]. Locking can take a moment, so before the write it is checked that nobody signed out ([epoch]) and
     * that no newer token replaced [token] in the meantime; otherwise nothing is written.
     */
    private fun persistRefresh(token: String, epoch: Int) {
        val ctx = appContext ?: return
        var sealed = Secrets.fields.sealValue(token)
        if (sealed.isEmpty()) sealed = Secrets.fields.sealValue(token)
        if (sealed.isEmpty()) {
            synchronized(saveLock) {
                // Only flag it while it is still the current login's token (a sign-out meanwhile cleared the flag for good).
                if (epoch == loginEpoch && refreshInMemory === token) {
                    if (!refreshUnsaved) EventLog.log(LOG_TAG, LOG_UNSAVED)
                    refreshUnsaved = true
                }
            }
            return
        }
        synchronized(saveLock) {
            if (epoch != loginEpoch || refreshInMemory !== token) return
            refreshUnsaved = false
            Secrets.fields.release(HELD_KEY)
            ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_REFRESH, sealed).apply()
        }
    }
}
