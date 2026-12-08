package app.camdeck.info

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Provider-specific, ordered credential failover. Never pass keys to logging callbacks.
 * Callers must classify HTTP responses using [HttpFailure] rather than exposing response bodies.
 * A request is attempted at most once per distinct key. No fallback for malformed requests,
 * unsupported models or content-policy rejections.
 */
object ApiKeyFailover {
    data class HttpFailure(val status: Int, val code: String = "") : IOException("Provider request failed ($status)")
    class AllKeysFailed : IOException("All configured API keys are temporarily unavailable or exhausted")

    private val cooldowns = ConcurrentHashMap<String, Long>()
    private const val QUOTA_COOLDOWN_MS = 60L * 60 * 1000
    private const val AUTH_COOLDOWN_MS = 15L * 60 * 1000
    private const val TRANSIENT_COOLDOWN_MS = 30L * 1000

    private fun identity(provider: String, key: String): String =
        provider + ":" + java.security.MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun clearCooldowns() = cooldowns.clear()

    /** [attempt] must perform exactly one network request and throw HttpFailure on HTTP failure. */
    suspend fun <T> execute(
        provider: String,
        primary: String,
        backups: List<String>,
        attempt: suspend (key: String) -> T,
        now: () -> Long = System::currentTimeMillis
    ): T {
        val keys = (listOf(primary) + backups).map(String::trim).filter(String::isNotEmpty).distinct()
        if (keys.isEmpty()) throw IllegalArgumentException("No API key configured")
        var last: Throwable? = null
        for (key in keys) {
            val id = identity(provider, key)
            if ((cooldowns[id] ?: 0L) > now()) continue
            try {
                val result = attempt(key)
                cooldowns.remove(id)
                return result
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: HttpFailure) {
                val code = failure.code.lowercase()
                val quota = failure.status == 429 || code.contains("insufficient_quota") ||
                    code.contains("resource_exhausted") || code.contains("billing_hard_limit")
                val auth = failure.status == 401 || failure.status == 403
                val transient = failure.status in 500..599
                if (!quota && !auth && !transient) throw failure
                cooldowns[id] = now() + when {
                    quota -> QUOTA_COOLDOWN_MS
                    auth -> AUTH_COOLDOWN_MS
                    else -> TRANSIENT_COOLDOWN_MS
                }
                last = failure
            } catch (failure: IOException) {
                cooldowns[id] = now() + TRANSIENT_COOLDOWN_MS
                last = failure
            }
        }
        throw AllKeysFailed().also { if (last != null) it.initCause(last) }
    }
}
