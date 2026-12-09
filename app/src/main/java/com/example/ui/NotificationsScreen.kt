package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminInboxNotification
import com.example.data.AdminPermission
import com.example.data.BroadcastTargetScope
import com.example.data.NotificationEventType
import com.example.data.TeacherBroadcastLogItem
import com.example.data.formatArabicDateShort
import com.example.ui.theme.StatusDangerBg
import com.example.ui.theme.StatusDangerFg
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.StatusInfoFg
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusSuccessFg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.StatusWarningFg

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NotificationsScreen(
    dashboardViewModel: DashboardViewModel,
    opsViewModel: AdminOperationsViewModel,
    onNavigateToTarget: (route: String, entityId: String?) -> Unit,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    LaunchedEffect(Unit) {
        opsViewModel.loadNotificationsCenter()
    }

    val dashState by dashboardViewModel.uiState.collectAsState()
    val inbox by opsViewModel.inboxNotifications.collectAsState()
    val history by opsViewModel.broadcastHistory.collectAsState()
    val isBusy by opsViewModel.isBusy.collectAsState()
    val statusMsg by opsViewModel.statusMessage.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(statusMsg) {
        val msg = statusMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        opsViewModel.clearStatusMessage()
    }

    val principal = (dashState as? DashboardState.Success)?.adminAccountInfo?.principal
    val canSendBroadcast = principal?.has(AdminPermission.NOTIFICATIONS_SEND) == true
    val teachers = (dashState as? DashboardState.Success)?.teachers.orEmpty()
    val plans = (dashState as? DashboardState.Success)?.plans.orEmpty()

    var activeTab by remember { mutableIntStateOf(0) }
    var selectedTypeFilter by remember { mutableStateOf<NotificationEventType?>(null) }

    var scope by remember { mutableStateOf(BroadcastTargetScope.ALL) }
    var selectedTeacherId by remember { mutableStateOf<String?>(null) }
    var selectedPlanId by remember { mutableStateOf<String?>(null) }
    var selectedAccountStatus by remember { mutableStateOf("active") }
    var broadcastTitle by remember { mutableStateOf("") }
    var broadcastBody by remember { mutableStateOf("") }
    var showConfirmSend by remember { mutableStateOf(false) }

    val expectedRecipients = remember(scope, selectedTeacherId, selectedPlanId, selectedAccountStatus, teachers) {
        opsViewModel.estimateBroadcastRecipients(
            scope = scope,
            selectedTeacherId = selectedTeacherId,
            selectedPlanId = selectedPlanId,
            selectedStatus = selectedAccountStatus,
            teachers = teachers
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("مركز الإشعارات والتنبيهات", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                    }
                },
                actions = {
                    if (activeTab == 0 && inbox.any { !it.isRead }) {
                        IconButton(
                            onClick = { opsViewModel.markNotificationRead(null, markAll = true) },
                            modifier = Modifier.testTag("notifications_mark_all_read")
                        ) {
                            Icon(Icons.Default.DoneAll, contentDescription = "تحديد الكل كمقروء")
                        }
                    }
                    IconButton(onClick = { opsViewModel.loadNotificationsCenter() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث الإشعارات")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (canSendBroadcast) {
                PrimaryTabRow(selectedTabIndex = activeTab) {
                    Tab(
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        text = {
                            val unread = inbox.count { !it.isRead }
                            Text(if (unread > 0) "صندوق الوارد ($unread)" else "صندوق الوارد")
                        }
                    )
                    Tab(
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        text = { Text("إرسال إشعار للمدرسين") }
                    )
                }
            }

            if (activeTab == 0) {
                val filteredInbox = remember(inbox, selectedTypeFilter) {
                    if (selectedTypeFilter == null) inbox else inbox.filter { it.eventType == selectedTypeFilter }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 900.dp)
                        .align(Alignment.CenterHorizontally),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedTypeFilter == null,
                                onClick = { selectedTypeFilter = null },
                                label = { Text("الكل (${inbox.size})") }
                            )
                            NotificationEventType.entries.forEach { ev ->
                                val count = inbox.count { it.eventType == ev }
                                if (count > 0) {
                                    FilterChip(
                                        selected = selectedTypeFilter == ev,
                                        onClick = { selectedTypeFilter = if (selectedTypeFilter == ev) null else ev },
                                        label = { Text("${ev.labelAr} ($count)") }
                                    )
                                }
                            }
                        }
                    }

                    if (filteredInbox.isEmpty()) {
                        item {
                            EmptyStateCard(
                                title = "لا توجد إشعارات محفوظة في الصندوق",
                                subtitle = "ستظهر هنا أحداث المدرسين الجدد وطلبات الدفع والانتهاء والتذاكر والتنبيهات التقنية."
                            )
                        }
                    } else {
                        items(filteredInbox, key = { it.id }) { item ->
                            InboxNotificationCard(
                                item = item,
                                onClick = {
                                    if (!item.isRead) {
                                        opsViewModel.markNotificationRead(item.id, markAll = false)
                                    }
                                    onNavigateToTarget(item.targetRoute, item.entityId)
                                }
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 900.dp)
                        .align(Alignment.CenterHorizontally),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = CardDefaults.outlinedCardBorder()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("إنشاء إشعار موجه للمدرسين (FCM Push)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                                Text("الفئة المستهدفة", style = MaterialTheme.typography.labelLarge)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    BroadcastTargetScope.entries.forEach { targetScope ->
                                        FilterChip(
                                            selected = scope == targetScope,
                                            onClick = { scope = targetScope },
                                            label = { Text(targetScope.labelAr) }
                                        )
                                    }
                                }

                                when (scope) {
                                    BroadcastTargetScope.TEACHER -> {
                                        Text("اختر المدرس المستهدف:", style = MaterialTheme.typography.labelMedium)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            teachers.take(15).forEach { t ->
                                                FilterChip(
                                                    selected = selectedTeacherId == t.id,
                                                    onClick = { selectedTeacherId = t.id },
                                                    label = { Text(t.full_name) }
                                                )
                                            }
                                        }
                                    }
                                    BroadcastTargetScope.PLAN -> {
                                        Text("اختر الباقة المستهدفة:", style = MaterialTheme.typography.labelMedium)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            plans.forEach { p ->
                                                FilterChip(
                                                    selected = selectedPlanId == p.id,
                                                    onClick = { selectedPlanId = p.id },
                                                    label = { Text(p.name) }
                                                )
                                            }
                                        }
                                    }
                                    BroadcastTargetScope.STATUS -> {
                                        Text("اختر الحالة:", style = MaterialTheme.typography.labelMedium)
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf("active" to "نشط", "trial" to "تجريبي", "expired" to "منتهي", "suspended" to "موقوف").forEach { (k, label) ->
                                                FilterChip(
                                                    selected = selectedAccountStatus == k,
                                                    onClick = { selectedAccountStatus = k },
                                                    label = { Text(label) }
                                                )
                                            }
                                        }
                                    }
                                    BroadcastTargetScope.ALL -> Unit
                                }

                                OutlinedTextField(
                                    value = broadcastTitle,
                                    onValueChange = { broadcastTitle = it },
                                    label = { Text("عنوان الإشعار") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("broadcast_title_input")
                                )

                                OutlinedTextField(
                                    value = broadcastBody,
                                    onValueChange = { broadcastBody = it },
                                    label = { Text("نص الرسالة") },
                                    minLines = 3,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("broadcast_body_input")
                                )

                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("معاينة فورية:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                        Text(broadcastTitle.ifBlank { "عنوان الإشعار سيظهر هنا" }, fontWeight = FontWeight.Bold)
                                        Text(broadcastBody.ifBlank { "محتوى الرسالة للمدرس سيظهر هنا..." }, style = MaterialTheme.typography.bodySmall)
                                        Text("العدد المتوقع للمستلمين: $expectedRecipients مدرس", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                }

                                Button(
                                    onClick = { showConfirmSend = true },
                                    enabled = !isBusy && broadcastTitle.isNotBlank() && broadcastBody.isNotBlank() && expectedRecipients > 0,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .testTag("broadcast_send_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text("مراجعة وإرسال الإشعار ($expectedRecipients)")
                                }
                            }
                        }
                    }

                    item {
                        Text("سجل الإشعارات المرسلة للمدرسين", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }

                    if (history.isEmpty()) {
                        item {
                            EmptyStateCard(
                                title = "لم يتم إرسال إشعارات جماعية بعد",
                                subtitle = "ستظهر هنا عمليات الإرسال مع العدد المتوقع والمنفذ."
                            )
                        }
                    } else {
                        items(history, key = { it.id }) { logItem ->
                            BroadcastHistoryCard(logItem)
                        }
                    }
                }
            }
        }
    }

    if (showConfirmSend && principal != null) {
        AlertDialog(
            onDismissRequest = { showConfirmSend = false },
            title = { Text("تأكيد إرسال الإشعار") },
            text = {
                Text("سيتم إرسال الإشعار \"${broadcastTitle.trim()}\" إلى حوالي $expectedRecipients مدرس عبر FCM وتسجيله في السجل الإداري.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        val filters = buildMap {
                            if (scope == BroadcastTargetScope.TEACHER && selectedTeacherId != null) put("teacher_id", selectedTeacherId!!)
                            if (scope == BroadcastTargetScope.PLAN && selectedPlanId != null) put("plan_id", selectedPlanId!!)
                            if (scope == BroadcastTargetScope.STATUS) put("status", selectedAccountStatus)
                        }
                        opsViewModel.sendBroadcast(
                            principal = principal,
                            scope = scope,
                            filterMap = filters,
                            title = broadcastTitle.trim(),
                            body = broadcastBody.trim()
                        )
                        broadcastTitle = ""
                        broadcastBody = ""
                        showConfirmSend = false
                    }
                ) {
                    Text("إرسال الآن")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmSend = false }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun InboxNotificationCard(
    item: AdminInboxNotification,
    onClick: () -> Unit
) {
    val (bg, fg) = when (item.eventType) {
        NotificationEventType.CONNECTION_OR_SYSTEM_ALERT,
        NotificationEventType.SUBSCRIPTION_EXPIRED -> StatusDangerBg to StatusDangerFg
        NotificationEventType.NEW_SUBSCRIPTION_REQUEST,
        NotificationEventType.NEW_PAYMENT_PROOF,
        NotificationEventType.SUBSCRIPTION_EXPIRING -> StatusWarningBg to StatusWarningFg
        NotificationEventType.TEACHER_ACCOUNT_APPROVED -> StatusSuccessBg to StatusSuccessFg
        else -> StatusInfoBg to StatusInfoFg
    }
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inbox_notification_${item.id}"),
        colors = CardDefaults.cardColors(
            containerColor = if (item.isRead) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.18f)
        ),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Notifications, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
                    Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                StatusPill(
                    text = if (item.isRead) "مقروء" else "جديد",
                    backgroundColor = bg,
                    contentColor = fg
                )
            }
            Text(item.body, style = MaterialTheme.typography.bodySmall)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("${item.eventType.labelAr} • ${item.source}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(formatArabicDateShort(item.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun BroadcastHistoryCard(item: TeacherBroadcastLogItem) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(item.title, fontWeight = FontWeight.Bold)
                StatusPill(
                    text = when (item.status) {
                        "queued" -> "قيد الإرسال"
                        "completed" -> "اكتمل"
                        "completed_with_errors" -> "اكتمل مع أخطاء"
                        else -> item.status
                    },
                    backgroundColor = StatusInfoBg,
                    contentColor = StatusInfoFg
                )
            }
            Text(item.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "النطاق: ${item.targetScope} • المستهدفون: ${item.expectedRecipients} • قبل Firebase: ${item.sentCount} • فشل: ${item.failedCount} • بلا جهاز: ${item.noTokenCount} • بالانتظار: ${item.queuedCount}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                formatArabicDateShort(item.createdAt),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
