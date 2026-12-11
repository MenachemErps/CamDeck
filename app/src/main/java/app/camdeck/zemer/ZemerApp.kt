package app.camdeck.zemer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import app.camdeck.AppState
import app.camdeck.kiosk.KioskHelper

/** The shortcut to the Zemer app itself. It is only offered while the Zemer PIN is in. */
object ZemerApp {
    private fun Context.owningActivity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    /**
     * Opens the Zemer app. CamDeck stops bringing itself back for ten minutes (so Zemer can be used), and is unpinned first when
     * it is pinned, because a pinned app can't open another one. Returns a message when it couldn't, else null.
     * When Zemer couldn't be opened, CamDeck is pinned again; before, it stayed unpinned.
     */
    fun open(context: Context): String? {
        if (!ZemerLock.isUnlocked()) return "Enter the Zemer PIN first."
        val intent = context.packageManager.getLaunchIntentForPackage(ZemerRemote.PACKAGE)
            ?: return "The Zemer app isn't installed on this tablet."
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
            "Couldn't open Zemer: " + (e.message ?: e.javaClass.simpleName)
        }
    }
}
