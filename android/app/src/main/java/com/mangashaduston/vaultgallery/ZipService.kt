package com.mangashaduston.vaultgallery

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Keeps the app running while a zip is being made, even with the screen off or another app open,
 * by showing a progress notification. The notification never names or shows any photos.
 */
class ZipService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val total = intent?.getIntExtra(EXTRA_TOTAL, 0) ?: 0
        val notification = build(this, 0, total)
        runCatching {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }.onFailure {
            // Android refused (for example, the app wasn't on screen). The zip still runs; it may
            // just be paused if the phone sleeps.
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VaultGallery:zip")
                .apply { acquire(6 * 60 * 60 * 1000L) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "zip"
        private const val NOTIFICATION_ID = 7
        private const val EXTRA_TOTAL = "total"
        private var lastUpdate = 0L

        fun start(context: Context, total: Int) {
            ensureChannel(context)
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, ZipService::class.java).putExtra(EXTRA_TOTAL, total))
            }
        }

        fun update(context: Context, done: Int, total: Int) {
            val now = System.currentTimeMillis()
            if (now - lastUpdate < 1000 && done < total) return
            lastUpdate = now
            runCatching {
                context.getSystemService(NotificationManager::class.java)
                    .notify(NOTIFICATION_ID, build(context, done, total))
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ZipService::class.java))
        }

        private fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(CHANNEL) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Making zips", NotificationManager.IMPORTANCE_LOW).apply {
                        setShowBadge(false)
                        lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    }
                )
            }
        }

        private fun build(context: Context, done: Int, total: Int): Notification {
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_zip)
                .setContentTitle("Making a zip")
                .setContentText(if (total > 0) "$done of $total" else "Starting…")
                .setProgress(total.coerceAtLeast(0), done, total <= 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setContentIntent(open)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .build()
        }
    }
}
