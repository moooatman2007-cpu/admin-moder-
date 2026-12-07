package com.example

import com.example.alerts.AlertSoundType
import com.example.alerts.InAppAlertSoundPlayer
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
import com.example.ui.DashboardState
import com.example.ui.DashboardViewModel
import com.example.ui.PaymentRequestsLoadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class InAppAlertPollingTest {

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

    private class RecordingSoundPlayer : InAppAlertSoundPlayer {
        val playedSounds = mutableListOf<AlertSoundType>()
        var stopAndReleaseCalls = 0

        override fun play(type: AlertSoundType) {
            playedSounds.add(type)
        }

        override fun stopAndRelease() {
            stopAndReleaseCalls++
        }
    }

    private class FakePollingRepository(
        var teachersProvider: suspend () -> List<Teacher> = { emptyList() },
        var requestsProvider: suspend () -> List<IndependentSubscriptionRequest> = { emptyList() }
    ) : IAdminRepository {
        var teachersPollCalls = 0
        var requestsPollCalls = 0

        override suspend fun verifyAdmin(userId: String): AdminUser? = null
        override suspend fun isAdmin(): Boolean = true
        override suspend fun approveSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun suspendTeacher(teacherId: String, reason: String?) {}
        override suspend fun reactivateTeacher(teacherId: String, reason: String?) {}
        override suspend fun rejectRequest(teacherId: String, reason: String?) {}
        override suspend fun deleteTeacher(teacherId: String) {}
        override suspend fun getTeacherById(teacherId: String): Teacher? = null
        override suspend fun getTeachers(): List<Teacher> {
            teachersPollCalls++
            return teachersProvider()
        }
        override suspend fun getStudents(): List<Student> = emptyList()
        override suspend fun getSubscriptionPlans(): List<SubscriptionPlan> = emptyList()
        override suspend fun getSubscriptions(): List<TeacherSubscription> = emptyList()
        override suspend fun getIndependentRequests(): List<IndependentSubscriptionRequest> {
            requestsPollCalls++
            return requestsProvider()
        }
        override suspend fun reviewIndependentSubscriptionRequest(
            requestId: String,
            decision: String,
            reviewNote: String?
        ): IndependentReviewResult = IndependentReviewResult(success = true, message = "تم")
        override suspend fun logAudit(teacherId: String?, operation: String, details: String, status: String) {}
        override suspend fun getAuditLogs(): List<AuditLog> = emptyList()
    }

    @Test
    fun `1 new paid payment request arriving while app is open plays payment sound and updates counter and list`() = runTest {
        val initialReq = IndependentSubscriptionRequest(
            id = "req-1",
            teacherId = "t-1",
            amount = 300.0,
            status = "pending",
            planName = "الشهرية",
            teacherName = "أحمد"
        )
        val requests = mutableListOf(initialReq)
        val repo = FakePollingRepository(requestsProvider = { requests.toList() })
        val sound = RecordingSoundPlayer()
        val store = InMemoryAlertDeduplicationStore()
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = store,
            soundPlayer = sound,
            alertPollingIntervalMs = 15_000L
        )

        vm.loadData()
        runCurrent()
        assertTrue(sound.playedSounds.isEmpty())

        vm.startForegroundAlertPolling()
        requests.add(
            IndependentSubscriptionRequest(
                id = "req-2",
                teacherId = "t-2",
                amount = 650.0,
                status = "pending",
                planName = "السنوية",
                teacherName = "سارة"
            )
        )

        advanceTimeBy(15_000L)
        runCurrent()

        assertEquals(listOf(AlertSoundType.NEW_PAYMENT_REQUEST), sound.playedSounds)
        val paymentState = vm.paymentRequestsState.value as PaymentRequestsLoadState.Success
        assertEquals(2, paymentState.requests.size)
        val dash = vm.uiState.value as DashboardState.Success
        assertEquals(2, dash.stats.pendingPaymentRequestsCount)
        assertEquals(950.0, dash.stats.pendingPaymentRequestsValue, 0.001)
        assertEquals(1, vm.inAppAlertQueue.value.size)
        assertTrue(vm.inAppAlertQueue.value.first().message.contains("سارة"))

        vm.stopForegroundAlertPolling()
    }

    @Test
    fun `2 new free subscription request plays payment alert sound and identifies free plan in message`() = runTest {
        val requests = mutableListOf<IndependentSubscriptionRequest>()
        val repo = FakePollingRepository(requestsProvider = { requests.toList() })
        val sound = RecordingSoundPlayer()
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = InMemoryAlertDeduplicationStore(),
            soundPlayer = sound,
            alertPollingIntervalMs = 15_000L
        )

        vm.loadData()
        runCurrent()
        vm.startForegroundAlertPolling()

        requests.add(
            IndependentSubscriptionRequest(
                id = "req-free-1",
                teacherId = "t-free",
                amount = 0.0,
                receiptPath = null,
                status = "pending",
                planName = "الباقة المجانية",
                teacherName = "مدرس مجاني"
            )
        )

        advanceTimeBy(15_000L)
        runCurrent()

        assertEquals(listOf(AlertSoundType.NEW_PAYMENT_REQUEST), sound.playedSounds)
        assertEquals(1, vm.inAppAlertQueue.value.size)
        assertTrue(vm.inAppAlertQueue.value.first().message.contains("مجاني"))

        vm.stopForegroundAlertPolling()
    }

    @Test
    fun `3 new teacher alert fires only once teacher profile is complete and never repeats on status updates`() = runTest {
        val teachers = mutableListOf(
            Teacher(id = "t-existing", full_name = "أستاذ موجود", account_status = "approved"),
            Teacher(id = "t-completing", full_name = "", account_status = "pending")
        )
        val repo = FakePollingRepository(teachersProvider = { teachers.toList() })
        val sound = RecordingSoundPlayer()
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = InMemoryAlertDeduplicationStore(),
            soundPlayer = sound,
            alertPollingIntervalMs = 15_000L
        )

        vm.loadData()
        runCurrent()
        assertTrue(sound.playedSounds.isEmpty())

        vm.startForegroundAlertPolling()

        // First poll: incomplete teacher completes profile (full_name becomes non-blank)
        teachers[1] = Teacher(id = "t-completing", full_name = "أستاذ خالد", account_status = "pending")
        advanceTimeBy(15_000L)
        runCurrent()

        assertEquals(listOf(AlertSoundType.NEW_TEACHER), sound.playedSounds)
        assertTrue(vm.inAppAlertQueue.value.any { it.soundType == AlertSoundType.NEW_TEACHER && it.message.contains("خالد") })

        // Second poll: existing teacher changes status & brand-new complete teacher joins
        teachers[1] = teachers[1].copy(account_status = "approved")
        teachers.add(Teacher(id = "t-brand-new", full_name = "أستاذة منى", account_status = "pending"))
        advanceTimeBy(15_000L)
        runCurrent()

        assertEquals(listOf(AlertSoundType.NEW_TEACHER, AlertSoundType.NEW_TEACHER), sound.playedSounds)

        vm.stopForegroundAlertPolling()
    }

    @Test
    fun `4 initial app launch with existing requests and teachers establishes baseline with zero sound`() = runTest {
        val repo = FakePollingRepository(
            teachersProvider = { listOf(Teacher(id = "t-old", full_name = "مدرس قديم", account_status = "pending")) },
            requestsProvider = { listOf(IndependentSubscriptionRequest(id = "req-old", teacherId = "t-old", amount = 500.0)) }
        )
        val sound = RecordingSoundPlayer()
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = true,
            alertStore = InMemoryAlertDeduplicationStore(),
            soundPlayer = sound,
            alertPollingIntervalMs = 15_000L
        )

        runCurrent()
        assertTrue(sound.playedSounds.isEmpty())
        assertTrue(vm.inAppAlertQueue.value.isEmpty())
    }

    @Test
    fun `5 manual reload and screen entry reload of existing requests produce zero sound`() = runTest {
        val repo = FakePollingRepository(
            teachersProvider = { listOf(Teacher(id = "t-1", full_name = "مدرس 1")) },
            requestsProvider = { listOf(IndependentSubscriptionRequest(id = "req-1", teacherId = "t-1", amount = 400.0)) }
        )
        val sound = RecordingSoundPlayer()
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = InMemoryAlertDeduplicationStore(),
            soundPlayer = sound
        )

        vm.loadData()
        runCurrent()
        vm.loadPaymentRequests()
        runCurrent()
        vm.loadData()
        runCurrent()
        vm.submitIndependentRequestReview("req-1", "approved", null)
        runCurrent()

        assertTrue(sound.playedSounds.isEmpty())
    }

    @Test
    fun `6 same UUID never triggers duplicate sound across polls or after app restart using DataStore store`() = runTest {
        val sharedStore = InMemoryAlertDeduplicationStore()
        val requests = mutableListOf(
            IndependentSubscriptionRequest(id = "req-1", teacherId = "t-1", amount = 300.0)
        )
        val repo = FakePollingRepository(requestsProvider = { requests.toList() })
        val sound1 = RecordingSoundPlayer()

        val vm1 = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = sharedStore,
            soundPlayer = sound1,
            alertPollingIntervalMs = 15_000L
        )
        vm1.loadData()
        runCurrent()
        vm1.startForegroundAlertPolling()

        requests.add(IndependentSubscriptionRequest(id = "req-uuid-99", teacherId = "t-2", amount = 500.0))
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(1, sound1.playedSounds.size)

        // Two more polls with identical UUID -> still only 1 sound
        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(1, sound1.playedSounds.size)
        vm1.stopForegroundAlertPolling()

        // Simulate app restart with persisted store containing req-uuid-99
        val sound2 = RecordingSoundPlayer()
        val vm2 = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = sharedStore,
            soundPlayer = sound2,
            alertPollingIntervalMs = 15_000L
        )
        vm2.loadData()
        runCurrent()
        vm2.startForegroundAlertPolling()
        advanceTimeBy(30_000L)
        runCurrent()

        assertTrue(sound2.playedSounds.isEmpty())
        vm2.stopForegroundAlertPolling()
    }

    @Test
    fun `7 logout via clearAdminState immediately stops polling loop and stops sound player`() = runTest {
        val repo = FakePollingRepository()
        val sound = RecordingSoundPlayer()
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = InMemoryAlertDeduplicationStore(),
            soundPlayer = sound,
            alertPollingIntervalMs = 15_000L
        )

        vm.loadData()
        runCurrent()
        val callsAtLogin = repo.requestsPollCalls

        vm.startForegroundAlertPolling()
        assertTrue(vm.isAlertPollingActive())

        vm.clearAdminState()
        runCurrent()

        assertFalse(vm.isAlertPollingActive())
        assertTrue(sound.stopAndReleaseCalls >= 1)

        // Advance 60 seconds after logout -> zero additional polls or sounds
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(callsAtLogin, repo.requestsPollCalls)
        assertTrue(sound.playedSounds.isEmpty())
    }

    @Test
    fun `8 moving app to background stops polling and prevents duplicate polling loops`() = runTest {
        val repo = FakePollingRepository()
        val sound = RecordingSoundPlayer()
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = InMemoryAlertDeduplicationStore(),
            soundPlayer = sound,
            alertPollingIntervalMs = 15_000L
        )

        vm.loadData()
        runCurrent()
        val job1 = vm.startForegroundAlertPolling()
        val job2 = vm.startForegroundAlertPolling()
        assertSame(job1, job2)
        assertTrue(vm.isAlertPollingActive())

        advanceTimeBy(15_000L)
        runCurrent()
        val callsBeforeBackground = repo.requestsPollCalls
        assertEquals(2, callsBeforeBackground)

        // App moves to background (ON_STOP)
        vm.stopForegroundAlertPolling()
        assertFalse(vm.isAlertPollingActive())

        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(callsBeforeBackground, repo.requestsPollCalls)
    }

    @Test
    fun `9 returning to foreground resumes polling without repeating old alerts and detects new ones`() = runTest {
        val requests = mutableListOf(
            IndependentSubscriptionRequest(id = "req-1", teacherId = "t-1", amount = 250.0)
        )
        val repo = FakePollingRepository(requestsProvider = { requests.toList() })
        val sound = RecordingSoundPlayer()
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = InMemoryAlertDeduplicationStore(),
            soundPlayer = sound,
            alertPollingIntervalMs = 15_000L
        )

        vm.loadData()
        runCurrent()
        vm.startForegroundAlertPolling()
        vm.stopForegroundAlertPolling()
        assertFalse(vm.isAlertPollingActive())

        // Return to foreground (ON_START)
        vm.startForegroundAlertPolling()
        assertTrue(vm.isAlertPollingActive())

        // Old request alone -> 0 sounds
        advanceTimeBy(15_000L)
        runCurrent()
        assertTrue(sound.playedSounds.isEmpty())

        // New request arrives after returning -> 1 sound
        requests.add(IndependentSubscriptionRequest(id = "req-after-resume", teacherId = "t-2", amount = 700.0))
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(listOf(AlertSoundType.NEW_PAYMENT_REQUEST), sound.playedSounds)

        vm.stopForegroundAlertPolling()
    }

    @Test
    fun `10 network outage during polling does not crash app and never replays old UUIDs after reconnect`() = runTest {
        var isOffline = false
        val requests = mutableListOf(
            IndependentSubscriptionRequest(id = "req-1", teacherId = "t-1", amount = 350.0)
        )
        val repo = FakePollingRepository(
            teachersProvider = {
                if (isOffline) throw IOException("No network") else emptyList()
            },
            requestsProvider = {
                if (isOffline) throw UnknownHostException("oknpfsvmopdsgsfbbdcs.supabase.co") else requests.toList()
            }
        )
        val sound = RecordingSoundPlayer()
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = InMemoryAlertDeduplicationStore(),
            soundPlayer = sound,
            alertPollingIntervalMs = 15_000L
        )

        vm.loadData()
        runCurrent()
        assertTrue(vm.uiState.value is DashboardState.Success)

        vm.startForegroundAlertPolling()

        // Internet drops for 2 cycles
        isOffline = true
        advanceTimeBy(30_000L)
        runCurrent()
        assertTrue(vm.uiState.value is DashboardState.Success)
        assertTrue(vm.isAlertPollingActive())
        assertTrue(sound.playedSounds.isEmpty())

        // Internet returns with same old request -> NO duplicate sound
        isOffline = false
        advanceTimeBy(15_000L)
        runCurrent()
        assertTrue(sound.playedSounds.isEmpty())

        // New request arrives after reconnect -> plays once
        requests.add(IndependentSubscriptionRequest(id = "req-post-reconnect", teacherId = "t-2", amount = 450.0))
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(listOf(AlertSoundType.NEW_PAYMENT_REQUEST), sound.playedSounds)

        vm.stopForegroundAlertPolling()
    }

    @Test
    fun `11 clearAdminStateSuspend clears persisted alert deduplication ids for account switch`() = runTest {
        val store = InMemoryAlertDeduplicationStore(
            initialPaymentIds = setOf("old-pay-1"),
            initialTeacherIds = setOf("old-teacher-1")
        )
        val repo = FakePollingRepository()
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = store,
            soundPlayer = RecordingSoundPlayer()
        )

        assertFalse(store.loadSeenPaymentRequestIds().isEmpty())
        assertFalse(store.loadSeenTeacherIds().isEmpty())

        vm.clearAdminStateSuspend(clearPersistedAlerts = true)

        assertTrue(store.loadSeenPaymentRequestIds().isEmpty())
        assertTrue(store.loadSeenTeacherIds().isEmpty())
    }

    @Test
    fun `12 pollOnceForAlerts skips immediately when refreshJob is active`() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<List<Teacher>>()
        val repo = FakePollingRepository(
            teachersProvider = { gate.await() },
            requestsProvider = { emptyList() }
        )
        val vm = DashboardViewModel(
            repository = repo,
            autoLoad = false,
            alertStore = InMemoryAlertDeduplicationStore(),
            soundPlayer = RecordingSoundPlayer()
        )

        vm.loadData() // refreshJob is now active, awaiting teachers
        runCurrent()
        val callsBeforePoll = repo.requestsPollCalls

        vm.pollOnceForAlerts()
        assertEquals(callsBeforePoll, repo.requestsPollCalls)

        gate.complete(emptyList())
        runCurrent()
    }
}
