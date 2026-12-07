package com.example.alerts

import com.example.data.SupabaseClientProvider
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MidarFirebaseMessagingService : FirebaseMessagingService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        serviceScope.launch {
            SupabaseClientProvider.initialize(applicationContext)
            FcmTokenManager.syncSpecificToken(applicationContext, token)
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        serviceScope.launch {
            val store = DataStoreAlertDeduplicationStore(applicationContext)
            if (!store.isBackgroundAlertsEnabled()) return@launch

            val data = remoteMessage.data
            val pushType = (data["type"] ?: data["target_route"] ?: "").trim().lowercase()
            val isTeacherPush = pushType in setOf("new_teacher", "teacher_registered", "teachers")
            val soundType = if (isTeacherPush) {
                AlertSoundType.NEW_TEACHER
            } else {
                AlertSoundType.NEW_PAYMENT_REQUEST
            }
            val targetRoute = if (isTeacherPush) "teachers" else "payments"
            val requestId = data["request_id"]?.trim()?.takeIf { it.isNotEmpty() }
            val teacherId = data["teacher_id"]?.trim()?.takeIf { it.isNotEmpty() }

            // Atomically deduplicate against WorkManager and live foreground polling
            val entityId = if (isTeacherPush) teacherId else requestId
            if (entityId != null) {
                val unseen = store.claimUnseenIds(
                    isPayment = !isTeacherPush,
                    candidateIds = listOf(entityId),
                    initializeBaselineIfNeeded = false
                )
                if (unseen.isEmpty()) {
                    return@launch
                }
            }

            val title = data["title"]?.takeIf { it.isNotBlank() }
                ?: remoteMessage.notification?.title?.takeIf { it.isNotBlank() }
                ?: if (isTeacherPush) "طلب تأكيد مدرس جديد" else "طلب دفع واشتراك جديد"

            val body = data["body"]?.takeIf { it.isNotBlank() }
                ?: remoteMessage.notification?.body?.takeIf { it.isNotBlank() }
                ?: if (isTeacherPush) {
                    "قام مدرس جديد بإكمال التسجيل وبانتظار المراجعة."
                } else {
                    "وصل طلب اشتراك ودفع جديد بانتظار المراجعة."
                }

            val eventKey = data["event_id"]?.takeIf { it.isNotBlank() }
                ?: entityId
                ?: "fcm_${System.currentTimeMillis()}"

            SystemNotificationHelper.showPayloadNotification(
                context = applicationContext,
                payload = BackgroundNotificationPayload(
                    eventKey = eventKey,
                    soundType = soundType,
                    title = title,
                    body = body,
                    targetRoute = targetRoute,
                    requestId = requestId,
                    teacherId = teacherId
                )
            )
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
