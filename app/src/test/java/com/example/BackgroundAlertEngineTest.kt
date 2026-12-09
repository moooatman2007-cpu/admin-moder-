package com.example

import com.example.data.AdminInboxNotification
import com.example.data.NotificationEventType
import com.example.alerts.AlertSoundType
import com.example.alerts.BackgroundAlertEngine
import com.example.alerts.InMemoryAlertDeduplicationStore
import com.example.data.AdminUser
import com.example.data.AuditLog
import com.example.data.IndependentReviewResult
import com.example.data.IndependentSubscriptionRequest
import com.example.data.Student
import com.example.data.SubscriptionPlan
import com.example.data.Teacher
import com.example.data.TeacherSubscription
import com.example.repository.IAdminRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundAlertEngineTest {

    private class FakeBackgroundRepository(
        var requestsProvider: suspend () -> List<IndependentSubscriptionRequest> = { emptyList() },
        var teachersProvider: suspend () -> List<Teacher> = { emptyList() },
        var inboxProvider: suspend () -> List<AdminInboxNotification> = { emptyList() }
    ) : IAdminRepository {
        override suspend fun verifyAdmin(userId: String): AdminUser? = null
        override suspend fun isAdmin(): Boolean = true
        override suspend fun approveSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun suspendTeacher(teacherId: String, reason: String?) {}
        override suspend fun reactivateTeacher(teacherId: String, reason: String?) {}
        override suspend fun rejectRequest(teacherId: String, reason: String?) {}
        override suspend fun deleteTeacher(teacherId: String) {}
        override suspend fun getTeacherById(teacherId: String): Teacher? = null
        override suspend fun getTeachers(): List<Teacher> = teachersProvider()
        override suspend fun getStudents(): List<Student> = emptyList()
        override suspend fun getSubscriptionPlans(): List<SubscriptionPlan> = emptyList()
        override suspend fun getSubscriptions(): List<TeacherSubscription> = emptyList()
        override suspend fun getIndependentRequests(): List<IndependentSubscriptionRequest> = requestsProvider()
        override suspend fun getAdminNotifications(): List<AdminInboxNotification> = inboxProvider()
        override suspend fun reviewIndependentSubscriptionRequest(
            requestId: String,
            decision: String,
            reviewNote: String?
        ): IndependentReviewResult = IndependentReviewResult(success = true)
        override suspend fun logAudit(teacherId: String?, operation: String, details: String, status: String) {}
        override suspend fun getAuditLogs(): List<AuditLog> = emptyList()
    }

    @Test
    fun `first background check establishes silent baseline even when server has existing items or zero items`() = runTest {
        val requests = mutableListOf(
            IndependentSubscriptionRequest(
                id = "req-existing",
                teacherId = "t-existing",
                amount = 250.0,
                status = "pending",
                teacherName = "مدرس قديم"
            )
        )
        val teachers = mutableListOf(
            Teacher(id = "t-existing", full_name = "أحمد القديم", account_status = "pending")
        )
        val store = InMemoryAlertDeduplicationStore()
        val engine = BackgroundAlertEngine(
            repository = FakeBackgroundRepository(
                requestsProvider = { requests.toList() },
                teachersProvider = { teachers.toList() }
            ),
            store = store
        )

        val first = engine.checkOnce()
        assertTrue(first.paymentFetchSucceeded)
        assertTrue(first.teacherFetchSucceeded)
        assertTrue(first.notifications.isEmpty())
        assertTrue(store.isPaymentBaselineInitialized())
        assertTrue(store.isTeacherBaselineInitialized())

        requests.add(
            IndependentSubscriptionRequest(
                id = "req-new-1",
                teacherId = "t-2",
                amount = 500.0,
                status = "pending",
                teacherName = "محمود حسن"
            )
        )
        teachers.add(
            Teacher(id = "t-new-1", full_name = "منى علي", subject = "الكيمياء", account_status = "pending")
        )

        val second = engine.checkOnce()
        assertEquals(2, second.notifications.size)
        val paymentNotif = second.notifications.first { it.soundType == AlertSoundType.NEW_PAYMENT_REQUEST }
        assertEquals("payments", paymentNotif.targetRoute)
        assertEquals("req-new-1", paymentNotif.requestId)
        assertTrue(paymentNotif.body.contains("محمود حسن"))

        val teacherNotif = second.notifications.first { it.soundType == AlertSoundType.NEW_TEACHER }
        assertEquals("teachers", teacherNotif.targetRoute)
        assertEquals("t-new-1", teacherNotif.teacherId)
        assertTrue(teacherNotif.body.contains("منى علي"))

        // Subsequent check on unchanged data produces zero duplicates
        val third = engine.checkOnce()
        assertTrue(third.notifications.isEmpty())
    }

    @Test
    fun `empty baseline on first check still initializes so very first arrival notifies`() = runTest {
        val requests = mutableListOf<IndependentSubscriptionRequest>()
        val teachers = mutableListOf<Teacher>()
        val store = InMemoryAlertDeduplicationStore()
        val engine = BackgroundAlertEngine(
            repository = FakeBackgroundRepository(
                requestsProvider = { requests.toList() },
                teachersProvider = { teachers.toList() }
            ),
            store = store
        )

        val first = engine.checkOnce()
        assertTrue(first.notifications.isEmpty())
        assertTrue(store.isPaymentBaselineInitialized())
        assertTrue(store.isTeacherBaselineInitialized())

        requests.add(
            IndependentSubscriptionRequest(
                id = "req-first-ever",
                teacherId = "t-1",
                amount = 0.0,
                status = "pending",
                planName = "المجانية",
                teacherName = "أمل"
            )
        )

        val second = engine.checkOnce()
        assertEquals(1, second.notifications.size)
        assertEquals("req-first-ever", second.notifications.first().requestId)
        assertEquals("payments", second.notifications.first().targetRoute)
    }

    @Test
    fun `background check ignores rejected and suspended teachers and non pending payments`() = runTest {
        val store = InMemoryAlertDeduplicationStore(
            initialPaymentIds = setOf("req-0"),
            initialTeacherIds = setOf("t-0"),
            initialPaymentBaselineReady = true,
            initialTeacherBaselineReady = true
        )
        val repo = FakeBackgroundRepository(
            requestsProvider = {
                listOf(
                    IndependentSubscriptionRequest(id = "req-0", teacherId = "t-0", amount = 100.0, status = "pending"),
                    IndependentSubscriptionRequest(id = "req-approved", teacherId = "t-1", amount = 300.0, status = "approved")
                )
            },
            teachersProvider = {
                listOf(
                    Teacher(id = "t-0", full_name = "قديم", account_status = "approved"),
                    Teacher(id = "t-rejected", full_name = "مرفوض", account_status = "rejected"),
                    Teacher(id = "t-suspended", full_name = "موقوف", account_status = "suspended"),
                    Teacher(id = "t-incomplete", full_name = "   ", account_status = "pending")
                )
            }
        )

        val result = BackgroundAlertEngine(repo, store).checkOnce()
        assertTrue(result.notifications.isEmpty())
    }

    @Test
    fun `transient network failure requests WorkManager retry without flagging auth invalidation`() = runTest {
        val store = InMemoryAlertDeduplicationStore()
        val repo = FakeBackgroundRepository(
            requestsProvider = { throw IOException("Network unreachable") },
            teachersProvider = { emptyList() }
        )

        val result = BackgroundAlertEngine(repo, store).checkOnce()
        assertFalse(result.paymentFetchSucceeded)
        assertTrue(result.teacherFetchSucceeded)
        assertTrue(result.shouldRetryWork)
        assertFalse(result.authInvalidated)
    }

    @Test
    fun `admin inbox establishes a silent baseline then notifies new payment proof exactly once`() = runTest {
        val inbox = mutableListOf<AdminInboxNotification>()
        val store = InMemoryAlertDeduplicationStore()
        val repo = FakeBackgroundRepository(inboxProvider = { inbox.toList() })
        val engine = BackgroundAlertEngine(repo, store)

        val first = engine.checkOnce()
        assertTrue(first.adminInboxFetchSucceeded)
        assertTrue(first.notifications.isEmpty())
        assertTrue(store.isAdminInboxBaselineInitialized())

        inbox += AdminInboxNotification(
            id = "inbox-payment-1",
            eventType = NotificationEventType.NEW_PAYMENT_PROOF,
            title = "إيصال دفع جديد",
            body = "مدرس تجريبي • 499 ج.م",
            source = "database_trigger",
            targetRoute = "payments",
            entityId = "payment-request-1"
        )

        val second = engine.checkOnce()
        assertEquals(1, second.notifications.size)
        assertEquals("admin_inbox_inbox-payment-1", second.notifications.single().eventKey)
        assertEquals(AlertSoundType.NEW_PAYMENT_REQUEST, second.notifications.single().soundType)
        assertEquals("payments", second.notifications.single().targetRoute)
        assertEquals("payment-request-1", second.notifications.single().requestId)

        val third = engine.checkOnce()
        assertTrue(third.notifications.isEmpty())
    }

    @Test
    fun `admin inbox suppresses teacher and independent subscription events already handled elsewhere`() = runTest {
        val inbox = listOf(
            AdminInboxNotification(
                id = "teacher-event",
                eventType = NotificationEventType.NEW_TEACHER,
                title = "مدرس جديد",
                body = "مدرس",
                source = "database_trigger",
                targetRoute = "teachers",
                entityId = "teacher-1"
            ),
            AdminInboxNotification(
                id = "subscription-event",
                eventType = NotificationEventType.NEW_SUBSCRIPTION_REQUEST,
                title = "طلب اشتراك",
                body = "مدرس",
                source = "database_trigger",
                targetRoute = "payments",
                entityId = "subscription-1"
            )
        )
        val result = BackgroundAlertEngine(
            FakeBackgroundRepository(
                requestsProvider = {
                    listOf(
                        IndependentSubscriptionRequest(
                            id = "subscription-event",
                            teacherId = "teacher-1",
                            amount = 100.0,
                            status = "pending"
                        )
                    )
                },
                teachersProvider = {
                    listOf(Teacher(id = "teacher-1", full_name = "مدرس", account_status = "pending"))
                },
                inboxProvider = { inbox }
            ),
            InMemoryAlertDeduplicationStore()
        ).checkOnce()

        assertTrue(result.notifications.isEmpty())
    }

    @Test
    fun `admin inbox still notifies when legacy queries do not contain the entity`() = runTest {
        val inbox = mutableListOf<AdminInboxNotification>()
        val repo = FakeBackgroundRepository(inboxProvider = { inbox.toList() })
        val engine = BackgroundAlertEngine(repo, InMemoryAlertDeduplicationStore())

        assertTrue(engine.checkOnce().notifications.isEmpty())

        inbox += AdminInboxNotification(
            id = "institution-subscription-event",
            eventType = NotificationEventType.NEW_SUBSCRIPTION_REQUEST,
            title = "طلب اشتراك مؤسسة",
            body = "طلب اشتراك جديد",
            source = "database_trigger",
            targetRoute = "payments",
            entityId = "institution-subscription-1"
        )
        inbox += AdminInboxNotification(
            id = "teacher-not-in-legacy-list",
            eventType = NotificationEventType.NEW_TEACHER,
            title = "مدرس جديد",
            body = "مدرس جديد بانتظار المراجعة",
            source = "database_trigger",
            targetRoute = "teachers",
            entityId = "teacher-not-in-legacy-list"
        )

        val result = engine.checkOnce()
        assertEquals(2, result.notifications.size)
        assertTrue(result.notifications.any { it.eventKey == "admin_inbox_institution-subscription-event" })
        assertTrue(result.notifications.any { it.teacherId == "teacher-not-in-legacy-list" })
    }

    @Test
    fun `admin inbox transient network failure requests retry`() = runTest {
        val result = BackgroundAlertEngine(
            FakeBackgroundRepository(inboxProvider = { throw IOException("Network unreachable") }),
            InMemoryAlertDeduplicationStore()
        ).checkOnce()

        assertFalse(result.adminInboxFetchSucceeded)
        assertTrue(result.shouldRetryWork)
        assertFalse(result.authInvalidated)
    }

    @Test
    fun `auth invalidation error stops retries and flags authInvalidated`() = runTest {
        val store = InMemoryAlertDeduplicationStore()
        val repo = FakeBackgroundRepository(
            requestsProvider = { throw IllegalStateException("جلسة الإدارة غير نشطة. يرجى تسجيل الدخول أولاً.") },
            teachersProvider = { throw IllegalStateException("جلسة الإدارة غير نشطة.") }
        )

        val result = BackgroundAlertEngine(repo, store).checkOnce()
        assertFalse(result.paymentFetchSucceeded)
        assertFalse(result.teacherFetchSucceeded)
        assertTrue(result.authInvalidated)
        assertFalse(result.shouldRetryWork)
    }
}
