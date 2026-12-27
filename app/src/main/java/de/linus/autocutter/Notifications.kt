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

/** Benachrichtigung mit Fortschritt, die Analyse und Export im Hintergrund am Leben hält. */
class ProgressNotification(private val context: Context, private val workId: UUID, private val title: String, private val id: Int) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var lastPercent = -1
    private var lastUpdateMs = 0L

    fun foregroundInfo(): ForegroundInfo {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Fortschritt", NotificationManager.IMPORTANCE_LOW),
        )
        return ForegroundInfo(id, build(0), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    /** Meldet höchstens zweimal pro Sekunde. Liefert true, wenn eine neue Prozentzahl gemeldet wurde. */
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
            .addAction(Notification.Action.Builder(null, "Abbrechen", cancel).build())
            .build()
    }

    private companion object {
        const val CHANNEL = "progress"
    }
}
