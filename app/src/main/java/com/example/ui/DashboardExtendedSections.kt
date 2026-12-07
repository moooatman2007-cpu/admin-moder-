package com.example.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.AdminPrincipal
import com.example.data.ExtendedDashboardStats
import com.example.data.RecentPlatformActivity
import com.example.data.formatCurrencyEgp

@Composable
fun DashboardExtendedMetricsSection(
    extended: ExtendedDashboardStats,
    currentMonthRevenue: Double,
    principal: AdminPrincipal
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "مؤشرات التسجيل والاشتراكات التفصيلية",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            DashboardStatCard(
                title = "مسجلون جدد اليوم",
                value = extended.newTeachersToday.toString(),
                subtitle = "خلال الشهر: ${extended.newTeachersThisMonth}",
                icon = Icons.Default.TrendingUp,
                containerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.weight(1f)
            )
            DashboardStatCard(
                title = "تسجيلات غير مكتملة",
                value = extended.incompleteRegistrationsCount.toString(),
                subtitle = "تحتاج استكمال بيانات",
                icon = Icons.Default.People,
                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f),
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            DashboardStatCard(
                title = "اشتراكات مجانية",
                value = extended.freeSubscriptionsCount.toString(),
                subtitle = "ملغاة: ${extended.cancelledSubscriptionsCount}",
                icon = Icons.Default.Analytics,
                containerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.weight(1f)
            )
            if (principal.has(AdminPermission.REVENUE_READ)) {
                DashboardStatCard(
                    title = "إيرادات اليوم",
                    value = formatCurrencyEgp(extended.revenueToday),
                    subtitle = "الشهر السابق: ${formatCurrencyEgp(extended.previousPeriodRevenue)}",
                    icon = Icons.Default.TrendingUp,
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (principal.has(AdminPermission.REVENUE_READ) && extended.revenueByPlan.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = CardDefaults.outlinedCardBorder()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "الإيرادات والمشتركون حسب الباقة",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    extended.revenueByPlan.forEach { item ->
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.planName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "المشتركون: ${item.subscriberCount} • الدفعات المعتمدة: ${item.approvedPaymentsCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = formatCurrencyEgp(item.totalRevenue),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DashboardRecentActivitiesCard(
    extended: ExtendedDashboardStats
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
            Text(
                text = "آخر الأنشطة على المنصة",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            RecentFeedGroup("أحدث التسجيلات", extended.recentRegistrations)
            RecentFeedGroup("أحدث طلبات الدفع", extended.recentPayments)
            RecentFeedGroup("آخر العمليات الإدارية", extended.recentAdminOperations)
        }
    }
}

@Composable
private fun RecentFeedGroup(title: String, items: List<RecentPlatformActivity>) {
    if (items.isEmpty()) return
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
    items.take(3).forEach { act ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(act.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                Text(
                    act.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            act.timestamp?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun DashboardControlCenterModulesRow(
    principal: AdminPrincipal,
    onNavigateToStudents: () -> Unit,
    onNavigateToNotifications: () -> Unit,
    onNavigateToSupport: () -> Unit,
    onNavigateToReports: () -> Unit,
    onNavigateToSystemHealth: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "وحدات مركز التحكم الشامل",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (principal.has(AdminPermission.STUDENTS_READ)) {
                OutlinedButton(
                    onClick = onNavigateToStudents,
                    modifier = Modifier.weight(1f).height(48.dp).testTag("quick_students_button")
                ) {
                    Icon(Icons.Default.People, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("الطلاب")
                }
            }
            if (principal.has(AdminPermission.NOTIFICATIONS_READ)) {
                OutlinedButton(
                    onClick = onNavigateToNotifications,
                    modifier = Modifier.weight(1f).height(48.dp).testTag("quick_notifications_button")
                ) {
                    Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("الإشعارات")
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (principal.has(AdminPermission.SUPPORT_READ)) {
                OutlinedButton(
                    onClick = onNavigateToSupport,
                    modifier = Modifier.weight(1f).height(48.dp).testTag("quick_support_button")
                ) {
                    Icon(Icons.Default.SupportAgent, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("الدعم الفني")
                }
            }
            if (principal.has(AdminPermission.REPORTS_VIEW)) {
                OutlinedButton(
                    onClick = onNavigateToReports,
                    modifier = Modifier.weight(1f).height(48.dp).testTag("quick_reports_button")
                ) {
                    Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("التقارير")
                }
            }
        }
        if (principal.has(AdminPermission.SYSTEM_HEALTH_READ)) {
            OutlinedButton(
                onClick = onNavigateToSystemHealth,
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("quick_health_button")
            ) {
                Icon(Icons.Default.HealthAndSafety, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("حالة النظام والاتصال ومراقبة الأخطاء")
            }
        }
    }
}
