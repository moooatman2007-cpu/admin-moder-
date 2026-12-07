package com.example.alerts

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object NotificationDeepLink {
    const val EXTRA_TARGET_ROUTE = "midar_extra_target_route"
    const val EXTRA_REQUEST_ID = "midar_extra_request_id"
    const val EXTRA_TEACHER_ID = "midar_extra_teacher_id"

    data class Destination(
        val route: String,
        val requestId: String? = null,
        val teacherId: String? = null
    )

    fun parse(intent: Intent?): Destination? {
        if (intent == null) return null
        val route = intent.getStringExtra(EXTRA_TARGET_ROUTE)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: intent.getStringExtra("target_route")?.trim()?.takeIf { it.isNotEmpty() }
            ?: intent.getStringExtra("type")?.trim()?.lowercase()?.let { pushType ->
                when (pushType) {
                    "new_payment_request", "payment_request", "payments", "payment_proof_uploaded" -> "payments"
                    "new_teacher", "teacher_registered", "teachers", "teacher_account_approved" -> "teachers"
                    "new_support_ticket", "support_ticket", "support", "ticket" -> "support"
                    "system_alert", "system_health", "connection_alert" -> "system_health"
                    "notifications", "broadcast" -> "notifications"
                    else -> null
                }
            }
            ?: return null

        val requestId = intent.getStringExtra(EXTRA_REQUEST_ID)
            ?.trim()?.takeIf { it.isNotEmpty() }
            ?: intent.getStringExtra("request_id")?.trim()?.takeIf { it.isNotEmpty() }

        val teacherId = intent.getStringExtra(EXTRA_TEACHER_ID)
            ?.trim()?.takeIf { it.isNotEmpty() }
            ?: intent.getStringExtra("teacher_id")?.trim()?.takeIf { it.isNotEmpty() }

        val normalizedRoute = when (route.lowercase()) {
            "payments", "payment_requests" -> "payments"
            "teachers", "teacher_details" -> "teachers"
            "support", "support_ticket", "tickets" -> "support"
            "notifications", "inbox" -> "notifications"
            "system_health", "health", "alert" -> "system_health"
            "students" -> "students"
            "reports" -> "reports"
            "roles", "admin_roles" -> "roles"
            else -> "dashboard"
        }

        return Destination(
            route = normalizedRoute,
            requestId = requestId,
            teacherId = teacherId
        )
    }

    fun clearExtras(intent: Intent?) {
        intent ?: return
        intent.removeExtra(EXTRA_TARGET_ROUTE)
        intent.removeExtra(EXTRA_REQUEST_ID)
        intent.removeExtra(EXTRA_TEACHER_ID)
        intent.removeExtra("target_route")
        intent.removeExtra("type")
        intent.removeExtra("request_id")
        intent.removeExtra("teacher_id")
    }
}

object SystemNotificationHelper {
    const val CHANNEL_PAYMENT_REQUESTS = "midar_payment_requests_v1"
    const val CHANNEL_NEW_TEACHERS = "midar_new_teachers_v1"
    const val CHANNEL_BACKGROUND_MONITOR = "midar_background_monitor_v1"
    const val LIVE_MONITOR_NOTIFICATION_ID = 1001
    const val ACTION_STOP_LIVE_MONITOR = "com.example.alerts.ACTION_STOP_LIVE_MONITOR"

    fun createNotificationChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val appContext = context.applicationContext
        val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val paymentSoundUri = rawSoundUri(appContext, R.raw.new_payment_request_alert)
        val teacherSoundUri = rawSoundUri(appContext, R.raw.new_teacher_alert)

        val paymentChannel = NotificationChannel(
            CHANNEL_PAYMENT_REQUESTS,
            appContext.getString(R.string.notification_channel_payments_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = appContext.getString(R.string.notification_channel_payments_desc)
            enableLights(true)
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 280L, 140L, 320L)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(true)
            setSound(paymentSoundUri, audioAttributes)
        }

        val teacherChannel = NotificationChannel(
            CHANNEL_NEW_TEACHERS,
            appContext.getString(R.string.notification_channel_teachers_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = appContext.getString(R.string.notification_channel_teachers_desc)
            enableLights(true)
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 220L, 120L, 260L)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(true)
            setSound(teacherSoundUri, audioAttributes)
        }

        val monitorChannel = NotificationChannel(
            CHANNEL_BACKGROUND_MONITOR,
            appContext.getString(R.string.notification_channel_monitor_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = appContext.getString(R.string.notification_channel_monitor_desc)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }

        notificationManager.createNotificationChannels(
            listOf(paymentChannel, teacherChannel, monitorChannel)
        )
    }

