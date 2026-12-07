package com.example.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.SupportTicket
import com.example.data.SupportTicketStatus
import com.example.data.formatArabicDateShort
import com.example.ui.theme.StatusDangerBg
import com.example.ui.theme.StatusDangerFg
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.StatusInfoFg
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusSuccessFg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.StatusWarningFg
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SupportCenterScreen(
    dashboardViewModel: DashboardViewModel,
    opsViewModel: AdminOperationsViewModel,
    onBack: (() -> Unit)? = null,
    initialTicketId: String? = null,
    onInitialTicketConsumed: () -> Unit = {}
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    LaunchedEffect(Unit) {
        opsViewModel.loadSupportTickets()
    }

    val dashState by dashboardViewModel.uiState.collectAsState()
    val tickets by opsViewModel.supportTickets.collectAsState()
    val replies by opsViewModel.selectedTicketReplies.collectAsState()
    val isBusy by opsViewModel.isBusy.collectAsState()
    val statusMsg by opsViewModel.statusMessage.collectAsState()

    val principal = (dashState as? DashboardState.Success)?.adminAccountInfo?.principal
    val canWriteSupport = principal?.has(AdminPermission.SUPPORT_WRITE) == true
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var selectedStatusFilter by remember { mutableStateOf<SupportTicketStatus?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var activeTicket by remember { mutableStateOf<SupportTicket?>(null) }

    LaunchedEffect(statusMsg) {
        val msg = statusMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        opsViewModel.clearStatusMessage()
    }

    LaunchedEffect(tickets, initialTicketId) {
        val id = initialTicketId?.trim()?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        val matched = tickets.find { it.id == id || it.ticketNumber == id }
        if (matched != null) {
            activeTicket = matched
            opsViewModel.loadTicketReplies(matched.id)
        }
        onInitialTicketConsumed()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("مركز الدعم الفني والتذاكر", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { opsViewModel.loadSupportTickets() }, enabled = !isBusy) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث التذاكر")
                    }
                }
            )
        }
    ) { padding ->
        val q = searchQuery.trim()
        val filtered = remember(tickets, selectedStatusFilter, q) {
            tickets.filter { t ->
                val matchesStatus = selectedStatusFilter == null || t.status == selectedStatusFilter
                val matchesQuery = q.isBlank() ||
                    t.ticketNumber.contains(q, ignoreCase = true) ||
                    (t.teacherName?.contains(q, ignoreCase = true) == true) ||
                    t.subject.contains(q, ignoreCase = true) ||
                    t.issueType.contains(q, ignoreCase = true)
                matchesStatus && matchesQuery
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 900.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("ابحث برقم التذكرة أو اسم المدرس أو الموضوع...") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("support_search_input")
                )
            }

            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = selectedStatusFilter == null,
                        onClick = { selectedStatusFilter = null },
                        label = { Text("الكل (${tickets.size})") }
                    )
                    SupportTicketStatus.entries.forEach { st ->
                        val count = tickets.count { it.status == st }
                        FilterChip(
                            selected = selectedStatusFilter == st,
                            onClick = { selectedStatusFilter = if (selectedStatusFilter == st) null else st },
                            label = { Text("${st.labelAr} ($count)") }
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "لا توجد تذاكر دعم فني مطابقة",
                        subtitle = "تأكد من تطبيق جداول الدعم الفني (support_tickets) أو تغيير الفلتر."
                    )
                }
            } else {
                items(filtered, key = { it.id }) { ticket ->
                    SupportTicketCard(
                        ticket = ticket,
                        onClick = {
                            activeTicket = ticket
                            opsViewModel.loadTicketReplies(ticket.id)
                        }
                    )
                }
            }
        }
        }
    }

    activeTicket?.let { ticket ->
        var replyText by remember(ticket.id) { mutableStateOf("") }
        var attachmentHttps by remember(ticket.id) { mutableStateOf("") }
        var selectedStatus by remember(ticket.id) { mutableStateOf(ticket.status) }
        var closeReason by remember(ticket.id) { mutableStateOf(ticket.closeReason ?: "") }

        AlertDialog(
            onDismissRequest = { activeTicket = null },
            title = { Text("تذكرة #${ticket.ticketNumber}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(ticket.subject, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "المدرس: ${ticket.teacherName ?: "غير محدد"} • النوع: ${ticket.issueType}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(ticket.description.ifBlank { "بدون وصف إضافي" }, style = MaterialTheme.typography.bodySmall)

                    ticket.safeAttachmentUrl?.let { httpsUrl ->
                        OutlinedButton(
                            onClick = {
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(httpsUrl)))
                                } catch (_: ActivityNotFoundException) {
                                    coroutineScope.launch { snackbarHostState.showSnackbar("لا يوجد تطبيق لفتح الرابط.") }
                                }
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("فتح المرفق")
                        }
                    }

                    HorizontalDivider()
                    Text("سجل الردود (${replies.size}):", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                    if (replies.isEmpty()) {
                        Text("لا توجد ردود مسجلة حتى الآن.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        replies.forEach { rep ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            ) {
                                Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("${rep.senderName} • ${formatArabicDateShort(rep.createdAt)}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    Text(rep.message, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }

                    if (canWriteSupport && principal != null) {
                        HorizontalDivider()
                        OutlinedTextField(
                            value = replyText,
                            onValueChange = { replyText = it },
                            label = { Text("كتابة رد إداري") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = attachmentHttps,
                            onValueChange = { attachmentHttps = it },
                            label = { Text("رابط مرفق آمن https:// (اختياري)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                val safeAtt = attachmentHttps.trim().takeIf { it.startsWith("https://", ignoreCase = true) }
                                opsViewModel.replyToTicket(principal, ticket.id, replyText.trim(), safeAtt)
                                replyText = ""
                                attachmentHttps = ""
                            },
                            enabled = !isBusy && replyText.isNotBlank(),
                            modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("إرسال الرد")
                        }

                        HorizontalDivider()
                        Text("تحديث حالة التذكرة:", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SupportTicketStatus.entries.forEach { st ->
                                FilterChip(
                                    selected = selectedStatus == st,
                                    onClick = { selectedStatus = st },
                                    label = { Text(st.labelAr) }
                                )
                            }
                        }
                        if (selectedStatus in setOf(SupportTicketStatus.RESOLVED, SupportTicketStatus.CLOSED)) {
                            OutlinedTextField(
                                value = closeReason,
                                onValueChange = { closeReason = it },
                                label = { Text("سبب الإغلاق / الحل (إلزامي)") },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        val needsReason = selectedStatus in setOf(SupportTicketStatus.RESOLVED, SupportTicketStatus.CLOSED)
                        OutlinedButton(
                            onClick = {
                                opsViewModel.updateTicketStatus(
                                    principal = principal,
                                    ticketId = ticket.id,
                                    status = selectedStatus,
                                    assignedAdminId = principal.userId.ifBlank { null },
                                    reason = closeReason.trim().ifBlank { null }
                                )
                                activeTicket = null
                            },
                            enabled = !isBusy && (!needsReason || closeReason.isNotBlank()),
                            modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize()
                        ) {
                            Text("حفظ الحالة الجديدة")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { activeTicket = null }) { Text("إغلاق") }
            }
        )
    }
}

@Composable
private fun SupportTicketCard(
    ticket: SupportTicket,
    onClick: () -> Unit
) {
    val (bg, fg) = when (ticket.status) {
        SupportTicketStatus.NEW -> StatusDangerBg to StatusDangerFg
        SupportTicketStatus.IN_PROGRESS -> StatusInfoBg to StatusInfoFg
        SupportTicketStatus.NEEDS_INFO -> StatusWarningBg to StatusWarningFg
        SupportTicketStatus.RESOLVED,
        SupportTicketStatus.CLOSED -> StatusSuccessBg to StatusSuccessFg
    }
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("support_ticket_${ticket.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.SupportAgent, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("#${ticket.ticketNumber} • ${ticket.subject}", fontWeight = FontWeight.Bold)
                }
                StatusPill(ticket.status.labelAr, bg, fg)
            }
            Text(
                "المدرس: ${ticket.teacherName ?: "غير محدد"} • النوع: ${ticket.issueType}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "المسؤول: ${ticket.assignedAdminName ?: "غير معيّن"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    formatArabicDateShort(ticket.updatedAt ?: ticket.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
