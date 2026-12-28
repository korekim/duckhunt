package com.korekim.duckhunt.util

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import com.korekim.duckhunt.MainActivity
import com.korekim.duckhunt.R
import com.korekim.duckhunt.data.PrefsManager
import com.korekim.duckhunt.service.ProximityService
import java.util.Locale

class NotificationHelper(
    private val context: Context,
    private val prefsManager: PrefsManager = PrefsManager(context)
) {

    private val notificationManager = NotificationManagerCompat.from(context)

    fun ensureNotificationChannels() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PERSISTENT,
                "DuckHunt",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing surveillance proximity status"
                enableVibration(false)
                setSound(null, null)
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALERT,
                "Proximity Alert",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Fired when within range of a surveillance device"
                enableVibration(true)
                vibrationPattern = ALERT_VIBRATION_PATTERN
            }
        )
    }

    fun buildStatusNotification(statusText: String): Notification {
        return NotificationCompat.Builder(context, CHANNEL_PERSISTENT)
            .setSmallIcon(R.drawable.ic_notification_radar)
            .setContentTitle("DuckHunt")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(mainActivityPendingIntent())
            .setAutoCancel(false)
            .addAction(0, "Stop", stopServicePendingIntent())
            .build()
    }

    fun postStatusNotification(statusText: String) {
        if (!canPostNotifications()) return
        try {
            notificationManager.notify(NOTIFICATION_ID_PERSISTENT, buildStatusNotification(statusText))
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to post status notification: ${e.message}")
        }
    }

    fun postPersistentNotification(
        distanceFt: Double,
        bearing: Double,
        cardinal: String,
        typeLabel: String,
        currentHeading: Float,
        lastLocation: Location?
    ) {
        if (!canPostNotifications()) return

        val relativeBearing = GeoUtils.normalizeDegrees(bearing - currentHeading)
        val bitmap = createArrowBitmap(distanceFt, relativeBearing.toFloat())

        val mapUri = if (lastLocation != null) {
            Uri.parse(
                String.format(
                    Locale.US,
                    "https://sunders.uber.space/?zoom=17&lat=%.6f&lon=%.6f",
                    lastLocation.latitude,
                    lastLocation.longitude
                )
            )
        } else {
            Uri.parse("https://sunders.uber.space/")
        }
        val mapPendingIntent = PendingIntent.getActivity(
            context,
            REQ_CODE_MAP,
            Intent(Intent.ACTION_VIEW, mapUri),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_PERSISTENT)
            .setSmallIcon(R.drawable.ic_notification_radar)
            .setContentTitle(typeLabel)
            .setContentText(
                String.format(
                    Locale.US,
                    "Distance: %.0fft, %.0f° (%s)",
                    distanceFt,
                    bearing,
                    cardinal
                )
            )
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(mainActivityPendingIntent())
            .setAutoCancel(false)
            .addAction(0, "View Map", mapPendingIntent)
            .addAction(0, "Stop", stopServicePendingIntent())

        if (bitmap != null) {
            builder.setLargeIcon(bitmap)
        }

        try {
            notificationManager.notify(NOTIFICATION_ID_PERSISTENT, builder.build())
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to post persistent notification: ${e.message}")
        }
    }

    fun postProximityAlert(
        distanceFt: Double,
        bearing: Double,
        cardinal: String,
        label: String,
        title: String,
        channelId: String = CHANNEL_ALERT
    ) {
        if (!canPostNotifications()) {
            vibrateFallback()
            return
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_arrow)
            .setContentTitle(title)
            .setContentText(
                String.format(
                    Locale.US,
                    "%s — %.0fft %.0f° (%s)",
                    label,
                    distanceFt,
                    bearing,
                    cardinal
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(mainActivityPendingIntent())
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .build()

        try {
            notificationManager.notify(NOTIFICATION_ID_ALERT, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to post proximity alert: ${e.message}")
            vibrateFallback()
        }
    }

    fun cancelAll() {
        notificationManager.cancelAll()
    }

    fun canPostNotifications(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun arrowColor(distanceFt: Double): Int {
        val thresholds = prefsManager.getAlertThresholds()
        return when {
            distanceFt <= thresholds.criticalFt -> Color.parseColor("#F44336")
            distanceFt <= thresholds.warningFt -> Color.parseColor("#FFC107")
            else -> Color.parseColor("#4CAF50")
        }
    }

    private fun createArrowBitmap(distanceFt: Double, relativeBearingDeg: Float): Bitmap? {
        val baseDrawable = ContextCompat.getDrawable(context, R.drawable.ic_arrow) ?: return null
        val tinted = DrawableCompat.wrap(baseDrawable.mutate())
        DrawableCompat.setTint(tinted, arrowColor(distanceFt))

        val size = 128
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val matrix = Matrix().apply {
            postTranslate(-size / 2f, -size / 2f)
            postRotate(relativeBearingDeg)
            postTranslate(size / 2f, size / 2f)
        }
        canvas.concat(matrix)
        tinted.setBounds(0, 0, size, size)
        tinted.draw(canvas)
        return bitmap
    }

    private fun vibrateFallback() {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createWaveform(ALERT_VIBRATION_PATTERN, -1))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Vibration fallback failed: ${e.message}")
        }
    }

    private fun mainActivityPendingIntent(): PendingIntent {
        val appIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            context,
            REQ_CODE_MAIN,
            appIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun stopServicePendingIntent(): PendingIntent {
        val stopIntent = Intent(context, ProximityService::class.java).apply {
            action = ProximityService.ACTION_STOP
        }
        return PendingIntent.getService(
            context,
            REQ_CODE_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        private const val TAG = "DuckHunt"
        const val CHANNEL_PERSISTENT = "DuckHunt"
        const val CHANNEL_ALERT = "alpr_alert"
        const val NOTIFICATION_ID_PERSISTENT = 1
        const val NOTIFICATION_ID_ALERT = 2

        private const val REQ_CODE_MAIN = 0
        private const val REQ_CODE_MAP = 1
        private const val REQ_CODE_STOP = 2

        private val ALERT_VIBRATION_PATTERN = longArrayOf(0, 300, 100, 300, 100, 300)
    }
}
