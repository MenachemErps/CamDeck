package app.camdeck.spotify

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import app.camdeck.AppState
import app.camdeck.kiosk.KioskHelper

/**
 * The one place CamDeck leaves itself for another app or the browser on Spotify's behalf: the sign-in page, the Spotify app,
 * the Play Store page and the developer dashboard. It is the same kiosk dance as [app.camdeck.zemer.ZemerApp.open], written once
 * here so nothing else copies it.
 */
object SpotifyApp {
    /** The Spotify app that makes the sound on the tablet. */
    const val PACKAGE = "com.spotify.music"

    private fun Context.owningActivity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    /**
     * Opens [intent] in another app. CamDeck stops bringing itself back for ten minutes (so the other app can be used), and is
     * unpinned first when it is pinned, because a pinned app can't open another one. When it couldn't be opened, CamDeck is pinned
     * again. Returns a message when it couldn't, else null.
     *
     * The message is always a fixed sentence: the system's own error text names the address that was being opened, and the
     * sign-in address holds values that must never be shown or logged.
     */
    internal fun openExternal(context: Context, intent: Intent): String? {
        AppState.suppressAutoReturn(10 * 60_000L)
        val act = context.owningActivity()
        var unpinned = false
        if (act != null && KioskHelper.isInLockTask(act)) {
            try {
                act.stopLockTask()
                unpinned = true
            } catch (_: Exception) {
            }
        }
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        } catch (e: Exception) {
            AppState.suppressUntil = 0L
            if (unpinned && act != null) {
                try { act.startLockTask() } catch (_: Exception) {}
            }
            if (e is ActivityNotFoundException) "No app on this tablet can open that." else "Couldn't open that. Try again."
        }
    }

    /** Opens the Spotify app. Returns a message when it couldn't, else null. */
    fun open(context: Context): String? {
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE)
            ?: return "The Spotify app isn't installed on this tablet."
        return openExternal(context, intent)
    }
}
