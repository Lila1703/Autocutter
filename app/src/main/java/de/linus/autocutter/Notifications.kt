package de.linus.autocutter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.SystemClock
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import java.util.UUID

/** Progress notification that keeps analysis and export alive in the background. */
class ProgressNotification(private val context: Context, private val workId: UUID, private val title: String, private val id: Int) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var lastPercent = -1
    private var lastUpdateMs = 0L

    fun foregroundInfo(): ForegroundInfo {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Progress", NotificationManager.IMPORTANCE_LOW),
        )
        return ForegroundInfo(id, build(0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    /** Reports at most twice per second. Returns true if a new percentage was reported. */
    fun update(progress: Float): Boolean {
        val percent = (progress * 100).toInt()
        val now = SystemClock.elapsedRealtime()
        if (percent == lastPercent || now - lastUpdateMs < 500) return false
        lastPercent = percent
        lastUpdateMs = now
        manager.notify(id, build(percent))
        return true
    }

    private fun build(percent: Int): Notification {
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val cancel = WorkManager.getInstance(context).createCancelPendingIntent(workId)
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setProgress(100, percent, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
    }

    private companion object {
        const val CHANNEL = "progress"
    }
}
