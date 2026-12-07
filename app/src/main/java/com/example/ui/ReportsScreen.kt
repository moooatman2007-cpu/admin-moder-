package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.ReportCategory
import com.example.data.ReportTimeRange
import com.example.export.ReportExportManager
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReportsScreen(
    dashboardViewModel: DashboardViewModel,
    opsViewModel: AdminOperationsViewModel,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    val dashState by dashboardViewModel.uiState.collectAsState()
    val currentReport by opsViewModel.currentReport.collectAsState()
    val statusMsg by opsViewModel.statusMessage.collectAsState()

    val principal = (dashState as? DashboardState.Success)?.adminAccountInfo?.principal
    val canReadFinancial = principal?.has(AdminPermission.REVENUE_READ) == true
    val canExport = principal?.has(AdminPermission.REPORTS_EXPORT) == true

    val availableCategories = remember(canReadFinancial) {
        ReportCategory.entries.filter { !it.isFinancial || canReadFinancial }
    }

    var selectedCategory by remember(availableCategories) {
        mutableStateOf(availableCategories.firstOrNull() ?: ReportCategory.TEACHER_GROWTH)
    }
    var selectedRange by remember { mutableStateOf(ReportTimeRange.MONTH) }

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(dashState, selectedCategory, selectedRange) {
        val success = dashState as? DashboardState.Success ?: return@LaunchedEffect
        if (principal != null) {
            opsViewModel.generateReport(principal, selectedCategory, selectedRange, success)
        }
    }

    LaunchedEffect(statusMsg) {
        val msg = statusMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        opsViewModel.clearStatusMessage()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("التقارير والتحليلات والتصدير", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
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
                .widthIn(max = 960.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("اختر نوع التقرير (${availableCategories.size} متاح)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    availableCategories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.titleAr) }
                        )
                    }
                }
            }

            item {
                Text("النطاق الزمني", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReportTimeRange.entries.forEach { rng ->
                        FilterChip(
                            selected = selectedRange == rng,
                            onClick = { selectedRange = rng },
                            label = { Text(rng.labelAr) }
                        )
                    }
                }
            }

            val report = currentReport
            if (report != null) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = CardDefaults.outlinedCardBorder()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Assessment, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column {
                                    Text(report.category.titleAr, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text("وقت التوليد: ${report.generatedAtLabel}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }

                            HorizontalDivider()
                            report.summaryMetrics.forEach { (label, valText) ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(valText, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                }
                            }

                            if (canExport && principal != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            runCatching {
                                                ReportExportManager.exportCsvAndShare(
                                                    context = context,
                                                    fileNamePrefix = "midar_${report.category.key}",
                                                    headers = report.headers,
                                                    rows = report.rows
                                                )
                                                opsViewModel.logReportExport(principal, report.category, "CSV")
                                            }.onFailure { err ->
                                                coroutineScope.launch {
                                                    snackbarHostState.showSnackbar("تعذر تصدير CSV: ${err.message}")
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("export_csv_button")
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("تصدير CSV")
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            runCatching {
                                                ReportExportManager.exportPdfAndShare(
                                                    context = context,
                                                    fileNamePrefix = "midar_${report.category.key}",
                                                    report = report
                                                )
                                                opsViewModel.logReportExport(principal, report.category, "PDF")
                                            }.onFailure { err ->
                                                coroutineScope.launch {
                                                    snackbarHostState.showSnackbar("تعذر تصدير PDF: ${err.message}")
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("export_pdf_button")
                                    ) {
                                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("تصدير PDF")
                                    }
                                }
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
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                report.headers.forEach { header ->
                                    Text(
                                        text = header,
                                        modifier = Modifier.width(120.dp),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            HorizontalDivider()
                            if (report.rows.isEmpty()) {
                                Text("لا توجد صفوف في هذه الفترة.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                report.rows.take(50).forEach { row ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                        row.forEach { cell ->
                                            Text(
                                                text = cell,
                                                modifier = Modifier.width(120.dp),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}
