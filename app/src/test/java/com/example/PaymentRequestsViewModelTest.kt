package com.example

import com.example.data.AdminUser
import com.example.data.AuditLog
import com.example.data.IndependentReviewResult
import com.example.data.IndependentSubscriptionRequest
import com.example.data.Student
import com.example.data.SubscriptionPlan
import com.example.data.Teacher
import com.example.data.TeacherSubscription
import com.example.repository.AdminRepository
import com.example.repository.IAdminRepository
import com.example.ui.DashboardState
import com.example.ui.DashboardViewModel
import com.example.ui.MutationState
import com.example.ui.PaymentLoadErrorKind
import com.example.ui.PaymentRequestsLoadState
import com.example.ui.PaymentRequestsUiMode
import com.example.ui.resolvePaymentRequestsUiMode
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

@OptIn(ExperimentalCoroutinesApi::class)
class PaymentRequestsViewModelTest {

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

    private data class RecordedReviewCall(
        val requestId: String,
        val decision: String,
        val reviewNote: String?
    )

    private class ConfigurableIndependentRepo(
        var teachersResult: List<Teacher> = emptyList(),
        var studentsResult: List<Student> = emptyList(),
        var plansResult: List<SubscriptionPlan> = emptyList(),
        var subscriptionsResult: List<TeacherSubscription> = emptyList(),
        var independentRequestsHandler: suspend () -> List<IndependentSubscriptionRequest> = { emptyList() },
        var reviewHandler: suspend (String, String, String?) -> IndependentReviewResult = { _, _, _ ->
            IndependentReviewResult(success = true, message = "تمت المراجعة بنجاح")
        }
    ) : IAdminRepository {
        var teachersCalls = 0
        var studentsCalls = 0
        var plansCalls = 0
        var subscriptionsCalls = 0
        var independentRequestsCalls = 0
        var legacyPaymentRequestsCalls = 0
        var legacyReviewCalls = 0
        val recordedReviews = mutableListOf<RecordedReviewCall>()

        override suspend fun verifyAdmin(userId: String): AdminUser? = null
        override suspend fun isAdmin(): Boolean = true
        override suspend fun approveSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?) {}
        override suspend fun suspendTeacher(teacherId: String, reason: String?) {}
        override suspend fun reactivateTeacher(teacherId: String, reason: String?) {}
        override suspend fun rejectRequest(teacherId: String, reason: String?) {}
        override suspend fun deleteTeacher(teacherId: String) {}
        override suspend fun getTeacherById(teacherId: String): Teacher? = teachersResult.find { it.id == teacherId }
        override suspend fun getTeachers(): List<Teacher> {
            teachersCalls++
            return teachersResult
        }
        override suspend fun getStudents(): List<Student> {
            studentsCalls++
            return studentsResult
        }
        override suspend fun getSubscriptionPlans(): List<SubscriptionPlan> {
            plansCalls++
            return plansResult
        }
        override suspend fun getSubscriptions(): List<TeacherSubscription> {
            subscriptionsCalls++
            return subscriptionsResult
        }
        override suspend fun getPaymentRequests() = emptyList<com.example.data.SubscriptionPaymentRequest>().also {
            legacyPaymentRequestsCalls++
        }
        override suspend fun reviewPaymentRequest(requestId: String, approve: Boolean, notesOrReason: String?) {
            legacyReviewCalls++
        }
        override suspend fun getIndependentRequests(): List<IndependentSubscriptionRequest> {
            independentRequestsCalls++
            return independentRequestsHandler()
        }
        override suspend fun reviewIndependentSubscriptionRequest(
            requestId: String,
            decision: String,
            reviewNote: String?
        ): IndependentReviewResult {
            recordedReviews.add(RecordedReviewCall(requestId, decision, reviewNote))
            return reviewHandler(requestId, decision, reviewNote)
        }
        override suspend fun logAudit(teacherId: String?, operation: String, details: String, status: String) {}
        override suspend fun getAuditLogs(): List<AuditLog> = emptyList()
    }

    @Test
    fun `1 parses get_independent_requests RPC JSON array into IndependentSubscriptionRequest accurately`() {
        val repo = AdminRepository()
        val rawJson = """
            [
              {
                "id": "11111111-1111-1111-1111-111111111111",
                "teacher_id": "22222222-2222-2222-2222-222222222222",
                "plan_id": "33333333-3333-3333-3333-333333333333",
                "amount": "450.50",
                "billing_period": "monthly",
                "payment_method": "vodafone_cash",
                "payer_phone": "01012345678",
                "transfer_reference": "REF-8821",
                "receipt_path": "receipts/teacher_2/proof.jpg",
                "status": "pending",
                "created_at": "2026-11-24T15:30:00Z",
                "plan_name": "الباقة الاحترافية",
                "teacher_name": "أحمد عبد الله",
                "teacher_email": "ahmed@example.com",
                "teacher_phone": "01099887766"
              }
            ]
        """.trimIndent()

        val parsed = repo.parseIndependentRequestsJson(rawJson)
        assertEquals(1, parsed.size)
        val req = parsed.first()
        assertEquals("11111111-1111-1111-1111-111111111111", req.id)
        assertEquals("22222222-2222-2222-2222-222222222222", req.teacherId)
        assertEquals("33333333-3333-3333-3333-333333333333", req.planId)
        assertEquals(450.50, req.amount, 0.001)
        assertEquals("monthly", req.billingPeriod)
        assertEquals("vodafone_cash", req.paymentMethod)
        assertEquals("01012345678", req.payerPhone)
        assertEquals("REF-8821", req.transferReference)
        assertEquals("receipts/teacher_2/proof.jpg", req.receiptPath)
        assertEquals("pending", req.status)
        assertEquals("pending", req.normalizedStatus)
        assertEquals("2026-11-24T15:30:00Z", req.createdAt)
        assertEquals("الباقة الاحترافية", req.planName)
        assertEquals("أحمد عبد الله", req.teacherName)
        assertEquals("ahmed@example.com", req.teacherEmail)
        assertEquals("01099887766", req.teacherPhone)
        assertFalse(req.isFreePlan)
    }

    @Test
    fun `2 pending independent requests render in Success and Content mode without calling legacy table`() = runTest {
        val pendingList = listOf(
            IndependentSubscriptionRequest(
                id = "req-1",
                teacherId = "teacher-1",
                planId = "plan-1",
                amount = 350.0,
                billingPeriod = "monthly",
                paymentMethod = "instapay",
                transferReference = "IPA-100",
                receiptPath = "https://oknpfsvmopdsgsfbbdcs.supabase.co/storage/v1/object/public/receipts/r1.png",
                status = "pending",
                createdAt = "2026-11-24T12:00:00Z",
                planName = "الباقة الشهرية",
                teacherName = "أستاذ محمد"
            ),
            IndependentSubscriptionRequest(
                id = "req-2",
                teacherId = "teacher-2",
                planId = "plan-2",
                amount = 1200.0,
                billingPeriod = "yearly",
                paymentMethod = "vodafone_cash",
                status = "pending",
                createdAt = "2026-11-24T13:00:00Z",
                planName = "الباقة السنوية",
                teacherName = "أستاذة سارة"
            )
        )
        val repo = ConfigurableIndependentRepo(independentRequestsHandler = { pendingList })
        val vm = DashboardViewModel(repo, autoLoad = false)

        vm.loadData()
        advanceUntilIdle()

        assertEquals(1, repo.independentRequestsCalls)
        assertEquals(0, repo.legacyPaymentRequestsCalls)

        val paymentState = vm.paymentRequestsState.value
        assertTrue(paymentState is PaymentRequestsLoadState.Success)
        assertEquals(2, (paymentState as PaymentRequestsLoadState.Success).requests.size)

        val uiMode = resolvePaymentRequestsUiMode(paymentState)
        assertTrue(uiMode is PaymentRequestsUiMode.Content)
        assertEquals(2, (uiMode as PaymentRequestsUiMode.Content).requests.size)

        val dash = vm.uiState.value as DashboardState.Success
        assertEquals(2, dash.stats.pendingPaymentRequestsCount)
        assertEquals(1550.0, dash.stats.pendingPaymentRequestsValue, 0.001)
    }

    @Test
    fun `3 free plan request with amount zero and null receipt_path succeeds without proof error`() = runTest {
        val freeReq = IndependentSubscriptionRequest(
            id = "req-free-1",
            teacherId = "teacher-free",
            planId = "plan-free",
            amount = 0.0,
            billingPeriod = "monthly",
            paymentMethod = null,
            payerPhone = null,
            transferReference = null,
            receiptPath = null,
            status = "pending",
            createdAt = "2026-11-25T08:00:00Z",
            planName = "الباقة المجانية",
            teacherName = "مدرس مستقل مجاني"
        )
        assertTrue(freeReq.isFreePlan)
        assertNull(freeReq.receiptPath)

        val repo = ConfigurableIndependentRepo(independentRequestsHandler = { listOf(freeReq) })
        val vm = DashboardViewModel(repo, autoLoad = false)

        vm.loadPaymentRequests()
        advanceUntilIdle()

        val state = vm.paymentRequestsState.value
        assertTrue(state is PaymentRequestsLoadState.Success)
        val loaded = (state as PaymentRequestsLoadState.Success).requests.single()
        assertTrue(loaded.isFreePlan)
        assertEquals(0.0, loaded.amount, 0.001)
        assertNull(loaded.receiptPath)

        val uiMode = resolvePaymentRequestsUiMode(state)
        assertTrue(uiMode is PaymentRequestsUiMode.Content)
        assertEquals(1, (uiMode as PaymentRequestsUiMode.Content).requests.size)
    }

    @Test
    fun `4 empty list after HTTP 200 resolves to genuine EmptyTable state`() = runTest {
        val repo = ConfigurableIndependentRepo(independentRequestsHandler = { emptyList() })
        val vm = DashboardViewModel(repo, autoLoad = false)

        vm.loadPaymentRequests()
        advanceUntilIdle()

        val state = vm.paymentRequestsState.value
        assertTrue(state is PaymentRequestsLoadState.Success)
        assertTrue((state as PaymentRequestsLoadState.Success).requests.isEmpty())

        val uiMode = resolvePaymentRequestsUiMode(state)
        assertTrue(uiMode is PaymentRequestsUiMode.EmptyTable)
    }

    @Test
    fun `5 HTTP 401 and 403 produce UNAUTHORIZED error state and never EmptyTable`() = runTest {
        for (code in listOf(401, 403)) {
            val repo = ConfigurableIndependentRepo(
                independentRequestsHandler = {
                    throw RestException(
                        error = "unauthorized or forbidden",
                        description = null,
                        statusCode = code,
                        message = "HTTP $code"
                    )
                }
            )
            val vm = DashboardViewModel(repo, autoLoad = false)

            vm.loadPaymentRequests()
            advanceUntilIdle()

            val state = vm.paymentRequestsState.value
            assertTrue("Expected Error state for HTTP $code", state is PaymentRequestsLoadState.Error)
            val err = state as PaymentRequestsLoadState.Error
            assertEquals(PaymentLoadErrorKind.UNAUTHORIZED, err.kind)
            assertEquals(code, err.statusCode)
            assertTrue(err.message.contains(code.toString()))

            val uiMode = resolvePaymentRequestsUiMode(state)
            assertTrue(uiMode is PaymentRequestsUiMode.Error)
            assertFalse(uiMode is PaymentRequestsUiMode.EmptyTable)
        }
    }

    @Test
    fun `6 internet disconnection and timeout produce TIMEOUT_OR_NETWORK error state`() = runTest {
        val offlineRepo = ConfigurableIndependentRepo(
            independentRequestsHandler = {
                throw UnknownHostException("Unable to resolve host oknpfsvmopdsgsfbbdcs.supabase.co")
            }
        )
        val offlineVm = DashboardViewModel(offlineRepo, autoLoad = false)
        offlineVm.loadPaymentRequests()
        advanceUntilIdle()

        val offlineState = offlineVm.paymentRequestsState.value as PaymentRequestsLoadState.Error
        assertEquals(PaymentLoadErrorKind.TIMEOUT_OR_NETWORK, offlineState.kind)
        assertTrue(resolvePaymentRequestsUiMode(offlineState) is PaymentRequestsUiMode.Error)

        val ioRepo = ConfigurableIndependentRepo(
            independentRequestsHandler = { throw IOException("Network is unreachable") }
        )
        val ioVm = DashboardViewModel(ioRepo, autoLoad = false)
        ioVm.loadPaymentRequests()
        advanceUntilIdle()

        val ioState = ioVm.paymentRequestsState.value as PaymentRequestsLoadState.Error
        assertEquals(PaymentLoadErrorKind.TIMEOUT_OR_NETWORK, ioState.kind)

        val timeoutRepo = ConfigurableIndependentRepo(
            independentRequestsHandler = {
                withTimeout(40L) {
                    delay(500L)
                    emptyList()
                }
            }
        )
        val timeoutVm = DashboardViewModel(timeoutRepo, autoLoad = false)
        timeoutVm.loadPaymentRequests()
        advanceUntilIdle()

        val timeoutState = timeoutVm.paymentRequestsState.value as PaymentRequestsLoadState.Error
        assertEquals(PaymentLoadErrorKind.TIMEOUT_OR_NETWORK, timeoutState.kind)
    }

    @Test
    fun `7 review sends exact lowercase approved decision and review note without calling legacy RPC`() = runTest {
        val repo = ConfigurableIndependentRepo(
            reviewHandler = { _, _, _ -> IndependentReviewResult(success = true, message = "تم القبول") }
        )
        val vm = DashboardViewModel(repo, autoLoad = false)

        vm.submitIndependentRequestReview(
            requestId = "req-approve-1",
            decision = "APPROVED",
            reviewNote = "  تم التحقق من الإيصال  "
        )
        advanceUntilIdle()

        assertEquals(0, repo.legacyReviewCalls)
        assertEquals(1, repo.recordedReviews.size)
        val call = repo.recordedReviews.single()
        assertEquals("req-approve-1", call.requestId)
        assertEquals("approved", call.decision)
        assertEquals("  تم التحقق من الإيصال  ", call.reviewNote)
        assertTrue(vm.mutationState.value is MutationState.Success)
    }

    @Test
    fun `8 review sends exact lowercase rejected decision and nullable review note`() = runTest {
        val repo = ConfigurableIndependentRepo(
            reviewHandler = { _, _, _ -> IndependentReviewResult(success = true, message = "تم الرفض") }
        )
        val vm = DashboardViewModel(repo, autoLoad = false)

        vm.submitIndependentRequestReview(
            requestId = "req-reject-1",
            decision = "Rejected",
            reviewNote = null
        )
        advanceUntilIdle()

        assertEquals(0, repo.legacyReviewCalls)
        assertEquals(1, repo.recordedReviews.size)
        val call = repo.recordedReviews.single()
        assertEquals("req-reject-1", call.requestId)
        assertEquals("rejected", call.decision)
        assertNull(call.reviewNote)
        assertTrue(vm.mutationState.value is MutationState.Success)
    }

    @Test
    fun `9 success=false in RPC JSON returns Error with server message and never shows false Success`() = runTest {
        val repoHelper = AdminRepository()
        val parsedFalse = repoHelper.parseIndependentReviewResult(
            """{"success": false, "message": "تمت مراجعة هذا الطلب مسبقاً"}"""
        )
        assertFalse(parsedFalse.success)
        assertEquals("تمت مراجعة هذا الطلب مسبقاً", parsedFalse.message)

        val parsedMissingSuccess = repoHelper.parseIndependentReviewResult("""{"ok": true}""")
        assertFalse(parsedMissingSuccess.success)

        val repo = ConfigurableIndependentRepo(
            independentRequestsHandler = {
                listOf(IndependentSubscriptionRequest(id = "req-1", teacherId = "t1", amount = 500.0))
            },
            reviewHandler = { _, _, _ ->
                IndependentReviewResult(success = false, message = "الطلب تمت مراجعته مسبقاً")
            }
        )
        val vm = DashboardViewModel(repo, autoLoad = false)
        vm.loadPaymentRequests()
        advanceUntilIdle()
        val callsBeforeReview = repo.independentRequestsCalls

        vm.submitIndependentRequestReview("req-1", "approved", null)
        advanceUntilIdle()

        assertFalse(vm.mutationState.value is MutationState.Success)
        assertTrue(vm.mutationState.value is MutationState.Error)
        assertEquals("الطلب تمت مراجعته مسبقاً", (vm.mutationState.value as MutationState.Error).message)
        assertNull(vm.reviewSuccessMessage.value)
        // List was not falsely marked refreshed on failure
        assertEquals(callsBeforeReview, repo.independentRequestsCalls)
    }

    @Test
    fun `10 list reloads automatically after successful review and removes reviewed pending request`() = runTest {
        val remaining = mutableListOf(
            IndependentSubscriptionRequest(id = "req-1", teacherId = "t1", amount = 500.0, planName = "خطة 1", teacherName = "أحمد"),
            IndependentSubscriptionRequest(id = "req-2", teacherId = "t2", amount = 0.0, planName = "مجانية", teacherName = "سارة")
        )
        val repo = ConfigurableIndependentRepo(
            independentRequestsHandler = { remaining.toList() },
            reviewHandler = { reqId, _, _ ->
                remaining.removeAll { it.id == reqId }
                IndependentReviewResult(success = true, message = "تمت الموافقة")
            }
        )
        val vm = DashboardViewModel(repo, autoLoad = false)

        vm.loadPaymentRequests()
        advanceUntilIdle()
        assertEquals(1, repo.independentRequestsCalls)
        assertEquals(2, (vm.paymentRequestsState.value as PaymentRequestsLoadState.Success).requests.size)

        vm.submitIndependentRequestReview("req-1", "approved", "تمت المراجعة")
        advanceUntilIdle()

        assertTrue(vm.mutationState.value is MutationState.Success)
        assertEquals(2, repo.independentRequestsCalls)
        val updated = (vm.paymentRequestsState.value as PaymentRequestsLoadState.Success).requests
        assertEquals(1, updated.size)
        assertEquals("req-2", updated.single().id)
    }

    @Test
    fun `11 duplicate clicks during active review are blocked and execute only once`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = ConfigurableIndependentRepo(
            reviewHandler = { _, _, _ ->
                gate.await()
                IndependentReviewResult(success = true, message = "تم")
            }
        )
        val vm = DashboardViewModel(repo, autoLoad = false)

        val job1 = vm.submitIndependentRequestReview("req-dup-1", "approved", "ملاحظة")
        assertNotNull(job1)
        assertTrue(vm.isReviewingPaymentRequest.value)
        assertTrue(vm.mutationState.value is MutationState.Loading)

        // Rapid second and third clicks while first review is still running
        val job2 = vm.submitIndependentRequestReview("req-dup-1", "approved", "ملاحظة")
        val job3 = vm.submitIndependentRequestReview("req-dup-1", "rejected", "ملاحظة أخرى")
        assertNull(job2)
        assertNull(job3)

        advanceTimeBy(10)
        assertEquals(1, repo.recordedReviews.size)

        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(vm.isReviewingPaymentRequest.value)
        assertTrue(vm.mutationState.value is MutationState.Success)
        assertEquals(1, repo.recordedReviews.size)
        assertEquals("approved", repo.recordedReviews.single().decision)
    }

    @Test
    fun `coroutine cancellation is rethrown and Dashboard preserves other sections when independent requests fail`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val cancelRepo = ConfigurableIndependentRepo(
            independentRequestsHandler = {
                gate.await()
                emptyList()
            }
        )
        val cancelVm = DashboardViewModel(cancelRepo, autoLoad = false)

        var rethrown = false
        val directJob = launch {
            try {
                cancelVm.refreshPaymentRequestsOnly()
            } catch (e: CancellationException) {
                if (e !is TimeoutCancellationException) {
                    rethrown = true
                }
                throw e
            }
        }
        advanceTimeBy(10)
        directJob.cancel()
        advanceUntilIdle()
        assertTrue(rethrown)
        assertFalse(cancelVm.paymentRequestsState.value is PaymentRequestsLoadState.Success)

        val partialRepo = ConfigurableIndependentRepo(
            teachersResult = listOf(Teacher(id = "t1", full_name = "أستاذ علي", account_status = "approved")),
            studentsResult = listOf(Student(id = "s1", teacher_id = "t1", full_name = "طالب")),
            plansResult = listOf(SubscriptionPlan(id = "p1", name = "الأساسية", price = 300.0)),
            subscriptionsResult = listOf(TeacherSubscription(id = "sub1", teacherId = "t1", planId = "p1", status = "active", endDate = "2026-12-31")),
            independentRequestsHandler = {
                throw RestException("permission denied", null, 403, "403")
            }
        )
        val dashVm = DashboardViewModel(partialRepo, autoLoad = false)
        dashVm.loadData()
        advanceUntilIdle()

        val dashState = dashVm.uiState.value as DashboardState.Success
        assertEquals(1, dashState.teachers.size)
        assertEquals(1, dashState.totalStudents)
        assertEquals(1, dashState.plans.size)
        assertEquals(1, dashState.subscriptions.size)
        assertTrue(dashState.sectionWarnings.any { it.contains("403") })
        assertTrue(dashVm.paymentRequestsState.value is PaymentRequestsLoadState.Error)
    }

    @Test
    fun `non-pending independent request cannot be submitted for duplicate client review`() = runTest {
        val approvedReq = IndependentSubscriptionRequest(
            id = "req-already-approved",
            teacherId = "t1",
            amount = 400.0,
            status = "approved",
            planName = "خطة شهرية",
            teacherName = "مدرس معتمد"
        )
        val repo = ConfigurableIndependentRepo(
            independentRequestsHandler = { listOf(approvedReq) }
        )
        val vm = DashboardViewModel(repo, autoLoad = false)
        vm.loadPaymentRequests()
        advanceUntilIdle()

        val job = vm.submitIndependentRequestReview("req-already-approved", "rejected", "سبب")
        assertNull(job)
        assertTrue(repo.recordedReviews.isEmpty())
        assertTrue(vm.mutationState.value is MutationState.Error)
    }
}
