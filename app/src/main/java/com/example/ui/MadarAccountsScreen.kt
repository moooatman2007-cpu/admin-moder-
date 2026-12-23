package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.SupervisorAccount
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.MadarAccount
import com.example.data.MadarAccountDetails
import com.example.data.MadarAccountRelationship
import com.example.data.MadarAccountType
import com.example.ui.theme.StatusDangerBg
import com.example.ui.theme.StatusDangerFg
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.StatusInfoFg
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusSuccessFg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.StatusWarningFg

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MadarAccountsScreen(
    dashboardViewModel: DashboardViewModel,
    opsViewModel: AdminOperationsViewModel,
    onBack: (() -> Unit)? = null,
    onTeacherClick: (String) -> Unit
) {
    if (onBack != null) BackHandler(onBack = onBack)
    val dashState by dashboardViewModel.uiState.collectAsState()
    val accountsResult by opsViewModel.madarAccounts.collectAsState()
    val isBusy by opsViewModel.isBusy.collectAsState()
    val statusMessage by opsViewModel.statusMessage.collectAsState()
    val accountDetails by opsViewModel.madarAccountDetails.collectAsState()
    val isLoadingDetails by opsViewModel.isLoadingMadarAccountDetails.collectAsState()
    val principal = (dashState as? DashboardState.Success)?.adminAccountInfo?.principal
    val canRead = principal?.has(AdminPermission.SYSTEM_ACCOUNTS_READ) == true
    val canWrite = principal?.has(AdminPermission.SYSTEM_ACCOUNTS_WRITE) == true
    var selectedType by remember { mutableStateOf("all") }
    var selectedStatus by remember { mutableStateOf("all") }
    var search by remember { mutableStateOf("") }
    var pendingAccount by remember { mutableStateOf<MadarAccount?>(null) }
    var detailsAccount by remember { mutableStateOf<MadarAccount?>(null) }
    var pendingSecretaryLink by remember { mutableStateOf<Pair<MadarAccountRelationship, String>?>(null) }
    var secretaryLinkReason by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(canRead, principal?.userId) {
        if (canRead && principal != null) opsViewModel.loadMadarAccounts(principal, status = selectedStatus)
    }
    LaunchedEffect(statusMessage) {
        val message = statusMessage ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        opsViewModel.clearStatusMessage()
    }

    val filteredItems = remember(accountsResult.accounts, selectedType, search) {
        accountsResult.accounts.filter { account ->
            val typeMatch = selectedType == "all" || account.type.key == selectedType
            val query = search.trim()
            val searchMatch = query.isBlank() ||
                account.fullName.contains(query, ignoreCase = true) ||
                account.email.orEmpty().contains(query, ignoreCase = true) ||
                account.phone.orEmpty().contains(query, ignoreCase = true)
            typeMatch && searchMatch
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("إدارة حسابات مدار", fontWeight = FontWeight.Bold)
                        Text("المدرسون والطلاب وأولياء الأمور والسكرتارية",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { principal?.let { opsViewModel.loadMadarAccounts(it, selectedType, status = selectedStatus, search = search) } },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("madar_accounts_refresh")
                    ) { Icon(Icons.Default.Refresh, contentDescription = "تحديث الحسابات") }
                }
            )
        }
    ) { padding ->
        if (!canRead) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                EmptyStateCard("صلاحية غير متاحة", "يجب أن يمنحك المدير العام صلاحية عرض حسابات مدار.")
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccountMetric("كل الحسابات", accountsResult.summary.allCount.toString(), Modifier.weight(1f))
                        AccountMetric("مدرسون", accountsResult.summary.teachersCount.toString(), Modifier.weight(1f))
                        AccountMetric("طلاب", accountsResult.summary.studentsCount.toString(), Modifier.weight(1f))
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccountMetric("أولياء أمور", accountsResult.summary.parentsCount.toString(), Modifier.weight(1f))
                        AccountMetric("سكرتارية", accountsResult.summary.secretariesCount.toString(), Modifier.weight(1f))
                        AccountMetric("موقوف / مؤرشف", accountsResult.summary.inactiveCount.toString(), Modifier.weight(1f))
                    }
                }
                item {
                    OutlinedTextField(value = search, onValueChange = { search = it },
                        modifier = Modifier.fillMaxWidth().testTag("madar_accounts_search"),
                        label = { Text("ابحث بالاسم أو البريد أو الهاتف") }, singleLine = true)
                }
                item {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "all" to "كل الحالات",
                            "active" to "نشط",
                            "pending" to "قيد المراجعة",
                            "suspended" to "موقوف",
                            "archived" to "مؤرشف",
                            "revoked" to "ملغي"
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = selectedStatus == key,
                                onClick = {
                                    selectedStatus = key
                                    principal?.let {
                                        opsViewModel.loadMadarAccounts(it, selectedType, status = key, search = search)
                                    }
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("all" to "الكل","teacher" to "المدرسون","student" to "الطلاب",
                            "parent" to "أولياء الأمور","secretary" to "السكرتارية").forEach { (key,label) ->
                            FilterChip(
                                selected = selectedType == key,
                                onClick = {
                                    selectedType = key
                                    principal?.let { opsViewModel.loadMadarAccounts(it, key, status = selectedStatus, search = search) }
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("النتائج: ${filteredItems.size} من ${accountsResult.filteredCount}",
                            style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                        Button(
                            onClick = { principal?.let { opsViewModel.loadMadarAccounts(it, selectedType, status = selectedStatus, search = search) } },
                            enabled = !isBusy
                        ) { Text("بحث") }
                    }
                }
                if (isBusy && accountsResult.accounts.isEmpty()) {
                    item { Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                } else if (filteredItems.isEmpty()) {
                    item { EmptyStateCard("لا توجد حسابات مطابقة", "جرّب نوع حساب آخر أو غيّر كلمات البحث.") }
                } else {
                    items(filteredItems, key = { "${it.type.key}:${it.id}" }) { account ->
                        MadarAccountCard(account, canWrite,
                            onOpenTeacher = { onTeacherClick(account.id) },
                            onOpenDetails = {
                                detailsAccount = account
                                principal?.let { opsViewModel.loadMadarAccountDetails(it, account) }
                            },
                            onChangeStatus = { pendingAccount = account; reason = "" })
                    }
                }
                if (accountsResult.accounts.size < accountsResult.filteredCount && accountsResult.accounts.isNotEmpty()) {
                    item {
                        OutlinedButton(
                            onClick = { principal?.let { opsViewModel.loadMoreMadarAccounts(it) } },
                            enabled = !isBusy, modifier = Modifier.fillMaxWidth()
                        ) { Text(if (isBusy) "جارٍ التحميل..." else "تحميل المزيد") }
                    }
                }
                item {
                    Text("الإيقاف يحافظ على السجلات والروابط. حذف ملف المدرس نهائيًا يظل من ملف المدرس نفسه عبر إجراء الحذف المحمي.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    detailsAccount?.let { selectedDetailsAccount ->
        MadarAccountDetailsDialog(
            account = selectedDetailsAccount,
            details = accountDetails?.takeIf { it.id == selectedDetailsAccount.id },
            isLoading = isLoadingDetails,
            canWrite = canWrite,
            onSecretaryLinkAction = { relation, targetStatus ->
                pendingSecretaryLink = relation to targetStatus
                secretaryLinkReason = ""
            },
            onDismiss = {
                detailsAccount = null
                opsViewModel.clearMadarAccountDetails()
            }
        )
    }

    val selected = pendingAccount
    if (selected != null) {
        AlertDialog(
            onDismissRequest = { pendingAccount = null },
            title = { Text(selected.actionLabel) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("الحساب: ${selected.fullName}\nالنوع: ${selected.type.labelAr}\nالحالة الحالية: ${selected.statusLabelAr}")
                    OutlinedTextField(value = reason, onValueChange = { reason = it },
                        modifier = Modifier.fillMaxWidth().testTag("madar_account_action_reason"),
                        label = { Text("سبب الإجراء (إلزامي)") }, minLines = 2)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val account = selected
                        val targetStatus = account.nextAdministrativeStatus
                        pendingAccount = null
                        principal?.let { opsViewModel.changeMadarAccountStatus(it, account, targetStatus, reason) }
                    },
                    enabled = canWrite && reason.trim().length >= 4 && !isBusy
                ) { Text("تأكيد الإجراء") }
            },
            dismissButton = { TextButton(onClick = { pendingAccount = null }) { Text("إلغاء") } }
        )
    }

    pendingSecretaryLink?.let { pending ->
        val selectedSecretary = detailsAccount
        AlertDialog(
            onDismissRequest = { if (!isBusy) pendingSecretaryLink = null },
            title = { Text(if (pending.second == "revoked") "إيقاف ارتباط السكرتير" else "إعادة تفعيل ارتباط السكرتير") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("المدرس: " + pending.first.fullName)
                    Text("سيؤثر هذا الإجراء على ارتباط السكرتير بهذا المدرس فقط، ولن يغيّر ارتباطاته مع المدرسين الآخرين.")
                    OutlinedTextField(
                        value = secretaryLinkReason, onValueChange = { secretaryLinkReason = it },
                        modifier = Modifier.fillMaxWidth().testTag("secretary_link_action_reason"),
                        label = { Text("سبب الإجراء (إلزامي)") }, minLines = 2
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = selectedSecretary
                        pendingSecretaryLink = null
                        if (target != null) principal?.let {
                            opsViewModel.changeSecretaryTeacherLinkStatus(
                                it, target.id, pending.first.id, pending.second, secretaryLinkReason
                            )
                        }
                    },
                    enabled = canWrite && secretaryLinkReason.trim().length >= 4 && !isBusy
                ) { Text("تأكيد الإجراء") }
            },
            dismissButton = { TextButton(onClick = { pendingSecretaryLink = null }, enabled = !isBusy) { Text("إلغاء") } }
        )
    }
}

@Composable
private fun AccountMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun MadarAccountCard(
    account: MadarAccount,
    canWrite: Boolean,
    onOpenTeacher: () -> Unit,
    onOpenDetails: () -> Unit,
    onChangeStatus: () -> Unit
) {
    val (background, foreground) = when {
        account.isActive -> StatusSuccessBg to StatusSuccessFg
        account.status.equals("pending", true) || account.status.equals("invited", true) -> StatusWarningBg to StatusWarningFg
        account.status.equals("archived", true) || account.status.equals("revoked", true) -> StatusInfoBg to StatusInfoFg
        else -> StatusDangerBg to StatusDangerFg
    }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), border = CardDefaults.outlinedCardBorder()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = when (account.type) {
                        MadarAccountType.TEACHER -> Icons.Default.School
                        MadarAccountType.STUDENT -> Icons.Default.AccountCircle
                        MadarAccountType.PARENT -> Icons.Default.SupervisorAccount
                        MadarAccountType.SECRETARY -> Icons.Default.Group
                    },
                    contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(account.fullName, fontWeight = FontWeight.Bold)
                    Text(account.type.labelAr, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                StatusPill(text = account.statusLabelAr, backgroundColor = background, contentColor = foreground)
            }
            account.email?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            account.phone?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (account.relatedCount > 0 && !account.relationLabel.isNullOrBlank()) {
                Text("${account.relationLabel}: ${account.relatedCount}",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (account.type == MadarAccountType.TEACHER) {
                OutlinedButton(onClick = onOpenTeacher, modifier = Modifier.fillMaxWidth()) { Text("فتح ملف المدرس") }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = onOpenDetails, modifier = Modifier.weight(1f)) {
                        Text(if (account.type == MadarAccountType.SECRETARY) "إدارة ارتباطات المدرسين" else "عرض التفاصيل")
                    }
                    if (canWrite && account.type != MadarAccountType.SECRETARY) {
                        Button(onClick = onChangeStatus, modifier = Modifier.weight(1f)) {
                            Text(account.actionLabel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MadarAccountDetailsDialog(
    account: MadarAccount,
    details: MadarAccountDetails?,
    isLoading: Boolean,
    canWrite: Boolean,
    onSecretaryLinkAction: (MadarAccountRelationship, String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(account.fullName, fontWeight = FontWeight.Bold)
                Text(account.type.labelAr, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when {
                    isLoading -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    details == null -> Text("تعذر تحميل التفاصيل. أغلق النافذة وحاول مرة أخرى.")
                    else -> {
                        Card(shape = RoundedCornerShape(14.dp)) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("بيانات الحساب", fontWeight = FontWeight.Bold)
                                Text("الحالة: " + when (details.status.lowercase()) {
                                    "active", "approved" -> "نشط"
                                    "suspended" -> "موقوف"
                                    "archived" -> "مؤرشف"
                                    "revoked" -> "تم إلغاء الارتباط"
                                    else -> details.status
                                })
                                details.email?.let { Text("البريد: " + it) }
                                details.phone?.let { Text("الهاتف: " + it) }
                            }
                        }
                        if (details.summary.isNotEmpty()) {
                            Card(shape = RoundedCornerShape(14.dp)) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("ملخص الارتباطات", fontWeight = FontWeight.Bold)
                                    details.summary.forEach { (key, value) ->
                                        val label = when (key) {
                                            "children_count" -> "إجمالي الأبناء"
                                            "active_children_count" -> "الأبناء النشطون"
                                            "linked_teachers_count" -> "المدرسون المرتبطون"
                                            "parents_count" -> "أولياء الأمور"
                                            "teachers_count" -> "المدرسون"
                                            "active_links_count" -> "الارتباطات النشطة"
                                            else -> key
                                        }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(value.toString(), fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                        Text("العلاقات المرتبطة", fontWeight = FontWeight.Bold)
                        if (details.relationships.isEmpty()) {
                            Text("لا توجد علاقات مرتبطة بهذا الحساب حالياً.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            details.relationships.forEach { relation ->
                                Card(shape = RoundedCornerShape(14.dp), border = CardDefaults.outlinedCardBorder()) {
                                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(relation.kindLabel, style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                                            Text(relation.statusLabel, style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text(relation.fullName, fontWeight = FontWeight.SemiBold)
                                        relation.detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                        relation.secondary?.takeUnless { it.startsWith("[") }?.let {
                                            Text(it, style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (account.type == MadarAccountType.SECRETARY && canWrite) {
                                            val currentStatus = relation.status.lowercase()
                                            val targetStatus = if (currentStatus == "active") "revoked" else "active"
                                            OutlinedButton(
                                                onClick = {
                                                    onSecretaryLinkAction(
                                                        relation,
                                                        if (currentStatus == "pending" || currentStatus == "invited") "revoked" else targetStatus
                                                    )
                                                },
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(when (currentStatus) {
                                                    "active" -> "إيقاف ارتباط هذا المدرس فقط"
                                                    "pending", "invited" -> "إلغاء الدعوة لهذا المدرس"
                                                    else -> "إعادة تفعيل الارتباط بهذا المدرس"
                                                })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}
