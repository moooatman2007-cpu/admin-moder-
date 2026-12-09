package com.example.alerts

import com.example.data.AdminInboxNotification
import com.example.data.NotificationEventType
import com.example.data.IndependentSubscriptionRequest
import com.example.data.Teacher
import com.example.data.formatCurrencyEgp
import com.example.repository.IAdminRepository
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException

data class BackgroundNotificationPayload(
    val eventKey: String,
    val soundType: AlertSoundType,
    val title: String,
    val body: String,
    val targetRoute: String,
    val requestId: String? = null,
    val teacherId: String? = null
)

data class BackgroundCheckResult(
    val notifications: List<BackgroundNotificationPayload>,
    val paymentFetchSucceeded: Boolean,
    val teacherFetchSucceeded: Boolean,
    val shouldRetryWork: Boolean,
    val authInvalidated: Boolean,
    val adminInboxFetchSucceeded: Boolean = false
)

class BackgroundAlertEngine(
    private val repository: IAdminRepository,
    private val store: AlertDeduplicationStore
) {
    suspend fun checkOnce(): BackgroundCheckResult {
        val notifications = mutableListOf<BackgroundNotificationPayload>()
        var paymentOk = false
        var teacherOk = false
        var shouldRetry = false
        var authInvalidated = false
        var adminInboxOk = false

        // 1. Check independent payment / subscription requests
        val fetchedRequests: List<IndependentSubscriptionRequest>? = try {
            val rows = repository.getIndependentRequests()
            paymentOk = true
            rows
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            shouldRetry = true
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            when {
                isAuthError(e) -> authInvalidated = true
                isTransientNetworkOrServerError(e) -> shouldRetry = true
            }
            null
        }

        if (fetchedRequests != null) {
            val allRequestIds = fetchedRequests
                .asSequence()
                .map { it.id.trim() }
                .filter { it.isNotEmpty() }
                .toList()
            val unseenIds = store.claimUnseenIds(
                isPayment = true,
                candidateIds = allRequestIds,
                initializeBaselineIfNeeded = true
            ).toSet()

            if (unseenIds.isNotEmpty()) {
                val freshPending = fetchedRequests.filter { req ->
                    val id = req.id.trim()
                    id in unseenIds && req.normalizedStatus == "pending"
                }
                notifications += buildPaymentPayloads(freshPending)
            }
        }

        // 2. Check newly completed teacher registrations
        val fetchedTeachers: List<Teacher>? = try {
            val rows = repository.getTeachers()
            teacherOk = true
            rows
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            shouldRetry = true
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            when {
                isAuthError(e) -> authInvalidated = true
                isTransientNetworkOrServerError(e) -> shouldRetry = true
            }
            null
        }

        if (fetchedTeachers != null) {
            val completedTeachers = fetchedTeachers.filter {
                it.id.isNotBlank() && it.full_name.isNotBlank()
            }
            val unseenTeacherIds = store.claimUnseenIds(
                isPayment = false,
                candidateIds = completedTeachers.map { it.id.trim() },
                initializeBaselineIfNeeded = true
            ).toSet()

            if (unseenTeacherIds.isNotEmpty()) {
                val freshTeachers = completedTeachers.filter { teacher ->
                    val id = teacher.id.trim()
                    val status = teacher.account_status?.trim()?.lowercase()
                    id in unseenTeacherIds &&
                        status !in setOf("rejected", "suspended", "مرفوض", "موقوف")
                }
                notifications += buildTeacherPayloads(freshTeachers)
            }
        }

        // 3. Read the central admin inbox so receipts, support tickets and
        // other database-triggered events are not missed by the legacy entity polling.
        val fetchedInbox: List<AdminInboxNotification>? = try {
            val rows = repository.getAdminNotifications()
            adminInboxOk = true
            rows
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            shouldRetry = true
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            when {
                isAuthError(e) -> authInvalidated = true
                isTransientNetworkOrServerError(e) -> shouldRetry = true
            }
            null
        }

        if (fetchedInbox != null) {
            // Suppress an inbox event only when the corresponding legacy query
            // actually returned that entity. This matters because getIndependentRequests()
            // intentionally excludes institution-linked teachers.
            val legacyTeacherIds = fetchedTeachers.orEmpty()
                .map { it.id.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
            val legacySubscriptionRequestIds = fetchedRequests.orEmpty()
                .map { it.id.trim() }
                .filter { it.isNotEmpty() }
                .toSet()

            val inboxOnlyEvents = fetchedInbox.filter { notification ->
                if (notification.id.isBlank()) {
                    false
                } else {
                    val legacyAlreadyCoversThisEvent = when (notification.eventType) {
                        NotificationEventType.NEW_TEACHER ->
                            notification.entityId?.trim().orEmpty() in legacyTeacherIds
                        NotificationEventType.NEW_SUBSCRIPTION_REQUEST ->
                            notification.entityId?.trim().orEmpty() in legacySubscriptionRequestIds
                        else -> false
                    }
                    !legacyAlreadyCoversThisEvent
                }
            }
            val unseenInboxIds = store.claimUnseenAdminInboxIds(
                candidateIds = inboxOnlyEvents.map { it.id },
                initializeBaselineIfNeeded = true
            ).toSet()

            notifications += inboxOnlyEvents
                .filter { it.id in unseenInboxIds }
                .map { notification -> notification.toBackgroundPayload() }
        }

        return BackgroundCheckResult(
            notifications = notifications,
            paymentFetchSucceeded = paymentOk,
            teacherFetchSucceeded = teacherOk,
            shouldRetryWork = shouldRetry && !authInvalidated,
            authInvalidated = authInvalidated,
            adminInboxFetchSucceeded = adminInboxOk
        )
    }

    private fun AdminInboxNotification.toBackgroundPayload(): BackgroundNotificationPayload {
        val teacherEvent = targetRoute.equals("teachers", ignoreCase = true)
        return BackgroundNotificationPayload(
            eventKey = "admin_inbox_${id.trim()}",
            soundType = if (teacherEvent) AlertSoundType.NEW_TEACHER else AlertSoundType.NEW_PAYMENT_REQUEST,
            title = title.ifBlank { eventType.labelAr },
            body = body,
            targetRoute = targetRoute.ifBlank { eventType.defaultRoute },
            requestId = entityId?.takeIf { !teacherEvent },
            teacherId = entityId?.takeIf { teacherEvent }
        )
    }

    private fun buildPaymentPayloads(
        freshPending: List<IndependentSubscriptionRequest>
    ): List<BackgroundNotificationPayload> {
        if (freshPending.isEmpty()) return emptyList()
        if (freshPending.size > MAX_INDIVIDUAL_NOTIFICATIONS) {
            val firstId = freshPending.first().id.trim()
            return listOf(
                BackgroundNotificationPayload(
                    eventKey = "payment_batch_${firstId}_${freshPending.size}",
                    soundType = AlertSoundType.NEW_PAYMENT_REQUEST,
                    title = "طلبات دفع جديدة (${freshPending.size})",
                    body = "وصلت ${freshPending.size} طلبات اشتراك جديدة بانتظار المراجعة.",
                    targetRoute = "payments"
                )
            )
        }
        return freshPending.map { req ->
            val teacherLabel = req.teacherName?.takeIf { it.isNotBlank() } ?: "مدرس مستقل"
            val title = if (req.isFreePlan) {
                "طلب اشتراك مجاني جديد"
            } else {
                "طلب دفع واشتراك جديد"
            }
            val body = if (req.isFreePlan) {
                "$teacherLabel • ${req.planName ?: "باقة مجانية"}"
            } else {
                "$teacherLabel • ${formatCurrencyEgp(req.amount)}"
            }
            BackgroundNotificationPayload(
                eventKey = "payment_${req.id.trim()}",
                soundType = AlertSoundType.NEW_PAYMENT_REQUEST,
                title = title,
                body = body,
                targetRoute = "payments",
                requestId = req.id.trim()
            )
        }
    }

    private fun buildTeacherPayloads(
        freshTeachers: List<Teacher>
    ): List<BackgroundNotificationPayload> {
        if (freshTeachers.isEmpty()) return emptyList()
        if (freshTeachers.size > MAX_INDIVIDUAL_NOTIFICATIONS) {
            val firstId = freshTeachers.first().id.trim()
            return listOf(
                BackgroundNotificationPayload(
                    eventKey = "teacher_batch_${firstId}_${freshTeachers.size}",
                    soundType = AlertSoundType.NEW_TEACHER,
                    title = "تسجيل ${freshTeachers.size} مدرسين جدد",
                    body = "انضم ${freshTeachers.size} مدرسين جدد بانتظار مراجعة الحساب.",
                    targetRoute = "teachers"
                )
            )
        }
        return freshTeachers.map { teacher ->
            val subjectPart = teacher.subject?.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
            BackgroundNotificationPayload(
                eventKey = "teacher_${teacher.id.trim()}",
                soundType = AlertSoundType.NEW_TEACHER,
                title = "طلب تأكيد مدرس جديد",
                body = "${teacher.full_name}$subjectPart",
                targetRoute = "teachers",
                teacherId = teacher.id.trim()
            )
        }
    }

    private fun isAuthError(e: Throwable): Boolean {
        if (e is RestException && (e.statusCode == 401 || e.statusCode == 403)) {
            return true
        }
        val msg = e.message?.lowercase() ?: ""
        return e is IllegalStateException && (
            msg.contains("جلسة الإدارة") ||
                msg.contains("تسجيل الدخول") ||
                msg.contains("غير مصرح")
            )
    }

    private fun isTransientNetworkOrServerError(e: Throwable): Boolean {
        if (e is IOException) return true
        if (e is RestException && (e.statusCode == 429 || e.statusCode in 500..599)) return true
        val msg = e.message?.lowercase() ?: ""
        return msg.contains("timeout") ||
            msg.contains("network") ||
            msg.contains("connect") ||
            msg.contains("resolve host")
    }

    companion object {
        private const val MAX_INDIVIDUAL_NOTIFICATIONS = 3
    }
}