    fun hasPostNotificationsPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context.applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun areAppNotificationsEnabled(context: Context): Boolean {
        if (!hasPostNotificationsPermission(context)) return false
        return NotificationManagerCompat.from(context.applicationContext).areNotificationsEnabled()
    }

    fun showPayloadNotification(
        context: Context,
        payload: BackgroundNotificationPayload
    ): Boolean {
        createNotificationChannels(context)
        if (!areAppNotificationsEnabled(context)) return false

        val channelId = when (payload.soundType) {
            AlertSoundType.NEW_PAYMENT_REQUEST -> CHANNEL_PAYMENT_REQUESTS
            AlertSoundType.NEW_TEACHER -> CHANNEL_NEW_TEACHERS
        }
        val soundResId = when (payload.soundType) {
            AlertSoundType.NEW_PAYMENT_REQUEST -> R.raw.new_payment_request_alert
            AlertSoundType.NEW_TEACHER -> R.raw.new_teacher_alert
        }
        return postNotification(
            context = context,
            channelId = channelId,
            soundResId = soundResId,
            title = payload.title,
            body = payload.body,
            targetRoute = payload.targetRoute,
            requestId = payload.requestId,
            teacherId = payload.teacherId,
            eventKey = payload.eventKey
        )
    }

    @SuppressLint("MissingPermission")
    private fun postNotification(
        context: Context,
        channelId: String,
        soundResId: Int,
        title: String,
        body: String,
        targetRoute: String,
        requestId: String?,
        teacherId: String?,
        eventKey: String
    ): Boolean {
        val appContext = context.applicationContext
        if (!areAppNotificationsEnabled(appContext)) return false

        val tapIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(NotificationDeepLink.EXTRA_TARGET_ROUTE, targetRoute)
            if (!requestId.isNullOrBlank()) {
                putExtra(NotificationDeepLink.EXTRA_REQUEST_ID, requestId)
            }
            if (!teacherId.isNullOrBlank()) {
                putExtra(NotificationDeepLink.EXTRA_TEACHER_ID, teacherId)
            }
        }
        val requestCode = stableNotificationId(eventKey)
        val pendingIntent = PendingIntent.getActivity(
            appContext,
            requestCode,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(R.drawable.ic_notification_midar)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        // Pre-Oreo fallback for custom sound + vibration
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            builder.setSound(rawSoundUri(appContext, soundResId))
            builder.setVibrate(longArrayOf(0L, 280L, 140L, 320L))
        }

        return try {
            NotificationManagerCompat.from(appContext).notify(requestCode, builder.build())
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun buildLiveMonitorOngoingNotification(
        context: Context,
        statusLine: String? = null
    ): Notification {
        val appContext = context.applicationContext
        createNotificationChannels(appContext)

        val openAppIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            appContext,
            LIVE_MONITOR_NOTIFICATION_ID,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(appContext, AlertMonitorForegroundService::class.java).apply {
            action = ACTION_STOP_LIVE_MONITOR
        }
        val stopPendingIntent = PendingIntent.getService(
            appContext,
            LIVE_MONITOR_NOTIFICATION_ID + 1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = statusLine?.takeIf { it.isNotBlank() }
            ?: "يتحقق تلقائياً من طلبات الدفع والمدرسين الجدد حتى عند إغلاق الواجهة"

        return NotificationCompat.Builder(appContext, CHANNEL_BACKGROUND_MONITOR)
            .setSmallIcon(R.drawable.ic_notification_midar)
            .setContentTitle("المراقبة الفورية لإشعارات MIDAR نشطة")
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPendingIntent)
            .addAction(
                0,
                "إيقاف المراقبة",
                stopPendingIntent
            )
            .build()
    }

    fun openAppNotificationSettingsIntent(context: Context): Intent {
        val appContext = context.applicationContext
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, appContext.packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", appContext.packageName, null)
            }
        }
    }

    fun openChannelNotificationSettingsIntent(context: Context, channelId: String): Intent {
        val appContext = context.applicationContext
        createNotificationChannels(appContext)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, appContext.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
            }
        } else {
            openAppNotificationSettingsIntent(appContext)
        }
    }

    private fun rawSoundUri(context: Context, rawResId: Int): Uri {
        return Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/$rawResId")
    }

    internal fun stableNotificationId(key: String): Int {
        return 2000 + (key.hashCode() and 0x0FFF_FFFF)
    }
}
