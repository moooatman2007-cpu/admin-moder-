package com.example

import com.example.data.Student
import com.example.data.Teacher
import com.example.repository.AdminRepository
import com.example.ui.DashboardState
import com.example.ui.DashboardViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTimeoutAndFailureTest {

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

    @Test
    fun loadData_whenTeacherRequestFails_transitionsToError_notForeverLoading() = runTest(testDispatcher) {
        val failingRepo = object : AdminRepository() {
            override suspend fun getTeachers(): List<Teacher> {
                throw IOException("Network connection timed out")
            }
        }

        val viewModel = DashboardViewModel(repository = failingRepo)
        // At init, loadData() is launched
        testScheduler.advanceUntilIdle()

        val currentState = viewModel.uiState.value
        assertTrue("State should be Error when teachers request fails", currentState is DashboardState.Error)
        val errorMessage = (currentState as DashboardState.Error).message
        assertTrue(errorMessage.contains("Network connection timed out") || errorMessage.contains("تعذر تحميل البيانات"))

        // Test retry does not stay in loading forever either
        viewModel.loadData()
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value is DashboardState.Error)
    }

    @Test
    fun loadData_whenStudentRequestFails_displaysTeachersWithPartialWarning_notErrorOrForeverLoading() = runTest(testDispatcher) {
        val dummyTeacher = Teacher(
            id = "f47ac10b-58cc-4372-a567-0e02b2c3d479",
            full_name = "أحمد خالد",
            phone_number = "01000000000",
            email = "ahmed@test.com",
            subscription_status = "active",
            subscription_start_date = "2026-01-01",
            subscription_end_date = "2026-12-31"
        )

        val partialRepo = object : AdminRepository() {
            override suspend fun getTeachers(): List<Teacher> {
                return listOf(dummyTeacher)
            }

            override suspend fun getStudents(): List<Student> {
                throw IOException("Students table permission denied")
            }
        }

        val viewModel = DashboardViewModel(repository = partialRepo)
        testScheduler.advanceUntilIdle()

        val currentState = viewModel.uiState.value
        assertTrue("State should be Success even if student request fails", currentState is DashboardState.Success)
        val success = currentState as DashboardState.Success
        assertEquals(1, success.teachers.size)
        assertEquals("أحمد خالد", success.teachers[0].full_name)
        assertEquals(0, success.totalStudents)
        assertNotNull("Should have partialWarning explaining student data couldn't load", success.partialWarning)
    }

    @Test
    fun loadData_calculatesTotalStudentsCorrectlyAcrossAllTeachers() = runTest(testDispatcher) {
        val teacherA = Teacher(id = "teacher-a", full_name = "Teacher A")
        val teacherB = Teacher(id = "teacher-b", full_name = "Teacher B")
        val student1 = Student(id = "s1", teacher_id = "teacher-a", full_name = "Student 1")
        val student2 = Student(id = "s2", teacher_id = "teacher-a", full_name = "Student 2")
        val student3 = Student(id = "s3", teacher_id = "teacher-a", full_name = "Student 3")
        val student4 = Student(id = "s4", teacher_id = "teacher-a", full_name = "Student 4")
        val student5 = Student(id = "s5", teacher_id = "teacher-b", full_name = "Student 5")
        val student6 = Student(id = "s6", teacher_id = "teacher-b", full_name = "Student 6")

        val repo = object : AdminRepository() {
            override suspend fun getTeachers(): List<Teacher> = listOf(teacherA, teacherB)
            override suspend fun getStudents(): List<Student> = listOf(student1, student2, student3, student4, student5, student6)
        }

        val viewModel = DashboardViewModel(repository = repo)
        testScheduler.advanceUntilIdle()

        val currentState = viewModel.uiState.value
        assertTrue(currentState is DashboardState.Success)
        val success = currentState as DashboardState.Success
        
        assertEquals("Total students should be 6", 6, success.totalStudents)
        assertEquals("Teacher A should have 4 students", 4, success.studentCounts["teacher-a"])
        assertEquals("Teacher B should have 2 students", 2, success.studentCounts["teacher-b"])
    }

    @Test
    fun renewSubscription_reloadsDataAndUpdatesTeacherDetails() = runTest(testDispatcher) {
        var currentTeacher = Teacher(
            id = "teacher-1",
            full_name = "مدرس تجريبي",
            subscription_status = "expired",
            subscription_end_date = "2026-01-01"
        )
        val studentsList = listOf(
            Student(id = "s1", teacher_id = "teacher-1", full_name = "طالب 1"),
            Student(id = "s2", teacher_id = "teacher-1", full_name = "طالب 2")
        )

        val repo = object : AdminRepository() {
            override suspend fun getTeachers(): List<Teacher> = listOf(currentTeacher)
            override suspend fun getStudents(): List<Student> = studentsList
            override suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?) {
                // Simulate successful DB update
                currentTeacher = currentTeacher.copy(
                    subscription_status = "active",
                    subscription_end_date = "2026-02-01"
                )
            }
        }

        val viewModel = DashboardViewModel(repository = repo)
        testScheduler.advanceUntilIdle()

        var successState = viewModel.uiState.value as DashboardState.Success
        assertEquals("expired", successState.teachers[0].subscription_status)
        assertEquals(2, successState.studentCounts["teacher-1"])

        // Trigger renewal
        viewModel.renewSubscription("teacher-1", 1)
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is com.example.ui.MutationState.Success)
        successState = viewModel.uiState.value as DashboardState.Success
        assertEquals("active", successState.teachers[0].subscription_status)
        assertEquals("2026-02-01", successState.teachers[0].subscription_end_date)
        assertEquals(2, successState.studentCounts["teacher-1"])
    }

    @Test
    fun suspendTeacher_whenFails_setsMutationErrorAndDoesNotAlterState() = runTest(testDispatcher) {
        val originalTeacher = Teacher(
            id = "teacher-1",
            full_name = "مدرس تجريبي",
            account_status = "approved"
        )

        val repo = object : AdminRepository() {
            override suspend fun getTeachers(): List<Teacher> = listOf(originalTeacher)
            override suspend fun getStudents(): List<Student> = emptyList()
            override suspend fun suspendTeacher(teacherId: String, reason: String?) {
                throw Exception("فشلت العملية في الخادم: المعرّف غير موجود")
            }
        }

        val viewModel = DashboardViewModel(repository = repo)
        testScheduler.advanceUntilIdle()

        viewModel.suspendSubscription("teacher-1", "سبب التعليق")
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.mutationState.value is com.example.ui.MutationState.Error)
        val errorMsg = (viewModel.mutationState.value as com.example.ui.MutationState.Error).message
        assertTrue(errorMsg.contains("المعرّف غير موجود"))

        val state = viewModel.uiState.value as DashboardState.Success
        assertEquals("approved", state.teachers[0].account_status)
    }
}
