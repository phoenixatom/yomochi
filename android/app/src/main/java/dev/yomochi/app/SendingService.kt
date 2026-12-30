package dev.yomochi.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat

/**
 * Lets a send that's under way go on for a few minutes when the app is left.
 * Android stops it after about three minutes, counted from leaving.
 */
class SendingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (sends == 0) {
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Sending books", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_send)
            .setContentTitle("Sending books")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
        // Refused when the app is in the background already.
        runCatching { ServiceCompat.startForeground(this, 1, notification, type) }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) = stopSelf()

    companion object {
        private const val CHANNEL = "sending"
        private var sends = 0

        fun begin() {
            sends++
            start()
        }

        fun end() {
            sends--
            if (sends == 0) YomochiApp.app.run { stopService(Intent(this, SendingService::class.java)) }
        }

        /** When a screen is left while sending, the minutes start again. */
        fun leaving() {
            if (sends > 0) start()
        }

        private fun start() = YomochiApp.app.run {
            runCatching { startService(Intent(this, SendingService::class.java)) }
            Unit
        }
    }
}
