package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AdminInboxNotification
import com.example.data.MadarAccount
import com.example.data.MadarAccountDetails
import com.example.data.MadarAccountsResult
import com.example.data.AdminPermission
import com.example.data.AdminPrincipal
import com.example.data.AdminRbacPolicy
import com.example.data.AdminRole
import com.example.data.AdminUser
import com.example.data.BroadcastTargetScope
import com.example.data.ConnectionErrorRecord
import com.example.data.GeneratedReportTable
import com.example.data.ReportCategory
import com.example.data.ReportTimeRange
import com.example.data.Student
import com.example.data.StudentsOverview
import com.example.data.SupportTicket
import com.example.data.SupportTicketReply
import com.example.data.SupportTicketStatus
import com.example.data.SystemHealthSnapshot
import com.example.data.SystemSettingItem
import com.example.data.Teacher
import com.example.data.TeacherBroadcastLogItem
import com.example.data.TeacherBroadcastResult
import com.example.repository.AdminRepository
import com.example.repository.IAdminRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

class AdminOperationsViewModel(
    private val repository: IAdminRepository = AdminRepository()
) : ViewModel() {

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy = _isBusy.asStateFlow()

    // Students Control Center
    private val _allStudents = MutableStateFlow<List<Student>>(emptyList())
    val allStudents = _allStudents.asStateFlow()

    private val _studentsOverview = MutableStateFlow(StudentsOverview())
    val studentsOverview = _studentsOverview.asStateFlow()

    // Notifications Inbox & Broadcast
    private val _inboxNotifications = MutableStateFlow<List<AdminInboxNotification>>(emptyList())
    val inboxNotifications = _inboxNotifications.asStateFlow()

    private val _broadcastHistory = MutableStateFlow<List<TeacherBroadcastLogItem>>(emptyList())
    val broadcastHistory = _broadcastHistory.asStateFlow()

    private val _lastBroadcastResult = MutableStateFlow<TeacherBroadcastResult?>(null)
    val lastBroadcastResult = _lastBroadcastResult.asStateFlow()

    // RBAC Admins
    private val _adminUsers = MutableStateFlow<List<AdminUser>>(emptyList())
    val adminUsers = _adminUsers.asStateFlow()

    // Support Tickets
    private val _supportTickets = MutableStateFlow<List<SupportTicket>>(emptyList())
    val supportTickets = _supportTickets.asStateFlow()

    private val _selectedTicketReplies = MutableStateFlow<List<SupportTicketReply>>(emptyList())
    val selectedTicketReplies = _selectedTicketReplies.asStateFlow()

    // System Settings
    private val _systemSettings = MutableStateFlow<List<SystemSettingItem>>(emptyList())
    val systemSettings = _systemSettings.asStateFlow()

    // System Health
    private val _systemHealth = MutableStateFlow(SystemHealthSnapshot())
    val systemHealth = _systemHealth.asStateFlow()

    // Reports
    private val _currentReport = MutableStateFlow<GeneratedReportTable?>(null)
    val currentReport = _currentReport.asStateFlow()

    // Unified Madar account directory.
    private val _madarAccounts = MutableStateFlow(MadarAccountsResult())
    val madarAccounts = _madarAccounts.asStateFlow()
    private val _madarAccountDetails = MutableStateFlow<MadarAccountDetails?>(null)
    val madarAccountDetails = _madarAccountDetails.asStateFlow()
    private val _isLoadingMadarAccountDetails = MutableStateFlow(false)
    val isLoadingMadarAccountDetails = _isLoadingMadarAccountDetails.asStateFlow()
    private var accountTypeFilter: String = "all"
    private var accountStatusFilter: String = "all"
    private var accountSearchFilter: String = ""

    // Historical Reviewed Payments (loaded strictly on-demand in Payments tab)
    private val _historicalPayments = MutableStateFlow<List<com.example.data.SubscriptionPaymentRequest>>(emptyList())
    val historicalPayments = _historicalPayments.asStateFlow()

    fun loadHistoricalPayments() {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                _historicalPayments.value = repository.getPaymentRequests()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحميل سجل طلبات الدفع التاريخي."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }


    fun changeSecretaryTeacherLinkStatus(
        principal: AdminPrincipal,
        secretaryUserId: String,
        ownerTeacherId: String,
        newStatus: String,
        reason: String
    ) {
        if (!principal.has(AdminPermission.SYSTEM_ACCOUNTS_WRITE)) {
            _statusMessage.value = "لا تملك صلاحية تعديل ارتباطات السكرتارية."
            return
        }
        if (reason.trim().length < 4) {
            _statusMessage.value = "اكتب سبباً واضحاً للإجراء."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.setSecretaryTeacherLinkStatus(secretaryUserId, ownerTeacherId, newStatus, reason.trim())
                _statusMessage.value = if (newStatus == "revoked") {
                    "تم إيقاف ارتباط السكرتير بهذا المدرس فقط."
                } else {
                    "تمت إعادة تفعيل ارتباط السكرتير بهذا المدرس."
                }
                _madarAccountDetails.value = repository.getMadarAccountDetails("secretary", secretaryUserId)
                _madarAccounts.value = repository.getMadarAccounts(
                    accountType = accountTypeFilter, status = accountStatusFilter,
                    search = accountSearchFilter, limit = 100, offset = 0
                )
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحديث ارتباط السكرتارية."
            } finally {
                _isBusy.value = false
            }
        }
    }
    fun loadMadarAccountDetails(principal: AdminPrincipal, account: MadarAccount) {
        if (!principal.has(AdminPermission.SYSTEM_ACCOUNTS_READ)) {
            _statusMessage.value = "لا تملك صلاحية عرض تفاصيل الحساب."
            return
        }
        if (!account.canBeManagedHere) {
            _statusMessage.value = "افتح ملف المدرس لعرض تفاصيله وإجراءاته."
            return
        }
        _madarAccountDetails.value = null
        viewModelScope.launch {
            _isLoadingMadarAccountDetails.value = true
            try {
                _madarAccountDetails.value = repository.getMadarAccountDetails(account.type.key, account.id)
                    ?: throw IllegalStateException("خدمة تفاصيل الحساب غير متاحة.")
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحميل تفاصيل الحساب."
            } finally {
                _isLoadingMadarAccountDetails.value = false
            }
        }
    }

    fun clearMadarAccountDetails() {
        _madarAccountDetails.value = null
    }

    fun loadMadarAccounts(
        principal: AdminPrincipal,
        accountType: String = "all",
        status: String = "all",
        search: String = "",
        append: Boolean = false
    ) {
        if (!principal.has(AdminPermission.SYSTEM_ACCOUNTS_READ)) {
            _statusMessage.value = "لا تملك صلاحية عرض حسابات مدار."
            return
        }
        if (!append) {
            accountTypeFilter = accountType
            accountStatusFilter = status
            accountSearchFilter = search.trim()
        }
        val requestedType = if (append) accountTypeFilter else accountType
        val requestedStatus = if (append) accountStatusFilter else status
        val requestedSearch = if (append) accountSearchFilter else search.trim()
        val requestedOffset = if (append) _madarAccounts.value.accounts.size else 0
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val page = repository.getMadarAccounts(
                    accountType = requestedType,
                    status = requestedStatus,
                    search = requestedSearch,
                    limit = 100,
                    offset = requestedOffset
                )
                _madarAccounts.value = if (append) {
                    _madarAccounts.value.copy(
                        accounts = _madarAccounts.value.accounts + page.accounts,
                        summary = page.summary,
                        filteredCount = page.filteredCount
                    )
                } else page
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحميل حسابات مدار."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun loadMoreMadarAccounts(principal: AdminPrincipal) {
        loadMadarAccounts(principal = principal, append = true)
    }

    fun changeMadarAccountStatus(
        principal: AdminPrincipal,
        account: MadarAccount,
        newStatus: String,
        reason: String
    ) {
        if (!principal.has(AdminPermission.SYSTEM_ACCOUNTS_WRITE)) {
            _statusMessage.value = "لا تملك صلاحية إيقاف أو إعادة تفعيل هذا الحساب."
            return
        }
        if (reason.trim().length < 4) {
            _statusMessage.value = "اكتب سببًا واضحًا للإجراء."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.setMadarAccountStatus(
                    accountType = account.type.key,
                    accountId = account.id,
                    newStatus = newStatus,
                    reason = reason.trim()
                )
                _statusMessage.value = "تم تحديث حالة ${account.type.labelAr} بنجاح."
                _madarAccounts.value = repository.getMadarAccounts(
                    accountType = accountTypeFilter,
                    status = accountStatusFilter,
                    search = accountSearchFilter,
                    limit = 100,
                    offset = 0
                )
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "فشل تحديث حالة الحساب."
            } finally {
                _isBusy.value = false
            }
        }
    }


    fun loadStudentsOverview(dashState: DashboardState.Success) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val rawStudents = repository.getAllStudentsIncludingDeleted()
                _allStudents.value = rawStudents
                _studentsOverview.value = AdminAnalyticsHelper.buildStudentsOverview(
                    allStudents = rawStudents,
                    teachers = dashState.teachers,
                    plans = dashState.plans
                )
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحميل بيانات الطلاب."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun logStudentPiiReveal(student: Student, principal: AdminPrincipal) {
        if (!principal.has(AdminPermission.STUDENTS_PII_READ)) {
            _statusMessage.value = "لا تملك صلاحية كشف البيانات الحساسة للطلاب."
            return
        }
        viewModelScope.launch {
            repository.logAudit(
                teacherId = student.teacher_id,
                operation = "VIEW_STUDENT_PII",
                details = "كشف تفاصيل الطالب ${student.full_name ?: student.id} بواسطة ${principal.email}",
                status = "SUCCESS"
            )
        }
    }

    fun loadNotificationsCenter() {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                _inboxNotifications.value = repository.getAdminNotifications()
                _broadcastHistory.value = repository.getTeacherBroadcastHistory()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحميل مركز الإشعارات."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun markNotificationRead(notificationId: String?, markAll: Boolean) {
        viewModelScope.launch {
            try {
                repository.markAdminNotificationRead(notificationId, markAll)
                _inboxNotifications.value = _inboxNotifications.value.map {
                    if (markAll || it.id == notificationId) it.copy(isRead = true) else it
                }
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحديث حالة القراءة."
            }
        }
    }

    fun estimateBroadcastRecipients(
        scope: BroadcastTargetScope,
        selectedTeacherId: String?,
        selectedPlanId: String?,
        selectedStatus: String?,
        teachers: List<Teacher>
    ): Int {
        return when (scope) {
            BroadcastTargetScope.ALL -> teachers.size
            BroadcastTargetScope.TEACHER -> if (selectedTeacherId.isNullOrBlank()) 0 else teachers.count { it.id == selectedTeacherId }
            BroadcastTargetScope.PLAN -> if (selectedPlanId.isNullOrBlank()) 0 else teachers.count { (it.plan_id ?: it.subscription_plan_id) == selectedPlanId }
            BroadcastTargetScope.STATUS -> if (selectedStatus.isNullOrBlank()) 0 else teachers.count {
                it.account_status.equals(selectedStatus, ignoreCase = true) ||
                    it.subscription_status.equals(selectedStatus, ignoreCase = true)
            }
        }
    }

    fun sendBroadcast(
        principal: AdminPrincipal,
        scope: BroadcastTargetScope,
        filterMap: Map<String, String>,
        title: String,
        body: String
    ) {
        if (!principal.has(AdminPermission.NOTIFICATIONS_SEND)) {
            _statusMessage.value = "لا تملك صلاحية إرسال إشعارات للمدرسين."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = repository.sendTeacherBroadcast(scope.key, filterMap, title, body)
                _lastBroadcastResult.value = res
                _statusMessage.value = res.message ?: "تم إرسال الإشعار."
                _broadcastHistory.value = repository.getTeacherBroadcastHistory()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "فشل إرسال الإشعار."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun loadAdminUsers(principal: AdminPrincipal) {
        if (!principal.hasAny(AdminPermission.ADMINS_MANAGE, AdminPermission.AUDIT_READ)) {
            _statusMessage.value = "لا تملك صلاحية عرض المشرفين."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                _adminUsers.value = repository.getAdminUsers()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحميل قائمة المشرفين."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun saveAdminUser(
        actor: AdminPrincipal,
        targetExisting: AdminUser?,
        userId: String,
        email: String,
        fullName: String?,
        newRole: AdminRole,
        permissions: List<String>,
        isActive: Boolean,
        reason: String?
    ) {
        val validation = AdminRbacPolicy.validateAdminMutation(
            actor = actor,
            targetAdmin = targetExisting,
            newRole = newRole,
            newIsActive = isActive,
            allAdmins = _adminUsers.value
        )
        if (!validation.allowed) {
            _statusMessage.value = validation.reason
            return
        }
        if (userId.isBlank() || email.isBlank()) {
            _statusMessage.value = "معرّف المستخدم والبريد الإلكتروني مطلوبان."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.upsertAdminUser(
                    userId = userId,
                    email = email,
                    fullName = fullName,
                    role = newRole.key,
                    permissions = permissions,
                    isActive = isActive,
                    reason = reason
                )
                _adminUsers.value = repository.getAdminUsers()
                _statusMessage.value = "تم حفظ صلاحيات المشرف بنجاح."
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر حفظ بيانات المشرف."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun loadSupportTickets() {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                _supportTickets.value = repository.getSupportTickets()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحميل تذاكر الدعم."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun loadTicketReplies(ticketId: String) {
        viewModelScope.launch {
            try {
                _selectedTicketReplies.value = repository.getSupportTicketReplies(ticketId)
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحميل الردود."
            }
        }
    }

    fun replyToTicket(principal: AdminPrincipal, ticketId: String, message: String, attachmentUrl: String?) {
        if (!principal.has(AdminPermission.SUPPORT_WRITE)) {
            _statusMessage.value = "لا تملك صلاحية الرد على تذاكر الدعم."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.replyToSupportTicket(ticketId, message, attachmentUrl)
                _selectedTicketReplies.value = repository.getSupportTicketReplies(ticketId)
                _supportTickets.value = repository.getSupportTickets()
                _statusMessage.value = "تم إرسال الرد وحفظه في السجل."
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر إرسال الرد."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun updateTicketStatus(
        principal: AdminPrincipal,
        ticketId: String,
        status: SupportTicketStatus,
        assignedAdminId: String?,
        reason: String?
    ) {
        if (!principal.has(AdminPermission.SUPPORT_WRITE)) {
            _statusMessage.value = "لا تملك صلاحية تحديث حالة التذكرة."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.updateSupportTicketStatus(ticketId, status.key, assignedAdminId, reason)
                _supportTickets.value = repository.getSupportTickets()
                _statusMessage.value = "تم تحديث حالة التذكرة إلى ${status.labelAr}."
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحديث حالة التذكرة."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun loadSystemSettings() {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                _systemSettings.value = repository.getSystemSettings()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر تحميل إعدادات النظام."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun saveSystemSetting(
        principal: AdminPrincipal,
        key: String,
        category: String,
        value: JsonElement,
        reason: String
    ) {
        if (!principal.has(AdminPermission.SETTINGS_MANAGE) || principal.role != AdminRole.SUPER_ADMIN) {
            _statusMessage.value = "تعديل إعدادات النظام متاح للمدير العام (Super Admin) فقط."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            try {
                repository.updateSystemSetting(key, category, value, reason)
                _systemSettings.value = repository.getSystemSettings()
                _statusMessage.value = "تم حفظ الإعداد وتوثيقه في سجل التدقيق."
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر حفظ الإعداد."
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun generateReport(
        principal: AdminPrincipal,
        category: ReportCategory,
        range: ReportTimeRange,
        dashState: DashboardState.Success
    ) {
        if (!principal.has(AdminPermission.REPORTS_VIEW)) {
            _statusMessage.value = "لا تملك صلاحية عرض التقارير."
            return
        }
        if (category.isFinancial && !principal.hasAny(AdminPermission.REVENUE_READ, AdminPermission.REPORTS_VIEW)) {
            _statusMessage.value = "لا تملك صلاحية التقارير المالية."
            return
        }
        viewModelScope.launch {
            val allStudents = try {
                if (_allStudents.value.isNotEmpty()) _allStudents.value
                else repository.getAllStudentsIncludingDeleted().also { _allStudents.value = it }
            } catch (_: Exception) {
                emptyList()
            }
            _currentReport.value = AdminAnalyticsHelper.generateReport(
                category = category,
                range = range,
                teachers = dashState.teachers,
                students = allStudents,
                plans = dashState.plans,
                independentRequests = dashState.independentRequests
            )
        }
    }

    fun logReportExport(principal: AdminPrincipal, category: ReportCategory, format: String) {
        viewModelScope.launch {
            repository.logAudit(
                teacherId = null,
                operation = "EXPORT_REPORT",
                details = "تصدير ${category.titleAr} بصيغة $format بواسطة ${principal.email}",
                status = "SUCCESS"
            )
        }
    }

    fun checkSystemHealth(
        recentErrors: List<ConnectionErrorRecord>,
        lastSyncLabel: String,
        fcmRegistered: Boolean
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                _systemHealth.value = repository.probeSystemHealth(recentErrors, lastSyncLabel, fcmRegistered)
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "تعذر فحص حالة النظام."
            } finally {
                _isBusy.value = false
            }
        }
    }
}
