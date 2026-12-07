package com.example

import com.example.data.AdminUser
import com.example.data.AuditLog
import com.example.data.Student
import com.example.data.SubscriptionPaymentRequest
import com.example.data.SubscriptionPlan
import com.example.data.Teacher
import com.example.data.TeacherSubscription
import com.example.repository.IAdminRepository
import com.example.ui.DashboardState
import com.example.ui.DashboardViewModel
import com.example.ui.LoginState
import com.example.ui.LoginViewModel
import com.example.LoginValidationAndAuthorizationTest.MockAdminRepo
import com.example.LoginValidationAndAuthorizationTest.MockAuthService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class MidarAdminPlatformTest {

    private lateinit var testDispatcher: TestDispatcher

    @Before
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeMidarRepository(
        var teachers: List<Teacher> = emptyList(),
        var plans: List<SubscriptionPlan> = emptyList(),
        var subscriptions: List<TeacherSubscription> = emptyList(),
        var paymentRequests: List<SubscriptionPaymentRequest> = emptyList(),
        var students: List<Student> = emptyList()
    ) : IAdminRepository {
        var lastReviewedRequestId: String? = null
        var lastReviewedApprove: Boolean? = null
        var lastReviewedReason: String? = null

        override suspend fun verifyAdmin(userId: String): AdminUser? = null
        override suspend fun isAdmin(): Boolean = false
        override suspend fun approveSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun suspendTeacher(teacherId: String, reason: String?) {}
        override suspend fun reactivateTeacher(teacherId: String, reason: String?) {}
        override suspend fun rejectRequest(teacherId: String, reason: String?) {}
        override suspend fun deleteTeacher(teacherId: String) {}
        override suspend fun getTeacherById(teacherId: String): Teacher? = teachers.find { it.id == teacherId }
        override suspend fun getTeachers(): List<Teacher> = teachers
        override suspend fun getStudents(): List<Student> = students
        override suspend fun getSubscriptionPlans(): List<SubscriptionPlan> = plans
        override suspend fun getSubscriptions(): List<TeacherSubscription> = subscriptions
        override suspend fun getPaymentRequests(): List<SubscriptionPaymentRequest> = paymentRequests
        override suspend fun reviewPaymentRequest(requestId: String, approve: Boolean, notesOrReason: String?) {
            lastReviewedRequestId = requestId
            lastReviewedApprove = approve
            lastReviewedReason = notesOrReason
        }
        override suspend fun logAudit(teacherId: String?, operation: String, details: String, status: String) {}
        override suspend fun getAuditLogs(): List<AuditLog> = emptyList()
    }

    @Test
    fun `computeDashboardStats separates pending payment requests from collected revenue`() = runTest {
        val now = Instant.parse("2026-06-10T10:00:00Z")
        val teachers = listOf(
            Teacher(id = "t1", full_name = "أحمد", account_status = "approved", subscription_status = "active", subscription_end_date = "2026-06-14"),
            Teacher(id = "t2", full_name = "سارة", account_status = "pending", subscription_status = "trial", subscription_end_date = "2026-06-25"),
            Teacher(id = "t3", full_name = "محمود", account_status = "suspended", subscription_status = "suspended", subscription_end_date = "2026-06-01"),
            Teacher(id = "t4", full_name = "ليلى", account_status = "approved", subscription_status = "expired", subscription_end_date = "2026-05-01")
        )
        val subs = listOf(
            TeacherSubscription(id = "s1", teacherId = "t1", status = "active", price = 500.0, startDate = "2026-05-15", endDate = "2026-06-14"),
            TeacherSubscription(id = "s2", teacherId = "t2", status = "trial", price = 0.0, startDate = "2026-06-01", endDate = "2026-06-25"),
            TeacherSubscription(id = "s3", teacherId = "t3", status = "suspended", price = 500.0, startDate = "2026-05-01", endDate = "2026-06-01"),
            TeacherSubscription(id = "s4", teacherId = "t4", status = "expired", price = 500.0, startDate = "2026-04-01", endDate = "2026-05-01")
        )
        val payments = listOf(
            SubscriptionPaymentRequest(id = "p1", teacherId = "t1", amount = 500.0, status = "approved", createdAt = "2026-06-01T10:00:00Z"),
            SubscriptionPaymentRequest(id = "p2", teacherId = "t2", amount = 750.0, status = "pending", createdAt = "2026-06-08T10:00:00Z"),
            SubscriptionPaymentRequest(id = "p3", teacherId = "t4", amount = 600.0, status = "under_review", createdAt = "2026-06-09T10:00:00Z"),
            SubscriptionPaymentRequest(id = "p4", teacherId = "t3", amount = 900.0, status = "rejected", createdAt = "2026-06-02T10:00:00Z")
        )

        val vm = DashboardViewModel(FakeMidarRepository(teachers, emptyList(), subs, payments))
        advanceUntilIdle()

        val stats = vm.computeDashboardStats(teachers, subs, payments, totalStudents = 42, now = now, zoneId = ZoneOffset.UTC)
        assertEquals(4, stats.totalTeachers)
        assertEquals(2, stats.activeTeachers)
        assertEquals(1, stats.pendingTeachers)
        assertEquals(1, stats.suspendedTeachers)
        assertEquals(1, stats.activeSubscriptions)
        assertEquals(1, stats.trialSubscriptions)
        assertEquals(1, stats.expiringSoonSubscriptions)
        assertEquals(1, stats.suspendedSubscriptions)
        assertEquals(1, stats.expiredSubscriptions)
        assertEquals(1, stats.pendingPaymentRequestsCount)
        assertEquals(1, stats.underReviewPaymentRequestsCount)
        assertEquals(1, stats.approvedPaymentRequestsCount)
        // Pending (750) + under_review (600) = 1350; NEVER included in collectedRevenue (500)
        assertEquals(1350.0, stats.pendingPaymentRequestsValue, 0.001)
        assertEquals(500.0, stats.collectedRevenue ?: -1.0, 0.001)
        assertEquals(42, stats.totalStudents)
    }

    @Test
    fun `search teachers filters by teacher_code as well as name and email`() = runTest {
        val teachers = listOf(
            Teacher(id = "t1", full_name = "أحمد علي", email = "a@midar.app", teacher_code = "MDR-1042"),
            Teacher(id = "t2", full_name = "سارة حسن", email = "s@midar.app", code = "MDR-2088")
        )
        val vm = DashboardViewModel(FakeMidarRepository(teachers))
        advanceUntilIdle()

        val byCode1 = vm.getFilteredTeachers(teachers, "1042", null, null, null, null, "الاسم A-Z")
        assertEquals(1, byCode1.size)
        assertEquals("t1", byCode1.first().id)

        val byCode2 = vm.getFilteredTeachers(teachers, "MDR-2088", null, null, null, null, "الاسم A-Z")
        assertEquals(1, byCode2.size)
        assertEquals("t2", byCode2.first().id)
    }

    @Test
    fun `clearAdminState wipes cached admin state on logout or session expiry`() = runTest {
        val teachers = listOf(Teacher(id = "t1", full_name = "أحمد علي"))
        val vm = DashboardViewModel(FakeMidarRepository(teachers))
        advanceUntilIdle()
        assertTrue(vm.uiState.value is DashboardState.Success)

        vm.clearAdminState()
        assertTrue(vm.uiState.value is DashboardState.Loading)
    }

    @Test
    fun `isPlanLinkedToSubscriptions blocks deletion check when subscriptions or teachers reference plan`() = runTest {
        val plan1 = SubscriptionPlan(id = "plan-pro", name = "الخطة الاحترافية", price = 500.0, durationDays = 30)
        val plan2 = SubscriptionPlan(id = "plan-unused", name = "خطة غير مستخدمة", price = 200.0, durationDays = 30)
        val subs = listOf(TeacherSubscription(id = "sub-1", teacherId = "t1", planId = "plan-pro"))
        val vm = DashboardViewModel(FakeMidarRepository(plans = listOf(plan1, plan2), subscriptions = subs))
        advanceUntilIdle()

        assertTrue(vm.isPlanLinkedToSubscriptions("plan-pro"))
        assertFalse(vm.isPlanLinkedToSubscriptions("plan-unused"))
    }

    @Test
    fun `AuditLog parses real production JSONB details schema accurately`() {
        val raw = Json.parseToJsonElement(
            """
            {
              "id": "log-1",
              "admin_id": "admin-uuid-1",
              "action": "DELETE_TEACHER",
              "target_teacher_id": "teacher-uuid-9",
              "details": {
                "stage": "COMPLETED",
                "teacher_name": "أحمد محمد",
                "message": "تم حذف المدرس بالكامل"
              },
              "created_at": "2026-06-10T09:00:00Z"
            }
            """.trimIndent()
        ).jsonObject

        val log = AuditLog.fromJsonObject(raw)
        assertEquals("log-1", log.id)
        assertEquals("DELETE_TEACHER", log.action)
        assertEquals("teacher-uuid-9", log.target_teacher_id)
        assertEquals("SUCCESS", log.resultStatus)
        assertEquals("أحمد محمد", log.teacherNameFromDetails)
        assertEquals("تم حذف المدرس بالكامل", log.summaryText)
        assertEquals("حذف حساب مدرس", log.actionLabelArabic)
    }

    @Test
    fun `SubscriptionPlan and SubscriptionPaymentRequest parse production variants cleanly`() {
        val planJson = Json.parseToJsonElement(
            """
            {
              "id": "p-1",
              "title": "الباقة السنوية",
              "description": "شاملة جميع المزايا",
              "monthly_price": 3000,
              "duration_months": 12,
              "max_students": 500,
              "features": ["إدارة الاختبارات", "التقارير"],
              "is_active": true
            }
            """.trimIndent()
        ).jsonObject
        val plan = SubscriptionPlan.fromJsonObject(planJson)
        assertEquals("p-1", plan.id)
        assertEquals("الباقة السنوية", plan.name)
        assertEquals(3000.0, plan.price, 0.001)
        assertEquals(360, plan.durationDays)
        assertEquals(500, plan.maxStudents)
        assertEquals(2, plan.features.size)
        assertTrue(plan.isActive)

        val paymentJson = Json.parseToJsonElement(
            """
            {
              "id": "pay-1",
              "teacher_id": "t-1",
              "amount": 500,
              "status": "in_review",
              "payment_method": "vodafone_cash",
              "payment_proof_url": "https://oknpfsvmopdsgsfbbdcs.supabase.co/storage/v1/object/public/receipts/r1.jpg",
              "transaction_ref": "REF-991"
            }
            """.trimIndent()
        ).jsonObject
        val payment = SubscriptionPaymentRequest.fromJsonObject(paymentJson)
        assertEquals("under_review", payment.normalizedStatus)
        assertEquals("vodafone_cash", payment.paymentMethod)
        assertEquals("REF-991", payment.referenceNumber)
        assertTrue(payment.proofUrl?.startsWith("https://") == true)
    }

    @Test
    fun `login denies non-admin user even when email is not restricted client-side`() = runTest {
        val authService = MockAuthService(mockUserId = "teacher-user-1")
        val adminRepo = MockAdminRepo(mockAdminUser = null)
        val loginViewModel = LoginViewModel(repository = adminRepo, authService = authService)

        loginViewModel.login("sozanatea61@gmail.com", "SomePass123!")
        advanceUntilIdle()

        assertTrue(loginViewModel.uiState.value is LoginState.Error)
        assertEquals(1, authService.signOutCallCount)
    }

    @Test
    fun `dashboardViewModel with autoLoad false makes zero teacher queries until loadData is called`() = runTest {
        var teachersCalls = 0
        val countingRepo = object : IAdminRepository {
            override suspend fun verifyAdmin(userId: String): AdminUser? = null
            override suspend fun isAdmin(): Boolean = false
            override suspend fun approveSubscription(teacherId: String, durationDays: Int, notes: String?) {}
            override suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?) {}
            override suspend fun suspendTeacher(teacherId: String, reason: String?) {}
            override suspend fun reactivateTeacher(teacherId: String, reason: String?) {}
            override suspend fun rejectRequest(teacherId: String, reason: String?) {}
            override suspend fun deleteTeacher(teacherId: String) {}
            override suspend fun getTeacherById(teacherId: String): Teacher? = null
            override suspend fun getTeachers(): List<Teacher> {
                teachersCalls++
                return emptyList()
            }
            override suspend fun getStudents(): List<Student> = emptyList()
            override suspend fun logAudit(teacherId: String?, operation: String, details: String, status: String) {}
            override suspend fun getAuditLogs(): List<AuditLog> = emptyList()
        }

        val vm = DashboardViewModel(repository = countingRepo, autoLoad = false)
        advanceUntilIdle()
        assertEquals(0, teachersCalls)

        vm.loadData()
        advanceUntilIdle()
        assertEquals(1, teachersCalls)
    }
}
