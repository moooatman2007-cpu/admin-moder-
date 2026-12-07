package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminPermission
import com.example.data.AdminRbacPolicy
import com.example.data.AdminRole
import com.example.data.AdminUser
import com.example.data.formatArabicDateShort
import com.example.ui.theme.StatusDangerBg
import com.example.ui.theme.StatusDangerFg
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.StatusInfoFg
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusSuccessFg

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AdminRolesScreen(
    dashboardViewModel: DashboardViewModel,
    opsViewModel: AdminOperationsViewModel,
    onBack: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    val dashState by dashboardViewModel.uiState.collectAsState()
    val adminUsers by opsViewModel.adminUsers.collectAsState()
    val isBusy by opsViewModel.isBusy.collectAsState()
    val statusMsg by opsViewModel.statusMessage.collectAsState()

    val principal = (dashState as? DashboardState.Success)?.adminAccountInfo?.principal
    val canManageAdmins = principal?.role == AdminRole.SUPER_ADMIN && principal.has(AdminPermission.ADMINS_MANAGE)

    LaunchedEffect(principal) {
        if (principal != null) {
            opsViewModel.loadAdminUsers(principal)
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(statusMsg) {
        val msg = statusMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        opsViewModel.clearStatusMessage()
    }

    var editingTarget by remember { mutableStateOf<AdminUser?>(null) }
    var showUpsertDialog by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("المشرفون والصلاحيات (RBAC)", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { principal?.let { opsViewModel.loadAdminUsers(it) } },
                        enabled = !isBusy
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث")
                    }
                }
            )
        },
        floatingActionButton = {
            if (canManageAdmins) {
                FloatingActionButton(
                    onClick = {
                        editingTarget = null
                        showUpsertDialog = true
                    },
                    modifier = Modifier.testTag("add_admin_fab")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "إضافة مشرف")
                }
            }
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
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (canManageAdmins) "أنت مدير عام (Super Admin) — التغييرات محمية بقواعد منع تصعيد الصلاحيات في الخادم"
                            else "وضع القراءة فقط — إدارة الأدوار والصلاحيات مقصورة على Super Admin",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "الأدوار المعتمدة: مدير عام • تشغيل • مالي • دعم فني • مراقب/مدقق",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (adminUsers.isEmpty()) {
                item {
                    EmptyStateCard(
                        title = "لا توجد سجلات مشرفين محملة",
                        subtitle = "تأكد من تطبيق migration الصلاحيات على قاعدة البيانات."
                    )
                }
            } else {
                items(adminUsers, key = { it.user_id.ifBlank { it.id } }) { admin ->
                    val role = AdminRole.fromRaw(admin.role)
                    val resolved = AdminRbacPolicy.resolvePrincipal(admin)
                    Card(
                        modifier = Modifier.fillMaxWidth(),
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
                                    Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Column {
                                        Text(admin.full_name?.takeIf { it.isNotBlank() } ?: admin.email, fontWeight = FontWeight.Bold)
                                        Text(admin.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                StatusPill(
                                    text = if (admin.is_active) "نشط" else "معطل",
                                    backgroundColor = if (admin.is_active) StatusSuccessBg else StatusDangerBg,
                                    contentColor = if (admin.is_active) StatusSuccessFg else StatusDangerFg
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatusPill(role.labelAr, StatusInfoBg, StatusInfoFg)
                                Text(
                                    "الصلاحيات الفعالة: ${resolved.permissions.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Text(
                                "آخر دخول: ${formatArabicDateShort(admin.last_login_at ?: admin.created_at)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (canManageAdmins) {
                                TextButton(
                                    onClick = {
                                        editingTarget = admin
                                        showUpsertDialog = true
                                    },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("تعديل الدور والصلاحيات")
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    if (showUpsertDialog && principal != null) {
        val target = editingTarget
        var userId by remember(target) { mutableStateOf(target?.user_id ?: "") }
        var email by remember(target) { mutableStateOf(target?.email ?: "") }
        var fullName by remember(target) { mutableStateOf(target?.full_name ?: "") }
        var role by remember(target) { mutableStateOf(AdminRole.fromRaw(target?.role)) }
        var isActive by remember(target) { mutableStateOf(target?.is_active ?: true) }
        var customPerms by remember(target) {
            mutableStateOf(
                target?.permissions?.mapNotNull { AdminPermission.fromKey(it) }?.toSet()
                    ?: AdminRbacPolicy.defaultPermissionsForRole(role)
            )
        }
        var reason by remember(target) { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showUpsertDialog = false },
            title = { Text(if (target == null) "إضافة مشرف جديد" else "تعديل صلاحيات المشرف") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = userId,
                        onValueChange = { userId = it },
                        enabled = target == null,
                        label = { Text("معرّف المستخدم (Auth UUID)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        enabled = target == null,
                        label = { Text("البريد الإلكتروني") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = fullName,
                        onValueChange = { fullName = it },
                        label = { Text("الاسم الكامل") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("الدور الإداري:", fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AdminRole.entries.forEach { r ->
                            FilterChip(
                                selected = role == r,
                                onClick = {
                                    role = r
                                    customPerms = AdminRbacPolicy.defaultPermissionsForRole(r)
                                },
                                label = { Text(r.labelAr) }
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("الحساب نشط")
                        Switch(checked = isActive, onCheckedChange = { isActive = it })
                    }
                    OutlinedTextField(
                        value = reason,
                        onValueChange = { reason = it },
                        label = { Text("سبب التعديل / الإضافة (إلزامي)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("صلاحيات مخصصة إضافية (${customPerms.size}):", style = MaterialTheme.typography.labelMedium)
                    AdminPermission.entries.forEach { perm ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = perm in customPerms,
                                onCheckedChange = { checked ->
                                    customPerms = if (checked) customPerms + perm else customPerms - perm
                                }
                            )
                            Text(perm.labelAr, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        opsViewModel.saveAdminUser(
                            actor = principal,
                            targetExisting = target,
                            userId = userId.trim(),
                            email = email.trim(),
                            fullName = fullName.trim().ifBlank { null },
                            newRole = role,
                            permissions = customPerms.map { it.key },
                            isActive = isActive,
                            reason = reason.trim()
                        )
                        showUpsertDialog = false
                    },
                    enabled = userId.isNotBlank() && email.isNotBlank() && reason.isNotBlank()
                ) {
                    Text("حفظ")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUpsertDialog = false }) { Text("إلغاء") }
            }
        )
    }
}
