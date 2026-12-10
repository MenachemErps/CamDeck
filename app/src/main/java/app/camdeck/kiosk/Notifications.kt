package app.camdeck.kiosk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.camdeck.R
import app.camdeck.ui.MainActivity

object Notifications {
    const val CHANNEL_ID = "keepalive"
    const val KEEPALIVE_ID = 7447

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(CHANNEL_ID, "Keep display running", NotificationManager.IMPORTANCE_LOW)
        ch.description = "Shown while CamDeck keeps the camera display alive"
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    /** The always-there notification. With a [problem] it says why CamDeck can't bring itself back (see [KioskPolicy.returnProblem]). */
    fun keepAlive(context: Context, problem: String? = null): Notification {
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_camdeck)
            .setContentTitle(if (problem == null) "CamDeck is running" else "CamDeck can't come back by itself")
            .setContentText(problem ?: "Keeping the camera display on screen")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
        if (problem != null) b.setStyle(NotificationCompat.BigTextStyle().bigText(problem))
        return b.build()
    }
}
