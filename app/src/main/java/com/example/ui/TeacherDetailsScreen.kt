package com.example.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.SubscriptionPlan
import com.example.data.Teacher
import com.example.data.formatArabicDateShort
import com.example.data.formatCurrencyEgp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeacherDetailsScreen(
    teacher: Teacher,
    studentCount: Int,
    isActive: Boolean,
    viewModel: DashboardViewModel? = null,
    onBack: () -> Unit = {}
) {
    var showActivateDialog by remember { mutableStateOf(false) }
    var showRenewDialog by remember { mutableStateOf(false) }
    var showSuspendDialog by remember { mutableStateOf(false) }
    var showApprovePendingDialog by remember { mutableStateOf(false) }
    var showAccountActionDialog by remember { mutableStateOf<String?>(null) }
    var showSubscriptionRequiredDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var deleteConfirmationText by remember { mutableStateOf("") }
    var isDeletingTeacher by remember { mutableStateOf(false) }
    var showRejectDialog by remember { mutableStateOf(false) }
    var rejectReason by remember { mutableStateOf("") }
    var selectedPlan by remember { mutableStateOf<SubscriptionPlan?>(null) }
    var customDaysText by remember { mutableStateOf("30") }
    var showChangePlanDialog by remember { mutableStateOf(false) }
    var changePlanReason by remember { mutableStateOf("") }
    var suspendReasonInput by remember { mutableStateOf("") }

    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val mutationState = viewModel?.mutationState?.collectAsState()?.value
    val dashboardState = viewModel?.uiState?.collectAsState()?.value as? DashboardState.Success
    val auditLogsState = viewModel?.auditLogsState?.collectAsState()?.value
    val deletionPreview = viewModel?.teacherDeletionPreview?.collectAsState()?.value
    val isLoadingDeletionPreview = viewModel?.isLoadingTeacherDeletionPreview?.collectAsState()?.value ?: false
    val deletionPreviewError = viewModel?.teacherDeletionPreviewError?.collectAsState()?.value

    LaunchedEffect(teacher.id) {
        viewModel?.loadAuditLogs()
    }

    LaunchedEffect(mutationState) {
        when (mutationState) {
            is MutationState.Success -> {
                if (isDeletingTeacher) {
                    isDeletingTeacher = false
                    showDeleteDialog = false
                    viewModel?.resetMutationState()
                    onBack()
                } else {
                    snackbarHostState.showSnackbar("تم تنفيذ العملية وتحديث البيانات بنجاح")
                    viewModel?.resetMutationState()
                    viewModel?.loadAuditLogs()
                }
            }
            is MutationState.Error -> {
                isDeletingTeacher = false
                showDeleteDialog = false
                snackbarHostState.showSnackbar(mutationState.message)
                viewModel?.resetMutationState()
            }
            else -> {}
        }
    }

    val plans = dashboardState?.plans.orEmpty()
    val teacherSubscriptions = remember(dashboardState?.subscriptions, teacher.id) {
        dashboardState?.subscriptions?.filter { it.teacherId == teacher.id }.orEmpty()
    }
    val teacherPaymentRequests = remember(dashboardState?.independentRequests, teacher.id) {
        dashboardState?.independentRequests?.filter { it.teacherId == teacher.id }.orEmpty()
    }
    val resolvedPlan = remember(teacher, teacherSubscriptions, plans) {
        viewModel?.resolvePlanForTeacher(teacher, teacherSubscriptions, plans)
    }
    val remainingDays = remember(teacher) {
        viewModel?.remainingDaysForTeacher(teacher)
    }
    val teacherAuditLogs = remember(auditLogsState, teacher.id) {
        (auditLogsState as? AuditLogsState.Success)?.logs?.filter {
            it.target_teacher_id == teacher.id || it.teacherIdFromDetails == teacher.id
        }.orEmpty().take(10)
    }

    val normStatus = teacher.account_status?.trim()?.lowercase()
    val isAccountActive = normStatus == "approved" || normStatus == "active" || normStatus == "مفعل" || normStatus == "نشط"
    val isPendingAccount = normStatus == null || normStatus in setOf("pending", "new", "submitted", "معلق", "قيد_المراجعة", "تحت_المراجعة")
    val isRejectedAccount = normStatus == "rejected" || normStatus == "مرفوض"
    val isBusy = mutationState is MutationState.Loading || isDeletingTeacher
    val principal = dashboardState?.adminAccountInfo?.principal
    val canWriteTeacher = principal?.has(AdminPermission.TEACHERS_WRITE) ?: true
    val canDeleteTeacher = principal?.has(AdminPermission.TEACHERS_DELETE) ?: true
    val canWriteSubscription = principal?.has(AdminPermission.SUBSCRIPTIONS_WRITE) ?: true

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(teacher.full_name, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "الرجوع")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Teacher Profile Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = CardDefaults.outlinedCardBorder()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("ملف المدرس", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AccountStatusBadge(teacher.account_status)
                            SubscriptionStatusBadge(teacher.subscription_status, isActive)
                        }
                    }
                    HorizontalDivider()
                    teacher.displayCode?.let { InfoRow("كود المدرس", it) }
                    InfoRow("رقم الهاتف", teacher.phone_number)
                    InfoRow("البريد الإلكتروني", teacher.email)
                    InfoRow("المادة", teacher.subject)
                    InfoRow("المرحلة الدراسية", teacher.educational_stage)
                    InfoRow("المركز / السنتر", teacher.center_name)
                    InfoRow("تاريخ التسجيل", formatArabicDateShort(teacher.created_at))
                    InfoRow("عدد الطلاب", studentCount.toString())
                    InfoRow("حالة الحساب", teacher.account_status ?: "غير محدد")
                    InfoRow("توثيق البريد", when (teacher.email_verified) { true -> "موثق"; false -> "غير موثق"; null -> "غير متوفر" })
                    teacher.last_active_at?.let { InfoRow("آخر نشاط", formatArabicDateShort(it)) }
                    teacher.device_platform?.let { InfoRow("المنصة / الجهاز", it) }
                    resolvedPlan?.let {
                        InfoRow("الخطة الحالية", "${it.name} (${formatCurrencyEgp(it.price, it.currency)})")
                    }
                    InfoRow("حالة الاشتراك", if (isActive) "نشط" else (teacher.subscription_status ?: "غير نشط"))
                    teacher.subscription_start_date?.let { InfoRow("تاريخ البدء", formatArabicDateShort(it)) }
                    teacher.subscription_end_date?.let { InfoRow("تاريخ الانتهاء", formatArabicDateShort(it)) }
                    if (remainingDays != null) {
                        InfoRow(
                            "الأيام المتبقية",
                            if (remainingDays >= 0) "$remainingDays يوم" else "منتهي منذ ${-remainingDays} يوم"
                        )
                    }
                }
            }

            // Account Management Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = CardDefaults.outlinedCardBorder()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("إدارة حساب المدرس", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                    val accountStatusDesc = when {
                        isAccountActive -> "الحساب مفعل حالياً ويمكن للمدرس استخدام منصة MIDAR."
                        isRejectedAccount -> "طلب تسجيل هذا المدرس مرفوض حالياً."
                        normStatus == "suspended" || normStatus == "موقوف" -> "حساب المدرس موقوف حالياً."
                        else -> "طلب تسجيل المدرس قيد المراجعة (Pending)."
                    }
                    Text(
                        text = accountStatusDesc,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (!isAccountActive && !isActive && !isPendingAccount) {
                        Text(
                            text = "ملاحظة: لإعادة تفعيل حساب موقوف، يلزم وجود اشتراك سارٍ أولاً من قسم «إدارة الاشتراك».",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        when {
                            isAccountActive -> {
                                Button(
                                    onClick = { showAccountActionDialog = "suspended" },
                                    enabled = !isBusy && canWriteTeacher,
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier.weight(1f).testTag("suspend_teacher_button")
                                ) {
                                    Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("تعليق الحساب")
                                }
                            }
                            isPendingAccount -> {
                                Button(
                                    onClick = { showApprovePendingDialog = true },
                                    enabled = !isBusy && canWriteTeacher,
                                    modifier = Modifier.weight(1f).testTag("approve_pending_button")
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("اعتماد")
                                }
                                OutlinedButton(
                                    onClick = { showRejectDialog = true },
                                    enabled = !isBusy && canWriteTeacher,
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                    modifier = Modifier.weight(1f).testTag("reject_pending_button")
                                ) {
                                    Text("رفض الطلب")
                                }
                            }
                            else -> {
                                Button(
                                    onClick = {
                                        if (isActive) {
                                            showAccountActionDialog = "approved"
                                        } else {
                                            showSubscriptionRequiredDialog = true
                                        }
                                    },
                                    enabled = !isBusy && canWriteTeacher,
                                    modifier = Modifier.weight(1f).testTag("reactivate_teacher_button")
                                ) {
                                    Text("تفعيل الحساب")
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = {
                deleteConfirmationText = ""
                showDeleteDialog = true
                viewModel?.loadTeacherDeletionPreview(teacher.id)
            },
                            enabled = !isBusy && canDeleteTeacher,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.weight(1f).testTag("delete_teacher_button")
                        ) {
                            Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("حذف")
                        }
                    }
                }
            }

            // Subscription Management Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = CardDefaults.outlinedCardBorder()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("إدارة الاشتراك", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }

                    if (plans.isNotEmpty()) {
                        Text(
                            text = "اختر خطة الاشتراك (اختياري لحساب المدة تلقائياً):",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = selectedPlan == null,
                                onClick = { selectedPlan = null },
                                label = { Text("مدة مخصصة") }
                            )
                            plans.filter { it.isActive }.forEach { plan ->
                                FilterChip(
                                    selected = selectedPlan?.id == plan.id,
                                    onClick = {
                                        selectedPlan = plan
                                        customDaysText = plan.durationDays.toString()
                                    },
                                    label = { Text("${plan.name} (${plan.durationDays}ي)") }
                                )
                            }
                        }
                    }

                    if (selectedPlan == null) {
                        OutlinedTextField(
                            value = customDaysText,
                            onValueChange = { input -> customDaysText = input.filter { it.isDigit() } },
                            label = { Text("المدة بالأيام") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            text = "الخطة المختارة: ${selectedPlan!!.name} • ${selectedPlan!!.durationDays} يوم • ${formatCurrencyEgp(selectedPlan!!.price, selectedPlan!!.currency)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (isBusy) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = { showActivateDialog = true },
                                enabled = canWriteSubscription,
                                modifier = Modifier.weight(1f).testTag("grant_subscription_button")
                            ) {
                                Text("منح / تفعيل")
                            }
                            Button(
                                onClick = { showRenewDialog = true },
                                enabled = canWriteSubscription,
                                modifier = Modifier.weight(1f).testTag("renew_subscription_button")
                            ) {
                                Text("تجديد / تمديد")
                            }
                            OutlinedButton(
                                onClick = { showSuspendDialog = true },
                                enabled = canWriteSubscription,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("إيقاف")
                            }
                        }
                        if (plans.isNotEmpty() && selectedPlan != null) {
                            OutlinedButton(
                                onClick = { showChangePlanDialog = true },
                                enabled = canWriteSubscription,
                                modifier = Modifier.fillMaxWidth().testTag("change_plan_button")
                            ) {
                                Text("تغيير الباقة إلى «${selectedPlan!!.name}» مع توثيق السبب")
                            }
                        }
                    }
                }
            }

            // Teacher Subscription History Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = CardDefaults.outlinedCardBorder()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("سجل الاشتراكات (${teacherSubscriptions.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (teacherSubscriptions.isEmpty()) {
                        Text(
                            text = "لا توجد سجلات تفصيلية في جدول الاشتراكات لهذا المدرس.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        teacherSubscriptions.forEach { sub ->
                            HorizontalDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = sub.planName ?: "اشتراك (${sub.durationDays ?: 30} يوم)",
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        text = "${formatArabicDateShort(sub.startDate)} → ${formatArabicDateShort(sub.endDate)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    text = sub.normalizedStatus(),
                                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Teacher Payment Requests Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = CardDefaults.outlinedCardBorder()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("طلبات الدفع المرتبطة (${teacherPaymentRequests.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (teacherPaymentRequests.isEmpty()) {
                        Text(
                            text = "لا توجد طلبات دفع مسجلة لهذا المدرس.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        teacherPaymentRequests.forEach { req ->
                            HorizontalDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val amountLabel = if (req.isFreePlan) "مجانية" else formatCurrencyEgp(req.amount)
                                val methodLabel = formatPaymentMethodArabic(req.paymentMethod, req.isFreePlan)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${req.planName ?: "باقة اشتراك"} • $amountLabel",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "التاريخ: ${formatArabicDateShort(req.createdAt)} • $methodLabel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                PaymentStatusBadge(req.normalizedStatus)
                            }
                        }
                    }
                }
            }

            // Teacher Audit Logs Card
            if (teacherAuditLogs.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = CardDefaults.outlinedCardBorder()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("آخر العمليات الإدارية على الحساب", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        teacherAuditLogs.forEach { log ->
                            HorizontalDivider()
                            Text(log.actionLabelArabic, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(log.summaryText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(formatArabicDateShort(log.created_at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        val effectiveDays = selectedPlan?.durationDays ?: customDaysText.toIntOrNull() ?: 30

        if (showApprovePendingDialog) {
            SubscriptionConfirmDialog(
                title = "اعتماد حساب مدرس Pending",
                message = "هل أنت متأكد من اعتماد وتفعيل طلب المدرس ${teacher.full_name}؟",
                confirmText = "اعتماد الحساب",
                onConfirm = {
                    showApprovePendingDialog = false
                    viewModel?.let { vm ->
                        coroutineScope.launch { vm.approvePendingTeacher(teacher.id, "اعتماد من لوحة MIDAR Admin") }
                    }
                },
                onDismiss = { showApprovePendingDialog = false }
            )
        }

        if (showActivateDialog) {
            SubscriptionConfirmDialog(
                title = "منح / تفعيل الاشتراك",
                message = "هل أنت متأكد من منح اشتراك للمدرس ${teacher.full_name} لمدة $effectiveDays يوم" +
                    (selectedPlan?.let { " وفق خطة «${it.name}»" } ?: "") + "؟",
                confirmText = "تفعيل الاشتراك",
                onConfirm = {
                    showActivateDialog = false
                    viewModel?.let { vm ->
                        coroutineScope.launch {
                            vm.grantOrRenewWithDays(
                                teacherId = teacher.id,
                                durationDays = effectiveDays,
                                isRenewal = false,
                                plan = selectedPlan,
                                notes = null
                            )
                        }
                    }
                },
                onDismiss = { showActivateDialog = false }
            )
        }

        if (showRenewDialog) {
            SubscriptionConfirmDialog(
                title = "تجديد / تمديد الاشتراك",
                message = "هل أنت متأكد من تجديد اشتراك المدرس ${teacher.full_name} لمدة $effectiveDays يوم إضافية؟",
                confirmText = "تأكيد التجديد",
                onConfirm = {
                    showRenewDialog = false
                    viewModel?.let { vm ->
                        coroutineScope.launch {
                            vm.grantOrRenewWithDays(
                                teacherId = teacher.id,
                                durationDays = effectiveDays,
                                isRenewal = true,
                                plan = selectedPlan,
                                notes = null
                            )
                        }
                    }
                },
                onDismiss = { showRenewDialog = false }
            )
        }

        if (showSuspendDialog) {
            AlertDialog(
                onDismissRequest = { showSuspendDialog = false },
                title = { Text("تعليق حساب واشتراك المدرس") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("هذه العملية ستقوم بإيقاف حساب وصلاحيات ${teacher.full_name} وتوثيق السبب في سجل التدقيق.")
                        OutlinedTextField(
                            value = suspendReasonInput,
                            onValueChange = { suspendReasonInput = it },
                            label = { Text("سبب الإيقاف (إلزامي)") },
                            modifier = Modifier.fillMaxWidth().testTag("suspend_reason_input")
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val r = suspendReasonInput.trim()
                            showSuspendDialog = false
                            suspendReasonInput = ""
                            viewModel?.let { vm ->
                                coroutineScope.launch { vm.suspendSubscription(teacher.id, r) }
                            }
                        },
                        enabled = suspendReasonInput.trim().isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("إيقاف الحساب")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showSuspendDialog = false }) { Text("إلغاء") }
                }
            )
        }

        if (showChangePlanDialog && selectedPlan != null) {
            AlertDialog(
                onDismissRequest = { showChangePlanDialog = false },
                title = { Text("تأكيد تغيير الباقة") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("تغيير باقة ${teacher.full_name} إلى «${selectedPlan!!.name}»:")
                        OutlinedTextField(
                            value = changePlanReason,
                            onValueChange = { changePlanReason = it },
                            label = { Text("سبب التغيير (إلزامي)") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val reasonText = changePlanReason.trim()
                            val targetPlan = selectedPlan
                            showChangePlanDialog = false
                            changePlanReason = ""
                            if (targetPlan != null) {
                                viewModel?.let { vm ->
                                    coroutineScope.launch {
                                        vm.manageSubscriptionExtended(
                                            teacherId = teacher.id,
                                            action = "change_plan",
                                            planId = targetPlan.id,
                                            durationDays = targetPlan.durationDays,
                                            reason = reasonText
                                        )
                                    }
                                }
                            }
                        },
                        enabled = changePlanReason.trim().isNotEmpty()
                    ) {
                        Text("تأكيد التغيير")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showChangePlanDialog = false }) { Text("إلغاء") }
                }
            )
        }

        if (showRejectDialog) {
            AlertDialog(
                onDismissRequest = { showRejectDialog = false },
                title = { Text("رفض طلب المدرس") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("أدخل سبب رفض طلب المدرس ${teacher.full_name}:")
                        OutlinedTextField(
                            value = rejectReason,
                            onValueChange = { rejectReason = it },
                            label = { Text("سبب الرفض") },
                            singleLine = false,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val reason = rejectReason.ifBlank { "رفض الطلب من لوحة التحكم" }
                            showRejectDialog = false
                            rejectReason = ""
                            viewModel?.let { vm ->
                                coroutineScope.launch { vm.rejectRequest(teacher.id, reason) }
                            }
                        },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("رفض")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showRejectDialog = false }, enabled = !isBusy) {
                        Text("إلغاء")
                    }
                }
            )
        }

        showAccountActionDialog?.let { targetStatus ->
            val actionName = if (targetStatus == "approved") "إعادة تفعيل" else "تعليق"
            SubscriptionConfirmDialog(
                title = "$actionName حساب المدرس",
                message = "هل أنت متأكد من $actionName حساب المدرس ${teacher.full_name}؟",
                confirmText = actionName,
                isDestructive = targetStatus == "suspended",
                onConfirm = {
                    showAccountActionDialog = null
                    viewModel?.let { vm ->
                        coroutineScope.launch { vm.updateAccountStatus(teacher.id, targetStatus, "تحديث من لوحة التحكم") }
                    }
                },
                onDismiss = { showAccountActionDialog = null }
            )
        }

        if (showSubscriptionRequiredDialog) {
            AlertDialog(
                onDismissRequest = { showSubscriptionRequiredDialog = false },
                title = { Text("يلزم تفعيل الاشتراك أولاً") },
                text = {
                    Text(
                        "لا يمكن إعادة تفعيل حساب المدرس بدون وجود اشتراك سارٍ ومفعّل.\n\n" +
                            "يرجى منح أو تجديد الاشتراك أولاً من قسم «إدارة الاشتراك»."
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showSubscriptionRequiredDialog = false
                            showActivateDialog = true
                        }
                    ) {
                        Text("منح اشتراك الآن")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showSubscriptionRequiredDialog = false }) {
                        Text("إلغاء")
                    }
                }
            )
        }

        if (showDeleteDialog) {
            AlertDialog(
                onDismissRequest = {
                    if (!isDeletingTeacher) {
                        showDeleteDialog = false
                        deleteConfirmationText = ""
                        viewModel?.clearTeacherDeletionPreview()
                    }
                },
                title = { Text("معاينة الحذف النهائي") },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("المدرس: " + teacher.full_name, fontWeight = FontWeight.SemiBold)
                        when {
                            isLoadingDeletionPreview -> {
                                Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("جارٍ فحص كل الارتباطات...")
                                }
                            }
                            deletionPreview != null -> {
                                Text("إجمالي السجلات المرتبطة: " + deletionPreview.totalLinkedRows)
                                Text("الجداول التي تحتوي على ارتباطات: " + deletionPreview.dependencyTableCount)
                                if (deletionPreview.canDelete) {
                                    Text(
                                        "لم يتم العثور على سجلات مرتبطة تمنع الحذف في الفحص الحالي. سيعيد الخادم الفحص قبل التنفيذ.",
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                } else {
                                    Text(
                                        "الحذف النهائي غير متاح لهذا الحساب حسب شروط الأمان. راجع أسباب المنع والارتباطات التالية:",
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    deletionPreview.eligibilityReasons.forEach { reason ->
                                        Text("• " + reason, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    }
                                    deletionPreview.dependencies.forEach { dependency ->
                                        Card(shape = MaterialTheme.shapes.medium, border = CardDefaults.outlinedCardBorder()) {
                                            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Text(dependency.displayName, fontWeight = FontWeight.SemiBold)
                                                Text("عدد السجلات: " + dependency.count)
                                                Text(dependency.schema + "." + dependency.table, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                                if (deletionPreview.canDelete) {
                                    OutlinedTextField(
                                        value = deleteConfirmationText,
                                        onValueChange = { deleteConfirmationText = it },
                                        modifier = Modifier.fillMaxWidth().testTag("teacher_delete_name_confirmation"),
                                        label = { Text("اكتب اسم المدرس لتأكيد الحذف") },
                                        singleLine = true
                                    )
                                }
                                deletionPreview.policy?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            deletionPreviewError != null -> {
                                Text(deletionPreviewError, color = MaterialTheme.colorScheme.error)
                                TextButton(onClick = { viewModel?.loadTeacherDeletionPreview(teacher.id) }) { Text("إعادة المحاولة") }
                            }
                            else -> Text("لم تصل نتيجة المعاينة بعد. أعد المحاولة قبل أي إجراء.")
                        }
                        if (isDeletingTeacher) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("جاري معالجة الحذف والتحقق...")
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (!isDeletingTeacher && deletionPreview?.canDelete == true && !isLoadingDeletionPreview && deleteConfirmationText.trim() == teacher.full_name.trim()) {
                                isDeletingTeacher = true
                                coroutineScope.launch { viewModel?.deleteTeacher(teacher.id) }
                            }
                        },
                        enabled = !isDeletingTeacher && !isLoadingDeletionPreview && deletionPreview?.canDelete == true && deleteConfirmationText.trim() == teacher.full_name.trim(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text(if (isDeletingTeacher) "جاري الحذف..." else if (deletionPreview?.canDelete == true) "تأكيد الحذف النهائي" else "الحذف غير متاح")
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = {
                            if (!isDeletingTeacher) {
                                showDeleteDialog = false
                                viewModel?.clearTeacherDeletionPreview()
                            }
                        },
                        enabled = !isDeletingTeacher
                    ) { Text("إغلاق") }
                }
            )
        }
    }
}

@Composable
fun InfoRow(label: String, value: String?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value ?: "غير محدد", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SubscriptionConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    isDestructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = if (isDestructive) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء")
            }
        }
    )
}
