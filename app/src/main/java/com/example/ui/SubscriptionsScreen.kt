package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.SubscriptionPlan
import com.example.data.Teacher
import com.example.data.TeacherSubscription
import com.example.data.formatArabicDateShort
import com.example.data.formatCurrencyEgp
import com.example.ui.theme.StatusDangerBg
import com.example.ui.theme.StatusDangerFg
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.StatusInfoFg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.StatusWarningFg
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsScreen(
    viewModel: DashboardViewModel,
    onOpenTeacherDetails: (Teacher) -> Unit,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    val uiState by viewModel.uiState.collectAsState()
    val mutationState by viewModel.mutationState.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("الكل") }
    var grantRenewTarget by remember { mutableStateOf<Pair<Teacher, Boolean>?>(null) }
    var suspendTarget by remember { mutableStateOf<Teacher?>(null) }
    var manageActionTarget by remember { mutableStateOf<Pair<Teacher, String>?>(null) }
    var historyTarget by remember { mutableStateOf<Teacher?>(null) }

    val canWriteSub = (uiState as? DashboardState.Success)?.adminAccountInfo?.principal?.has(AdminPermission.SUBSCRIPTIONS_WRITE) ?: true

    LaunchedEffect(mutationState) {
        when (val m = mutationState) {
            is MutationState.Success -> {
                snackbarHostState.showSnackbar("تم تحديث حالة الاشتراك بنجاح.")
                viewModel.resetMutationState()
            }
            is MutationState.Error -> {
                snackbarHostState.showSnackbar(m.message)
                viewModel.resetMutationState()
            }
            else -> Unit
        }
    }

    val isMutating = mutationState is MutationState.Loading

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("إدارة الاشتراكات", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.loadData() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث الاشتراكات")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (val state = uiState) {
                is DashboardState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                is DashboardState.Error -> {
                    ErrorRetryCard(message = state.message, onRetry = { viewModel.loadData() })
                }
                is DashboardState.Success -> {
                    val filters = listOf("الكل", "نشط", "تجريبي", "مجاني", "معلق", "ينتهي قريباً", "منتهي", "ملغي", "موقوف")
                    val filteredTeachers = remember(state.teachers, state.subscriptions, state.plans, state.independentRequests, searchQuery, selectedFilter) {
                        state.teachers.filter { teacher ->
                            val q = searchQuery.trim()
                            val matchesQuery = q.isBlank() ||
                                teacher.full_name.contains(q, ignoreCase = true) ||
                                (teacher.email?.contains(q, ignoreCase = true) == true) ||
                                (teacher.phone_number?.contains(q, ignoreCase = true) == true) ||
                                (teacher.displayCode?.contains(q, ignoreCase = true) == true)

                            val isActive = viewModel.isSubscriptionActive(teacher)
                            val remDays = viewModel.remainingDaysForTeacher(teacher)
                            val subNorm = teacher.subscription_status?.trim()?.lowercase()
                            val plan = viewModel.resolvePlanForTeacher(teacher, state.subscriptions, state.plans)
                            val hasPendingReq = state.independentRequests.any { it.teacherId == teacher.id && it.normalizedStatus == "pending" }
                            val matchesFilter = when (selectedFilter) {
                                "نشط" -> isActive && subNorm != "trial"
                                "تجريبي" -> isActive && subNorm == "trial"
                                "مجاني" -> subNorm == "free" || (plan != null && plan.price <= 0.0)
                                "معلق" -> hasPendingReq || subNorm == "pending" || teacher.account_status?.lowercase() == "pending"
                                "ينتهي قريباً" -> isActive && remDays != null && remDays in 0..7
                                "منتهي" -> !isActive && subNorm != "suspended" && subNorm != "cancelled" &&
                                    (!teacher.subscription_end_date.isNullOrBlank() || subNorm == "expired")
                                "ملغي" -> subNorm == "cancelled" || subNorm == "canceled" || subNorm == "ملغي"
                                "موقوف" -> subNorm == "suspended" || teacher.account_status?.lowercase() == "suspended"
                                else -> true
                            }
                            matchesQuery && matchesFilter
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 900.dp)
                            .align(Alignment.TopCenter),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = StatusInfoBg.copy(alpha = 0.7f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Default.Info, contentDescription = null, tint = StatusInfoFg)
                                    Text(
                                        text = "اشتراكات الملاك مستقلة ومرتبطة بـ teacher_id؛ يمكن ترقية/تغيير الباقة أو منح فترة سماح أو إلغاء الاشتراك بتوثيق السبب في سجل التدقيق.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StatusInfoFg
                                    )
                                }
                            }
                        }

                        item {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("ابحث بالاسم أو الكود أو البريد أو الهاتف...") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "بحث") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("subscriptions_search_input")
                            )
                        }

                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(filters) { filter ->
                                    FilterChip(
                                        selected = selectedFilter == filter,
                                        onClick = { selectedFilter = filter },
                                        label = { Text(filter) }
                                    )
                                }
                            }
                        }

                        if (filteredTeachers.isEmpty()) {
                            item {
                                EmptyStateCard(
                                    title = "لا توجد اشتراكات مطابقة",
                                    subtitle = "لا توجد سجلات اشتراك مطابقة للتصفية الحالية في قاعدة البيانات."
                                )
                            }
                        } else {
                            items(filteredTeachers, key = { it.id }) { teacher ->
                                val teacherSubs = remember(state.subscriptions, teacher.id) {
                                    state.subscriptions.filter { it.teacherId == teacher.id }
                                        .sortedByDescending { it.endDate ?: it.createdAt ?: "" }
                                }
                                val latestSub = teacherSubs.firstOrNull()
                                val resolvedPlan = remember(teacher, state.subscriptions, state.plans) {
                                    viewModel.resolvePlanForTeacher(teacher, state.subscriptions, state.plans)
                                }
                                val isActive = viewModel.isSubscriptionActive(teacher)
                                val remainingDays = viewModel.remainingDaysForTeacher(teacher)

                                SubscriptionTeacherCard(
                                    teacher = teacher,
                                    latestSubscription = latestSub,
                                    plan = resolvedPlan,
                                    historyCount = teacherSubs.size,
                                    isActive = isActive,
                                    remainingDays = remainingDays,
                                    isMutating = isMutating || !canWriteSub,
                                    onOpenTeacher = { onOpenTeacherDetails(teacher) },
                                    onGrantOrRenew = { isRenew -> grantRenewTarget = teacher to isRenew },
                                    onSuspend = { suspendTarget = teacher },
                                    onReactivate = {
                                        coroutineScope.launch {
                                            viewModel.updateAccountStatus(teacher.id, "approved", "إعادة تفعيل الاشتراك والحساب")
                                        }
                                    },
                                    onOpenHistory = { historyTarget = teacher },
                                    onGracePeriod = { manageActionTarget = teacher to "grant_grace" },
                                    onCancelSub = { manageActionTarget = teacher to "cancel" }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    grantRenewTarget?.let { (teacher, isRenewal) ->
        val plans = (uiState as? DashboardState.Success)?.plans?.filter { it.isActive } ?: emptyList()
        GrantOrRenewSubscriptionDialog(
            teacherName = teacher.full_name,
            isRenewal = isRenewal,
            plans = plans,
            isMutating = isMutating,
            onDismiss = { grantRenewTarget = null },
            onConfirm = { days, selectedPlan, notes ->
                coroutineScope.launch {
                    viewModel.grantOrRenewWithDays(
                        teacherId = teacher.id,
                        durationDays = days,
                        isRenewal = isRenewal,
                        plan = selectedPlan,
                        notes = notes
                    )
                    grantRenewTarget = null
                }
            }
        )
    }

    suspendTarget?.let { teacher ->
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { suspendTarget = null },
            title = { Text("إيقاف اشتراك ووصول المدرس") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("سيتم إيقاف حساب واشتراك ${teacher.full_name} ولن يتمكن من استخدام المنصة.")
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text("سبب الإيقاف") },
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        coroutineScope.launch {
                            viewModel.suspendSubscription(teacher.id, reason.ifBlank { "إيقاف إداري للاشتراك" })
                            suspendTarget = null
                        }
                    },
                    enabled = !isMutating,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("تأكيد الإيقاف")
                }
            },
            dismissButton = {
                TextButton(onClick = { suspendTarget = null }) { Text("إلغاء") }
            }
        )
    }

    manageActionTarget?.let { (teacher, actionMode) ->
        var reasonText by remember { mutableStateOf("") }
        var graceDaysText by remember { mutableStateOf("7") }
        val isCancel = actionMode == "cancel"
        AlertDialog(
            onDismissRequest = { manageActionTarget = null },
            title = { Text(if (isCancel) "إلغاء اشتراك المدرس" else "منح فترة سماح للاشتراك") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("المدرس: ${teacher.full_name}", fontWeight = FontWeight.SemiBold)
                    if (!isCancel) {
                        OutlinedTextField(
                            value = graceDaysText,
                            onValueChange = { if (it.all(Char::isDigit)) graceDaysText = it },
                            label = { Text("عدد أيام فترة السماح") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = reasonText,
                        onValueChange = { reasonText = it },
                        label = { Text("السبب (إلزامي لسجل التدقيق)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val days = graceDaysText.toIntOrNull() ?: 7
                        val r = reasonText.trim()
                        manageActionTarget = null
                        coroutineScope.launch {
                            viewModel.manageSubscriptionExtended(
                                teacherId = teacher.id,
                                action = actionMode,
                                durationDays = days,
                                reason = r
                            )
                        }
                    },
                    enabled = !isMutating && reasonText.trim().isNotEmpty(),
                    colors = if (isCancel) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors()
                ) {
                    Text(if (isCancel) "تأكيد الإلغاء" else "منح السماح")
                }
            },
            dismissButton = {
                TextButton(onClick = { manageActionTarget = null }) { Text("تراجع") }
            }
        )
    }

    historyTarget?.let { teacher ->
        val subs = (uiState as? DashboardState.Success)?.subscriptions
            ?.filter { it.teacherId == teacher.id }
            ?.sortedByDescending { it.createdAt ?: it.endDate ?: "" }
            ?: emptyList()
        SubscriptionHistoryDialog(
            teacherName = teacher.full_name,
            subscriptions = subs,
            onDismiss = { historyTarget = null }
        )
    }
}

@Composable
private fun SubscriptionTeacherCard(
    teacher: Teacher,
    latestSubscription: TeacherSubscription?,
    plan: SubscriptionPlan?,
    historyCount: Int,
    isActive: Boolean,
    remainingDays: Long?,
    isMutating: Boolean,
    onOpenTeacher: () -> Unit,
    onGrantOrRenew: (Boolean) -> Unit,
    onSuspend: () -> Unit,
    onReactivate: () -> Unit,
    onOpenHistory: () -> Unit,
    onGracePeriod: () -> Unit = {},
    onCancelSub: () -> Unit = {}
) {
    val normAccount = teacher.account_status?.trim()?.lowercase()
    val isSuspended = normAccount == "suspended" || teacher.subscription_status?.lowercase() == "suspended"

    Card(
        onClick = onOpenTeacher,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(teacher.full_name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    val subTitle = listOfNotNull(
                        teacher.displayCode?.let { "كود: $it" },
                        teacher.email ?: teacher.phone_number
                    ).joinToString(" • ")
                    if (subTitle.isNotBlank()) {
                        Text(subTitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                SubscriptionStatusBadge(status = teacher.subscription_status, isActive = isActive)
            }

            HorizontalDivider()

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("الخطة", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        plan?.name ?: latestSubscription?.planName ?: "غير مرتبطة بخطة",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("السعر / المدة", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val priceText = (latestSubscription?.price ?: plan?.price)?.let { formatCurrencyEgp(it, plan?.currency ?: "ج.م") } ?: "—"
                    val daysText = (latestSubscription?.durationDays ?: plan?.durationDays)?.let { "$it يوم" } ?: ""
                    Text(
                        listOf(priceText, daysText).filter { it.isNotBlank() }.joinToString(" • "),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "البداية: ${formatArabicDateShort(latestSubscription?.startDate ?: teacher.subscription_start_date)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "النهاية: ${formatArabicDateShort(latestSubscription?.endDate ?: teacher.subscription_end_date)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (remainingDays != null) {
                val (remText, bg, fg) = when {
                    remainingDays < 0 -> Triple("منتهي منذ ${-remainingDays} يوم", StatusDangerBg, StatusDangerFg)
                    remainingDays == 0L -> Triple("ينتهي اليوم", StatusWarningBg, StatusWarningFg)
                    remainingDays <= 7 -> Triple("متبقي $remainingDays يوم", StatusWarningBg, StatusWarningFg)
                    else -> Triple("متبقي $remainingDays يوم", StatusInfoBg, StatusInfoFg)
                }
                StatusPill(text = remText, backgroundColor = bg, contentColor = fg)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { onGrantOrRenew(isActive) },
                    enabled = !isMutating,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        if (isActive) Icons.Default.Autorenew else Icons.Default.AddCircleOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (isActive) "تجديد / تمديد" else "منح اشتراك")
                }

                if (isSuspended) {
                    Button(
                        onClick = onReactivate,
                        enabled = !isMutating && isActive,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("إعادة تفعيل")
                    }
                } else {
                    OutlinedButton(
                        onClick = onSuspend,
                        enabled = !isMutating,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("إيقاف")
                    }
                }

                if (historyCount > 0) {
                    IconButton(onClick = onOpenHistory) {
                        Icon(Icons.Default.History, contentDescription = "سجل التجديدات")
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = onGracePeriod,
                    enabled = !isMutating,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("منح فترة سماح")
                }
                TextButton(
                    onClick = onCancelSub,
                    enabled = !isMutating,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("إلغاء الاشتراك")
                }
            }
        }
    }
}

@Composable
fun GrantOrRenewSubscriptionDialog(
    teacherName: String,
    isRenewal: Boolean,
    plans: List<SubscriptionPlan>,
    isMutating: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (days: Int, selectedPlan: SubscriptionPlan?, notes: String?) -> Unit
) {
    var selectedPlan by remember { mutableStateOf(plans.firstOrNull()) }
    var customDays by remember { mutableStateOf((plans.firstOrNull()?.durationDays ?: 30).toString()) }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isRenewal) "تجديد / تمديد اشتراك" else "منح اشتراك جديد") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("المدرس: $teacherName", fontWeight = FontWeight.SemiBold)
                if (plans.isNotEmpty()) {
                    Text("اختيار خطة مرجعية (اختياري):", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(plans, key = { it.id }) { plan ->
                            FilterChip(
                                selected = selectedPlan?.id == plan.id,
                                onClick = {
                                    selectedPlan = plan
                                    customDays = plan.durationDays.toString()
                                },
                                label = { Text("${plan.name} (${plan.durationDays}ي)") }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = customDays,
                    onValueChange = { if (it.all(Char::isDigit)) customDays = it },
                    label = { Text("المدة بالأيام") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("ملاحظات إدارية (اختياري)") },
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            val daysInt = customDays.toIntOrNull() ?: 0
            Button(
                onClick = { onConfirm(daysInt, selectedPlan, notes.ifBlank { null }) },
                enabled = !isMutating && daysInt > 0
            ) {
                Text(if (isRenewal) "تأكيد التجديد" else "تأكيد المنح")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}

@Composable
private fun SubscriptionHistoryDialog(
    teacherName: String,
    subscriptions: List<TeacherSubscription>,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("سجل اشتراكات $teacherName") },
        text = {
            if (subscriptions.isEmpty()) {
                Text("لا توجد سجلات اشتراك تاريخية.")
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(subscriptions, key = { it.id.ifBlank { "${it.startDate}-${it.endDate}" } }) { sub ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(sub.planName ?: "اشتراك", fontWeight = FontWeight.Bold)
                                Text("الحالة: ${sub.status ?: "غير محدد"}", style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "من ${formatArabicDateShort(sub.startDate)} إلى ${formatArabicDateShort(sub.endDate)}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                sub.price?.let {
                                    Text("القيمة: ${formatCurrencyEgp(it)}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("إغلاق") }
        }
    )
}
