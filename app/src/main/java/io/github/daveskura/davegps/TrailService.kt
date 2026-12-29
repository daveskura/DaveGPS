package io.github.daveskura.davegps

import android.annotation.SuppressLint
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
import android.os.PowerManager
import android.util.Log

/** Keeps the receiver running while a trail is recorded with the phone in a pocket. */
class TrailService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout") // released in onDestroy; a walk has no fixed length
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        Gps.init(this)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(1, notification())
            }
        } catch (e: RuntimeException) { // permission withdrawn, or Android refused the start
            Log.e("DaveGPS", "Could not start recording", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DaveGPS:trail")
                .also { it.acquire() }
        }
        Gps.setRecording(true)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Gps.init(this)
        Gps.setRecording(false)
        wakeLock?.release()
        wakeLock = null
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("trail", "Trail recording", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TrailService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "trail")
            .setSmallIcon(R.drawable.ic_trail)
            .setContentTitle("Recording your trail")
            .setContentText("GPS stays on until you stop")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        private const val ACTION_STOP = "io.github.daveskura.davegps.STOP"

        fun start(c: Context) {
            c.startForegroundService(Intent(c, TrailService::class.java))
        }

        fun stop(c: Context) {
            c.stopService(Intent(c, TrailService::class.java))
        }
    }
}
