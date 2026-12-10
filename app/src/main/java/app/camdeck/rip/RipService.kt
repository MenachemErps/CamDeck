package app.camdeck.rip

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.camdeck.R
import app.camdeck.ui.MainActivity
import app.camdeck.util.EventLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The notifications for ripping: a quiet ongoing one with progress, and one when everything has finished or needs you. */
object RipNotifications {
    const val CHANNEL = "rip"
    const val ONGOING_ID = 7460
    const val DONE_ID = 7461

    fun ensureChannel(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(CHANNEL, "CD ripping", NotificationManager.IMPORTANCE_LOW)
        ch.description = "Progress while CamDeck rips CDs and saves them to the network"
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
    }

    private fun open(c: Context): PendingIntent = PendingIntent.getActivity(
        c, 2, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun ongoing(c: Context, jobs: List<RipJob>): Notification {
        val active = jobs.filter { it.stage.active }
        val job = active.firstOrNull { it.stage == JobStage.RIPPING || it.stage == JobStage.READING } ?: active.firstOrNull()
        val b = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_camdeck)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open(c))
        if (job == null) {
            b.setContentTitle("CamDeck is saving ripped CDs").setContentText("Almost done")
        } else {
            val more = if (active.size > 1) " (+" + (active.size - 1) + " more)" else ""
            b.setContentTitle((if (job.stage == JobStage.UPLOADING) "Saving: " else "Ripping: ") + job.title + more)
            b.setContentText(job.statusLine())
            val pct = when (job.stage) {
                JobStage.RIPPING -> (job.progress * 100).toInt()
                JobStage.UPLOADING -> if (job.tracks.isEmpty()) 0 else job.tracksUploaded * 100 / job.tracks.size
                else -> -1
            }
            if (pct >= 0) b.setProgress(100, pct.coerceIn(0, 100), false) else b.setProgress(0, 0, true)
        }
        val cancel = PendingIntent.getService(
            c, 1, Intent(c, RipService::class.java).setAction(RipService.ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        b.addAction(0, "Cancel", cancel)
        return b.build()
    }

    /** A notification for when the work stops: names to check, something that failed, or discs saved. Null when there is nothing to say. */
    fun finished(c: Context, jobs: List<RipJob>): Notification? {
        val attention = jobs.firstOrNull { it.needsAttention }
        val failed = jobs.firstOrNull { it.stage == JobStage.FAILED }
        val done = jobs.filter { it.stage == JobStage.DONE }
        val (title, text) = when {
            attention != null -> "Check the names" to (attention.title + " is ripped and waiting for you.")
            failed != null -> "A disc needs attention" to (failed.title + ": " + failed.statusLine())
            done.isNotEmpty() -> "CD ripping finished" to (if (done.size == 1) "Saved: " + done[0].title else done.size.toString() + " discs saved to the network")
            else -> return null
        }
        return NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_camdeck)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(open(c))
            .build()
    }
}

/** Keeps the process alive and shows the notification while a disc is being ripped or saved. Stops itself when there is nothing left to do. */
class RipService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var loop: Job? = null

    companion object {
        const val ACTION_CANCEL = "app.camdeck.rip.CANCEL"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, RipService::class.java))
            } catch (e: Exception) {
                EventLog.log("Rip", "Couldn't start the background service: " + e.javaClass.simpleName)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        RipNotifications.ensureChannel(this)
        goForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) RipRunner.cancelAll(this)
        goForeground()
        if (loop?.isActive != true) loop = scope.launch { watch() }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun goForeground() {
        try {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
            ServiceCompat.startForeground(this, RipNotifications.ONGOING_ID, RipNotifications.ongoing(this, RipRunner.jobs.value), type)
        } catch (e: Exception) {
            EventLog.log("Rip", "startForeground failed: " + e.javaClass.simpleName)
        }
    }

    private suspend fun watch() {
        val nm = getSystemService(NotificationManager::class.java)
        var idle = 0
        while (true) {
            val jobs = RipRunner.jobs.value
            if (jobs.any { it.stage.active }) {
                idle = 0
                try { nm?.notify(RipNotifications.ONGOING_ID, RipNotifications.ongoing(this, jobs)) } catch (_: Exception) {}
            } else if (++idle >= 3) {
                break
            }
            delay(1000)
        }
        val summary = RipNotifications.finished(this, RipRunner.jobs.value)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        if (summary != null) {
            try { nm?.notify(RipNotifications.DONE_ID, summary) } catch (_: Exception) {}
        }
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
