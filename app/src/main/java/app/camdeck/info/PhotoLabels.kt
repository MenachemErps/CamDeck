package app.camdeck.info

import android.content.Context
import android.util.LruCache
import app.camdeck.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * The switch for the photo viewer's info button (Settings \u2192 Photos \u2192 Picture labels). Off by default. Kept in the small
 * cache store like the Kids button's switch, so the settings schema is untouched.
 */
object PhotoLabelPrefs {
    private const val KEY = "photo_labels_on"
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on
    @Volatile private var loaded = false

    /** Reads the saved switch once. Safe to call from every screen that needs it. */
    fun load() {
        if (loaded || !Prefs.ready) return
        loaded = true
        _on.value = try { Prefs.getCache(KEY) == "1" } catch (_: Exception) { false }
    }

    fun set(value: Boolean) {
        load()
        _on.value = value
        try {
            Prefs.putCache(KEY, if (value) "1" else "0")
        } catch (_: Exception) {
        }
    }
}

/**
 * "What does the tablet see in this picture?": the labels Google ML Kit gives a photo, for the info line in the photo viewer.
 *
 * It is its own feature, separate from the Photo check, and it only runs while its switch is on, for the one picture whose info
 * is open, on the small thumbnail already saved on the tablet: no network, nothing leaves the tablet, and no background work.
 * The answer for a picture is remembered for this session (80 pictures). The model is unloaded again after every look, so it
 * doesn't sit in memory. It never throws (except to cancel): a failure becomes a short line instead.
 */
object PhotoLabels {
    sealed class Result {
        object Looking : Result()
        class Found(val labels: List<LabelText.Item>) : Result()
        class Failed(val why: String) : Result()
    }

    private val cache = LruCache<String, List<LabelText.Item>>(80)

    suspend fun of(context: Context, id: String): Result {
        cache.get(id)?.let { return Result.Found(it) }
        try {
            val bmp = ImmichMemories.image(context, id, false, 320) ?: return Result.Failed("This picture isn't loaded yet.")
            val items = PhotoGuard.describe(context, bmp).map { LabelText.Item(it.first, it.second) }
            cache.put(id, items)
            return Result.Found(items)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            return Result.Failed("Couldn't look at this picture (" + t.javaClass.simpleName + ").")
        } finally {
            withContext(NonCancellable) { try { PhotoGuard.release() } catch (_: Throwable) { } }
        }
    }

    fun describe(r: Result): String = when (r) {
        Result.Looking -> "Looking\u2026"
        is Result.Failed -> r.why
        is Result.Found -> LabelText.line(r.labels)
    }

    fun clear() {
        cache.evictAll()
    }
}
