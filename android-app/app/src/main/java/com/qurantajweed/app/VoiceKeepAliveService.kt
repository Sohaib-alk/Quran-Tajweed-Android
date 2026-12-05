package com.qurantajweed.app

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

/**
 * Keeps the process (and the microphone) alive while the voice tracker follows a recitation and the app is in the
 * background. The activity starts it when the app is left and stops it when the app returns or the tracker stops.
 */
class VoiceKeepAliveService : Service() {

    companion object {
        private const val CHANNEL_ID = "voice_tracking"
        private const val NOTIFICATION_ID = 4021
        private const val ACTION_STOP = "com.qurantajweed.app.STOP_VOICE"
        /** Set by the activity: stops the tracker when the user taps "Stop" in the notification. */
        var onStopRequested: (() -> Unit)? = null

        fun start(ctx: Context, title: String, text: String, stopLabel: String) {
            try {
                val i = Intent(ctx, VoiceKeepAliveService::class.java)
                    .putExtra("title", title).putExtra("text", text).putExtra("stop", stopLabel)
                androidx.core.content.ContextCompat.startForegroundService(ctx, i)
            } catch (_: Throwable) {}
        }

        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, VoiceKeepAliveService::class.java)) } catch (_: Throwable) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            onStopRequested?.invoke()
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Voice tracking", NotificationManager.IMPORTANCE_LOW))
        }
        val flagsPi = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), flagsPi)
        val stop = PendingIntent.getService(this, 1, Intent(this, VoiceKeepAliveService::class.java).setAction(ACTION_STOP), flagsPi)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(intent?.getStringExtra("title") ?: "Quran Tajweed")
            .setContentText(intent?.getStringExtra("text").orEmpty())
            .setContentIntent(open)
            .addAction(0, intent?.getStringExtra("stop") ?: "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, n)
            }
        } catch (t: Throwable) {
            // Never crash the app because the system refused the service.
            android.util.Log.w("VoiceKeepAlive", "startForeground refused", t)
            stopSelf()
        }
        return START_NOT_STICKY
    }
}
