package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.alerts.FcmTokenManager
import com.example.ui.theme.StatusDangerBg
import com.example.ui.theme.StatusDangerFg
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusSuccessFg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.StatusWarningFg

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SystemHealthScreen(
    dashboardViewModel: DashboardViewModel,
    opsViewModel: AdminOperationsViewModel,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    val dashState by dashboardViewModel.uiState.collectAsState()
    val connErrors by dashboardViewModel.connectionErrors.collectAsState()
    val health by opsViewModel.systemHealth.collectAsState()
    val isBusy by opsViewModel.isBusy.collectAsState()

    val context = LocalContext.current
    val fcmConfigured = remember(context) { FcmTokenManager.isFirebaseConfigured(context) }
    val lastSyncLabel = (dashState as? DashboardState.Success)?.extendedStats?.lastUpdatedLabel ?: "غير متاح"

    LaunchedEffect(Unit) {
        opsViewModel.checkSystemHealth(connErrors, lastSyncLabel, fcmConfigured)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("صحة النظام ومراقبة الاتصال", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { opsViewModel.checkSystemHealth(connErrors, lastSyncLabel, fcmConfigured) },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("system_health_refresh_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "فحص الاتصال الآن")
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
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (health.isSupabaseReachable) StatusSuccessBg.copy(alpha = 0.55f)
                        else StatusDangerBg.copy(alpha = 0.55f)
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (health.isSupabaseReachable) Icons.Default.CloudDone else Icons.Default.CloudOff,
                            contentDescription = null,
                            tint = if (health.isSupabaseReachable) StatusSuccessFg else StatusDangerFg,
                            modifier = Modifier.size(32.dp)
                        )
                        Column {
                            Text(
                                text = if (health.isSupabaseReachable) "الاتصال بـ Supabase متاح ومستقر" else "تعذر التحقق من الاتصال بالخادم",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (health.isSupabaseReachable) StatusSuccessFg else StatusDangerFg
                            )
                            Text(
                                text = "زمن الاستجابة الفعلي: ${health.latencyMs?.let { "$it ms" } ?: "—"} • ${health.serverCheckStatus}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = CardDefaults.outlinedCardBorder()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("معلومات التشغيل والمزامنة", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        HorizontalDivider()
                        HealthKeyValueRow("إصدار التطبيق", health.appVersion)
                        HealthKeyValueRow("آخر مزامنة للبيانات", health.lastSyncLabel)
                        HealthKeyValueRow(
                            "تهيئة FCM Push",
                            if (health.fcmTokenRegistered) "مُهيأ وجاهز" else "غير مكتمل (يتبع تنبيهات الخلفية)"
                        )
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = CardDefaults.outlinedCardBorder()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("جاهزية جداول الخادم والـ Migrations", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        HorizontalDivider()
                        if (health.backendTablesStatus.isEmpty()) {
                            Text("اضغط تحديث لإجراء فحص فعلي للجداول.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            health.backendTablesStatus.forEach { (table, ready) ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(table, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                    StatusPill(
                                        text = if (ready) "متاح" else "غير مطبّق بعد",
                                        backgroundColor = if (ready) StatusSuccessBg else StatusWarningBg,
                                        contentColor = if (ready) StatusSuccessFg else StatusWarningFg
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (health.missingBackendCapabilities.isNotEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = StatusWarningBg.copy(alpha = 0.5f))
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("قدرات تتطلب تطبيق Migration الخادم:", fontWeight = FontWeight.Bold, color = StatusWarningFg)
                            health.missingBackendCapabilities.forEach { name ->
                                Text("• $name (متاحة بعد تنفيذ 20261207_midar_admin_full_control.sql)", style = MaterialTheme.typography.bodySmall, color = StatusWarningFg)
                            }
                        }
                    }
                }
            }

            item {
                Text("سجل أخطاء الاتصال والأعطال بالجلسة (${connErrors.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }

            if (connErrors.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = CardDefaults.outlinedCardBorder()
                    ) {
                        Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = StatusSuccessFg)
                            Text("لم تُسجل أخطاء اتصال أو خادم في هذه الجلسة.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            } else {
                items(connErrors, key = { it.id }) { err ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = StatusDangerBg.copy(alpha = 0.45f))
                    ) {
                        Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = StatusDangerFg)
                            Column {
                                Text("${err.source} • ${err.timestampLabel}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = StatusDangerFg)
                                Text(err.message, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun HealthKeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
    }
}
