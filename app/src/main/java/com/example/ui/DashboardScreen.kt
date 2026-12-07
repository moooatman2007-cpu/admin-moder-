package com.example.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CardMembership
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.DashboardTimeFilter
import com.example.data.formatCurrencyEgp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    viewModel: DashboardViewModel,
    onNavigateToTeachers: () -> Unit,
    onNavigateToSubscriptions: () -> Unit = {},
    onNavigateToPlans: () -> Unit = {},
    onNavigateToPayments: () -> Unit = {},
    onNavigateToAuditLogs: () -> Unit = {},
    onNavigateToSettings: () -> Unit = {},
    onLogout: () -> Unit = {},
    onOpenDrawer: (() -> Unit)? = null,
    onNavigateToStudents: () -> Unit = {},
    onNavigateToNotifications: () -> Unit = {},
    onNavigateToSupport: () -> Unit = {},
    onNavigateToReports: () -> Unit = {},
    onNavigateToSystemHealth: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsState()
    val selectedTimeFilter by viewModel.selectedTimeFilter.collectAsState()
    var showLogoutDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("لوحة إدارة MIDAR", fontWeight = FontWeight.Bold)
                        val lastUpd = (uiState as? DashboardState.Success)?.extendedStats?.lastUpdatedLabel
                        Text(
                            text = if (!lastUpd.isNullOrBlank()) "آخر تحديث: $lastUpd" else "الإدارة المركزية للمنصة",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    if (onOpenDrawer != null) {
                        IconButton(
                            onClick = onOpenDrawer,
                            modifier = Modifier.testTag("dashboard_menu_button")
                        ) {
                            Icon(Icons.Default.Menu, contentDescription = "القائمة الجانبية")
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.loadData() },
                        modifier = Modifier.testTag("dashboard_refresh_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث البيانات")
                    }
                    IconButton(onClick = onNavigateToNotifications) {
                        Icon(Icons.Default.PendingActions, contentDescription = "مركز الإشعارات")
                    }
                    IconButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "الإعدادات والحساب")
                    }
                    IconButton(onClick = { showLogoutDialog = true }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                            contentDescription = "تسجيل الخروج",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        if (showLogoutDialog) {
            AlertDialog(
                onDismissRequest = { showLogoutDialog = false },
                title = { Text("تسجيل الخروج") },
                text = { Text("هل أنت متأكد من رغبتك في تسجيل الخروج ومغادرة لوحة إدارة MIDAR؟") },
                confirmButton = {
                    Button(
                        onClick = {
                            showLogoutDialog = false
                            onLogout()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("تسجيل الخروج")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showLogoutDialog = false }) {
                        Text("إلغاء")
                    }
                }
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (val state = uiState) {
                is DashboardState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            CircularProgressIndicator()
                            Text(
                                "جاري تحميل مؤشرات منصة MIDAR...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                is DashboardState.Error -> {
                    ErrorRetryCard(
                        message = state.message,
                        onRetry = { viewModel.loadData() }
                    )
                }
                is DashboardState.Success -> {
                    val stats = state.stats
                    val principal = state.adminAccountInfo.principal
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // Time Range Filter Chips
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DashboardTimeFilter.entries.forEach { tf ->
                                FilterChip(
                                    selected = selectedTimeFilter == tf,
                                    onClick = { viewModel.setTimeFilter(tf) },
                                    label = { Text(tf.labelAr) }
                                )
                            }
                        }

                        // Admin Identity Banner
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "مركز قيادة MIDAR",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = state.adminAccountInfo.email.ifBlank { "Platform Admin" },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${principal.role.labelAr} • ${state.adminAccountInfo.projectRef}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusPill(
                                    text = if (state.adminAccountInfo.isAdminRpcVerified) "صلاحية موثقة" else "Platform Admin",
                                    backgroundColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }

                        DashboardBackgroundAlertsCard(onOpenSettings = onNavigateToSettings)

                        if (state.sectionWarnings.isNotEmpty()) {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f)
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    state.sectionWarnings.forEach { warning ->
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Warning,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.tertiary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = warning,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Section 1: Teachers Overview
                        Text(
                            text = "حالة المدرسين",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DashboardStatCard(
                                title = "إجمالي المدرسين",
                                value = stats.totalTeachers.toString(),
                                icon = Icons.Default.School,
                                containerColor = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.weight(1f)
                            )
                            DashboardStatCard(
                                title = "المدرسون النشطون",
                                value = stats.activeTeachers.toString(),
                                icon = Icons.Default.CheckCircle,
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DashboardStatCard(
                                title = "طلبات معلقة (Pending)",
                                value = stats.pendingTeachers.toString(),
                                icon = Icons.Default.HourglassTop,
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                                modifier = Modifier.weight(1f)
                            )
                            DashboardStatCard(
                                title = "المدرسون الموقوفون",
                                value = stats.suspendedTeachers.toString(),
                                icon = Icons.Default.PauseCircle,
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Section 2: Subscriptions Breakdown
                        Text(
                            text = "مؤشرات الاشتراكات",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DashboardStatCard(
                                title = "الاشتراكات النشطة",
                                value = stats.activeSubscriptions.toString(),
                                icon = Icons.Default.Verified,
                                containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                modifier = Modifier.weight(1f)
                            )
                            DashboardStatCard(
                                title = "تنتهي قريباً (7 أيام)",
                                value = stats.expiringSoonSubscriptions.toString(),
                                icon = Icons.Default.Schedule,
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f),
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DashboardStatCard(
                                title = "الاشتراكات المنتهية",
                                value = stats.expiredSubscriptions.toString(),
                                icon = Icons.Default.PendingActions,
                                containerColor = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.weight(1f)
                            )
                            DashboardStatCard(
                                title = "إجمالي الطلاب",
                                value = stats.totalStudents.toString(),
                                icon = Icons.Default.Group,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Section 3: Financial & Payment Requests (RBAC gated)
                        if (principal.hasAny(AdminPermission.REVENUE_READ, AdminPermission.PAYMENTS_READ)) {
                            Text(
                                text = "طلبات الدفع والإيرادات المعتمدة",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                DashboardStatCard(
                                    title = "طلبات دفع قيد المراجعة",
                                    value = (stats.pendingPaymentRequestsCount + stats.underReviewPaymentRequestsCount).toString(),
                                    subtitle = "بقيمة ${formatCurrencyEgp(stats.pendingPaymentRequestsValue)} (غير محصّلة)",
                                    icon = Icons.Default.Payments,
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f),
                                    modifier = Modifier.weight(1f)
                                )
                                DashboardStatCard(
                                    title = "الإيرادات المحصّلة فعلاً",
                                    value = stats.collectedRevenue?.let { formatCurrencyEgp(it) } ?: "0 ج.م",
                                    subtitle = "الإجمالي العام المعتمد",
                                    icon = Icons.Default.AccountBalanceWallet,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Text(
                                text = "تقرير الإيرادات حسب نوع الاشتراك (معتمد فقط)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                DashboardStatCard(
                                    title = "الإيرادات الشهرية",
                                    value = formatCurrencyEgp(stats.monthlyRevenue),
                                    subtitle = "${stats.monthlyCount} اشتراك شهري",
                                    icon = Icons.Default.Payments,
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f),
                                    modifier = Modifier.weight(1f)
                                )
                                DashboardStatCard(
                                    title = "الإيرادات السنوية",
                                    value = formatCurrencyEgp(stats.annualRevenue),
                                    subtitle = "${stats.annualCount} اشتراك سنوي",
                                    icon = Icons.Default.Verified,
                                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            RevenueBarChartCard(series = stats.revenueSeries)
                        }

                        DashboardExtendedMetricsSection(
                            extended = state.extendedStats,
                            currentMonthRevenue = stats.monthlyRevenue,
                            principal = principal
                        )

                        DashboardRecentActivitiesCard(extended = state.extendedStats)

                        DashboardControlCenterModulesRow(
                            principal = principal,
                            onNavigateToStudents = onNavigateToStudents,
                            onNavigateToNotifications = onNavigateToNotifications,
                            onNavigateToSupport = onNavigateToSupport,
                            onNavigateToReports = onNavigateToReports,
                            onNavigateToSystemHealth = onNavigateToSystemHealth
                        )

                        // Quick Navigation Console
                        Text(
                            text = "الوصول السريع للأقسام الإدارية",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onNavigateToTeachers,
                                    modifier = Modifier.weight(1f).height(50.dp)
                                ) {
                                    Icon(Icons.Default.School, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("المدرسون (${stats.totalTeachers})")
                                }
                                OutlinedButton(
                                    onClick = onNavigateToSubscriptions,
                                    modifier = Modifier.weight(1f).height(50.dp)
                                ) {
                                    Icon(Icons.Default.CardMembership, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("الاشتراكات")
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onNavigateToPayments,
                                    modifier = Modifier.weight(1f).height(50.dp)
                                ) {
                                    Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("طلبات الدفع (${stats.pendingPaymentRequestsCount + stats.underReviewPaymentRequestsCount})")
                                }
                                OutlinedButton(
                                    onClick = onNavigateToPlans,
                                    modifier = Modifier.weight(1f).height(50.dp)
                                ) {
                                    Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("الخطط (${state.plans.size})")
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
fun DashboardStatCard(
    title: String,
    value: String,
    icon: ImageVector,
    containerColor: Color,
    modifier: Modifier = Modifier,
    subtitle: String? = null
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = CardDefaults.outlinedCardBorder(),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .padding(14.dp)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
