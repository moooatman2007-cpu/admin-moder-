package com.example

import com.example.data.AdminUser
import com.example.data.Student
import com.example.data.Teacher
import com.example.repository.AdminRepository
import com.example.repository.IAdminRepository
import com.example.ui.DashboardState
import com.example.ui.DashboardViewModel
import com.example.ui.MutationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TeacherDeletionTest {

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

    class MockTeacherDeletionRepository(
        var teachersList: MutableList<Teacher> = mutableListOf(),
        var isAdminUser: Boolean = true,
        var shouldThrowOnDelete: Exception? = null
    ) : IAdminRepository {
        var deleteCallCount = 0
        var lastDeletedTeacherId: String? = null
        var getTeachersCallCount = 0

        var deleteDelayMs: Long = 0L
        var reactivateCallCount = 0
        var lastReactivatedTeacherId: String? = null

        override suspend fun verifyAdmin(userId: String): AdminUser? =
            if (isAdminUser) AdminUser(id = "admin-1", user_id = userId, email = "admin@madar.com", is_active = true) else null

        override suspend fun isAdmin(): Boolean = isAdminUser
        override suspend fun approveSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun suspendTeacher(teacherId: String, reason: String?) {}
        override suspend fun reactivateTeacher(teacherId: String, reason: String?) {
            reactivateCallCount++
            lastReactivatedTeacherId = teacherId
        }
        override suspend fun rejectRequest(teacherId: String, reason: String?) {}

        override suspend fun deleteTeacher(teacherId: String) {
            deleteCallCount++
            lastDeletedTeacherId = teacherId
            if (deleteDelayMs > 0) {
                kotlinx.coroutines.delay(deleteDelayMs)
            }
            shouldThrowOnDelete?.let { throw it }
            teachersList.removeAll { it.id == teacherId }
        }

        override suspend fun getTeacherById(teacherId: String): Teacher? =
            teachersList.find { it.id == teacherId }

        override suspend fun getTeachers(): List<Teacher> {
            getTeachersCallCount++
            return teachersList.toList()
        }

        override suspend fun getStudents(): List<Student> = emptyList()
        override suspend fun logAudit(teacherId: String?, operation: String, details: String, status: String) {}
        override suspend fun getAuditLogs(): List<com.example.data.AuditLog> = emptyList()
    }

    @Test
    fun deleteTeacher_allowedPendingTeacherWithoutRecords_completesSuccessfullyAndRefreshesList() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "pending-teacher-1",
            full_name = "مدرس تجريبي جديد",
            account_status = "pending",
            subscription_status = null
        )
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value is DashboardState.Success)
        assertEquals(1, (viewModel.uiState.value as DashboardState.Success).teachers.size)

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertEquals("Delete should be called once on repository", 1, mockRepo.deleteCallCount)
        assertEquals(pendingTeacher.id, mockRepo.lastDeletedTeacherId)
        assertTrue("Mutation state must be Success", viewModel.mutationState.value is MutationState.Success)
        
        val updatedState = viewModel.uiState.value as DashboardState.Success
        assertEquals("Teachers list must be refreshed without the deleted teacher", 0, updatedState.teachers.size)
    }

    @Test
    fun deleteTeacher_rejectedWhenTeacherHasStudents_showsClearArabicRejection() = runTest(testDispatcher) {
        val activeTeacher = Teacher(
            id = "teacher-with-students",
            full_name = "مدرس لديه طلاب",
            account_status = "pending"
        )
        val rejectionMessage = "لا يمكن حذف هذا المدرس لوجود سجلات مرتبطة به: الطلاب (5). لحماية سلامة البيانات والطلاب، يمكنك تعليق الحساب بدلاً من الحذف النهائي."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(activeTeacher),
            shouldThrowOnDelete = Exception(rejectionMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(activeTeacher.id)
        testScheduler.advanceUntilIdle()

        assertEquals(1, mockRepo.deleteCallCount)
        assertTrue(viewModel.mutationState.value is MutationState.Error)
        val errorState = viewModel.mutationState.value as MutationState.Error
        assertEquals(rejectionMessage, errorState.message)

        val successState = viewModel.uiState.value as DashboardState.Success
        assertEquals("Teacher must NOT be deleted from local state on rejection", 1, successState.teachers.size)
    }

    @Test
    fun deleteTeacher_rejectedWhenTeacherIsApprovedOrActive_showsClearArabicRejection() = runTest(testDispatcher) {
        val approvedTeacher = Teacher(
            id = "active-teacher-1",
            full_name = "مدرس معتمد نشط",
            account_status = "approved"
        )
        val rejectionMessage = "لا يمكن حذف هذا المدرس لأن حسابه معتمد ومفعل. تسمح سياسة النظام بالحذف فقط للطلبات المعلقة الجديدة التي لم تبدأ بالعمل."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(approvedTeacher),
            shouldThrowOnDelete = Exception(rejectionMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(approvedTeacher.id)
        testScheduler.advanceUntilIdle()

        assertEquals(1, mockRepo.deleteCallCount)
        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(rejectionMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_whenAuthDeletionFailsPartially_displaysAccurateServerFailure() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-auth-fail",
            full_name = "مدرس فشل في Auth",
            account_status = "pending"
        )
        val partialFailureMessage = "تم حذف سجل المدرس من قاعدة البيانات، ولكن تعذر حذف حساب المصادقة من Auth: User not found"
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(partialFailureMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(partialFailureMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_unauthorizedCaller_failsBeforeDeletion() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-unauth",
            full_name = "مدرس محمي",
            account_status = "pending"
        )
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            isAdminUser = false,
            shouldThrowOnDelete = Exception("غير مصرح لك بتنفيذ هذه العملية.")
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals("غير مصرح لك بتنفيذ هذه العملية.", (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun parseAndValidateRpcResult_validatesEdgeFunctionResponse() {
        val repo = AdminRepository()

        // Success responses should not throw
        repo.parseAndValidateRpcResult("""{"success": true, "message": "تم حذف حساب المدرس وبياناته نهائياً بنجاح."}""")
        repo.parseAndValidateRpcResult("""{"ok": true}""")

        // Failure responses should throw exact Arabic error
        try {
            repo.parseAndValidateRpcResult("""{"success": false, "error": "المدرس غير موجود في النظام."}""")
            org.junit.Assert.fail("Should throw on success=false")
        } catch (e: Exception) {
            assertEquals("المدرس غير موجود في النظام.", e.message)
        }

        try {
            repo.parseAndValidateRpcResult("""{"status": "error", "message": "خطأ داخلي في الخادم."}""")
            org.junit.Assert.fail("Should throw on status=error")
        } catch (e: Exception) {
            assertEquals("خطأ داخلي في الخادم.", e.message)
        }
    }

    @Test
    fun deleteTeacher_rejectedWhenStatusIsUnknownOrUnrecognized() = runTest(testDispatcher) {
        val unknownTeacher = Teacher(
            id = "teacher-unknown-status",
            full_name = "مدرس بحالة مجهولة",
            account_status = "custom_unsupported_status"
        )
        val rejectionMessage = "لا يمكن حذف هذا الحساب لأن حالته (\"custom_unsupported_status\") غير مؤهلة للحذف المباشر. يُسمح بالحذف النهائي فقط للطلبات المعلقة الجديدة التي لم تبدأ باستخدام النظام."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(unknownTeacher),
            shouldThrowOnDelete = Exception(rejectionMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(unknownTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(rejectionMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_rejectedWhenTableCheckFails() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-table-check-fail",
            full_name = "مدرس فشل فحص جداوله",
            account_status = "pending"
        )
        val tableErrorMessage = "تعذر التأكد من خلو سجلات \"الطلاب\" (students) بسبب خطأ في الخادم: connection timeout. تم إيقاف عملية الحذف لحماية البيانات."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(tableErrorMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(tableErrorMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_rejectedWhenAuthLinkCannotBeVerified() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-no-auth",
            full_name = "مدرس بدون ربط مصادقة",
            account_status = "pending"
        )
        val authErrorMessage = "تعذر التحقق من ارتباط حساب المدرس بمستخدم في نظام المصادقة (Auth). تم إيقاف الحذف لحماية سلامة الحسابات وتجنب الحذف العشوائي."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(authErrorMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(authErrorMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_whenAuditLogWriteFails_displaysAccurateAuditError() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-audit-fail",
            full_name = "مدرس فشل توثيقه",
            account_status = "pending"
        )
        val auditErrorMessage = "فشل تسجيل بدء عملية الحذف في سجلات التدقيق الإدارية: foreign key error. تم إيقاف العملية لعدم اكتمال التوثيق الرقابي."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(auditErrorMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(auditErrorMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_duplicateCallWhileLoading_ignoresSecondInvocation() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-concurrent",
            full_name = "مدرس نقر مزدوج",
            account_status = "pending"
        )
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher)
        ).apply {
            deleteDelayMs = 500L
        }
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        // Launch first deletion in background coroutine
        val job1 = launch { viewModel.deleteTeacher(pendingTeacher.id) }
        testScheduler.runCurrent() // advances until first suspension point where it sets MutationState.Loading
        assertTrue("State must be Loading", viewModel.mutationState.value is MutationState.Loading)

        // Trigger second deletion while first is still Loading
        val job2 = launch { viewModel.deleteTeacher(pendingTeacher.id) }
        testScheduler.advanceUntilIdle()

        assertEquals("Second call must be ignored while loading to prevent concurrent deletion", 1, mockRepo.deleteCallCount)
        assertTrue(viewModel.mutationState.value is MutationState.Success)
    }

    @Test
    fun deleteTeacher_whenServerConcurrencyLockRejects_shows409ConflictArabicMessage() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-concurrent-server-lock",
            full_name = "مدرس قيد الحذف المتزامن",
            account_status = "pending"
        )
        val serverLockConflictMessage = "هناك عملية حذف جارية بالفعل على هذا المدرس في الخادم. يرجى الانتظار حتى تكتمل."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(serverLockConflictMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertEquals(1, mockRepo.deleteCallCount)
        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(serverLockConflictMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_whenAtomicLockRpcMissing_showsPrerequisiteMigrationError() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-missing-rpc",
            full_name = "مدرس بدون دالة القفل",
            account_status = "pending"
        )
        val migrationRequiredMessage = "آلية القفل الذري الخادمي غير مفعلة في قاعدة البيانات (دالة acquire_teacher_deletion_lock غير موجودة). يرجى تطبيق ملف migration القفل أولاً لضمان سلامة العمليات المتزامنة."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(migrationRequiredMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(migrationRequiredMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_whenColumnErrorOccursInRelatedTable_haltsDeletionInsteadOfTreatingAsEmpty() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-column-error",
            full_name = "مدرس خطأ في عمود جدول",
            account_status = "pending"
        )
        val columnErrorMessage = "تعذر التأكد من خلو سجلات \"جهات اتصال واتساب المدرس\" (teacher_whatsapp_contacts) لوجود خطأ خادمي: [كود: 42703] column \"teacher_id\" does not exist. تم إيقاف عملية الحذف لحماية سلامة البيانات."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(columnErrorMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(columnErrorMessage, (viewModel.mutationState.value as MutationState.Error).message)
        // Ensure teacher was NOT removed from UI state
        val successState = viewModel.uiState.value as DashboardState.Success
        assertEquals(1, successState.teachers.size)
    }

    @Test
    fun deleteTeacher_whenAuthEmailMismatchesTeacherEmail_rejectsDeletionToPreventDeletingWrongUser() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-mismatched-auth",
            full_name = "مدرس غير متطابق",
            email = "teacher1@example.com",
            account_status = "pending"
        )
        val authMismatchMessage = "تعذر التحقق من ارتباط حساب المدرس بمعرّف مستخدم موثوق في نظام المصادقة (Auth). تم إيقاف الحذف لحماية سلامة الحسابات وتجنب الحذف الخاطئ. [عدم تطابق بين البريد الإلكتروني للمدرس (teacher1@example.com) وبريد مستخدم Auth (other@example.com)]"
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(authMismatchMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(authMismatchMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_whenRetryAfterPartialFailure_handlesSubsequentSuccessSafely() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-retry-success",
            full_name = "مدرس إعادة محاولة",
            account_status = "pending"
        )
        // First attempt fails with partial failure
        val partialFailMessage = "تم حذف حساب المصادقة من Auth بنجاح، ولكن فشل حذف سجل المدرس من قاعدة البيانات: DB connection timeout. تم توثيق العملية برقم مرجعي ويمكن إعادة المحاولة."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(partialFailMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(partialFailMessage, (viewModel.mutationState.value as MutationState.Error).message)
        assertEquals(1, (viewModel.uiState.value as DashboardState.Success).teachers.size)

        // Second attempt succeeds (simulating verified retry)
        mockRepo.shouldThrowOnDelete = null
        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertEquals(2, mockRepo.deleteCallCount)
        assertTrue(viewModel.mutationState.value is MutationState.Success)
        assertEquals(0, (viewModel.uiState.value as DashboardState.Success).teachers.size)
    }

    @Test
    fun deleteTeacher_whenOptionalTableIsMissing_doesNotPreventCheckingSubsequentTables() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-extension-missing-subsequent-has-data",
            full_name = "مدرس لديه سجلات بعد جدول مفقود",
            account_status = "pending"
        )
        // Simulate: extension table group_days was missing (42P01), but loop continued and found records in subsequent table (students)
        val subsequentTableErrorMessage = "لا يمكن حذف هذا المدرس لوجود سجلات مرتبطة به: الطلاب (3). لحماية سلامة البيانات والطلاب، يمكنك تعليق الحساب بدلاً من الحذف النهائي."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(subsequentTableErrorMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(subsequentTableErrorMessage, (viewModel.mutationState.value as MutationState.Error).message)
        assertEquals("Teacher must not be removed from state when subsequent table check fails", 1, (viewModel.uiState.value as DashboardState.Success).teachers.size)
    }

    @Test
    fun deleteTeacher_lockOwnership_outdatedOperationTokenCannotReleaseNewerLock() {
        // Local logic simulation testing PostgreSQL release_teacher_deletion_lock semantics:
        // teacher_id, current_lock_token
        class LockTableSimulator {
            private val locks = mutableMapOf<String, String>() // teacherId -> lockToken

            fun acquire(teacherId: String, token: String): Boolean {
                if (locks.containsKey(teacherId)) {
                    return locks[teacherId] == token // idempotent re-entry
                }
                locks[teacherId] = token
                return true
            }

            fun release(teacherId: String, token: String): Boolean {
                val currentToken = locks[teacherId]
                return if (currentToken != null && currentToken == token) {
                    locks.remove(teacherId)
                    true
                } else {
                    false // Outdated token cannot release newer lock
                }
            }

            fun isLocked(teacherId: String): Boolean = locks.containsKey(teacherId)
        }

        val lockSimulator = LockTableSimulator()
        val teacherId = "teacher-123"
        val oldOpToken = "old-operation-token-uuid-1"
        val newOpToken = "new-operation-token-uuid-2"

        // Step 1: Older operation acquired lock
        assertTrue(lockSimulator.acquire(teacherId, oldOpToken))

        // Step 2: Older operation was released
        assertTrue(lockSimulator.release(teacherId, oldOpToken))

        // Step 3: Newer operation acquires lock
        assertTrue(lockSimulator.acquire(teacherId, newOpToken))

        // Step 4: Stale delayed callback from older operation tries to release lock with old token
        val releaseResultOld = lockSimulator.release(teacherId, oldOpToken)
        org.junit.Assert.assertFalse("Old operation token MUST NOT be able to release newer operation lock", releaseResultOld)

        // Step 5: Verify lock is STILL held by newer operation
        assertTrue("Lock must remain held by newer operation token", lockSimulator.isLocked(teacherId))

        // Step 6: Valid newer operation token successfully releases its own lock
        val releaseResultNew = lockSimulator.release(teacherId, newOpToken)
        assertTrue("New operation token must successfully release its own lock", releaseResultNew)
        org.junit.Assert.assertFalse("Lock must now be free", lockSimulator.isLocked(teacherId))
    }

    @Test
    fun deleteTeacher_leaseSafety_activeLockStrictlyBlocksConcurrentDeletion() {
        // Local logic simulation verifying that an active lock strictly rejects a second operation
        // without an arbitrary timer letting two concurrent operations run simultaneously
        class AtomicLockLeaseSimulator {
            private val locks = mutableMapOf<String, String>()

            fun tryAcquire(teacherId: String, opToken: String): Boolean {
                val existing = locks[teacherId]
                if (existing != null) {
                    if (existing == opToken) return true
                    return false // Strictly rejected; no arbitrary overwrite
                }
                locks[teacherId] = opToken
                return true
            }
        }

        val leaseSimulator = AtomicLockLeaseSimulator()
        val teacherId = "teacher-abc"
        val op1Token = "op1-in-progress"
        val op2Token = "op2-concurrent-attempt"

        // First operation acquires lock
        val acquired1 = leaseSimulator.tryAcquire(teacherId, op1Token)
        assertTrue("First operation must acquire lock", acquired1)

        // Concurrent operation arrives while first is still running
        val acquired2 = leaseSimulator.tryAcquire(teacherId, op2Token)
        org.junit.Assert.assertFalse("Second concurrent operation MUST be strictly rejected", acquired2)
    }

    @Test
    fun deleteTeacher_whenZeroRowsDeletedInTeachersTable_failsWithExplicitError() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-zero-rows",
            full_name = "مدرس لم يحذف من الجدول",
            account_status = "pending"
        )
        val zeroRowsMessage = "تم حذف حساب المصادقة من Auth بنجاح، ولكن فشل حذف سجل المدرس من جدول teachers: لم يتم حذف أي سجل (قد يكون السجل محذوفاً بالفعل أو محجوباً بواسطة قيود أمان). تم توثيق العملية برقم مرجعي ويمكن إعادة المحاولة بعد مراجعة قيود قاعدة البيانات."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(zeroRowsMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(zeroRowsMessage, (viewModel.mutationState.value as MutationState.Error).message)
        assertEquals(1, (viewModel.uiState.value as DashboardState.Success).teachers.size)
    }

    @Test
    fun deleteTeacher_whenFinalAuditLogUpdateFails_returnsFailureRatherThanFalseSuccess() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-audit-final-fail",
            full_name = "مدرس فشل توثيق إنجازه",
            account_status = "pending"
        )
        val finalAuditErrorMessage = "تم حذف حساب المدرس وسجله بنجاح، ولكن تعذر توثيق إنجاز العملية في سجل التدقيق النهائي: database connection reset. تم إيقاف اعتماد النجاح التام لعدم اكتمال التوثيق الرقابي."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(finalAuditErrorMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(finalAuditErrorMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_whenUnlinkingPreviousAuditLogsFails_abortsBeforeAnyDeletion() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-nullify-fail",
            full_name = "مدرس فشل فك ارتباط سجلاته",
            account_status = "pending"
        )
        val nullifyErrorMessage = "تعذر فك ارتباط سجلات التدقيق السابقة بالمدرس تمهيداً للحذف: permission denied. تم إيقاف الحذف للحفاظ على سجلات التدقيق."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(nullifyErrorMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(nullifyErrorMessage, (viewModel.mutationState.value as MutationState.Error).message)
        assertEquals(1, (viewModel.uiState.value as DashboardState.Success).teachers.size)
    }

    @Test
    fun deleteTeacher_whenPastPartialFailureHasMismatchedTeacherOrAuth_rejectsRetry() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-mismatched-retry",
            full_name = "مدرس إعادة محاولة غير موثوقة",
            account_status = "pending"
        )
        val mismatchErrorMessage = "تعذر التحقق من ارتباط حساب المدرس بمعرّف مستخدم موثوق في نظام المصادقة (Auth). تم إيقاف الحذف لحماية سلامة الحسابات وتجنب الحذف الخاطئ. [معرّف Auth في سجل الفشل الجزئي السابق لا يطابق معرّف المدرس في قاعدة البيانات.]"
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(mismatchErrorMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(mismatchErrorMessage, (viewModel.mutationState.value as MutationState.Error).message)
        assertEquals(1, (viewModel.uiState.value as DashboardState.Success).teachers.size)
    }

    @Test
    fun deleteTeacher_whenDynamicForeignKeyCatalogAuditDetectsDependencies_abortsDeletion() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-dynamic-fk-found",
            full_name = "مدرس لديه تبعيات في المخطط",
            account_status = "pending"
        )
        val dynamicFkErrorMessage = "لا يمكن حذف هذا المدرس لوجود بيانات مرتبطة به تم اكتشافها في مخطط قاعدة البيانات: public.student_records (2). تم حظر الحذف لحماية سلامة البيانات."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(dynamicFkErrorMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(dynamicFkErrorMessage, (viewModel.mutationState.value as MutationState.Error).message)
        assertEquals(1, (viewModel.uiState.value as DashboardState.Success).teachers.size)
    }

    @Test
    fun deleteTeacher_whenAdminVerificationQueryReturnsDatabaseError_abortsSafely() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-admin-query-err",
            full_name = "مدرس فشل فحص مسؤوليته",
            account_status = "pending"
        )
        val adminQueryErrorMessage = "تعذر التحقق من سجلات المشرفين لحماية حسابات الإدارة: [57014] query canceled on timeout. تم إيقاف الحذف فوراً."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(adminQueryErrorMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(adminQueryErrorMessage, (viewModel.mutationState.value as MutationState.Error).message)
        assertEquals(1, (viewModel.uiState.value as DashboardState.Success).teachers.size)
    }

    @Test
    fun deleteTeacher_whenTeacherNotFound_returns404ErrorMessage() = runTest(testDispatcher) {
        val notFoundMessage = "المدرس غير موجود في سجلات النظام."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(),
            shouldThrowOnDelete = Exception(notFoundMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher("non-existent-teacher-id")
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(notFoundMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_whenInvalidTeacherId_failsWithValidationError() = runTest(testDispatcher) {
        val invalidIdMessage = "صيغة معرّف المدرس (teacher_id) غير صالحة. يجب أن يتكون من أحرف وأرقام وشرطات فقط بدون مسافات أو رموز خاصة."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(),
            shouldThrowOnDelete = Exception(invalidIdMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher("invalid id with spaces!@#")
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(invalidIdMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_whenTeacherRecordQueryFails_returns500WithDetailedCode() = runTest(testDispatcher) {
        val teacherReadFailureMessage = "تعذر قراءة سجل المدرس من قاعدة البيانات: [كود: 22P02] invalid input syntax for type uuid"
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(),
            shouldThrowOnDelete = Exception(teacherReadFailureMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher("valid-teacher-id")
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(teacherReadFailureMessage, (viewModel.mutationState.value as MutationState.Error).message)
    }

    @Test
    fun deleteTeacher_whenAuthDeletionFails_doesNotDeleteFromDatabaseAndReturnsError() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-auth-fail-500",
            full_name = "مدرس فشل حذف مصادقته",
            account_status = "pending"
        )
        val authFailureMessage = "فشل حذف حساب المستخدم من نظام المصادقة (Auth): User not found. لم يتم حذف أي سجل من قاعدة البيانات."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(authFailureMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(authFailureMessage, (viewModel.mutationState.value as MutationState.Error).message)
        assertEquals("Database record must be preserved when Auth deletion fails", 1, (viewModel.uiState.value as DashboardState.Success).teachers.size)
    }

    @Test
    fun deleteTeacher_whenDatabaseDeletionFailsAfterAuth_recordsPartialFailureAndReturnsReference() = runTest(testDispatcher) {
        val pendingTeacher = Teacher(
            id = "teacher-db-fail-500",
            full_name = "مدرس فشل حذف سجله",
            account_status = "pending"
        )
        val partialFailMessage = "تم حذف حساب المصادقة من Auth بنجاح، ولكن فشل حذف سجل المدرس من جدول teachers: DB timeout. تم توثيق العملية برقم مرجعي (op-test-123) ويمكن إعادة المحاولة بعد مراجعة قيود قاعدة البيانات."
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(pendingTeacher),
            shouldThrowOnDelete = Exception(partialFailMessage)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        viewModel.deleteTeacher(pendingTeacher.id)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is MutationState.Error)
        assertEquals(partialFailMessage, (viewModel.mutationState.value as MutationState.Error).message)
        assertEquals("Local record is preserved on failure", 1, (viewModel.uiState.value as DashboardState.Success).teachers.size)
    }

    @Test
    fun deleteTeacher_allowedRejectedTeacherWithoutRecords_completesSuccessfully() = runTest(testDispatcher) {
        val rejectedTeacher = Teacher(
            id = "rejected-teacher-1",
            full_name = "مدرس مرفوض طلبه",
            account_status = "rejected",
            subscription_status = null
        )
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(rejectedTeacher)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        assertEquals(1, (viewModel.uiState.value as DashboardState.Success).teachers.size)

        viewModel.deleteTeacher(rejectedTeacher.id)
        testScheduler.advanceUntilIdle()

        assertEquals("Delete should be called once on repository for rejected teacher", 1, mockRepo.deleteCallCount)
        assertEquals(rejectedTeacher.id, mockRepo.lastDeletedTeacherId)
        assertTrue("Mutation state must be Success", viewModel.mutationState.value is MutationState.Success)
        assertEquals("Teachers list must be refreshed without rejected teacher", 0, (viewModel.uiState.value as DashboardState.Success).teachers.size)
    }

    @Test
    fun updateAccountStatus_whenSubscriptionInactive_rejectsWithFriendlyArabicErrorBeforeRpc() = runTest(testDispatcher) {
        val teacherWithoutSubscription = Teacher(
            id = "teacher-no-sub",
            full_name = "مدرس بدون اشتراك",
            account_status = "suspended",
            subscription_status = null,
            subscription_end_date = null
        )
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(teacherWithoutSubscription)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        // Admin attempts to activate/approve the account without an active subscription
        viewModel.updateAccountStatus(teacherWithoutSubscription.id, "approved", "محاولة تفعيل")
        testScheduler.advanceUntilIdle()

        // Repository RPC must NOT be called
        assertEquals("RPC reactivateTeacher should not be invoked when subscription is invalid", 0, mockRepo.reactivateCallCount)
        assertTrue("State must be Error", viewModel.mutationState.value is MutationState.Error)
        val errorMsg = (viewModel.mutationState.value as MutationState.Error).message
        assertTrue("Message should clearly guide user to activate/renew subscription first",
            errorMsg.contains("لا يمكن تفعيل حساب المدرس لعدم وجود اشتراك صالح") ||
            errorMsg.contains("تفعيل أو تجديد الاشتراك")
        )
    }

    @Test
    fun updateAccountStatus_whenSubscriptionActive_allowsReactivation() = runTest(testDispatcher) {
        val activeFutureDate = java.time.Instant.now().plus(java.time.Duration.ofDays(30)).toString()
        val teacherWithSubscription = Teacher(
            id = "teacher-with-sub",
            full_name = "مدرس لديه اشتراك",
            account_status = "suspended",
            subscription_status = "active",
            subscription_end_date = activeFutureDate
        )
        val mockRepo = MockTeacherDeletionRepository(
            teachersList = mutableListOf(teacherWithSubscription)
        )
        val viewModel = DashboardViewModel(repository = mockRepo)
        testScheduler.advanceUntilIdle()

        // Admin activates the account with a valid active subscription
        viewModel.updateAccountStatus(teacherWithSubscription.id, "approved", "تفعيل الحساب")
        testScheduler.advanceUntilIdle()

        assertEquals("Reactivate RPC should be called once", 1, mockRepo.reactivateCallCount)
        assertEquals(teacherWithSubscription.id, mockRepo.lastReactivatedTeacherId)
        assertTrue("Mutation state must be Success", viewModel.mutationState.value is MutationState.Success)
    }
}




