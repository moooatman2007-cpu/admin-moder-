package com.example

import com.example.data.Student
import com.example.data.Teacher
import com.example.repository.AdminRepository
import com.example.ui.DashboardViewModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class SubscriptionLogicTest {

    private lateinit var viewModel: DashboardViewModel
    private val testZone = ZoneId.of("Africa/Cairo") // Standard Egypt timezone (UTC+2 / UTC+3)

    class DummyNoOpRepo : AdminRepository() {
        override suspend fun getTeachers(): List<Teacher> = emptyList()
        override suspend fun getStudents(): List<Student> = emptyList()
    }

    @Before
    fun setUp() {
        viewModel = DashboardViewModel(repository = DummyNoOpRepo())
    }

    @Test
    fun isSubscriptionActive_startsTodayAndEndsToday_isActiveAllDay() {
        val today = LocalDate.of(2026, 10, 10)
        val teacher = Teacher(
            id = "t1",
            full_name = "مدرس يبدأ وينتهي اليوم",
            subscription_start_date = "2026-10-10",
            subscription_end_date = "2026-10-10"
        )

        // At 09:00 AM today
        val morningNow = today.atTime(9, 0).atZone(testZone).toInstant()
        assertTrue(viewModel.isSubscriptionActive(teacher, now = morningNow, zoneId = testZone))

        // At 11:59 PM today (end of day)
        val endOfDayNow = today.atTime(23, 59, 59).atZone(testZone).toInstant()
        assertTrue(viewModel.isSubscriptionActive(teacher, now = endOfDayNow, zoneId = testZone))
    }

    @Test
    fun isSubscriptionActive_endsToday_isActiveUntilEndOfDay() {
        val today = LocalDate.of(2026, 10, 10)
        val teacher = Teacher(
            id = "t2",
            full_name = "مدرس ينتهي اليوم",
            subscription_start_date = "2026-09-10",
            subscription_end_date = "2026-10-10"
        )

        // At 08:30 AM
        val morningNow = today.atTime(8, 30).atZone(testZone).toInstant()
        assertTrue("Should be active in the morning of the last day", 
            viewModel.isSubscriptionActive(teacher, now = morningNow, zoneId = testZone))

        // At 23:59:58 PM
        val nightNow = today.atTime(23, 59, 58).atZone(testZone).toInstant()
        assertTrue("Should remain active until the very end of the last day", 
            viewModel.isSubscriptionActive(teacher, now = nightNow, zoneId = testZone))

        // At 00:00:01 next day (tomorrow)
        val nextDayNow = today.plusDays(1).atTime(0, 0, 1).atZone(testZone).toInstant()
        assertFalse("Should be inactive after day ends", 
            viewModel.isSubscriptionActive(teacher, now = nextDayNow, zoneId = testZone))
    }

    @Test
    fun isSubscriptionActive_endedYesterday_isInactive() {
        val today = LocalDate.of(2026, 10, 10)
        val teacher = Teacher(
            id = "t3",
            full_name = "مدرس انتهى أمس",
            subscription_start_date = "2026-09-01",
            subscription_end_date = "2026-10-09"
        )

        val morningNow = today.atTime(9, 0).atZone(testZone).toInstant()
        assertFalse("Should be inactive if ended yesterday", 
            viewModel.isSubscriptionActive(teacher, now = morningNow, zoneId = testZone))
    }

    @Test
    fun isSubscriptionActive_endsTomorrow_isActive() {
        val today = LocalDate.of(2026, 10, 10)
        val teacher = Teacher(
            id = "t4",
            full_name = "مدرس ينتهي غداً",
            subscription_start_date = "2026-09-11",
            subscription_end_date = "2026-10-11"
        )

        val now = today.atTime(14, 0).atZone(testZone).toInstant()
        assertTrue("Should be active if ends tomorrow", 
            viewModel.isSubscriptionActive(teacher, now = now, zoneId = testZone))
    }

    @Test
    fun isSubscriptionActive_futureStartDate_isInactive() {
        val today = LocalDate.of(2026, 10, 10)
        val teacher = Teacher(
            id = "t5",
            full_name = "مدرس يبدأ في المستقبل",
            subscription_start_date = "2026-10-15",
            subscription_end_date = "2026-11-15"
        )

        val now = today.atTime(12, 0).atZone(testZone).toInstant()
        assertFalse("Should be inactive if subscription has not started yet", 
            viewModel.isSubscriptionActive(teacher, now = now, zoneId = testZone))
    }

    @Test
    fun isSubscriptionActive_invalidDateFormat_handlesSafelyWithoutCrash() {
        val teacher = Teacher(
            id = "t6",
            full_name = "مدرس بتاريخ غير صالح",
            subscription_start_date = "invalid-start",
            subscription_end_date = "not-a-real-date-123"
        )

        assertFalse(viewModel.isSubscriptionActive(teacher))
    }

    @Test
    fun isSubscriptionActive_nullOrEmptyDate_handlesSafely() {
        val teacherNull = Teacher(
            id = "t7",
            full_name = "مدرس بلا تاريخ",
            subscription_start_date = null,
            subscription_end_date = null
        )
        assertFalse(viewModel.isSubscriptionActive(teacherNull))

        val teacherEmpty = Teacher(
            id = "t8",
            full_name = "مدرس بتاريخ فارغ",
            subscription_start_date = "",
            subscription_end_date = "   "
        )
        assertFalse(viewModel.isSubscriptionActive(teacherEmpty))
    }

    @Test
    fun isSubscriptionActive_isoTimestampWithTime_evaluatesExactInstant() {
        val teacher = Teacher(
            id = "t9",
            full_name = "مدرس بتوقيت دقيق",
            subscription_start_date = "2026-10-10T10:00:00Z",
            subscription_end_date = "2026-10-10T15:00:00Z"
        )

        // 14:00 UTC (before 15:00 UTC end) -> Active
        val beforeEnd = Instant.parse("2026-10-10T14:00:00Z")
        assertTrue(viewModel.isSubscriptionActive(teacher, now = beforeEnd, zoneId = ZoneId.of("UTC")))

        // 15:01 UTC (after 15:00 UTC end) -> Inactive
        val afterEnd = Instant.parse("2026-10-10T15:01:00Z")
        assertFalse(viewModel.isSubscriptionActive(teacher, now = afterEnd, zoneId = ZoneId.of("UTC")))
    }

    @Test
    fun isSubscriptionActive_suspendedStatus_isInactiveEvenWithFutureDate() {
        val today = LocalDate.of(2026, 10, 10)
        val teacher = Teacher(
            id = "t10",
            full_name = "مدرس موقوف",
            subscription_status = "suspended",
            subscription_start_date = "2026-10-01",
            subscription_end_date = "2026-10-20"
        )

        val now = today.atTime(12, 0).atZone(testZone).toInstant()
        assertFalse("Suspended subscription must be inactive even if date is in the future", 
            viewModel.isSubscriptionActive(teacher, now = now, zoneId = testZone))
    }

    @Test
    fun filterTeachers_matchesArabicAndEnglishAndPhone() {
        val teachers = listOf(
            Teacher(id = "1", full_name = "محمد أحمد", phone_number = "01012345678", email = "mohamed@test.com"),
            Teacher(id = "2", full_name = "Sarah Connor", phone_number = "01198765432", email = "sarah@test.com"),
            Teacher(id = "3", full_name = "علي حسن", phone_number = "01255555555", email = "ali@test.com")
        )

        val filteredByName = viewModel.getFilteredTeachers(teachers, "محمد", null, null, null, null, "الاسم A-Z")
        assertEquals(1, filteredByName.size)
        assertEquals("محمد أحمد", filteredByName[0].full_name)

        val filteredByPhone = viewModel.getFilteredTeachers(teachers, "9876", null, null, null, null, "الاسم A-Z")
        assertEquals(1, filteredByPhone.size)
        assertEquals("Sarah Connor", filteredByPhone[0].full_name)

        val filteredByEmpty = viewModel.getFilteredTeachers(teachers, "", null, null, null, null, "الاسم A-Z")
        assertEquals(3, filteredByEmpty.size)
    }
}
