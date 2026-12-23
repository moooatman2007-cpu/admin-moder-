package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.alerts.AlertDeduplicationStore
import com.example.alerts.AlertSoundType
import com.example.alerts.InAppAlertNotice
import com.example.alerts.InAppAlertSoundPlayer
import com.example.alerts.InMemoryAlertDeduplicationStore
import com.example.alerts.NoOpAlertSoundPlayer
import com.example.data.AdminAccountInfo
import com.example.data.AdminDashboardStats
import com.example.data.AdminPermission
import com.example.data.AdminPrincipal
import com.example.data.AuditLog
import com.example.data.ConnectionErrorRecord
import com.example.data.DashboardTimeFilter
import com.example.data.ExtendedDashboardStats
import com.example.data.IndependentSubscriptionRequest
import com.example.data.RevenuePeriodPoint
import com.example.data.Student
import com.example.data.SubscriptionPaymentRequest
import com.example.data.SubscriptionPlan
import com.example.data.Teacher
import com.example.data.TeacherDeletionPreview
import com.example.data.TeacherSubscription
import com.example.data.formatCurrencyEgp
import com.example.data.parseInstantFlexible
import com.example.repository.AdminRepository
import com.example.repository.IAdminRepository
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

class DashboardViewModel(
    private val repository: IAdminRepository = AdminRepository(),
    autoLoad: Boolean = true,
    private val alertStore: AlertDeduplicationStore = InMemoryAlertDeduplicationStore(),
    private val soundPlayer: InAppAlertSoundPlayer = NoOpAlertSoundPlayer,
    private val alertPollingIntervalMs: Long = DEFAULT_ALERT_POLLING_INTERVAL_MS
) : ViewModel() {
    private val TAG = "DashboardViewModel"
    private val _uiState = MutableStateFlow<DashboardState>(DashboardState.Loading)
    val uiState = _uiState.asStateFlow()

    private val _mutationState = MutableStateFlow<MutationState>(MutationState.Idle)
    val mutationState = _mutationState.asStateFlow()

    private val _teacherDeletionPreview = MutableStateFlow<TeacherDeletionPreview?>(null)
    val teacherDeletionPreview = _teacherDeletionPreview.asStateFlow()
    private val _isLoadingTeacherDeletionPreview = MutableStateFlow(false)
    val isLoadingTeacherDeletionPreview = _isLoadingTeacherDeletionPreview.asStateFlow()
    private val _teacherDeletionPreviewError = MutableStateFlow<String?>(null)
    val teacherDeletionPreviewError = _teacherDeletionPreviewError.asStateFlow()

    private val _auditLogsState = MutableStateFlow<AuditLogsState>(AuditLogsState.Loading)
    val auditLogsState = _auditLogsState.asStateFlow()

    private val _paymentRequestsState = MutableStateFlow<PaymentRequestsLoadState>(PaymentRequestsLoadState.Idle)
    val paymentRequestsState = _paymentRequestsState.asStateFlow()

    private val _isRefreshingPaymentRequests = MutableStateFlow(false)
    val isRefreshingPaymentRequests = _isRefreshingPaymentRequests.asStateFlow()

    private val _isReviewingPaymentRequest = MutableStateFlow(false)
    val isReviewingPaymentRequest = _isReviewingPaymentRequest.asStateFlow()

    private val _reviewSuccessMessage = MutableStateFlow<String?>(null)
    val reviewSuccessMessage = _reviewSuccessMessage.asStateFlow()

    private val _inAppAlertQueue = MutableStateFlow<List<InAppAlertNotice>>(emptyList())
    val inAppAlertQueue = _inAppAlertQueue.asStateFlow()

    private val _selectedTimeFilter = MutableStateFlow(DashboardTimeFilter.ALL)
    val selectedTimeFilter = _selectedTimeFilter.asStateFlow()

    private val _connectionErrors = MutableStateFlow<List<ConnectionErrorRecord>>(emptyList())
    val connectionErrors = _connectionErrors.asStateFlow()

    private var hasRecordedLoginTelemetry = false

    private var refreshJob: Job? = null
    private var paymentRequestsJob: Job? = null
    private var reviewPaymentJob: Job? = null
    private var pollingJob: Job? = null

    @Volatile
    private var isFetchingPaymentsInRefresh: Boolean = false

    @Volatile
    private var isMonitoringStopped: Boolean = false

    private val alertMutex = Mutex()
    private var isAlertStoreHydrated = false
    private var isPaymentBaselineReady = false
    private var isTeacherBaselineReady = false
    private val seenPaymentRequestIds = LinkedHashSet<String>()
    private val seenTeacherIds = LinkedHashSet<String>()
    private var noticeSequence = 0L

    fun setTimeFilter(filter: DashboardTimeFilter) {
        _selectedTimeFilter.value = filter
    }

    fun currentPrincipal(): AdminPrincipal {
        val info = (_uiState.value as? DashboardState.Success)?.adminAccountInfo
        return info?.principal ?: AdminPrincipal()
    }

    private fun recordConnectionError(source: String, message: String) {
        val nowStr = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val entry = ConnectionErrorRecord(
            id = "err_${System.currentTimeMillis()}_${_connectionErrors.value.size}",
            source = source,
            message = message,
            timestampLabel = nowStr
        )
        _connectionErrors.value = (listOf(entry) + _connectionErrors.value).take(25)
    }

    init {
        if (autoLoad) {
            loadData()
        }
    }

    fun clearAdminState(clearPersistedAlerts: Boolean = false) {
        if (clearPersistedAlerts) {
            viewModelScope.launch {
                alertStore.clear()
            }
        }
        resetAdminStateInMemory()
    }

    suspend fun clearAdminStateSuspend(clearPersistedAlerts: Boolean = true) {
        if (clearPersistedAlerts) {
            alertStore.clear()
        }
        resetAdminStateInMemory()
    }

    private fun resetAdminStateInMemory() {
        stopForegroundAlertPolling()
        soundPlayer.stopAndRelease()
        refreshJob?.cancel()
        refreshJob = null
        paymentRequestsJob?.cancel()
        paymentRequestsJob = null
        reviewPaymentJob?.cancel()
        reviewPaymentJob = null
        isFetchingPaymentsInRefresh = false
        isPaymentBaselineReady = false
        isTeacherBaselineReady = false
        isAlertStoreHydrated = false
        seenPaymentRequestIds.clear()
        seenTeacherIds.clear()
        _inAppAlertQueue.value = emptyList()
        _uiState.value = DashboardState.Loading
        _paymentRequestsState.value = PaymentRequestsLoadState.Idle
        _isRefreshingPaymentRequests.value = false
        _isReviewingPaymentRequest.value = false
        _reviewSuccessMessage.value = null
        _mutationState.value = MutationState.Idle
        _auditLogsState.value = AuditLogsState.Loading
    }

    override fun onCleared() {
        stopForegroundAlertPolling()
        soundPlayer.stopAndRelease()
        super.onCleared()
    }

    fun startForegroundAlertPolling(): Job {
        val existing = pollingJob
        if (existing?.isActive == true) {
            return existing
        }
        isMonitoringStopped = false
        val job = viewModelScope.launch {
            while (isActive && !isMonitoringStopped) {
                delay(alertPollingIntervalMs)
                if (!isActive || isMonitoringStopped) break
                pollOnceForAlerts()
            }
        }
        pollingJob = job
        return job
    }

    fun stopForegroundAlertPolling() {
        isMonitoringStopped = true
        pollingJob?.cancel()
        pollingJob = null
    }

    fun isAlertPollingActive(): Boolean = pollingJob?.isActive == true

    fun consumeInAppAlertNotice(eventKey: String) {
        _inAppAlertQueue.value = _inAppAlertQueue.value.filterNot { it.eventKey == eventKey }
    }

    private fun enqueueAlertNotice(soundType: AlertSoundType, message: String) {
        noticeSequence += 1
        val notice = InAppAlertNotice(
            eventKey = "${soundType.name}_$noticeSequence",
            soundType = soundType,
            message = message
        )
        _inAppAlertQueue.value = _inAppAlertQueue.value + notice
    }

    private suspend fun ensureAlertStoreHydratedLocked() {
        if (isAlertStoreHydrated) return
        seenPaymentRequestIds.addAll(alertStore.loadSeenPaymentRequestIds())
        seenTeacherIds.addAll(alertStore.loadSeenTeacherIds())
        isAlertStoreHydrated = true
    }

    private fun Teacher.isCompletedForAlert(): Boolean =
        id.isNotBlank() && full_name.isNotBlank()

    private suspend fun recordPaymentBaseline(requests: List<IndependentSubscriptionRequest>) {
        val ids = requests.asSequence().map { it.id.trim() }.filter { it.isNotEmpty() }.toList()
        val newlyRecorded = alertMutex.withLock {
            ensureAlertStoreHydratedLocked()
            isPaymentBaselineReady = true
            val fresh = ids.filter { seenPaymentRequestIds.add(it) }
            fresh
        }
        if (newlyRecorded.isNotEmpty()) {
            alertStore.addSeenPaymentRequestIds(newlyRecorded)
        }
        alertStore.markPaymentBaselineInitialized()
    }

    private suspend fun recordTeacherBaseline(teachers: List<Teacher>) {
        val ids = teachers.asSequence()
            .filter { it.isCompletedForAlert() }
            .map { it.id.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        val newlyRecorded = alertMutex.withLock {
            ensureAlertStoreHydratedLocked()
            isTeacherBaselineReady = true
            val fresh = ids.filter { seenTeacherIds.add(it) }
            fresh
        }
        if (newlyRecorded.isNotEmpty()) {
            alertStore.addSeenTeacherIds(newlyRecorded)
        }
        alertStore.markTeacherBaselineInitialized()
    }

    internal suspend fun pollOnceForAlerts() {
        if (isMonitoringStopped ||
            isFetchingPaymentsInRefresh ||
            refreshJob?.isActive == true ||
            _isReviewingPaymentRequest.value
        ) {
            return
        }

        // 1. Poll independent payment/subscription requests via get_independent_requests()
        val fetchedRequests = try {
            repository.getIndependentRequests()
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: LinkageError) {
            null
        } catch (_: Exception) {
            null
        }

        if (fetchedRequests != null && !isMonitoringStopped) {
            val newPendingRequests = alertMutex.withLock {
                ensureAlertStoreHydratedLocked()
                if (!isPaymentBaselineReady) {
                    isPaymentBaselineReady = true
                    val baselineIds = fetchedRequests.mapNotNull { it.id.trim().takeIf(String::isNotEmpty) }
                    val added = baselineIds.filter { seenPaymentRequestIds.add(it) }
                    if (added.isNotEmpty()) {
                        alertStore.addSeenPaymentRequestIds(added)
                    }
                    alertStore.markPaymentBaselineInitialized()
                    emptyList()
                } else {
                    val fresh = fetchedRequests.filter { req ->
                        val id = req.id.trim()
                        id.isNotEmpty() && req.normalizedStatus == "pending" && !seenPaymentRequestIds.contains(id)
                    }
                    val allIds = fetchedRequests.mapNotNull { it.id.trim().takeIf(String::isNotEmpty) }
                    val added = allIds.filter { seenPaymentRequestIds.add(it) }
                    if (added.isNotEmpty()) {
                        alertStore.addSeenPaymentRequestIds(added)
                    }
                    fresh
                }
            }

            if (!isMonitoringStopped) {
                val successState = PaymentRequestsLoadState.Success(fetchedRequests)
                _paymentRequestsState.value = successState
                syncDashboardPaymentRequests(successState)

                if (newPendingRequests.isNotEmpty()) {
                    soundPlayer.play(AlertSoundType.NEW_PAYMENT_REQUEST)
                    val msg = if (newPendingRequests.size == 1) {
                        val req = newPendingRequests.first()
                        val teacherLabel = req.teacherName?.takeIf { it.isNotBlank() } ?: "مدرس مستقل"
                        if (req.isFreePlan) {
                            "طلب اشتراك مجاني جديد: $teacherLabel"
                        } else {
                            "طلب اشتراك/دفع جديد: $teacherLabel (${formatCurrencyEgp(req.amount)})"
                        }
                    } else {
                        "وصول ${newPendingRequests.size} طلبات اشتراك جديدة للمدرسين المستقلين"
                    }
                    enqueueAlertNotice(AlertSoundType.NEW_PAYMENT_REQUEST, msg)
                }
            }
        }

        if (isMonitoringStopped) return

        // 2. Poll teachers list to detect newly registered / completed independent teachers
        val fetchedTeachers = try {
            repository.getTeachers()
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (_: LinkageError) {
            null
        } catch (_: Exception) {
            null
        }

        if (fetchedTeachers != null && !isMonitoringStopped) {
            val newCompletedTeachers = alertMutex.withLock {
                ensureAlertStoreHydratedLocked()
                val completedTeachers = fetchedTeachers.filter { it.isCompletedForAlert() }
                if (!isTeacherBaselineReady) {
                    isTeacherBaselineReady = true
                    val baselineIds = completedTeachers.map { it.id.trim() }
                    val added = baselineIds.filter { seenTeacherIds.add(it) }
                    if (added.isNotEmpty()) {
                        alertStore.addSeenTeacherIds(added)
                    }
                    alertStore.markTeacherBaselineInitialized()
                    emptyList()
                } else {
                    val fresh = completedTeachers.filter { teacher ->
                        val id = teacher.id.trim()
                        val st = teacher.account_status?.trim()?.lowercase()
                        st !in setOf("rejected", "suspended", "مرفوض", "موقوف") &&
                            !seenTeacherIds.contains(id)
                    }
                    val added = completedTeachers.map { it.id.trim() }.filter { seenTeacherIds.add(it) }
                    if (added.isNotEmpty()) {
                        alertStore.addSeenTeacherIds(added)
                    }
                    fresh
                }
            }

            if (!isMonitoringStopped) {
                syncDashboardTeachersFromPoll(fetchedTeachers)
                if (newCompletedTeachers.isNotEmpty()) {
                    soundPlayer.play(AlertSoundType.NEW_TEACHER)
                    val msg = if (newCompletedTeachers.size == 1) {
                        "تسجيل مدرس جديد: ${newCompletedTeachers.first().full_name}"
                    } else {
                        "تسجيل ${newCompletedTeachers.size} مدرسين جدد"
                    }
                    enqueueAlertNotice(AlertSoundType.NEW_TEACHER, msg)
                }
            }
        }
    }

    private fun syncDashboardTeachersFromPoll(teachers: List<Teacher>) {
        val current = _uiState.value as? DashboardState.Success ?: return
        val baseStats = computeDashboardStats(
            teachers = teachers,
            subscriptions = current.subscriptions,
            paymentRequests = current.paymentRequests,
            totalStudents = current.totalStudents
        )
        val updatedStats = if (_paymentRequestsState.value is PaymentRequestsLoadState.Success || current.independentRequests.isNotEmpty()) {
            applyIndependentStats(baseStats, current.independentRequests)
        } else {
            baseStats
        }
        _uiState.value = current.copy(
            teachers = teachers,
            stats = updatedStats
        )
    }

    fun loadAuditLogs() {
        viewModelScope.launch {
            _auditLogsState.value = AuditLogsState.Loading
            try {
                val logs = repository.getAuditLogs()
                _auditLogsState.value = AuditLogsState.Success(logs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _auditLogsState.value = AuditLogsState.Error(e.message ?: "حدث خطأ أثناء تحميل سجلات التدقيق.")
            }
        }
    }

    fun loadPaymentRequests(): Job {
        val existingJob = paymentRequestsJob
        if (existingJob?.isActive == true) {
            return existingJob
        }
        val job = viewModelScope.launch {
            refreshPaymentRequestsOnly()
        }
        paymentRequestsJob = job
        return job
    }

    suspend fun refreshPaymentRequestsOnly() {
        if (isFetchingPaymentsInRefresh) {
            return
        }
        val previousState = _paymentRequestsState.value
        if (previousState is PaymentRequestsLoadState.Success) {
            _isRefreshingPaymentRequests.value = true
        } else {
            _paymentRequestsState.value = PaymentRequestsLoadState.Loading
        }

        try {
            val outcome = fetchPaymentRequestsOutcome()
            if (outcome is PaymentRequestsLoadState.Success) {
                recordPaymentBaseline(outcome.requests)
            }
            _paymentRequestsState.value = outcome
            syncDashboardPaymentRequests(outcome)
        } catch (e: CancellationException) {
            if (_paymentRequestsState.value is PaymentRequestsLoadState.Loading) {
                _paymentRequestsState.value = previousState
            }
            throw e
        } finally {
            _isRefreshingPaymentRequests.value = false
        }
    }

    private fun syncDashboardPaymentRequests(outcome: PaymentRequestsLoadState) {
        val current = _uiState.value as? DashboardState.Success ?: return
        val filteredWarnings = current.sectionWarnings
            .filterNot { it.startsWith(PAYMENT_WARNING_PREFIX) }
            .toMutableList()

        val updatedIndependentRequests = when (outcome) {
            is PaymentRequestsLoadState.Success -> outcome.requests
            is PaymentRequestsLoadState.Error -> {
                filteredWarnings.add(outcome.message)
                current.independentRequests
            }
            else -> current.independentRequests
        }

        val baseStats = computeDashboardStats(
            teachers = current.teachers,
            subscriptions = current.subscriptions,
            paymentRequests = current.paymentRequests,
            totalStudents = current.totalStudents
        )
        val updatedStats = if (outcome is PaymentRequestsLoadState.Success || current.independentRequests.isNotEmpty()) {
            applyIndependentStats(baseStats, updatedIndependentRequests)
        } else {
            baseStats
        }

        _uiState.value = current.copy(
            independentRequests = updatedIndependentRequests,
            stats = updatedStats,
            partialWarning = filteredWarnings.firstOrNull(),
            sectionWarnings = filteredWarnings
        )
    }

    private fun applyIndependentStats(
        baseStats: AdminDashboardStats,
        independentRequests: List<IndependentSubscriptionRequest>
    ): AdminDashboardStats {
        val pendingOnly = independentRequests.filter { it.normalizedStatus == "pending" }
        val approvedOnly = independentRequests.filter { it.normalizedStatus == "approved" }
        val collected = approvedOnly.sumOf { it.amount }
        return baseStats.copy(
            pendingPaymentRequestsCount = pendingOnly.size,
            underReviewPaymentRequestsCount = 0,
            pendingPaymentRequestsValue = pendingOnly.sumOf { it.amount },
            approvedPaymentRequestsCount = approvedOnly.size,
            collectedRevenue = collected,
            revenueSeries = buildRevenueSeriesFromIndependent(independentRequests)
        )
    }

    private fun buildRevenueSeriesFromIndependent(requests: List<IndependentSubscriptionRequest>): List<RevenuePeriodPoint> {
        if (requests.isEmpty()) return emptyList()
        val grouped = linkedMapOf<String, MutableList<IndependentSubscriptionRequest>>()
        val zone = ZoneId.systemDefault()
        for (req in requests) {
            val dt = parseInstantFlexible(req.createdAt) ?: continue
            val ld = dt.atZone(zone).toLocalDate()
            val key = "${ld.year}-${ld.monthValue.toString().padStart(2, '0')}"
            grouped.getOrPut(key) { mutableListOf() }.add(req)
        }
        return grouped.entries
            .sortedBy { it.key }
            .takeLast(6)
            .map { (period, items) ->
                val collected = items.filter { it.normalizedStatus == "approved" }.sumOf { it.amount }
                val pending = items.filter { it.normalizedStatus == "pending" }.sumOf { it.amount }
                val approvedCount = items.count { it.normalizedStatus == "approved" }
                RevenuePeriodPoint(
                    periodLabel = period,
                    collectedAmount = collected,
                    pendingRequestAmount = pending,
                    approvedCount = approvedCount
                )
            }
    }

    suspend fun refreshData() {
        Log.d(TAG, "refreshData() called.")
        if (_uiState.value !is DashboardState.Success) {
            _uiState.value = DashboardState.Loading
        }
        val previousPaymentState = _paymentRequestsState.value
        if (previousPaymentState !is PaymentRequestsLoadState.Success) {
            _paymentRequestsState.value = PaymentRequestsLoadState.Loading
        }
        try {
            val teachers = repository.getTeachers()
            recordTeacherBaseline(teachers)
            val warnings = mutableListOf<String>()

            val students = safeFetch("إحصائيات الطلاب", warnings) {
                repository.getStudents()
            } ?: emptyList()

            val plans = safeFetch("خطط الاشتراك", warnings) {
                repository.getSubscriptionPlans()
            } ?: emptyList()

            val subscriptions = safeFetch("سجل الاشتراكات", warnings) {
                repository.getSubscriptions()
            } ?: emptyList()

            isFetchingPaymentsInRefresh = true
            val paymentOutcome = try {
                fetchPaymentRequestsOutcome()
            } finally {
                isFetchingPaymentsInRefresh = false
            }
            if (paymentOutcome is PaymentRequestsLoadState.Success) {
                recordPaymentBaseline(paymentOutcome.requests)
            }
            _paymentRequestsState.value = paymentOutcome

            val independentRequests = when (paymentOutcome) {
                is PaymentRequestsLoadState.Success -> paymentOutcome.requests
                is PaymentRequestsLoadState.Error -> {
                    warnings.add(paymentOutcome.message)
                    emptyList()
                }
                else -> emptyList()
            }

            val adminInfo = try {
                repository.getAdminAccountInfo()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                AdminAccountInfo()
            } catch (_: LinkageError) {
                AdminAccountInfo()
            }

            if (!hasRecordedLoginTelemetry && adminInfo.isAuthenticated && adminInfo.isAdminRpcVerified) {
                hasRecordedLoginTelemetry = true
                try {
                    repository.recordAdminLogin()
                } catch (_: Exception) {
                }
            }

            val teacherStudentCounts = students.groupBy { it.teacher_id }.mapValues { it.value.size }
            val revenueJson = try {
                repository.getRevenueSummary()
            } catch (_: Exception) {
                null
            }
            val serverExtendedJson = try {
                repository.getExtendedDashboardStats()
            } catch (_: Exception) {
                null
            }
            val recentLogs = try {
                repository.getAuditLogs().take(5)
            } catch (_: Exception) {
                emptyList()
            }

            val baseStats = computeDashboardStats(
                teachers = teachers,
                subscriptions = subscriptions,
                paymentRequests = emptyList(),
                totalStudents = students.size
            )
            val intermediateStats = if (paymentOutcome is PaymentRequestsLoadState.Success) {
                applyIndependentStats(baseStats, independentRequests)
            } else {
                baseStats
            }

            val stats = if (revenueJson != null) {
                val monthlyObj = revenueJson["monthly"] as? JsonObject
                val annualObj = revenueJson["annual"] as? JsonObject
                val totalObj = revenueJson["total"] as? JsonObject

                val mCount = monthlyObj?.get("count")?.jsonPrimitive?.intOrNull ?: intermediateStats.monthlyCount
                val mTotal = monthlyObj?.get("total")?.jsonPrimitive?.doubleOrNull ?: intermediateStats.monthlyRevenue
                val aCount = annualObj?.get("count")?.jsonPrimitive?.intOrNull ?: intermediateStats.annualCount
                val aTotal = annualObj?.get("total")?.jsonPrimitive?.doubleOrNull ?: intermediateStats.annualRevenue
                val combinedTotal = totalObj?.get("total")?.jsonPrimitive?.doubleOrNull ?: (mTotal + aTotal)

                intermediateStats.copy(
                    monthlyCount = mCount,
                    monthlyRevenue = mTotal,
                    annualCount = aCount,
                    annualRevenue = aTotal,
                    collectedRevenue = combinedTotal
                )
            } else {
                intermediateStats
            }

            val extended = AdminAnalyticsHelper.buildExtendedDashboardStats(
                teachers = teachers,
                plans = plans,
                subscriptions = subscriptions,
                independentRequests = independentRequests,
                auditLogs = recentLogs,
                serverExtendedJson = serverExtendedJson
            )

            _uiState.value = DashboardState.Success(
                teachers = teachers,
                studentCounts = teacherStudentCounts,
                totalStudents = students.size,
                partialWarning = warnings.firstOrNull(),
                sectionWarnings = warnings,
                plans = plans,
                subscriptions = subscriptions,
                paymentRequests = emptyList(),
                independentRequests = independentRequests,
                stats = stats,
                adminAccountInfo = adminInfo,
                extendedStats = extended
            )
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.e(TAG, "Teachers request timed out")
            recordConnectionError("Dashboard/Teachers", "انتهت المهلة الزمنية للاتصال بالخادم")
            val timeoutError = classifyPaymentRequestError(e)
            if (_paymentRequestsState.value is PaymentRequestsLoadState.Loading) {
                _paymentRequestsState.value = timeoutError
            }
            _uiState.value = DashboardState.Error("انتهت المهلة الزمنية أثناء الاتصال بالخادم. يرجى التحقق من سرعة الإنترنت وإعادة المحاولة.")
        } catch (e: CancellationException) {
            if (_paymentRequestsState.value is PaymentRequestsLoadState.Loading) {
                _paymentRequestsState.value = previousPaymentState
            }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "refreshData failed: ${e.javaClass.simpleName}")
            val userFriendlyMessage = when (e) {
                is RestException -> when (e.statusCode) {
                    401, 403 -> "غير مصرح لك بقراءة بيانات المنصة (تحقق من حساب الإدارة وسياسات RLS)."
                    else -> "خطأ في خادم قاعدة البيانات (HTTP ${e.statusCode})."
                }
                else -> e.message ?: "تعذر تحميل البيانات، يرجى التحقق من الاتصال بالإنترنت."
            }
            recordConnectionError("Dashboard/Refresh", userFriendlyMessage)
            if (_paymentRequestsState.value is PaymentRequestsLoadState.Loading) {
                _paymentRequestsState.value = classifyPaymentRequestError(e)
            }
            _uiState.value = DashboardState.Error(userFriendlyMessage)
        }
    }

    private suspend fun fetchPaymentRequestsOutcome(): PaymentRequestsLoadState {
        return try {
            val rows = repository.getIndependentRequests()
            PaymentRequestsLoadState.Success(rows)
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Independent requests fetch timed out")
            classifyPaymentRequestError(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: LinkageError) {
            Log.w(TAG, "طلبات المدرسين المستقلين skipped in non-Android JVM runtime: ${e.javaClass.simpleName}")
            PaymentRequestsLoadState.Success(emptyList())
        } catch (e: Exception) {
            val classified = classifyPaymentRequestError(e)
            Log.w(TAG, "Independent requests fetch failed: kind=${classified.kind}, status=${classified.statusCode}")
            classified
        }
    }

    fun classifyPaymentRequestError(e: Throwable): PaymentRequestsLoadState.Error {
        if (e is TimeoutCancellationException || e is java.net.SocketTimeoutException) {
            return PaymentRequestsLoadState.Error(
                kind = PaymentLoadErrorKind.TIMEOUT_OR_NETWORK,
                message = "$PAYMENT_WARNING_PREFIX بسبب انتهاء المهلة الزمنية للاتصال. يرجى إعادة المحاولة."
            )
        }
        if (e is RestException) {
            return when {
                e.statusCode == 401 -> PaymentRequestsLoadState.Error(
                    kind = PaymentLoadErrorKind.UNAUTHORIZED,
                    message = "$PAYMENT_WARNING_PREFIX: جلسة الإدارة غير مصرح بها أو منتهية (HTTP 401).",
                    statusCode = 401
                )
                e.statusCode == 403 -> PaymentRequestsLoadState.Error(
                    kind = PaymentLoadErrorKind.UNAUTHORIZED,
                    message = "$PAYMENT_WARNING_PREFIX: لا توجد صلاحية لتنفيذ get_independent_requests (HTTP 403).",
                    statusCode = 403
                )
                e.statusCode == 404 ||
                    e.error.contains("PGRST205", ignoreCase = true) ||
                    e.error.contains("PGRST202", ignoreCase = true) -> {
                    val code = when {
                        e.error.contains("PGRST202", ignoreCase = true) -> "PGRST202"
                        e.error.contains("PGRST205", ignoreCase = true) -> "PGRST205"
                        else -> null
                    }
                    PaymentRequestsLoadState.Error(
                        kind = PaymentLoadErrorKind.NOT_FOUND,
                        message = "$PAYMENT_WARNING_PREFIX: الدالة get_independent_requests غير موجودة أو تعذر الوصول إليها (HTTP ${e.statusCode}).",
                        statusCode = e.statusCode,
                        diagnosticCode = code
                    )
                }
                else -> PaymentRequestsLoadState.Error(
                    kind = PaymentLoadErrorKind.UNEXPECTED,
                    message = "$PAYMENT_WARNING_PREFIX: خطأ في خادم قاعدة البيانات (HTTP ${e.statusCode}).",
                    statusCode = e.statusCode
                )
            }
        }
        if (e is IllegalStateException && (e.message?.contains("جلسة الإدارة") == true || e.message?.contains("تسجيل الدخول") == true)) {
            return PaymentRequestsLoadState.Error(
                kind = PaymentLoadErrorKind.UNAUTHORIZED,
                message = "$PAYMENT_WARNING_PREFIX: جلسة الإدارة غير نشطة، يرجى تسجيل الدخول أولاً."
            )
        }
        val msgLower = e.message?.lowercase() ?: ""
        val classNameLower = e.javaClass.simpleName.lowercase()
        val isNetworkError = e is java.net.UnknownHostException ||
            e is java.net.ConnectException ||
            e is java.io.IOException ||
            classNameLower.contains("timeout") ||
            classNameLower.contains("httprequest") ||
            msgLower.contains("timeout") ||
            msgLower.contains("timed out") ||
            msgLower.contains("unable to resolve host") ||
            msgLower.contains("failed to connect") ||
            msgLower.contains("network")

        if (isNetworkError) {
            return PaymentRequestsLoadState.Error(
                kind = PaymentLoadErrorKind.TIMEOUT_OR_NETWORK,
                message = "$PAYMENT_WARNING_PREFIX بسبب انقطاع الاتصال بالإنترنت أو تعذر الوصول للخادم. يرجى إعادة المحاولة."
            )
        }

        return PaymentRequestsLoadState.Error(
            kind = PaymentLoadErrorKind.UNEXPECTED,
            message = "$PAYMENT_WARNING_PREFIX بسبب خطأ غير متوقع. يرجى إعادة المحاولة."
        )
    }

    private suspend fun <T> safeFetch(
        label: String,
        warnings: MutableList<String>,
        block: suspend () -> T
    ): T? {
        return try {
            block()
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            warnings.add("تعذر تحميل $label بسبب انتهاء المهلة الزمنية.")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: LinkageError) {
            Log.w(TAG, "$label skipped in non-Android JVM runtime: ${e.javaClass.simpleName}")
            null
        } catch (e: Exception) {
            Log.w(TAG, "$label fetch failed: ${e.javaClass.simpleName}")
            val msg = when (e) {
                is RestException -> when (e.statusCode) {
                    401, 403 -> "تعذر تحميل $label بسبب قيود الصلاحيات (HTTP ${e.statusCode})."
                    404 -> "تعذر تحميل $label: المصدر غير موجود في الخادم (HTTP 404)."
                    else -> "تعذر تحميل $label بسبب خطأ في الخادم (HTTP ${e.statusCode})."
                }
                is java.net.UnknownHostException,
                is java.net.SocketTimeoutException,
                is java.net.ConnectException,
                is java.io.IOException -> "تعذر تحميل $label بسبب تعذر الاتصال بالخادم."
                else -> "تعذر تحميل $label بسبب خطأ غير متوقع."
            }
            warnings.add(msg)
            null
        }
    }

    companion object {
        const val PAYMENT_WARNING_PREFIX = "تعذر تحميل طلبات اشتراك المدرسين المستقلين"
        const val DEFAULT_ALERT_POLLING_INTERVAL_MS = 15_000L
    }

    fun computeDashboardStats(
        teachers: List<Teacher>,
        subscriptions: List<TeacherSubscription>,
        paymentRequests: List<SubscriptionPaymentRequest>,
        totalStudents: Int,
        now: Instant = Instant.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): AdminDashboardStats {
        val activeTeachersCount = teachers.count {
            val st = it.account_status?.trim()?.lowercase()
            st == "approved" || st == "active" || st == "مفعل" || st == "نشط"
        }
        val pendingTeachersCount = teachers.count {
            val st = it.account_status?.trim()?.lowercase()
            st == null || st in setOf("pending", "new", "submitted", "معلق", "قيد_المراجعة", "تحت_المراجعة")
        }
        val suspendedTeachersCount = teachers.count {
            val st = it.account_status?.trim()?.lowercase()
            st == "suspended" || st == "موقوف"
        }
        val rejectedTeachersCount = teachers.count {
            val st = it.account_status?.trim()?.lowercase()
            st == "rejected" || st == "مرفوض"
        }

        val soonThreshold = now.plus(7, ChronoUnit.DAYS)

        // Subscription metrics: prefer real `subscriptions` rows if available, otherwise compute from teacher subscription columns
        var activeSubs = 0
        var trialSubs = 0
        var expiredSubs = 0
        var expiringSoonSubs = 0
        var suspendedSubs = 0

        if (subscriptions.isNotEmpty()) {
            // Evaluate latest subscription per teacher when computing current platform subscription counts
            val latestByTeacher = subscriptions
                .groupBy { it.teacherId }
                .mapValues { (_, list) ->
                    list.maxByOrNull { it.endDate ?: it.createdAt ?: "" } ?: list.first()
                }
            for (sub in latestByTeacher.values) {
                when (sub.normalizedStatus(now)) {
                    "trial" -> {
                        trialSubs++
                        val end = parseInstantFlexible(sub.endDate, endOfDay = true)
                        if (end != null && !end.isBefore(now) && !end.isAfter(soonThreshold)) {
                            expiringSoonSubs++
                        }
                    }
                    "active" -> {
                        activeSubs++
                        val end = parseInstantFlexible(sub.endDate, endOfDay = true)
                        if (end != null && !end.isBefore(now) && !end.isAfter(soonThreshold)) {
                            expiringSoonSubs++
                        }
                    }
                    "suspended", "cancelled" -> suspendedSubs++
                    "expired" -> expiredSubs++
                }
            }
        } else {
            for (teacher in teachers) {
                val subStatus = teacher.subscription_status?.trim()?.lowercase()
                val isSubActive = isSubscriptionActive(teacher, now, zoneId)
                val end = parseToInstantEnd(teacher.subscription_end_date, zoneId)
                when {
                    subStatus == "suspended" || subStatus == "cancelled" -> suspendedSubs++
                    isSubActive && subStatus == "trial" -> {
                        trialSubs++
                        if (end != null && !end.isAfter(soonThreshold)) expiringSoonSubs++
                    }
                    isSubActive -> {
                        activeSubs++
                        if (end != null && !end.isAfter(soonThreshold)) expiringSoonSubs++
                    }
                    !teacher.subscription_end_date.isNullOrBlank() || subStatus == "expired" -> expiredSubs++
                }
            }
        }

        val pendingPayments = paymentRequests.filter { it.normalizedStatus == "pending" }
        val underReviewPayments = paymentRequests.filter { it.normalizedStatus == "under_review" }
        val approvedPayments = paymentRequests.filter { it.normalizedStatus == "approved" }

        val pendingPaymentValue = (pendingPayments + underReviewPayments).sumOf { it.amount }
        val collectedRevenue: Double? = when {
            approvedPayments.isNotEmpty() -> approvedPayments.sumOf { it.amount }
            paymentRequests.isNotEmpty() -> 0.0
            subscriptions.any { (it.price ?: 0.0) > 0.0 } -> subscriptions
                .filter { it.normalizedStatus(now) in setOf("active", "expired") }
                .sumOf { it.price ?: 0.0 }
            else -> null
        }

        val revenueSeries = buildRevenueSeries(paymentRequests)

        return AdminDashboardStats(
            totalTeachers = teachers.size,
            activeTeachers = activeTeachersCount,
            pendingTeachers = pendingTeachersCount,
            suspendedTeachers = suspendedTeachersCount,
            rejectedTeachers = rejectedTeachersCount,
            activeSubscriptions = activeSubs,
            trialSubscriptions = trialSubs,
            expiredSubscriptions = expiredSubs,
            expiringSoonSubscriptions = expiringSoonSubs,
            suspendedSubscriptions = suspendedSubs,
            newSubscriptionRequests = pendingTeachersCount,
            pendingPaymentRequestsCount = pendingPayments.size,
            underReviewPaymentRequestsCount = underReviewPayments.size,
            approvedPaymentRequestsCount = approvedPayments.size,
            pendingPaymentRequestsValue = pendingPaymentValue,
            collectedRevenue = collectedRevenue,
            totalStudents = totalStudents,
            revenueSeries = revenueSeries
        )
    }

    private fun buildRevenueSeries(paymentRequests: List<SubscriptionPaymentRequest>): List<RevenuePeriodPoint> {
        if (paymentRequests.isEmpty()) return emptyList()
        val grouped = linkedMapOf<String, MutableList<SubscriptionPaymentRequest>>()
        val zone = ZoneId.systemDefault()
        for (req in paymentRequests) {
            val dt = parseInstantFlexible(req.reviewedAt ?: req.createdAt) ?: continue
            val ld = dt.atZone(zone).toLocalDate()
            val key = "${ld.year}-${ld.monthValue.toString().padStart(2, '0')}"
            grouped.getOrPut(key) { mutableListOf() }.add(req)
        }
        return grouped.entries
            .sortedBy { it.key }
            .takeLast(6)
            .map { (period, items) ->
                val collected = items.filter { it.normalizedStatus == "approved" }.sumOf { it.amount }
                val pending = items.filter { it.normalizedStatus == "pending" || it.normalizedStatus == "under_review" }.sumOf { it.amount }
                val approvedCount = items.count { it.normalizedStatus == "approved" }
                RevenuePeriodPoint(
                    periodLabel = period,
                    collectedAmount = collected,
                    pendingRequestAmount = pending,
                    approvedCount = approvedCount
                )
            }
    }

    fun loadData() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            refreshData()
        }
    }

    fun parseToInstantStart(dateStr: String?, zoneId: ZoneId): Instant? {
        if (dateStr.isNullOrBlank()) return null
        val trimmed = dateStr.trim()
        return try {
            if (trimmed.contains("T")) {
                try {
                    Instant.parse(trimmed)
                } catch (_: Exception) {
                    try {
                        OffsetDateTime.parse(trimmed).toInstant()
                    } catch (_: Exception) {
                        LocalDateTime.parse(trimmed).atZone(zoneId).toInstant()
                    }
                }
            } else {
                LocalDate.parse(trimmed).atStartOfDay(zoneId).toInstant()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun parseToInstantEnd(dateStr: String?, zoneId: ZoneId): Instant? {
        if (dateStr.isNullOrBlank()) return null
        val trimmed = dateStr.trim()
        return try {
            if (trimmed.contains("T")) {
                try {
                    Instant.parse(trimmed)
                } catch (_: Exception) {
                    try {
                        OffsetDateTime.parse(trimmed).toInstant()
                    } catch (_: Exception) {
                        LocalDateTime.parse(trimmed).atZone(zoneId).toInstant()
                    }
                }
            } else {
                LocalDate.parse(trimmed).atTime(LocalTime.MAX).atZone(zoneId).toInstant()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun isSubscriptionActive(
        teacher: Teacher,
        now: Instant = Instant.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        if (teacher.subscription_end_date.isNullOrBlank()) return false
        if (teacher.subscription_status?.equals("suspended", ignoreCase = true) == true) return false
        if (teacher.subscription_status?.equals("cancelled", ignoreCase = true) == true) return false

        val endInstant = parseToInstantEnd(teacher.subscription_end_date, zoneId) ?: return false
        val startInstant = parseToInstantStart(teacher.subscription_start_date, zoneId)
        if (startInstant != null && now.isBefore(startInstant)) {
            return false
        }
        return !now.isAfter(endInstant)
    }

    fun remainingDaysForTeacher(teacher: Teacher, now: Instant = Instant.now(), zoneId: ZoneId = ZoneId.systemDefault()): Long? {
        val endInstant = parseToInstantEnd(teacher.subscription_end_date, zoneId) ?: return null
        val today = now.atZone(zoneId).toLocalDate()
        val endDate = endInstant.atZone(zoneId).toLocalDate()
        return ChronoUnit.DAYS.between(today, endDate)
    }

    fun resolvePlanForTeacher(
        teacher: Teacher,
        subscriptions: List<TeacherSubscription>,
        plans: List<SubscriptionPlan>
    ): SubscriptionPlan? {
        val latestSub = subscriptions
            .filter { it.teacherId == teacher.id }
            .maxByOrNull { it.endDate ?: it.createdAt ?: "" }
        val planId = latestSub?.planId ?: teacher.plan_id ?: teacher.subscription_plan_id
        if (!planId.isNullOrBlank()) {
            plans.find { it.id == planId }?.let { return it }
        }
        val planName = latestSub?.planName
        if (!planName.isNullOrBlank()) {
            return plans.find { it.name.equals(planName, ignoreCase = true) }
        }
        return null
    }

    fun getFilteredTeachers(
        teachers: List<Teacher>,
        searchQuery: String,
        accountStatus: String?,
        subscriptionStatus: String?,
        educationalStage: String?,
        centerName: String?,
        sortBy: String
    ): List<Teacher> {
        return teachers.filter { teacher ->
            val q = searchQuery.trim()
            val matchesSearch = q.isBlank() ||
                teacher.full_name.contains(q, ignoreCase = true) ||
                (teacher.phone_number?.contains(q, ignoreCase = true) == true) ||
                (teacher.email?.contains(q, ignoreCase = true) == true) ||
                (teacher.displayCode?.contains(q, ignoreCase = true) == true) ||
                teacher.id.contains(q, ignoreCase = true)

            val matchesAccount = accountStatus == null || teacher.account_status == accountStatus
            val matchesSub = subscriptionStatus == null || teacher.subscription_status == subscriptionStatus
            val matchesStage = educationalStage == null || teacher.educational_stage == educationalStage
            val matchesCenter = centerName == null || teacher.center_name == centerName

            matchesSearch && matchesAccount && matchesSub && matchesStage && matchesCenter
        }.sortedWith(
            when (sortBy) {
                "الاسم Z-A" -> compareByDescending { it.full_name }
                "تاريخ الانتهاء" -> compareBy { it.subscription_end_date ?: "" }
                "الأحدث تسجيلاً" -> compareByDescending { it.created_at ?: "" }
                else -> compareBy { it.full_name }
            }
        )
    }

    fun getUniqueAccountStatuses(teachers: List<Teacher>): List<String> =
        teachers.mapNotNull { it.account_status }.distinct()

    fun getUniqueSubscriptionStatuses(teachers: List<Teacher>): List<String> =
        teachers.mapNotNull { it.subscription_status }.distinct()

    fun getUniqueEducationalStages(teachers: List<Teacher>): List<String> =
        teachers.mapNotNull { it.educational_stage }.distinct()

    fun getUniqueCenters(teachers: List<Teacher>): List<String> =
        teachers.mapNotNull { it.center_name }.distinct()

    fun isPlanLinkedToSubscriptions(planId: String): Boolean {
        val success = _uiState.value as? DashboardState.Success ?: return false
        return success.subscriptions.any { it.planId == planId } ||
            success.teachers.any { it.plan_id == planId || it.subscription_plan_id == planId }
    }

    suspend fun updateAccountStatus(teacherId: String, status: String, reason: String?) {
        if (_mutationState.value is MutationState.Loading) return
        if (status == "approved" || status == "active") {
            val teacher = (_uiState.value as? DashboardState.Success)?.teachers?.find { it.id == teacherId }
            if (teacher != null && !isSubscriptionActive(teacher)) {
                _mutationState.value = MutationState.Error(
                    "لا يمكن تفعيل حساب المدرس لعدم وجود اشتراك صالح. يرجى تفعيل أو تجديد الاشتراك أولاً."
                )
                return
            }
        }
        performRpcMutation {
            if (status == "approved" || status == "active") {
                repository.reactivateTeacher(teacherId, reason)
            } else {
                repository.suspendTeacher(teacherId, reason)
            }
        }
    }

    suspend fun approvePendingTeacher(teacherId: String, notes: String? = null) {
        if (_mutationState.value is MutationState.Loading) return
        performRpcMutation {
            repository.activateTeacher(teacherId, notes)
        }
    }

    suspend fun activateSubscription(teacherId: String, durationMonths: Int, notes: String? = null) {
        if (_mutationState.value is MutationState.Loading) return
        if (durationMonths <= 0) {
            _mutationState.value = MutationState.Error("مدة الاشتراك يجب أن تكون أكبر من صفر.")
            return
        }
        performRpcMutation {
            repository.approveSubscription(teacherId, durationMonths * 30, notes)
        }
    }

    suspend fun renewSubscription(teacherId: String, durationMonths: Int, notes: String? = null) {
        if (_mutationState.value is MutationState.Loading) return
        if (durationMonths <= 0) {
            _mutationState.value = MutationState.Error("مدة الاشتراك يجب أن تكون أكبر من صفر.")
            return
        }
        performRpcMutation {
            repository.renewSubscription(teacherId, durationMonths * 30, notes)
        }
    }

    suspend fun grantOrRenewWithDays(
        teacherId: String,
        durationDays: Int,
        isRenewal: Boolean,
        plan: SubscriptionPlan? = null,
        notes: String? = null
    ) {
        if (_mutationState.value is MutationState.Loading) {
            Log.w(TAG, "Mutation already in progress, ignoring duplicate subscription operation")
            return
        }
        val effectiveDays = plan?.durationDays?.takeIf { it > 0 } ?: durationDays
        if (effectiveDays <= 0) {
            _mutationState.value = MutationState.Error("مدة الاشتراك يجب أن تكون أكبر من صفر.")
            return
        }
        val combinedNotes = buildList {
            if (plan != null) add("الخطة: ${plan.name} (${plan.price} ${plan.currency})")
            if (!notes.isNullOrBlank()) add(notes.trim())
        }.joinToString(" | ").ifBlank { null }

        performRpcMutation {
            if (isRenewal) {
                repository.renewSubscription(teacherId, effectiveDays, combinedNotes)
            } else {
                repository.approveSubscription(teacherId, effectiveDays, combinedNotes)
            }
        }
    }

    suspend fun suspendSubscription(teacherId: String, reason: String) {
        if (_mutationState.value is MutationState.Loading) return
        performRpcMutation {
            repository.suspendTeacher(teacherId, reason)
        }
    }

    suspend fun rejectRequest(teacherId: String, reason: String) {
        if (_mutationState.value is MutationState.Loading) return
        performRpcMutation {
            repository.rejectRequest(teacherId, reason)
        }
    }

    fun loadTeacherDeletionPreview(teacherId: String) {
        _teacherDeletionPreview.value = null
        _teacherDeletionPreviewError.value = null
        _isLoadingTeacherDeletionPreview.value = true
        viewModelScope.launch {
            try {
                _teacherDeletionPreview.value = repository.previewTeacherDeletion(teacherId)
                    ?: throw IllegalStateException("خدمة معاينة حذف المدرس غير متاحة.")
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _teacherDeletionPreviewError.value = e.message ?: "تعذر تحميل معاينة الحذف."
            } finally {
                _isLoadingTeacherDeletionPreview.value = false
            }
        }
    }

    fun clearTeacherDeletionPreview() {
        _teacherDeletionPreview.value = null
        _teacherDeletionPreviewError.value = null
        _isLoadingTeacherDeletionPreview.value = false
    }
    suspend fun deleteTeacher(teacherId: String) {
        if (_mutationState.value is MutationState.Loading) {
            Log.w(TAG, "Mutation already in progress, ignoring duplicate delete request")
            return
        }
        performRpcMutation {
            repository.deleteTeacher(teacherId)
        }
    }

    suspend fun reviewPaymentRequest(requestId: String, approve: Boolean, notesOrReason: String?) {
        if (_mutationState.value is MutationState.Loading) return
        performRpcMutation {
            repository.reviewPaymentRequest(requestId, approve, notesOrReason)
        }
    }

    private fun findKnownIndependentRequest(requestId: String): IndependentSubscriptionRequest? {
        val fromPayments = (_paymentRequestsState.value as? PaymentRequestsLoadState.Success)
            ?.requests
            ?.find { it.id == requestId }
        if (fromPayments != null) return fromPayments
        return (_uiState.value as? DashboardState.Success)
            ?.independentRequests
            ?.find { it.id == requestId }
    }

    fun submitIndependentRequestReview(
        requestId: String,
        decision: String,
        reviewNote: String? = null
    ): Job? {
        if (_isReviewingPaymentRequest.value ||
            _mutationState.value is MutationState.Loading ||
            reviewPaymentJob?.isActive == true
        ) {
            return null
        }
        val knownRequest = findKnownIndependentRequest(requestId)
        if (knownRequest != null && knownRequest.normalizedStatus != "pending") {
            _mutationState.value = MutationState.Error("تمت مراجعة هذا الطلب مسبقاً ولا يمكن إعادة مراجعته.")
            return null
        }
        val normalizedDecision = decision.trim().lowercase()
        if (normalizedDecision != "approved" && normalizedDecision != "rejected") {
            _mutationState.value = MutationState.Error("قرار المراجعة غير صالح.")
            return null
        }
        _isReviewingPaymentRequest.value = true
        _mutationState.value = MutationState.Loading
        val job = viewModelScope.launch {
            executeIndependentRequestReview(requestId, normalizedDecision, reviewNote)
        }
        reviewPaymentJob = job
        return job
    }

    suspend fun reviewIndependentRequest(
        requestId: String,
        decision: String,
        reviewNote: String? = null
    ) {
        if (_isReviewingPaymentRequest.value || _mutationState.value is MutationState.Loading) {
            return
        }
        val knownRequest = findKnownIndependentRequest(requestId)
        if (knownRequest != null && knownRequest.normalizedStatus != "pending") {
            _mutationState.value = MutationState.Error("تمت مراجعة هذا الطلب مسبقاً ولا يمكن إعادة مراجعته.")
            return
        }
        val normalizedDecision = decision.trim().lowercase()
        if (normalizedDecision != "approved" && normalizedDecision != "rejected") {
            _mutationState.value = MutationState.Error("قرار المراجعة غير صالح.")
            return
        }
        _isReviewingPaymentRequest.value = true
        _mutationState.value = MutationState.Loading
        executeIndependentRequestReview(requestId, normalizedDecision, reviewNote)
    }

    private suspend fun executeIndependentRequestReview(
        requestId: String,
        normalizedDecision: String,
        reviewNote: String?
    ) {
        try {
            val outcome = repository.reviewIndependentSubscriptionRequest(
                requestId = requestId,
                decision = normalizedDecision,
                reviewNote = reviewNote
            )
            if (!outcome.success) {
                _reviewSuccessMessage.value = null
                _mutationState.value = MutationState.Error(
                    outcome.message?.takeIf { it.isNotBlank() }
                        ?: "تعذر إتمام مراجعة الطلب (قد يكون الطلب قد تمت مراجعته مسبقاً)."
                )
                return
            }

            refreshPaymentRequestsOnly()
            _reviewSuccessMessage.value = outcome.message?.takeIf { it.isNotBlank() }
                ?: if (normalizedDecision == "approved") {
                    "تمت الموافقة على طلب الاشتراك وتحديث القائمة بنجاح."
                } else {
                    "تم رفض طلب الاشتراك وتحديث القائمة بنجاح."
                }
            _mutationState.value = MutationState.Success
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            _mutationState.value = MutationState.Error("انتهت المهلة الزمنية أثناء مراجعة الطلب. يرجى إعادة المحاولة.")
        } catch (e: CancellationException) {
            if (_mutationState.value is MutationState.Loading) {
                _mutationState.value = MutationState.Idle
            }
            throw e
        } catch (e: RestException) {
            val msg = when (e.statusCode) {
                401, 403 -> "غير مصرح لك بمراجعة طلبات الاشتراك (HTTP ${e.statusCode})."
                404 -> "دالة المراجعة غير موجودة في الخادم (HTTP 404)."
                else -> "خطأ في الخادم (${e.statusCode}): ${e.error}"
            }
            _mutationState.value = MutationState.Error(msg)
        } catch (e: Exception) {
            _mutationState.value = MutationState.Error(e.message ?: "حدث خطأ أثناء مراجعة الطلب.")
        } finally {
            _isReviewingPaymentRequest.value = false
        }
    }

    suspend fun createSubscriptionPlan(
        name: String,
        description: String?,
        price: Double,
        durationDays: Int,
        maxStudents: Int?,
        isActive: Boolean
    ) {
        if (_mutationState.value is MutationState.Loading) return
        val samplePlan = (_uiState.value as? DashboardState.Success)?.plans?.firstOrNull()
        performRpcMutation {
            repository.createSubscriptionPlan(
                name = name,
                description = description,
                price = price,
                durationDays = durationDays,
                maxStudents = maxStudents,
                isActive = isActive,
                samplePlan = samplePlan
            )
        }
    }

    suspend fun updateSubscriptionPlan(
        plan: SubscriptionPlan,
        name: String,
        description: String?,
        price: Double,
        durationDays: Int,
        maxStudents: Int?,
        isActive: Boolean
    ) {
        if (_mutationState.value is MutationState.Loading) return
        performRpcMutation {
            repository.updateSubscriptionPlan(
                plan = plan,
                name = name,
                description = description,
                price = price,
                durationDays = durationDays,
                maxStudents = maxStudents,
                isActive = isActive
            )
        }
    }

    suspend fun toggleSubscriptionPlanActive(plan: SubscriptionPlan, active: Boolean) {
        if (_mutationState.value is MutationState.Loading) return
        performRpcMutation {
            repository.toggleSubscriptionPlanActive(plan, active)
        }
    }

    suspend fun manageSubscriptionExtended(
        teacherId: String,
        action: String,
        planId: String? = null,
        durationDays: Int = 30,
        reason: String
    ) {
        if (_mutationState.value is MutationState.Loading) return
        if (reason.isBlank()) {
            _mutationState.value = MutationState.Error("يرجى إدخال سبب التعديل على الاشتراك.")
            return
        }
        performRpcMutation {
            repository.manageSubscription(teacherId, action, planId, durationDays, reason)
        }
    }

    suspend fun savePlanExtended(
        plan: SubscriptionPlan?,
        name: String,
        description: String?,
        price: Double,
        durationDays: Int,
        maxStudents: Int?,
        features: List<String>,
        sortOrder: Int,
        isActive: Boolean
    ) {
        if (_mutationState.value is MutationState.Loading) return
        val hasExtendedCols = plan?.featuresColumnKey != null || plan?.sortOrderColumnKey != null
        performRpcMutation {
            if (hasExtendedCols || plan == null) {
                repository.savePlanExtended(plan, name, description, price, durationDays, maxStudents, features, sortOrder, isActive)
            } else {
                repository.updateSubscriptionPlan(plan, name, description, price, durationDays, maxStudents, isActive)
            }
        }
    }

    fun resetMutationState() {
        _reviewSuccessMessage.value = null
        _mutationState.value = MutationState.Idle
    }

    suspend fun logAudit(teacherId: String?, operation: String, details: String, status: String) {
        repository.logAudit(teacherId, operation, details, status)
    }

    private suspend fun performRpcMutation(action: suspend () -> Unit) {
        _mutationState.value = MutationState.Loading
        try {
            action()
            refreshData()
            val currentState = _uiState.value
            if (currentState is DashboardState.Error) {
                _mutationState.value = MutationState.Error("تمت العملية لكن تعذر تحديث القائمة: ${currentState.message}")
            } else {
                _mutationState.value = MutationState.Success
            }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                _mutationState.value = MutationState.Error("انتهت المهلة الزمنية أثناء تنفيذ العملية. يرجى إعادة المحاولة.")
            } else {
                throw e
            }
        } catch (e: Exception) {
            val userFriendlyMessage = when (e) {
                is RestException -> when (e.statusCode) {
                    401, 403 -> "غير مصرح لك بتنفيذ هذه العملية."
                    404 -> "الدالة المطلوبة غير موجودة في الخادم (RPC Not Found)."
                    else -> {
                        val err = e.error
                        if (err.contains("no valid subscription", ignoreCase = true)) {
                            "لا يمكن تفعيل حساب المدرس لعدم وجود اشتراك صالح. يرجى تفعيل أو تجديد الاشتراك أولاً."
                        } else {
                            "خطأ في الخادم (${e.statusCode}): $err"
                        }
                    }
                }
                else -> {
                    val msg = e.message ?: "حدث خطأ أثناء تنفيذ العملية."
                    if (msg.contains("no valid subscription", ignoreCase = true)) {
                        "لا يمكن تفعيل حساب المدرس لعدم وجود اشتراك صالح. يرجى تفعيل أو تجديد الاشتراك أولاً."
                    } else {
                        msg
                    }
                }
            }
            _mutationState.value = MutationState.Error(userFriendlyMessage)
        }
    }

    suspend fun performClientMutationWithAudit(
        operation: String,
        teacherId: String?,
        details: String,
        action: suspend () -> Unit
    ) {
        _mutationState.value = MutationState.Loading
        try {
            action()
            refreshData()
            val currentState = _uiState.value
            if (currentState is DashboardState.Error) {
                _mutationState.value = MutationState.Error("تمت العملية لكن تعذر تحديث القائمة: ${currentState.message}")
            } else {
                _mutationState.value = MutationState.Success
                repository.logAudit(teacherId, operation, details, "Success")
            }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                _mutationState.value = MutationState.Error("انتهت المهلة الزمنية أثناء تنفيذ العملية. يرجى إعادة المحاولة.")
            } else {
                throw e
            }
        } catch (e: Exception) {
            val userFriendlyMessage = when (e) {
                is RestException -> when (e.statusCode) {
                    401, 403 -> "غير مصرح لك بتنفيذ هذه العملية."
                    404 -> "الدالة المطلوبة غير موجودة في الخادم (RPC Not Found)."
                    else -> "خطأ في الخادم (${e.statusCode}): ${e.error}"
                }
                else -> e.message ?: "حدث خطأ أثناء تنفيذ العملية."
            }
            _mutationState.value = MutationState.Error(userFriendlyMessage)
        }
    }
}

sealed class DashboardState {
    object Loading : DashboardState()
    data class Success(
        val teachers: List<Teacher>,
        val studentCounts: Map<String, Int>,
        val totalStudents: Int,
        val partialWarning: String? = null,
        val sectionWarnings: List<String> = emptyList(),
        val plans: List<SubscriptionPlan> = emptyList(),
        val subscriptions: List<TeacherSubscription> = emptyList(),
        val paymentRequests: List<SubscriptionPaymentRequest> = emptyList(),
        val independentRequests: List<IndependentSubscriptionRequest> = emptyList(),
        val stats: AdminDashboardStats = AdminDashboardStats(),
        val adminAccountInfo: AdminAccountInfo = AdminAccountInfo(),
        val extendedStats: ExtendedDashboardStats = ExtendedDashboardStats()
    ) : DashboardState()
    data class Error(val message: String) : DashboardState()
}

sealed class MutationState {
    object Idle : MutationState()
    object Loading : MutationState()
    object Success : MutationState()
    data class Error(val message: String) : MutationState()
}

sealed class AuditLogsState {
    object Loading : AuditLogsState()
    data class Success(val logs: List<AuditLog>) : AuditLogsState()
    data class Error(val message: String) : AuditLogsState()
}

enum class PaymentLoadErrorKind {
    UNAUTHORIZED,
    NOT_FOUND,
    TIMEOUT_OR_NETWORK,
    UNEXPECTED
}

sealed class PaymentRequestsLoadState {
    object Idle : PaymentRequestsLoadState()
    object Loading : PaymentRequestsLoadState()
    data class Success(val requests: List<IndependentSubscriptionRequest>) : PaymentRequestsLoadState()
    data class Error(
        val kind: PaymentLoadErrorKind,
        val message: String,
        val statusCode: Int? = null,
        val diagnosticCode: String? = null
    ) : PaymentRequestsLoadState() {
        val diagnosticLabel: String?
            get() = listOfNotNull(
                statusCode?.let { "HTTP $it" },
                diagnosticCode
            ).joinToString(" • ").ifBlank { null }
    }
}
