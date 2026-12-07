package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AuditLog
import com.example.data.formatArabicDateShort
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
fun AuditLogsScreen(
    viewModel: DashboardViewModel,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    LaunchedEffect(Unit) {
        viewModel.loadAuditLogs()
    }

    val auditState by viewModel.auditLogsState.collectAsState()
    val dashboardState by viewModel.uiState.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var selectedStatusFilter by remember { mutableStateOf("الكل") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("سجل العمليات (Audit Logs)", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.loadAuditLogs() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث السجل")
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
            when (val state = auditState) {
                is AuditLogsState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                is AuditLogsState.Error -> {
                    ErrorRetryCard(message = state.message, onRetry = { viewModel.loadAuditLogs() })
                }
                is AuditLogsState.Success -> {
                    val teacherNames = remember(dashboardState) {
                        (dashboardState as? DashboardState.Success)
                            ?.teachers
                            ?.associate { it.id to it.full_name }
                            ?: emptyMap()
                    }

                    val filteredLogs = remember(state.logs, searchQuery, selectedStatusFilter) {
                        state.logs.filter { log ->
                            val q = searchQuery.trim()
                            val matchesSearch = q.isBlank() ||
                                log.action.contains(q, ignoreCase = true) ||
                                log.actionLabelArabic.contains(q, ignoreCase = true) ||
                                log.summaryText.contains(q, ignoreCase = true) ||
                                (log.teacherIdFromDetails?.contains(q, ignoreCase = true) == true) ||
                                (log.teacherNameFromDetails?.contains(q, ignoreCase = true) == true)

                            val matchesStatus = when (selectedStatusFilter) {
                                "ناجحة" -> log.resultStatus.uppercase() in setOf("SUCCESS", "RECORDED")
                                "مكتملة جزئياً / فاشلة" -> log.resultStatus.uppercase() in setOf("FAILED", "PARTIAL_FAILURE")
                                else -> true
                            }
                            matchesSearch && matchesStatus
                        }
                    }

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
                                placeholder = { Text("ابحث في نوع العملية أو التفاصيل أو المعرف...") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "بحث") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("audit_logs_search_input")
                            )
                        }

                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(listOf("الكل", "ناجحة", "مكتملة جزئياً / فاشلة")) { filter ->
                                    FilterChip(
                                        selected = selectedStatusFilter == filter,
                                        onClick = { selectedStatusFilter = filter },
                                        label = { Text(filter) }
                                    )
                                }
                            }
                        }

                        item {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            ) {
                                Text(
                                    text = "سجل رقابي غير قابل للتعديل أو الحذف (عرض فقط)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        if (filteredLogs.isEmpty()) {
                            item {
                                EmptyStateCard(
                                    title = "لا توجد عمليات مسجلة",
                                    subtitle = "لا توجد سجلات مطابقة في جدول admin_audit_logs."
                                )
                            }
                        } else {
                            items(
                                filteredLogs,
                                key = { it.id ?: "${it.action}-${it.created_at}-${it.target_teacher_id}" }
                            ) { log ->
                                val resolvedTeacherName = log.teacherNameFromDetails
                                    ?: log.teacherIdFromDetails?.let { teacherNames[it] }
                                AuditLogCard(log = log, resolvedTeacherName = resolvedTeacherName)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditLogCard(log: AuditLog, resolvedTeacherName: String?) {
    val (statusLabel, bg, fg) = when (log.resultStatus.uppercase()) {
        "FAILED" -> Triple("فشل", StatusDangerBg, StatusDangerFg)
        "PARTIAL_FAILURE" -> Triple("فشل جزئي", StatusWarningBg, StatusWarningFg)
        "SUCCESS" -> Triple("نجاح", StatusSuccessBg, StatusSuccessFg)
        else -> Triple("مسجل", StatusInfoBg, StatusInfoFg)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(log.actionLabelArabic, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                }
                StatusPill(text = statusLabel, backgroundColor = bg, contentColor = fg)
            }

            resolvedTeacherName?.let {
                Text("المدرس المستهدف: $it", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            }

            if (!log.entityType.isNullOrBlank() || !log.entityId.isNullOrBlank()) {
                Text(
                    "الكيان: ${log.entityType ?: "سجل"} (${log.entityId?.take(12) ?: "-"})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Text(log.summaryText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            log.reasonText?.let { reason ->
                Text("السبب الموثق: $reason", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            }
            log.previousValueSummary?.let { prev ->
                Text("القيمة السابقة: $prev", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            log.newValueSummary?.let { next ->
                Text("القيمة الجديدة: $next", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            log.requestId?.let { reqId ->
                Text("معرف الطلب: $reqId", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "الحدث: ${log.action.ifBlank { "—" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    formatArabicDateShort(log.created_at),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            log.admin_id?.let { adminId ->
                Text(
                    "المنفذ: ${adminId.take(8)}...",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
