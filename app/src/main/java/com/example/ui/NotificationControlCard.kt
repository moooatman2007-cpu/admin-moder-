package com.example.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.alerts.AlertMonitorForegroundService
import com.example.alerts.BackgroundAlertScheduler
import com.example.alerts.DataStoreAlertDeduplicationStore
import com.example.alerts.FcmTokenManager
import com.example.alerts.SystemNotificationHelper
import com.example.ui.theme.StatusDangerBg
import com.example.ui.theme.StatusDangerFg
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusSuccessFg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.StatusWarningFg
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun rememberNotificationAccessState(): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var enabled by remember {
        mutableStateOf(SystemNotificationHelper.areAppNotificationsEnabled(context))
    }

    val refresh: () -> Unit = remember(context) {
        { enabled = SystemNotificationHelper.areAppNotificationsEnabled(context) }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    return enabled to refresh
}

@Composable
fun DashboardBackgroundAlertsCard(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { DataStoreAlertDeduplicationStore(context) }
    val backgroundAlertsEnabled by store.backgroundAlertsEnabledFlow.collectAsState(initial = true)
    val liveMonitorStored by store.liveMonitorEnabledFlow.collectAsState(initial = false)
    val serviceRunning by AlertMonitorForegroundService.isRunningFlow.collectAsState()
    val (notificationsEnabled, refreshNotificationState) = rememberNotificationAccessState()

    var pendingStartLiveMonitorAfterPermission by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshNotificationState()
        if (granted && pendingStartLiveMonitorAfterPermission) {
            pendingStartLiveMonitorAfterPermission = false
            scope.launch {
                store.setLiveMonitorEnabled(true)
                AlertMonitorForegroundService.start(context)
            }
        } else {
            pendingStartLiveMonitorAfterPermission = false
        }
    }

    val openSystemNotificationSettings: () -> Unit = {
        runCatching {
            val intent = SystemNotificationHelper.openAppNotificationSettingsIntent(context)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (!notificationsEnabled) {
                StatusDangerBg.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (notificationsEnabled) Icons.Default.NotificationsActive else Icons.Default.NotificationsOff,
                        contentDescription = null,
                        tint = if (notificationsEnabled) MaterialTheme.colorScheme.primary else StatusDangerFg
                    )
                    Column {
                        Text(
                            text = "إشعارات الخلفية وإغلاق التطبيق",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when {
                                !notificationsEnabled -> "مطلوب السماح بالإشعارات ليصلك الصوت والتطبيق مغلق"
                                serviceRunning || liveMonitorStored -> "المراقبة الفورية نشطة (كل 30 ثانية + فحص دوري)"
                                backgroundAlertsEnabled -> "الفحص التلقائي بالخلفية مفعّل (كل 15 دقيقة)"
                                else -> "تنبيهات الخلفية متوقفة من الإعدادات"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (!notificationsEnabled) StatusDangerFg else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!notificationsEnabled) {
                    Button(
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !SystemNotificationHelper.hasPostNotificationsPermission(context)
                            ) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                openSystemNotificationSettings()
                            }
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("dashboard_enable_notifications_button")
                    ) {
                        Text("تفعيل")
                    }
                } else {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("dashboard_notification_settings_button")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "إعدادات الإشعارات")
                    }
                }
            }

            if (notificationsEnabled) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "مراقبة فورية بالخلفية (كل 30 ثانية)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "تُبقي التنبيهات فورية حتى بعد إغلاق التطبيق أو قفل الشاشة",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = serviceRunning || liveMonitorStored,
                        onCheckedChange = { enable ->
                            if (enable) {
                                if (!SystemNotificationHelper.areAppNotificationsEnabled(context)) {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        !SystemNotificationHelper.hasPostNotificationsPermission(context)
                                    ) {
                                        pendingStartLiveMonitorAfterPermission = true
                                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        openSystemNotificationSettings()
                                    }
                                } else {
                                    scope.launch {
                                        store.setBackgroundAlertsEnabled(true)
                                        BackgroundAlertScheduler.schedulePeriodicAlerts(context)
                                        store.setLiveMonitorEnabled(true)
                                        AlertMonitorForegroundService.start(context)
                                    }
                                }
                            } else {
                                scope.launch {
                                    store.setLiveMonitorEnabled(false)
                                    AlertMonitorForegroundService.stop(context)
                                }
                            }
                        },
                        modifier = Modifier.testTag("dashboard_live_monitor_switch")
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsNotificationControlCard(
    onFeedbackMessage: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { DataStoreAlertDeduplicationStore(context) }

    val backgroundAlertsEnabled by store.backgroundAlertsEnabledFlow.collectAsState(initial = true)
    val liveMonitorStored by store.liveMonitorEnabledFlow.collectAsState(initial = false)
    val lastCheckMs by store.lastBackgroundCheckEpochMsFlow.collectAsState(initial = 0L)
    val serviceRunning by AlertMonitorForegroundService.isRunningFlow.collectAsState()
    val (notificationsEnabled, refreshNotificationState) = rememberNotificationAccessState()
    val fcmConfigured = remember(context) { FcmTokenManager.isFirebaseConfigured(context) }

    var pendingEnableLiveAfterPermission by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshNotificationState()
        if (granted) {
            onFeedbackMessage("تم تفعيل إذن الإشعارات بنجاح.")
            if (pendingEnableLiveAfterPermission) {
                pendingEnableLiveAfterPermission = false
                scope.launch {
                    store.setLiveMonitorEnabled(true)
                    AlertMonitorForegroundService.start(context)
                }
            }
        } else {
            pendingEnableLiveAfterPermission = false
            onFeedbackMessage("لم يُمنح إذن الإشعارات. يمكنك تفعيله من إعدادات النظام.")
        }
    }

    val openSystemSettings: () -> Unit = {
        runCatching {
            val intent = SystemNotificationHelper.openAppNotificationSettingsIntent(context)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    val openPaymentChannelSettings: () -> Unit = {
        runCatching {
            val intent = SystemNotificationHelper.openChannelNotificationSettingsIntent(
                context,
                SystemNotificationHelper.CHANNEL_PAYMENT_REQUESTS
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.NotificationsActive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "إشعارات الخلفية والصوت عند إغلاق التطبيق",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("حالة إذن النظام", style = MaterialTheme.typography.bodyMedium)
                StatusPill(
                    text = if (notificationsEnabled) "مسموح ومفعّل" else "مطلوب التفعيل",
                    backgroundColor = if (notificationsEnabled) StatusSuccessBg else StatusDangerBg,
                    contentColor = if (notificationsEnabled) StatusSuccessFg else StatusDangerFg
                )
            }

            if (!notificationsEnabled) {
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            !SystemNotificationHelper.hasPostNotificationsPermission(context)
                        ) {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            openSystemSettings()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("settings_enable_notifications_button")
                ) {
                    Text("السماح بإظهار الإشعارات الصوتية")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "الفحص التلقائي بالخلفية (كل 15 دقيقة)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "يعمل حتى بعد إغلاق التطبيق وإعادة تشغيل الهاتف",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = backgroundAlertsEnabled,
                    onCheckedChange = { enable ->
                        scope.launch {
                            store.setBackgroundAlertsEnabled(enable)
                            if (enable) {
                                BackgroundAlertScheduler.schedulePeriodicAlerts(context)
                                onFeedbackMessage("تم تفعيل الفحص الدوري بالخلفية.")
                            } else {
                                BackgroundAlertScheduler.cancelAlerts(context)
                                store.setLiveMonitorEnabled(false)
                                AlertMonitorForegroundService.stop(context)
                                onFeedbackMessage("تم إيقاف تنبيهات الخلفية.")
                            }
                        }
                    },
                    modifier = Modifier.testTag("toggle_background_alerts_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "المراقبة الفورية بالخلفية (كل 30 ثانية)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "وصول أسرع للإشعارات الصوتية عندما يكون التطبيق مغلقاً",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = serviceRunning || liveMonitorStored,
                    onCheckedChange = { enable ->
                        if (enable) {
                            if (!SystemNotificationHelper.areAppNotificationsEnabled(context)) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    !SystemNotificationHelper.hasPostNotificationsPermission(context)
                                ) {
                                    pendingEnableLiveAfterPermission = true
                                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                } else {
                                    openSystemSettings()
                                }
                            } else {
                                scope.launch {
                                    store.setBackgroundAlertsEnabled(true)
                                    BackgroundAlertScheduler.schedulePeriodicAlerts(context)
                                    store.setLiveMonitorEnabled(true)
                                    AlertMonitorForegroundService.start(context)
                                    onFeedbackMessage("تم تشغيل المراقبة الفورية بالخلفية.")
                                }
                            }
                        } else {
                            scope.launch {
                                store.setLiveMonitorEnabled(false)
                                AlertMonitorForegroundService.stop(context)
                                onFeedbackMessage("تم إيقاف المراقبة الفورية.")
                            }
                        }
                    },
                    modifier = Modifier.testTag("toggle_live_monitor_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("حالة FCM Push الفوري", style = MaterialTheme.typography.bodyMedium)
                StatusPill(
                    text = if (fcmConfigured) "مُهيّأ وجاهز" else "يعتمد على الفحص بالخلفية",
                    backgroundColor = if (fcmConfigured) StatusSuccessBg else StatusWarningBg,
                    contentColor = if (fcmConfigured) StatusSuccessFg else StatusWarningFg
                )
            }

            val formattedLastCheck = remember(lastCheckMs) {
                if (lastCheckMs <= 0L) {
                    "لم يتم بعد"
                } else {
                    SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.US).format(Date(lastCheckMs))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("آخر فحص ناجح بالخلفية", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(formattedLastCheck, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        BackgroundAlertScheduler.triggerImmediateCheck(context)
                        onFeedbackMessage("تم جدولة فحص فوري للطلبات والمدرسين الجدد.")
                    },
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("settings_check_alerts_now_button")
                ) {
                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("فحص الآن")
                }

                OutlinedButton(
                    onClick = openPaymentChannelSettings,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("settings_notification_channel_button")
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("صوت القناة")
                }
            }
        }
    }
}
