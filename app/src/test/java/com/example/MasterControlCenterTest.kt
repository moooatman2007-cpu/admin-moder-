package com.example

import com.example.data.AdminPermission
import com.example.data.AdminPrincipal
import com.example.data.AdminRbacPolicy
import com.example.data.AdminRole
import com.example.data.AdminUser
import com.example.data.AuditLog
import com.example.data.BroadcastTargetScope
import com.example.data.DashboardTimeFilter
import com.example.data.IndependentSubscriptionRequest
import com.example.data.ReportCategory
import com.example.data.ReportTimeRange
import com.example.data.Student
import com.example.data.SubscriptionPlan
import com.example.data.SupportTicket
import com.example.data.SupportTicketReply
import com.example.data.SupportTicketStatus
import com.example.data.SystemHealthSnapshot
import com.example.data.SystemSettingItem
import com.example.data.Teacher
import com.example.data.TeacherBroadcastResult
import com.example.data.TeacherSubscription
import com.example.export.ReportExportManager
import com.example.repository.IAdminRepository
import com.example.ui.AdminAnalyticsHelper
import com.example.ui.AdminOperationsViewModel
import com.example.ui.DashboardState
import com.example.ui.DashboardViewModel
import com.example.ui.MutationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class MasterControlCenterTest {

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

    private class FakeControlCenterRepo(
        var studentsList: List<Student> = emptyList(),
        var adminUsersList: List<AdminUser> = emptyList(),
        var supportTicketsList: List<SupportTicket> = emptyList(),
        var settingsList: List<SystemSettingItem> = emptyList()
    ) : IAdminRepository {
        val loggedAudits = mutableListOf<Triple<String, String, String>>()
        val managedSubscriptions = mutableListOf<Triple<String, String, String>>()
        var savedSettingsCount = 0
        var sentBroadcastCount = 0
        var repliedTicketCount = 0

        override suspend fun verifyAdmin(userId: String): AdminUser? = null
        override suspend fun isAdmin(): Boolean = true
        override suspend fun approveSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun suspendTeacher(teacherId: String, reason: String?) {}
        override suspend fun reactivateTeacher(teacherId: String, reason: String?) {}
        override suspend fun rejectRequest(teacherId: String, reason: String?) {}
        override suspend fun deleteTeacher(teacherId: String) {}
        override suspend fun getTeacherById(teacherId: String): Teacher? = null
        override suspend fun getTeachers(): List<Teacher> = emptyList()
        override suspend fun getStudents(): List<Student> = studentsList.filter { it.deleted_at == null }
        override suspend fun getAllStudentsIncludingDeleted(): List<Student> = studentsList
        override suspend fun getAdminUsers(): List<AdminUser> = adminUsersList
        override suspend fun getSupportTickets(): List<SupportTicket> = supportTicketsList
        override suspend fun getSupportTicketReplies(ticketId: String): List<SupportTicketReply> = emptyList()
        override suspend fun getSystemSettings(): List<SystemSettingItem> = settingsList

        override suspend fun logAudit(teacherId: String?, operation: String, details: String, status: String) {
            loggedAudits.add(Triple(operation, details, status))
        }

        override suspend fun getAuditLogs(): List<AuditLog> = emptyList()

        override suspend fun manageSubscription(
            teacherId: String,
            action: String,
            planId: String?,
            durationDays: Int,
            reason: String
        ) {
            managedSubscriptions.add(Triple(teacherId, action, reason))
        }

        override suspend fun sendTeacherBroadcast(
            targetScope: String,
            targetFilter: Map<String, String>,
            title: String,
            body: String
        ): TeacherBroadcastResult {
            sentBroadcastCount++
            return TeacherBroadcastResult(success = true, expectedRecipients = 2, sentCount = 2, message = "تم")
        }

        override suspend fun replyToSupportTicket(ticketId: String, message: String, attachmentUrl: String?): Boolean {
            repliedTicketCount++
            return true
        }

        override suspend fun updateSystemSetting(key: String, category: String, value: JsonElement, reason: String?): Boolean {
            savedSettingsCount++
            return true
        }
    }

    @Test
    fun `rbac policy enforces least privilege across all five roles`() {
        val superP = AdminRbacPolicy.resolvePrincipal(
            AdminUser("1", "u1", "super@midar.app", "مدير عام", true, "super_admin")
        )
        assertTrue(superP.has(AdminPermission.SETTINGS_MANAGE))
        assertTrue(superP.has(AdminPermission.ADMINS_MANAGE))
        assertTrue(superP.has(AdminPermission.TEACHERS_DELETE))

        val viewerP = AdminRbacPolicy.resolvePrincipal(
            AdminUser("2", "u2", "view@midar.app", "مدقق", true, "viewer_auditor")
        )
        assertTrue(viewerP.has(AdminPermission.DASHBOARD_VIEW))
        assertTrue(viewerP.has(AdminPermission.AUDIT_READ))
        assertFalse(viewerP.has(AdminPermission.TEACHERS_WRITE))
        assertFalse(viewerP.has(AdminPermission.PAYMENTS_REVIEW))
        assertFalse(viewerP.has(AdminPermission.SETTINGS_MANAGE))
        assertFalse(viewerP.has(AdminPermission.ADMINS_MANAGE))

        val financeP = AdminRbacPolicy.resolvePrincipal(
            AdminUser("3", "u3", "fin@midar.app", "مالي", true, "finance_admin")
        )
        assertTrue(financeP.has(AdminPermission.PAYMENTS_REVIEW))
        assertTrue(financeP.has(AdminPermission.REVENUE_READ))
        assertFalse(financeP.has(AdminPermission.TEACHERS_DELETE))
        assertFalse(financeP.has(AdminPermission.SETTINGS_MANAGE))
    }

    @Test
    fun `rbac validateAdminMutation blocks privilege escalation, self deactivation, and last super admin removal`() {
        val superActor = AdminPrincipal("u-super", "s@midar.app", "Super", AdminRole.SUPER_ADMIN, AdminPermission.entries.toSet(), true)
        val financeActor = AdminPrincipal("u-fin", "f@midar.app", "Fin", AdminRole.FINANCE_ADMIN, setOf(AdminPermission.REVENUE_READ), true)

        val onlySuperRow = AdminUser("1", "u-super", "s@midar.app", "Super", true, "super_admin")
        val secondSuperRow = AdminUser("2", "u-super2", "s2@midar.app", "Super2", true, "super_admin")

        // Non-super admin rejected
        assertFalse(
            AdminRbacPolicy.validateAdminMutation(financeActor, null, AdminRole.SUPER_ADMIN, true, listOf(onlySuperRow)).allowed
        )
        // Self deactivation blocked
        assertFalse(
            AdminRbacPolicy.validateAdminMutation(superActor, onlySuperRow, AdminRole.SUPER_ADMIN, false, listOf(onlySuperRow, secondSuperRow)).allowed
        )
        // Self demotion blocked
        assertFalse(
            AdminRbacPolicy.validateAdminMutation(superActor, onlySuperRow, AdminRole.OPERATIONS_ADMIN, true, listOf(onlySuperRow, secondSuperRow)).allowed
        )
        // Last active super admin protection
        assertFalse(
            AdminRbacPolicy.validateAdminMutation(
                actor = AdminPrincipal("u-other-super", "other@midar.app", "Other", AdminRole.SUPER_ADMIN, isActive = true),
                targetAdmin = onlySuperRow,
                newRole = AdminRole.VIEWER_AUDITOR,
                newIsActive = true,
                allAdmins = listOf(onlySuperRow)
            ).allowed
        )
        // Allowed when another active Super Admin exists
        assertTrue(
            AdminRbacPolicy.validateAdminMutation(
                actor = AdminPrincipal("u-super", "s@midar.app", "Super", AdminRole.SUPER_ADMIN, isActive = true),
                targetAdmin = secondSuperRow,
                newRole = AdminRole.OPERATIONS_ADMIN,
                newIsActive = true,
                allAdmins = listOf(onlySuperRow, secondSuperRow)
            ).allowed
        )
    }

    @Test
    fun `analytics helper computes extended dashboard metrics, student diagnostics, and all 11 reports`() {
        val now = Instant.parse("2026-12-07T12:00:00Z")
        val teachers = listOf(
            Teacher("t1", "أستاذ أحمد", phone_number = "0101", account_status = "approved", subscription_status = "active", plan_id = "p-pro", created_at = "2026-12-07T08:00:00Z"),
            Teacher("t2", "أستاذة منى", phone_number = null, account_status = "pending", subscription_status = "free", plan_id = "p-free", created_at = "2026-12-02T09:00:00Z"),
            Teacher("t3", "أستاذ خالد", phone_number = "0103", account_status = "suspended", subscription_status = "cancelled", plan_id = "p-pro", created_at = "2026-11-10T09:00:00Z")
        )
        val plans = listOf(
            SubscriptionPlan("p-free", "المجانية", price = 0.0, durationDays = 30, maxStudents = 10),
            SubscriptionPlan("p-pro", "الاحترافية", price = 200.0, durationDays = 30, maxStudents = 2)
        )
        val students = listOf(
            Student("s1", "t1", "طالب 1", deleted_at = null, created_at = "2026-12-05T10:00:00Z"),
            Student("s2", "t1", "طالب 2", deleted_at = null, created_at = "2026-12-06T10:00:00Z"),
            Student("s3", "t1", "طالب 3", deleted_at = null, created_at = "2026-12-07T10:00:00Z"), // triggers over-limit (3 > 2)
            Student("s4", "t2", "طالب محذوف", deleted_at = "2026-12-06T12:00:00Z"),
            Student("s5", "missing-teacher", "طالب يتيم", deleted_at = null) // orphaned
        )
        val reqs = listOf(
            IndependentSubscriptionRequest("r1", "t1", "p-pro", amount = 200.0, billingPeriod = "monthly", status = "approved", createdAt = "2026-12-07T09:00:00Z", planName = "الاحترافية", teacherName = "أستاذ أحمد")
        )

        val extended = AdminAnalyticsHelper.buildExtendedDashboardStats(
            teachers = teachers,
            plans = plans,
            subscriptions = emptyList(),
            independentRequests = reqs,
            auditLogs = emptyList(),
            now = now,
            zoneId = ZoneOffset.UTC
        )
        assertEquals(1, extended.newTeachersToday)
        assertEquals(2, extended.newTeachersThisMonth)
        assertEquals(1, extended.incompleteRegistrationsCount)
        assertEquals(1, extended.freeSubscriptionsCount)
        assertEquals(1, extended.cancelledSubscriptionsCount)
        assertEquals(200.0, extended.revenueToday, 0.001)

        val overview = AdminAnalyticsHelper.buildStudentsOverview(students, teachers, plans)
        assertEquals(4, overview.totalActiveStudents)
        assertEquals(1, overview.totalSoftDeletedStudents)
        assertEquals(1, overview.teachersWithOverLimitCount)
        assertEquals(1, overview.orphanedStudentsCount)
        assertTrue(overview.diagnostics.size >= 2)

        for (cat in ReportCategory.entries) {
            val table = AdminAnalyticsHelper.generateReport(cat, ReportTimeRange.ALL, teachers, students, plans, reqs, now)
            assertEquals(cat, table.category)
            assertTrue(table.headers.isNotEmpty())
        }
    }

    @Test
    fun `csv export manager includes UTF-8 BOM and properly escapes commas and quotes`() {
        val csv = ReportExportManager.buildCsvContent(
            headers = listOf("الاسم", "ملاحظة"),
            rows = listOf(listOf("أحمد, محمد", "باقة \"الاحترافية\""))
        )
        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("\"أحمد, محمد\""))
        assertTrue(csv.contains("\"باقة \"\"الاحترافية\"\"\""))
    }

    @Test
    fun `operations viewModel enforces RBAC on PII reveal, support reply, and sensitive system settings`() = runTest {
        val repo = FakeControlCenterRepo()
        val opsVm = AdminOperationsViewModel(repo)

        val viewer = AdminPrincipal("u-v", "v@midar.app", "Viewer", AdminRole.VIEWER_AUDITOR, AdminRbacPolicy.defaultPermissionsForRole(AdminRole.VIEWER_AUDITOR), true)
        val superP = AdminPrincipal("u-s", "s@midar.app", "Super", AdminRole.SUPER_ADMIN, AdminRbacPolicy.defaultPermissionsForRole(AdminRole.SUPER_ADMIN), true)

        val student = Student("st-1", "t-1", "طالب تجريبي")
        opsVm.logStudentPiiReveal(student, viewer)
        advanceUntilIdle()
        assertEquals(0, repo.loggedAudits.size)

        opsVm.logStudentPiiReveal(student, superP)
        advanceUntilIdle()
        assertEquals(1, repo.loggedAudits.size)
        assertEquals("VIEW_STUDENT_PII", repo.loggedAudits.first().first)

        // System setting gated strictly to Super Admin
        opsVm.saveSystemSetting(viewer, "maintenance_mode", "maintenance", buildJsonObject { put("enabled", JsonPrimitive(true)) }, "صيانة")
        advanceUntilIdle()
        assertEquals(0, repo.savedSettingsCount)

        opsVm.saveSystemSetting(superP, "maintenance_mode", "maintenance", buildJsonObject { put("enabled", JsonPrimitive(true)) }, "صيانة مجدولة")
        advanceUntilIdle()
        assertEquals(1, repo.savedSettingsCount)

        // Support reply permission check
        opsVm.replyToTicket(viewer, "tkt-1", "مرحباً", null)
        advanceUntilIdle()
        assertEquals(0, repo.repliedTicketCount)

        opsVm.replyToTicket(superP, "tkt-1", "تمت المعالجة", null)
        advanceUntilIdle()
        assertEquals(1, repo.repliedTicketCount)
    }

    @Test
    fun `dashboardViewModel manageSubscriptionExtended requires mandatory reason and updates time filter`() = runTest {
        val repo = FakeControlCenterRepo()
        val vm = DashboardViewModel(repo, autoLoad = false)

        vm.setTimeFilter(DashboardTimeFilter.WEEK)
        assertEquals(DashboardTimeFilter.WEEK, vm.selectedTimeFilter.value)

        vm.manageSubscriptionExtended("t-1", "cancel", null, 0, "   ")
        assertTrue(vm.mutationState.value is MutationState.Error)
        assertTrue(repo.managedSubscriptions.isEmpty())

        vm.resetMutationState()
        vm.manageSubscriptionExtended("t-1", "grant_grace", null, 7, "تمديد أسبوع للتحويل البنكي")
        advanceUntilIdle()
        assertEquals(1, repo.managedSubscriptions.size)
        assertEquals("grant_grace", repo.managedSubscriptions.first().second)
    }
}
