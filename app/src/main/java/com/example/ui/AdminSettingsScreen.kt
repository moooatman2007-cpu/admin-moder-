package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.AdminAccountInfo
import com.example.data.AdminPermission
import com.example.data.AdminRole
import com.example.data.formatArabicDateShort
import com.example.ui.theme.StatusDangerBg
import com.example.ui.theme.StatusDangerFg
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusSuccessFg
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminSettingsScreen(
    viewModel: DashboardViewModel,
    onLogout: () -> Unit,
    onBack: (() -> Unit)? = null,
    opsViewModel: AdminOperationsViewModel? = null,
    onNavigateToAdminRoles: (() -> Unit)? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    LaunchedEffect(opsViewModel) {
        opsViewModel?.loadSystemSettings()
    }

    val uiState by viewModel.uiState.collectAsState()
    val systemSettings by (opsViewModel?.systemSettings?.collectAsState() ?: remember { mutableStateOf(emptyList()) })
    val opsMessage by (opsViewModel?.statusMessage?.collectAsState() ?: remember { mutableStateOf<String?>(null) })
    val isOpsBusy by (opsViewModel?.isBusy?.collectAsState() ?: remember { mutableStateOf(false) })

    var showLogoutDialog by remember { mutableStateOf(false) }
    var pendingSaveSetting by remember { mutableStateOf<Triple<String, String, JsonObject>?>(null) }
    var settingChangeReason by remember { mutableStateOf("") }

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(opsMessage) {
        val msg = opsMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        opsViewModel?.clearStatusMessage()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("حساب الإدارة والإعدادات", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                    }
                },
                actions = {
                    IconButton(onClick = {
                        viewModel.loadData()
                        opsViewModel?.loadSystemSettings()
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث حالة الحساب")
                    }
                }
            )
        }
    ) { padding ->
        val info: AdminAccountInfo = (uiState as? DashboardState.Success)?.adminAccountInfo ?: AdminAccountInfo()
        val principal = info.principal
        val isSuperAdmin = principal.isActive && principal.role == AdminRole.SUPER_ADMIN && principal.has(AdminPermission.SETTINGS_MANAGE)

        val maintenanceSetting = remember(systemSettings) { systemSettings.find { it.key == "maintenance_mode" } }
        val announcementSetting = remember(systemSettings) { systemSettings.find { it.key == "system_announcement" } }
        val trialSetting = remember(systemSettings) { systemSettings.find { it.key == "trial_days" } }
        val limitsSetting = remember(systemSettings) { systemSettings.find { it.key == "usage_limits" } }
        val planDisplaySetting = remember(systemSettings) { systemSettings.find { it.key == "plan_display" } }
        val flagsSetting = remember(systemSettings) { systemSettings.find { it.key == "feature_flags" } }

        var maintenanceEnabled by remember(maintenanceSetting) {
            mutableStateOf(maintenanceSetting?.asBoolean("enabled", false) ?: false)
        }
        var maintenanceMsg by remember(maintenanceSetting) {
            mutableStateOf(maintenanceSetting?.asString("message", "النظام في صيانة مجدولة مؤقتة.") ?: "النظام في صيانة مجدولة مؤقتة.")
        }
        var announcementEnabled by remember(announcementSetting) {
            mutableStateOf(announcementSetting?.asBoolean("active", false) ?: false)
        }
        var announcementText by remember(announcementSetting) {
            mutableStateOf(announcementSetting?.asString("text", "") ?: "")
        }
        var trialDaysInput by remember(trialSetting) {
            mutableStateOf((trialSetting?.asInt("days", 14) ?: 14).toString())
        }
        var maxStudentsDefaultInput by remember(limitsSetting) {
            mutableStateOf((limitsSetting?.asInt("default_max_students", 50) ?: 50).toString())
        }
        var maxDevicesDefaultInput by remember(limitsSetting) {
            mutableStateOf((limitsSetting?.asInt("default_max_devices", 2) ?: 2).toString())
        }
        var showAnnualBadge by remember(planDisplaySetting) {
            mutableStateOf(planDisplaySetting?.asBoolean("show_annual_discount", true) ?: true)
        }
        var flagRegistrationOpen by remember(flagsSetting) {
            mutableStateOf(flagsSetting?.asBoolean("teacher_registration_open", true) ?: true)
        }
        var flagManualTransfer by remember(flagsSetting) {
            mutableStateOf(flagsSetting?.asBoolean("manual_payment_review", true) ?: true)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("بيانات حساب مدير المنصة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }

                        HorizontalDivider()

                        SettingRow("البريد الإلكتروني الحالي", info.email.ifBlank { "غير متوفر" })
                        info.fullName?.takeIf { it.isNotBlank() }?.let {
                            SettingRow("الاسم المسجل", it)
                        }
                        SettingRow("الدور الإداري", info.adminRole.labelAr)
                        SettingRow("آخر تسجيل دخول", formatArabicDateShort(info.lastSignInAt))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("حالة المصادقة", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            StatusPill(
                                text = if (info.isAuthenticated) "جلسة مصادقة نشطة" else "غير مصادق",
                                backgroundColor = if (info.isAuthenticated) StatusSuccessBg else StatusDangerBg,
                                contentColor = if (info.isAuthenticated) StatusSuccessFg else StatusDangerFg
                            )
                        }

                        if (onNavigateToAdminRoles != null && principal.hasAny(AdminPermission.ADMINS_MANAGE, AdminPermission.AUDIT_READ)) {
                            OutlinedButton(
                                onClick = onNavigateToAdminRoles,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .minimumInteractiveComponentSize()
                                    .testTag("settings_open_admin_roles_button")
                            ) {
                                Text("إدارة المشرفين والصلاحيات (RBAC)")
                            }
                        }
                    }
                }

                SettingsNotificationControlCard(
                    onFeedbackMessage = { msg ->
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(msg)
                        }
                    }
                )

                if (opsViewModel != null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = CardDefaults.outlinedCardBorder()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "إعدادات المنصة والتشغيل (Super Admin)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (isSuperAdmin) {
                                    "أي تعديل حساس يتطلب تأكيداً صريحاً وسبب تعديل ويُسجل في سجل التدقيق."
                                } else {
                                    "عرض فقط: تعديل إعدادات المنصة الحساسة مقصور على المدير العام (Super Admin)."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            HorizontalDivider()

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("تفعيل وضع الصيانة", fontWeight = FontWeight.Medium)
                                Switch(
                                    checked = maintenanceEnabled,
                                    onCheckedChange = { maintenanceEnabled = it },
                                    enabled = isSuperAdmin && !isOpsBusy,
                                    modifier = Modifier.testTag("settings_maintenance_switch")
                                )
                            }
                            OutlinedTextField(
                                value = maintenanceMsg,
                                onValueChange = { maintenanceMsg = it },
                                enabled = isSuperAdmin && !isOpsBusy,
                                label = { Text("رسالة الصيانة") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (isSuperAdmin) {
                                OutlinedButton(
                                    onClick = {
                                        pendingSaveSetting = Triple(
                                            "maintenance_mode",
                                            "maintenance",
                                            buildJsonObject {
                                                put("enabled", JsonPrimitive(maintenanceEnabled))
                                                put("message", JsonPrimitive(maintenanceMsg.trim()))
                                            }
                                        )
                                    },
                                    enabled = !isOpsBusy,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text("حفظ وضع الصيانة")
                                }
                            }

                            HorizontalDivider()

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("إعلان عام بالنظام", fontWeight = FontWeight.Medium)
                                Switch(
                                    checked = announcementEnabled,
                                    onCheckedChange = { announcementEnabled = it },
                                    enabled = isSuperAdmin && !isOpsBusy
                                )
                            }
                            OutlinedTextField(
                                value = announcementText,
                                onValueChange = { announcementText = it },
                                enabled = isSuperAdmin && !isOpsBusy,
                                label = { Text("نص الإعلان الإداري") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (isSuperAdmin) {
                                OutlinedButton(
                                    onClick = {
                                        pendingSaveSetting = Triple(
                                            "system_announcement",
                                            "messages",
                                            buildJsonObject {
                                                put("active", JsonPrimitive(announcementEnabled))
                                                put("text", JsonPrimitive(announcementText.trim()))
                                            }
                                        )
                                    },
                                    enabled = !isOpsBusy,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text("حفظ الإعلان العام")
                                }
                            }

                            HorizontalDivider()

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedTextField(
                                    value = trialDaysInput,
                                    onValueChange = { if (it.all(Char::isDigit)) trialDaysInput = it },
                                    enabled = isSuperAdmin && !isOpsBusy,
                                    label = { Text("أيام التجربة") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = maxStudentsDefaultInput,
                                    onValueChange = { if (it.all(Char::isDigit)) maxStudentsDefaultInput = it },
                                    enabled = isSuperAdmin && !isOpsBusy,
                                    label = { Text("الحد الافتراضي للطلاب") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = maxDevicesDefaultInput,
                                    onValueChange = { if (it.all(Char::isDigit)) maxDevicesDefaultInput = it },
                                    enabled = isSuperAdmin && !isOpsBusy,
                                    label = { Text("حد الأجهزة") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            if (isSuperAdmin) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            pendingSaveSetting = Triple(
                                                "trial_days",
                                                "limits",
                                                buildJsonObject {
                                                    put("days", JsonPrimitive(trialDaysInput.toIntOrNull() ?: 14))
                                                }
                                            )
                                        },
                                        enabled = !isOpsBusy,
                                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                                    ) {
                                        Text("حفظ أيام التجربة")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            pendingSaveSetting = Triple(
                                                "usage_limits",
                                                "limits",
                                                buildJsonObject {
                                                    put("default_max_students", JsonPrimitive(maxStudentsDefaultInput.toIntOrNull() ?: 50))
                                                    put("default_max_devices", JsonPrimitive(maxDevicesDefaultInput.toIntOrNull() ?: 2))
                                                }
                                            )
                                        },
                                        enabled = !isOpsBusy,
                                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                                    ) {
                                        Text("حفظ حدود الاستخدام")
                                    }
                                }
                            }

                            HorizontalDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("إبراز خصم الباقة السنوية")
                                Switch(
                                    checked = showAnnualBadge,
                                    onCheckedChange = { showAnnualBadge = it },
                                    enabled = isSuperAdmin && !isOpsBusy
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("فتح تسجيل المدرسين المستقلين")
                                Switch(
                                    checked = flagRegistrationOpen,
                                    onCheckedChange = { flagRegistrationOpen = it },
                                    enabled = isSuperAdmin && !isOpsBusy
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("مراجعة التحويلات اليدوية")
                                Switch(
                                    checked = flagManualTransfer,
                                    onCheckedChange = { flagManualTransfer = it },
                                    enabled = isSuperAdmin && !isOpsBusy
                                )
                            }

                            if (isSuperAdmin) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            pendingSaveSetting = Triple(
                                                "plan_display",
                                                "plans",
                                                buildJsonObject {
                                                    put("show_annual_discount", JsonPrimitive(showAnnualBadge))
                                                }
                                            )
                                        },
                                        enabled = !isOpsBusy,
                                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                                    ) {
                                        Text("حفظ عرض الباقات")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            pendingSaveSetting = Triple(
                                                "feature_flags",
                                                "flags",
                                                buildJsonObject {
                                                    put("teacher_registration_open", JsonPrimitive(flagRegistrationOpen))
                                                    put("manual_payment_review", JsonPrimitive(flagManualTransfer))
                                                }
                                            )
                                        },
                                        enabled = !isOpsBusy,
                                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                                    ) {
                                        Text("حفظ Feature Flags")
                                    }
                                }
                            }
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = CardDefaults.outlinedCardBorder()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("التحقق الخادمي من الصلاحية", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }

                        HorizontalDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("سجل admin_users", style = MaterialTheme.typography.bodyMedium)
                            StatusPill(
                                text = if (info.isAdminInTable) "نشط ومعتمد" else "غير معتمد",
                                backgroundColor = if (info.isAdminInTable) StatusSuccessBg else StatusDangerBg,
                                contentColor = if (info.isAdminInTable) StatusSuccessFg else StatusDangerFg
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("دالة is_admin() في الخادم", style = MaterialTheme.typography.bodyMedium)
                            StatusPill(
                                text = if (info.isAdminRpcVerified) "true (مؤكد)" else "غير مؤكد",
                                backgroundColor = if (info.isAdminRpcVerified) StatusSuccessBg else StatusDangerBg,
                                contentColor = if (info.isAdminRpcVerified) StatusSuccessFg else StatusDangerFg
                            )
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = CardDefaults.outlinedCardBorder()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(Icons.Default.CloudDone, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("المشروع المتصل والأمان", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        }

                        HorizontalDivider()

                        SettingRow("مرجع مشروع Supabase", info.projectRef)
                        SettingRow("نقطة الاتصال", info.projectUrl)

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "إضافة أو تعديل المشرفين وإعدادات النظام محمي بصلاحية المدير العام (Super Admin) مع سياسات عدم تصعيد الصلاحيات.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Button(
                    onClick = { showLogoutDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("settings_logout_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("تسجيل الخروج الآمن", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    pendingSaveSetting?.let { (key, category, valueObj) ->
        AlertDialog(
            onDismissRequest = {
                pendingSaveSetting = null
                settingChangeReason = ""
            },
            title = { Text("تأكيد تعديل إعداد حساس") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("سيتم تحديث الإعداد ($key) وتسجيل التغيير في سجل التدقيق. يرجى كتابة سبب التعديل:")
                    OutlinedTextField(
                        value = settingChangeReason,
                        onValueChange = { settingChangeReason = it },
                        label = { Text("سبب التعديل (إلزامي)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val principal = (uiState as? DashboardState.Success)?.adminAccountInfo?.principal
                        if (principal != null) {
                            opsViewModel?.saveSystemSetting(
                                principal = principal,
                                key = key,
                                category = category,
                                value = valueObj,
                                reason = settingChangeReason.trim()
                            )
                        }
                        pendingSaveSetting = null
                        settingChangeReason = ""
                    },
                    enabled = settingChangeReason.isNotBlank()
                ) {
                    Text("تأكيد وحفظ")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingSaveSetting = null
                    settingChangeReason = ""
                }) {
                    Text("إلغاء")
                }
            }
        )
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("تأكيد تسجيل الخروج") },
            text = { Text("سيتم إنهاء جلسة الإدارة ومسح جميع البيانات المؤقتة من الذاكرة.") },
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
                TextButton(onClick = { showLogoutDialog = false }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun SettingRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}
