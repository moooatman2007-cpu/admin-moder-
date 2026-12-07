package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.Student
import com.example.data.TeacherStudentDistribution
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
fun StudentsScreen(
    dashboardViewModel: DashboardViewModel,
    opsViewModel: AdminOperationsViewModel,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    val dashState by dashboardViewModel.uiState.collectAsState()
    val allStudents by opsViewModel.allStudents.collectAsState()
    val overview by opsViewModel.studentsOverview.collectAsState()
    val isBusy by opsViewModel.isBusy.collectAsState()
    val statusMsg by opsViewModel.statusMessage.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    var searchIdQuery by remember { mutableStateOf("") }
    var selectedTeacherFilter by remember { mutableStateOf<String?>(null) }
    var revealedStudentIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(dashState) {
        val success = dashState as? DashboardState.Success ?: return@LaunchedEffect
        opsViewModel.loadStudentsOverview(success)
    }

    LaunchedEffect(statusMsg) {
        val msg = statusMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        opsViewModel.clearStatusMessage()
    }

    val principal = (dashState as? DashboardState.Success)?.adminAccountInfo?.principal
    val canRevealPii = principal?.has(AdminPermission.STUDENTS_PII_READ) == true
    val teachers = (dashState as? DashboardState.Success)?.teachers.orEmpty()
    val teacherNameById = remember(teachers) { teachers.associate { it.id to it.full_name } }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("إدارة ومتابعة الطلاب", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            (dashState as? DashboardState.Success)?.let {
                                opsViewModel.loadStudentsOverview(it)
                            }
                        },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("students_refresh_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث بيانات الطلاب")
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
            if (isBusy && allStudents.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                val query = searchIdQuery.trim()
                val matchingStudents = remember(allStudents, query, selectedTeacherFilter) {
                    allStudents.filter { st ->
                        val matchesTeacher = selectedTeacherFilter == null || st.teacher_id == selectedTeacherFilter
                        val matchesQuery = query.isBlank() ||
                            st.id.contains(query, ignoreCase = true) ||
                            (st.group_name?.contains(query, ignoreCase = true) == true) ||
                            (st.center_name?.contains(query, ignoreCase = true) == true) ||
                            (st.grade?.contains(query, ignoreCase = true) == true)
                        matchesTeacher && matchesQuery
                    }.take(80)
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 900.dp)
                        .align(Alignment.TopCenter),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SummaryMetricCard(
                                title = "الطلاب النشطون",
                                value = overview.totalActiveStudents.toString(),
                                bg = StatusSuccessBg,
                                fg = StatusSuccessFg,
                                modifier = Modifier.weight(1f)
                            )
                            SummaryMetricCard(
                                title = "محذوفون منطقياً",
                                value = overview.totalSoftDeletedStudents.toString(),
                                bg = StatusWarningBg,
                                fg = StatusWarningFg,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SummaryMetricCard(
                                title = "تجاوزوا حد الباقة",
                                value = overview.teachersWithOverLimitCount.toString(),
                                bg = StatusDangerBg,
                                fg = StatusDangerFg,
                                modifier = Modifier.weight(1f)
                            )
                            SummaryMetricCard(
                                title = "طلاب بدون مدرس نشط",
                                value = overview.orphanedStudentsCount.toString(),
                                bg = StatusInfoBg,
                                fg = StatusInfoFg,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    if (overview.diagnostics.isNotEmpty()) {
                        item {
                            Text(
                                text = "مؤشرات النمو والأخطاء الصحية",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        items(overview.diagnostics, key = { it.id }) { diag ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (diag.severity == "error") StatusDangerBg.copy(alpha = 0.5f) else StatusWarningBg.copy(alpha = 0.5f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Default.WarningAmber,
                                        contentDescription = null,
                                        tint = if (diag.severity == "error") StatusDangerFg else StatusWarningFg
                                    )
                                    Column {
                                        Text(diag.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text(diag.details, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Text(
                            text = "توزيع الطلاب حسب المدرس",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    items(overview.distributions.take(15), key = { it.teacherId }) { dist ->
                        TeacherStudentDistributionCard(
                            dist = dist,
                            selected = selectedTeacherFilter == dist.teacherId,
                            onSelect = {
                                selectedTeacherFilter = if (selectedTeacherFilter == dist.teacherId) null else dist.teacherId
                            }
                        )
                    }

                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "البحث في سجلات الطلاب (المعرف / المجموعة / السنتر / المرحلة)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            OutlinedTextField(
                                value = searchIdQuery,
                                onValueChange = { searchIdQuery = it },
                                placeholder = { Text("ابحث بمعرّف الطالب أو اسم المجموعة أو الصف...") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "بحث") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("students_search_input")
                            )
                            Text(
                                text = if (canRevealPii) {
                                    "حماية الخصوصية: الأسماء وأرقام أولياء الأمور مخفية افتراضياً ويُسجّل أي كشف في سجل التدقيق."
                                } else {
                                    "حماية الخصوصية: لا تملك صلاحية كشف البيانات الشخصية للطلاب."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (matchingStudents.isEmpty()) {
                        item {
                            EmptyStateCard(
                                title = "لا توجد سجلات طلاب مطابقة",
                                subtitle = "جرّب تعديل نص البحث أو إزالة فلتر المدرس."
                            )
                        }
                    } else {
                        items(matchingStudents, key = { it.id }) { student ->
                            StudentDirectoryCard(
                                student = student,
                                teacherName = teacherNameById[student.teacher_id] ?: student.teacher_id.take(8),
                                canRevealPii = canRevealPii,
                                isRevealed = student.id in revealedStudentIds,
                                onToggleReveal = {
                                    if (student.id !in revealedStudentIds && principal != null) {
                                        opsViewModel.logStudentPiiReveal(student, principal)
                                        revealedStudentIds = revealedStudentIds + student.id
                                    } else {
                                        revealedStudentIds = revealedStudentIds - student.id
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryMetricCard(
    title: String,
    value: String,
    bg: androidx.compose.ui.graphics.Color,
    fg: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = bg.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = fg)
            Text(title, style = MaterialTheme.typography.labelMedium, color = fg)
        }
    }
}

@Composable
private fun TeacherStudentDistributionCard(
    dist: TeacherStudentDistribution,
    selected: Boolean,
    onSelect: () -> Unit
) {
    Card(
        onClick = onSelect,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
            else MaterialTheme.colorScheme.surface
        ),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.School, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text(dist.teacherName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "${dist.planName ?: "بدون باقة"} • سنتر: ${dist.centerName ?: "-"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = if (dist.maxAllowedStudents != null) "${dist.activeStudentsCount} / ${dist.maxAllowedStudents}"
                    else "${dist.activeStudentsCount} طالب",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (dist.isOverPlanLimit) StatusDangerFg else MaterialTheme.colorScheme.primary
                )
                if (dist.deletedStudentsCount > 0) {
                    Text(
                        "محذوف: ${dist.deletedStudentsCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun StudentDirectoryCard(
    student: Student,
    teacherName: String,
    canRevealPii: Boolean,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit
) {
    val isDeleted = student.deleted_at != null
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("student_card_${student.id}"),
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
                Text(
                    text = if (isRevealed && !student.full_name.isNullOrBlank()) student.full_name else "طالب #${student.id.take(8)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                StatusPill(
                    text = if (isDeleted) "محذوف منطقياً" else "نشط",
                    backgroundColor = if (isDeleted) StatusDangerBg else StatusSuccessBg,
                    contentColor = if (isDeleted) StatusDangerFg else StatusSuccessFg
                )
            }

            Text("المدرس: $teacherName", style = MaterialTheme.typography.bodySmall)
            Text(
                text = listOfNotNull(
                    student.grade?.let { "الصف: $it" },
                    student.group_name?.let { "المجموعة: $it" },
                    student.center_name?.let { "السنتر: $it" }
                ).joinToString(" • ").ifBlank { "لا توجد بيانات مجموعة/صف إضافية" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (isRevealed) {
                student.parent_phone?.takeIf { it.isNotBlank() }?.let { phone ->
                    Text("هاتف ولي الأمر: $phone", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "تاريخ الإضافة: ${formatArabicDateShort(student.created_at)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (canRevealPii) {
                    TextButton(
                        onClick = onToggleReveal,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("reveal_student_${student.id}")
                    ) {
                        Icon(
                            imageVector = if (isRevealed) Icons.Default.Lock else Icons.Default.Visibility,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (isRevealed) "إخفاء" else "كشف")
                    }
                }
            }
        }
    }
}
