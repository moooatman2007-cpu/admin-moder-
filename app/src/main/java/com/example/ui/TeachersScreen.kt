package com.example.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.Teacher
import com.example.data.formatArabicDateShort
import com.example.data.parseInstantFlexible
import com.example.export.ReportExportManager
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.temporal.ChronoUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeachersScreen(
    viewModel: DashboardViewModel,
    onBack: (() -> Unit)? = null,
    onTeacherClick: (Teacher) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    var searchQuery by remember { mutableStateOf("") }
    var sortBy by remember { mutableStateOf("الاسم A-Z") }

    var showFilterSheet by remember { mutableStateOf(false) }
    var filterAccountStatus by remember { mutableStateOf<String?>(null) }
    var filterSubStatus by remember { mutableStateOf<String?>(null) }
    var filterStage by remember { mutableStateOf<String?>(null) }
    var filterCenter by remember { mutableStateOf<String?>(null) }
    var filterPlanId by remember { mutableStateOf<String?>(null) }
    var filterRegDate by remember { mutableStateOf("الكل") }
    var visibleCount by remember { mutableStateOf(25) }

    val sheetState = rememberModalBottomSheetState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val currentPrincipal = (uiState as? DashboardState.Success)?.adminAccountInfo?.principal

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("إدارة المدرسين", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "الرجوع"
                            )
                        }
                    }
                },
                actions = {
                    if (currentPrincipal?.has(AdminPermission.REPORTS_EXPORT) == true) {
                        IconButton(
                            onClick = {
                                val st = uiState as? DashboardState.Success ?: return@IconButton
                                val rows = st.teachers.map { t ->
                                    listOf(
                                        t.full_name,
                                        t.phone_number ?: "-",
                                        t.email ?: "-",
                                        t.account_status ?: "pending",
                                        t.subscription_status ?: "-",
                                        formatArabicDateShort(t.created_at)
                                    )
                                }
                                ReportExportManager.exportCsvAndShare(
                                    context = context,
                                    fileNamePrefix = "midar_teachers",
                                    headers = listOf("الاسم", "الهاتف", "البريد", "حالة الحساب", "حالة الاشتراك", "تاريخ التسجيل"),
                                    rows = rows
                                )
                                coroutineScope.launch {
                                    viewModel.logAudit(null, "EXPORT_REPORT", "تصدير قائمة المدرسين (${rows.size})", "SUCCESS")
                                    snackbarHostState.showSnackbar("تم تجهيز ملف CSV للمدرسين")
                                }
                            },
                            modifier = Modifier.testTag("export_teachers_csv_button")
                        ) {
                            Icon(imageVector = Icons.Default.Download, contentDescription = "تصدير CSV")
                        }
                    }
                    IconButton(onClick = { viewModel.loadData() }) {
                        Icon(imageVector = Icons.Default.Refresh, contentDescription = "تحديث")
                    }
                    IconButton(onClick = { showFilterSheet = true }) {
                        Icon(imageVector = Icons.Default.FilterList, contentDescription = "تصفية")
                    }
                }
            )
        }
    ) { padding ->
        when (val state = uiState) {
            is DashboardState.Loading -> {
                Box(
                    Modifier
                        .fillMaxSize()
                        .padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            is DashboardState.Error -> {
                ErrorRetryCard(
                    message = state.message,
                    onRetry = { viewModel.loadData() },
                    modifier = Modifier.padding(padding)
                )
            }
            is DashboardState.Success -> {
                val baseFiltered = viewModel.getFilteredTeachers(
                    state.teachers,
                    searchQuery,
                    filterAccountStatus,
                    filterSubStatus,
                    filterStage,
                    filterCenter,
                    sortBy
                )
                val now = remember { Instant.now() }
                val filteredTeachers = remember(baseFiltered, filterPlanId, filterRegDate) {
                    baseFiltered.filter { teacher ->
                        val matchesPlan = filterPlanId == null ||
                            teacher.plan_id == filterPlanId ||
                            teacher.subscription_plan_id == filterPlanId
                        val dt = parseInstantFlexible(teacher.created_at)
                        val matchesDate = when (filterRegDate) {
                            "اليوم" -> dt != null && !dt.isBefore(now.minus(1, ChronoUnit.DAYS))
                            "أسبوع" -> dt != null && !dt.isBefore(now.minus(7, ChronoUnit.DAYS))
                            "شهر" -> dt != null && !dt.isBefore(now.minus(30, ChronoUnit.DAYS))
                            else -> true
                        }
                        matchesPlan && matchesDate
                    }
                }
                val pagedTeachers = remember(filteredTeachers, visibleCount) {
                    filteredTeachers.take(visibleCount)
                }

                Column(
                    Modifier
                        .padding(padding)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .fillMaxSize()
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = {
                            searchQuery = it
                            visibleCount = 25
                        },
                        label = { Text("بحث بالاسم، البريد، الهاتف، أو كود المدرس") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("teachers_search_input"),
                        singleLine = true
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    val accountStatuses = remember(state.teachers) {
                        viewModel.getUniqueAccountStatuses(state.teachers)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = filterAccountStatus == null,
                            onClick = { filterAccountStatus = null },
                            label = { Text("الكل (${state.teachers.size})") }
                        )
                        accountStatuses.forEach { st ->
                            FilterChip(
                                selected = filterAccountStatus == st,
                                onClick = {
                                    filterAccountStatus = if (filterAccountStatus == st) null else st
                                },
                                label = { Text(accountStatusArabicLabel(st)) }
                            )
                        }
                    }

                    if (filterSubStatus != null || filterStage != null || filterCenter != null || filterPlanId != null || filterRegDate != "الكل") {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            filterSubStatus?.let {
                                AssistChip(onClick = { filterSubStatus = null }, label = { Text("اشتراك: $it") })
                            }
                            filterStage?.let {
                                AssistChip(onClick = { filterStage = null }, label = { Text("المرحلة: $it") })
                            }
                            filterCenter?.let {
                                AssistChip(onClick = { filterCenter = null }, label = { Text("المركز: $it") })
                            }
                            filterPlanId?.let { pid ->
                                val pName = state.plans.find { it.id == pid }?.name ?: pid.take(6)
                                AssistChip(onClick = { filterPlanId = null }, label = { Text("الباقة: $pName") })
                            }
                            if (filterRegDate != "الكل") {
                                AssistChip(onClick = { filterRegDate = "الكل" }, label = { Text("التسجيل: $filterRegDate") })
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (filteredTeachers.isEmpty()) {
                        EmptyStateCard(
                            title = if (searchQuery.isNotBlank() || filterAccountStatus != null || filterSubStatus != null || filterPlanId != null || filterRegDate != "الكل")
                                "لا توجد نتائج مطابقة"
                            else
                                "لا يوجد مدرسون مسجلون",
                            subtitle = "جرّب تغيير عبارة البحث أو مسح الفلاتر النشطة."
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(pagedTeachers, key = { it.id }) { teacher ->
                                val isActive = viewModel.isSubscriptionActive(teacher)
                                val plan = viewModel.resolvePlanForTeacher(teacher, state.subscriptions, state.plans)
                                TeacherCard(
                                    teacher = teacher,
                                    studentCount = state.studentCounts[teacher.id] ?: 0,
                                    isActive = isActive,
                                    planName = plan?.name
                                ) {
                                    onTeacherClick(teacher)
                                }
                            }
                            if (pagedTeachers.size < filteredTeachers.size) {
                                item {
                                    OutlinedButton(
                                        onClick = { visibleCount += 25 },
                                        modifier = Modifier.fillMaxWidth().testTag("teachers_load_more_button")
                                    ) {
                                        Text("عرض المزيد (${pagedTeachers.size} / ${filteredTeachers.size})")
                                    }
                                }
                            }
                        }
                    }
                }

                if (showFilterSheet) {
                    ModalBottomSheet(onDismissRequest = { showFilterSheet = false }, sheetState = sheetState) {
                        Column(
                            Modifier
                                .padding(24.dp)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Text("تصفية وترتيب المدرسين", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

                            FilterSection(
                                "حالة الحساب",
                                viewModel.getUniqueAccountStatuses(state.teachers),
                                filterAccountStatus
                            ) { filterAccountStatus = it }

                            FilterSection(
                                "حالة الاشتراك",
                                viewModel.getUniqueSubscriptionStatuses(state.teachers),
                                filterSubStatus
                            ) { filterSubStatus = it }

                            FilterSection(
                                "المرحلة التعليمية",
                                viewModel.getUniqueEducationalStages(state.teachers),
                                filterStage
                            ) { filterStage = it }

                            FilterSection(
                                "الباقة",
                                state.plans.map { it.name },
                                state.plans.find { it.id == filterPlanId }?.name
                            ) { chosenName ->
                                filterPlanId = if (chosenName == null) null else state.plans.find { it.name == chosenName }?.id
                            }

                            FilterSection(
                                "تاريخ التسجيل",
                                listOf("الكل", "اليوم", "أسبوع", "شهر"),
                                filterRegDate
                            ) { chosen -> if (chosen != null) filterRegDate = chosen }

                            FilterSection(
                                "الترتيب",
                                listOf("الاسم A-Z", "الاسم Z-A", "تاريخ الانتهاء", "الأحدث تسجيلاً"),
                                sortBy
                            ) { chosen -> if (chosen != null) sortBy = chosen }

                            Button(
                                onClick = {
                                    filterAccountStatus = null
                                    filterSubStatus = null
                                    filterStage = null
                                    filterCenter = null
                                    filterPlanId = null
                                    filterRegDate = "الكل"
                                    sortBy = "الاسم A-Z"
                                    showFilterSheet = false
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            ) {
                                Text("مسح كافة الفلاتر")
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun accountStatusArabicLabel(status: String): String = when (status.trim().lowercase()) {
    "approved", "active", "مفعل", "نشط" -> "مفعل ($status)"
    "pending", "new", "submitted", "معلق" -> "معلق ($status)"
    "suspended", "موقوف" -> "موقوف ($status)"
    "rejected", "مرفوض" -> "مرفوض ($status)"
    else -> status
}

@Composable
fun TeacherCard(
    teacher: Teacher,
    studentCount: Int,
    isActive: Boolean,
    planName: String? = null,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("teacher_card_${teacher.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = teacher.full_name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    teacher.displayCode?.let { code ->
                        Text(
                            text = "كود المدرس: $code",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AccountStatusBadge(teacher.account_status)
                    SubscriptionStatusBadge(teacher.subscription_status, isActive)
                }
            }

            Text(
                text = "الهاتف: ${teacher.phone_number ?: "غير محدد"} • البريد: ${teacher.email ?: "غير محدد"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = listOfNotNull(
                        teacher.educational_stage?.let { "المرحلة: $it" },
                        planName?.let { "الخطة: $it" },
                        teacher.created_at?.let { "التسجيل: ${formatArabicDateShort(it)}" }
                    ).joinToString(" • ").ifBlank { "لا توجد بيانات إضافية" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "الطلاب: $studentCount",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
fun FilterSection(title: String, options: List<String>, selected: String?, onSelected: (String?) -> Unit) {
    if (options.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            options.forEach { option ->
                FilterChip(
                    selected = selected == option,
                    onClick = { onSelected(if (selected == option) null else option) },
                    label = { Text(option) }
                )
            }
        }
    }
}
