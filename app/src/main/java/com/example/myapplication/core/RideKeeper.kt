package com.example.myapplication.core

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.myapplication.MainActivity
import com.example.myapplication.R

/**
 * Keeps GPS, the ride tracker and spoken directions going while the phone is
 * locked or another app is in front, for as long as a ride is being recorded
 * or a route followed.
 *
 * It holds no state of its own. It tells Android that the app is doing
 * something the rider relies on, and shows the notification Android requires
 * for that. Started and stopped by [MainActivity] from [RideServices.backgroundWork].
 */
class RideKeeper : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: getString(R.string.app_name)
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification(this, text),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
            running = true
        } catch (_: Exception) {
            // Location access withdrawn, or Android refused: the app carries on as before,
            // pausing GPS while it is out of sight.
            running = false
            stopSelf()
        }
        // If Android ends the app, a recorded ride is saved and carries on when the app is
        // opened again; restarting this service by itself would have nothing to keep going.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "ride"
        private const val NOTIFICATION_ID = 7
        private const val EXTRA_TEXT = "text"

        /** True while the service is in the foreground, so its notification can be updated. */
        @Volatile
        private var running = false

        /**
         * Starts the service, or updates its text when it is already running. Android only
         * allows starting it while the app is on screen; anywhere else this does nothing.
         */
        fun start(context: Context, text: String) {
            if (!hasLocationAccess(context)) return
            ensureChannel(context)
            try {
                ContextCompat.startForegroundService(context, Intent(context, RideKeeper::class.java).putExtra(EXTRA_TEXT, text))
            } catch (_: IllegalStateException) {
                // Android 12+ refuses from the background (ForegroundServiceStartNotAllowedException).
            } catch (_: SecurityException) {
                // Not allowed on this device.
            }
        }

        /** Changes the notification's text, if the service is running. */
        fun update(context: Context, text: String) {
            if (!running) return
            try {
                NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification(context, text))
            } catch (_: SecurityException) {
                // Notifications are off (Android 13+): the service runs on without one in the shade.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RideKeeper::class.java))
        }

        private fun hasLocationAccess(context: Context) =
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }

        private fun ensureChannel(context: Context) {
            NotificationManagerCompat.from(context).createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                    .setName("Ride in progress")
                    .setDescription("Shown while a ride is recorded or a route is followed with the screen off")
                    .setShowBadge(false)
                    .build(),
            )
        }

        private fun notification(context: Context, text: String): Notification {
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_ride)
                .setColor(0xFF2E9BFF.toInt())
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }
    }
}
