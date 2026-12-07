package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.RevenuePeriodPoint
import com.example.data.formatCurrencyEgp
import com.example.ui.theme.StatusDangerBg
import com.example.ui.theme.StatusDangerFg
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.StatusInfoFg
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusSuccessFg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.StatusWarningFg

@Composable
fun StatusPill(
    text: String,
    backgroundColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = backgroundColor,
        modifier = modifier
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun AccountStatusBadge(status: String?, modifier: Modifier = Modifier) {
    val (label, bg, fg) = when (status?.trim()?.lowercase()) {
        "approved", "active", "مفعل", "نشط" -> Triple("مفعل", StatusSuccessBg, StatusSuccessFg)
        "suspended", "موقوف" -> Triple("موقوف", StatusDangerBg, StatusDangerFg)
        "rejected", "مرفوض" -> Triple("مرفوض", StatusDangerBg, StatusDangerFg)
        else -> Triple("قيد المراجعة", StatusWarningBg, StatusWarningFg)
    }
    StatusPill(text = label, backgroundColor = bg, contentColor = fg, modifier = modifier)
}

@Composable
fun SubscriptionStatusBadge(status: String?, isActive: Boolean, modifier: Modifier = Modifier) {
    val norm = status?.trim()?.lowercase()
    val (label, bg, fg) = when {
        norm == "suspended" || norm == "موقوف" -> Triple("موقوف", StatusDangerBg, StatusDangerFg)
        norm == "cancelled" || norm == "canceled" || norm == "ملغي" -> Triple("ملغي", StatusDangerBg, StatusDangerFg)
        isActive && norm == "trial" -> Triple("تجريبي نشط", StatusInfoBg, StatusInfoFg)
        isActive -> Triple("اشتراك نشط", StatusSuccessBg, StatusSuccessFg)
        norm == "expired" || norm == "منتهي" -> Triple("منتهي", StatusWarningBg, StatusWarningFg)
        else -> Triple("غير مشترك", MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
    }
    StatusPill(text = label, backgroundColor = bg, contentColor = fg, modifier = modifier)
}

@Composable
fun PaymentStatusBadge(normalizedStatus: String, modifier: Modifier = Modifier) {
    val (label, bg, fg) = when (normalizedStatus) {
        "approved" -> Triple("معتمد", StatusSuccessBg, StatusSuccessFg)
        "under_review" -> Triple("قيد المراجعة", StatusInfoBg, StatusInfoFg)
        "rejected" -> Triple("مرفوض", StatusDangerBg, StatusDangerFg)
        else -> Triple("طلب جديد", StatusWarningBg, StatusWarningFg)
    }
    StatusPill(text = label, backgroundColor = bg, contentColor = fg, modifier = modifier)
}

@Composable
fun EmptyStateCard(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Inbox,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun ErrorRetryCard(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
            ),
            modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center
                )
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("إعادة المحاولة")
                }
            }
        }
    }
}

@Composable
fun RevenueBarChartCard(
    series: List<RevenuePeriodPoint>,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.BarChart,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "حركة المدفوعات والطلبات الشهرية",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (series.isEmpty()) {
                Text(
                    text = "لا توجد سجلات طلبات دفع زمنية كافية لعرض الرسم البياني حالياً.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val maxVal = series.maxOf { maxOf(it.collectedAmount, it.pendingRequestAmount) }.coerceAtLeast(1.0)
                val collectedColor = MaterialTheme.colorScheme.primary
                val pendingColor = MaterialTheme.colorScheme.tertiary

                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LegendDot(color = collectedColor, label = "محصّل فعلاً")
                    LegendDot(color = pendingColor, label = "طلبات قيد المراجعة")
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                ) {
                    val count = series.size
                    val slotWidth = size.width / count
                    val barWidth = (slotWidth * 0.28f).coerceAtMost(28.dp.toPx())
                    val gap = 4.dp.toPx()
                    val chartHeight = size.height - 8.dp.toPx()

                    series.forEachIndexed { index, point ->
                        val centerX = slotWidth * index + slotWidth / 2f
                        val collectedHeight = ((point.collectedAmount / maxVal) * chartHeight).toFloat()
                            .coerceAtLeast(if (point.collectedAmount > 0) 6.dp.toPx() else 2.dp.toPx())
                        val pendingHeight = ((point.pendingRequestAmount / maxVal) * chartHeight).toFloat()
                            .coerceAtLeast(if (point.pendingRequestAmount > 0) 6.dp.toPx() else 2.dp.toPx())

                        drawRoundRect(
                            color = collectedColor,
                            topLeft = Offset(centerX - barWidth - gap / 2f, size.height - collectedHeight),
                            size = Size(barWidth, collectedHeight),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                        )
                        drawRoundRect(
                            color = pendingColor,
                            topLeft = Offset(centerX + gap / 2f, size.height - pendingHeight),
                            size = Size(barWidth, pendingHeight),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    series.forEach { point ->
                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = point.periodLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            Text(
                                text = formatCurrencyEgp(point.collectedAmount, ""),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .background(color, shape = RoundedCornerShape(3.dp))
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
