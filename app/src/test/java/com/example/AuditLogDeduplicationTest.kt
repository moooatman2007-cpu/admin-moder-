package com.example

import com.example.repository.IAdminRepository
import com.example.data.AdminUser
import com.example.data.Student
import com.example.data.Teacher
import com.example.ui.DashboardViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class AuditLogDeduplicationTest {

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

    class MockTrackingRepository : IAdminRepository {
        var logAuditCallCount = 0
        var approveSubscriptionCallCount = 0

        override suspend fun verifyAdmin(userId: String): AdminUser? = null
        override suspend fun isAdmin(): Boolean = true
        override suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun suspendTeacher(teacherId: String, reason: String?) {}
        override suspend fun reactivateTeacher(teacherId: String, reason: String?) {}
        override suspend fun rejectRequest(teacherId: String, reason: String?) {}
        override suspend fun deleteTeacher(teacherId: String) {}
        override suspend fun getTeacherById(teacherId: String): Teacher? = null
        override suspend fun getTeachers(): List<Teacher> = emptyList()
        override suspend fun getStudents(): List<Student> = emptyList()
        override suspend fun getAuditLogs(): List<com.example.data.AuditLog> = emptyList()

        override suspend fun logAudit(
            teacherId: String?,
            operation: String,
            details: String,
            status: String
        ) {
            logAuditCallCount++
        }

        override suspend fun approveSubscription(teacherId: String, durationDays: Int, notes: String?) {
            approveSubscriptionCallCount++
            // Simulates PostgreSQL RPC which records audit internally
        }
    }

    @Test
    fun rpcMutation_doesNotCallClientSideLogAudit_preventingDuplicateLogs() = runTest(testDispatcher) {
        val mockRepo = MockTrackingRepository()
        val viewModel = DashboardViewModel(repository = mockRepo)

        // Execute RPC mutation
        viewModel.activateSubscription("teacher-123", 1)
        testScheduler.advanceUntilIdle()

        assertEquals("approveSubscription should be called once", 1, mockRepo.approveSubscriptionCallCount)
        assertEquals("logAudit should NOT be called from Android to prevent duplicate records", 0, mockRepo.logAuditCallCount)
    }

    @Test
    fun clientMutation_callsLogAuditOnlyOnSuccess() = runTest(testDispatcher) {
        val mockRepo = MockTrackingRepository()
        val viewModel = DashboardViewModel(repository = mockRepo)

        var actionExecuted = false
        viewModel.performClientMutationWithAudit(
            operation = "تصدير تقرير",
            teacherId = "teacher-123",
            details = "تقرير PDF"
        ) {
            actionExecuted = true
        }
        testScheduler.advanceUntilIdle()

        assertTrue(actionExecuted)
        assertEquals("Client-only mutation should log audit once on success", 1, mockRepo.logAuditCallCount)
    }

    @Test
    fun clientMutation_whenFails_doesNotLogSuccessAudit() = runTest(testDispatcher) {
        val mockRepo = MockTrackingRepository()
        val viewModel = DashboardViewModel(repository = mockRepo)

        viewModel.performClientMutationWithAudit(
            operation = "عملية فاشلة",
            teacherId = "teacher-123",
            details = "تفاصيل"
        ) {
            throw RuntimeException("خطأ في العملية")
        }
        testScheduler.advanceUntilIdle()

        assertEquals("Failed mutation should NOT log successful audit", 0, mockRepo.logAuditCallCount)
    }
}
