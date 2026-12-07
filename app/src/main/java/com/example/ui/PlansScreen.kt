package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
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
import com.example.data.formatCurrencyEgp
import com.example.ui.theme.StatusDangerBg
import com.example.ui.theme.StatusDangerFg
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusSuccessFg
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlansScreen(
    viewModel: DashboardViewModel,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    val uiState by viewModel.uiState.collectAsState()
    val mutationState by viewModel.mutationState.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var showCreateDialog by remember { mutableStateOf(false) }
    var editingPlan by remember { mutableStateOf<SubscriptionPlan?>(null) }
    var impactConfirmAction by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    val canWritePlans = (uiState as? DashboardState.Success)?.adminAccountInfo?.principal?.has(AdminPermission.PLANS_WRITE) ?: true

    LaunchedEffect(mutationState) {
        when (val m = mutationState) {
            is MutationState.Success -> {
                snackbarHostState.showSnackbar("تم حفظ تغييرات خطة الاشتراك بنجاح.")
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
                title = { Text("خطط الاشتراك والأسعار", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.loadData() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث الخطط")
                    }
                }
            )
        },
        floatingActionButton = {
            if (canWritePlans) {
                ExtendedFloatingActionButton(
                    onClick = { showCreateDialog = true },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("إضافة خطة") },
                    modifier = Modifier.testTag("add_plan_fab")
                )
            }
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
                    if (state.plans.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(16.dp)) {
                            EmptyStateCard(
                                title = "لا توجد خطط اشتراك مسجلة",
                                subtitle = "أضف خطة اشتراك جديدة أو تحقق من صلاحيات القراءة على جدول subscription_plans."
                            )
                        }
                    } else {
                        val orderedPlans = remember(state.plans) {
                            state.plans.sortedWith(compareBy({ it.sortOrder }, { it.price }))
                        }
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 900.dp)
                                .align(Alignment.TopCenter),
                            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 88.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            items(orderedPlans, key = { it.id.ifBlank { it.name } }) { plan ->
                                val linkedCount = remember(state.subscriptions, state.teachers, plan.id) {
                                    val subCount = state.subscriptions.count { it.planId == plan.id }
                                    val teacherCount = state.teachers.count {
                                        it.plan_id == plan.id || it.subscription_plan_id == plan.id
                                    }
                                    maxOf(subCount, teacherCount)
                                }
                                val planRevenue = remember(state.independentRequests, plan) {
                                    state.independentRequests
                                        .filter {
                                            it.normalizedStatus == "approved" && it.amount > 0 &&
                                                (it.planId == plan.id || it.planName?.equals(plan.name, ignoreCase = true) == true)
                                        }
                                        .sumOf { it.amount }
                                }

                                PlanCard(
                                    plan = plan,
                                    linkedCount = linkedCount,
                                    planRevenue = planRevenue,
                                    canEdit = canWritePlans,
                                    isMutating = isMutating,
                                    onEdit = { editingPlan = plan },
                                    onToggleActive = { newActive ->
                                        val commit = {
                                            coroutineScope.launch {
                                                viewModel.toggleSubscriptionPlanActive(plan, newActive)
                                            }
                                            Unit
                                        }
                                        if (!newActive && linkedCount > 0) {
                                            impactConfirmAction = "هذه الباقة مرتبطة بعدد $linkedCount مشترك. هل تؤكد إيقافها للعملاء الجدد؟" to commit
                                        } else {
                                            commit()
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        PlanEditorDialog(
            initialPlan = null,
            isMutating = isMutating,
            onDismiss = { showCreateDialog = false },
            onSave = { name, description, price, days, maxStudents, features, sortOrder, isActive ->
                coroutineScope.launch {
                    viewModel.savePlanExtended(
                        plan = null,
                        name = name,
                        description = description,
                        price = price,
                        durationDays = days,
                        maxStudents = maxStudents,
                        features = features,
                        sortOrder = sortOrder,
                        isActive = isActive
                    )
                    showCreateDialog = false
                }
            }
        )
    }

    editingPlan?.let { plan ->
        val linkedSubscribers = (uiState as? DashboardState.Success)?.teachers?.count {
            it.plan_id == plan.id || it.subscription_plan_id == plan.id
        } ?: 0
        PlanEditorDialog(
            initialPlan = plan,
            isMutating = isMutating,
            onDismiss = { editingPlan = null },
            onSave = { name, description, price, days, maxStudents, features, sortOrder, isActive ->
                val doSave = {
                    coroutineScope.launch {
                        viewModel.savePlanExtended(
                            plan = plan,
                            name = name,
                            description = description,
                            price = price,
                            durationDays = days,
                            maxStudents = maxStudents,
                            features = features,
                            sortOrder = sortOrder,
                            isActive = isActive
                        )
                        editingPlan = null
                    }
                    Unit
                }
                if (linkedSubscribers > 0) {
                    editingPlan = null
                    impactConfirmAction = "تحذير: يوجد $linkedSubscribers مدرس مرتبط حالياً بخطة «${plan.name}». سيتم تطبيق التعديل وإضافته لسجل التدقيق. متابعة؟" to doSave
                } else {
                    doSave()
                }
            }
        )
    }

    impactConfirmAction?.let { (message, action) ->
        AlertDialog(
            onDismissRequest = { impactConfirmAction = null },
            title = { Text("تأكيد تأثير التعديل على المشتركين") },
            text = { Text(message) },
            confirmButton = {
                Button(onClick = {
                    impactConfirmAction = null
                    action()
                }) { Text("تأكيد المتابعة") }
            },
            dismissButton = {
                TextButton(onClick = { impactConfirmAction = null }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun PlanCard(
    plan: SubscriptionPlan,
    linkedCount: Int,
    planRevenue: Double,
    canEdit: Boolean,
    isMutating: Boolean,
    onEdit: () -> Unit,
    onToggleActive: (Boolean) -> Unit
) {
    Card(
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
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${plan.name} (#${plan.sortOrder})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (!plan.description.isNullOrBlank()) {
                        Text(
                            plan.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                StatusPill(
                    text = if (plan.isActive) "مفعلة" else "معطلة",
                    backgroundColor = if (plan.isActive) StatusSuccessBg else StatusDangerBg,
                    contentColor = if (plan.isActive) StatusSuccessFg else StatusDangerFg
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = formatCurrencyEgp(plan.price, plan.currency),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "المشتركون: $linkedCount • الإيراد: ${formatCurrencyEgp(planRevenue, plan.currency)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("المدة: ${plan.durationDays} يوم", style = MaterialTheme.typography.bodyMedium)
                    plan.maxStudents?.let {
                        Text("حد الطلاب: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            if (plan.features.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    plan.features.forEach { feature ->
                        Text("• $feature", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            if (linkedCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "مرتبطة باشتراكات قائمة ($linkedCount) — الحذف محظور حفاظاً على السجل.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onEdit,
                    enabled = !isMutating && canEdit
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("تعديل الخطة")
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(if (plan.isActive) "نشطة" else "موقوفة", style = MaterialTheme.typography.labelMedium)
                    Switch(
                        checked = plan.isActive,
                        onCheckedChange = onToggleActive,
                        enabled = !isMutating && canEdit
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanEditorDialog(
    initialPlan: SubscriptionPlan?,
    isMutating: Boolean,
    onDismiss: () -> Unit,
    onSave: (
        name: String,
        description: String?,
        price: Double,
        durationDays: Int,
        maxStudents: Int?,
        features: List<String>,
        sortOrder: Int,
        isActive: Boolean
    ) -> Unit
) {
    var name by remember { mutableStateOf(initialPlan?.name ?: "") }
    var description by remember { mutableStateOf(initialPlan?.description ?: "") }
    var priceText by remember { mutableStateOf(initialPlan?.price?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var daysText by remember { mutableStateOf((initialPlan?.durationDays ?: 30).toString()) }
    var maxStudentsText by remember { mutableStateOf(initialPlan?.maxStudents?.toString() ?: "") }
    var featuresText by remember { mutableStateOf(initialPlan?.features?.joinToString("\n") ?: "") }
    var sortOrderText by remember { mutableStateOf((initialPlan?.sortOrder ?: 0).toString()) }
    var isActive by remember { mutableStateOf(initialPlan?.isActive ?: true) }

    val parsedPrice = priceText.toDoubleOrNull()
    val parsedDays = daysText.toIntOrNull()
    val parsedMaxStudents = maxStudentsText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
    val parsedOrder = sortOrderText.toIntOrNull() ?: 0
    val isValid = name.trim().isNotEmpty() &&
        parsedPrice != null && parsedPrice >= 0.0 &&
        parsedDays != null && parsedDays > 0 &&
        (maxStudentsText.isBlank() || (parsedMaxStudents != null && parsedMaxStudents > 0))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialPlan == null) "إضافة خطة اشتراك" else "تعديل خطة الاشتراك") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("اسم الخطة") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("الوصف (اختياري)") },
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = priceText,
                        onValueChange = { priceText = it },
                        label = { Text("السعر") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = daysText,
                        onValueChange = { if (it.all(Char::isDigit)) daysText = it },
                        label = { Text("المدة (أيام)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = maxStudentsText,
                        onValueChange = { if (it.all(Char::isDigit)) maxStudentsText = it },
                        label = { Text("حد الطلاب") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = sortOrderText,
                        onValueChange = { if (it.all(Char::isDigit)) sortOrderText = it },
                        label = { Text("ترتيب العرض") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = featuresText,
                    onValueChange = { featuresText = it },
                    label = { Text("مزايا الباقة (ميزة في كل سطر)") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("تفعيل الخطة مباشرة", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = isActive, onCheckedChange = { isActive = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val featList = featuresText.lines().map { it.trim() }.filter { it.isNotBlank() }
                    onSave(
                        name.trim(),
                        description.trim().ifBlank { null },
                        parsedPrice ?: 0.0,
                        parsedDays ?: 30,
                        parsedMaxStudents,
                        featList,
                        parsedOrder,
                        isActive
                    )
                },
                enabled = !isMutating && isValid
            ) {
                Text("حفظ")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        }
    )
}
