package com.example

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CardMembership
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.alerts.AlertMonitorForegroundService
import com.example.alerts.AndroidInAppSoundPlayer
import com.example.alerts.BackgroundAlertScheduler
import com.example.alerts.DataStoreAlertDeduplicationStore
import com.example.alerts.FcmTokenManager
import com.example.alerts.NotificationDeepLink
import com.example.alerts.SystemNotificationHelper
import com.example.data.AdminPermission
import com.example.data.AdminPrincipal
import com.example.data.SupabaseClientProvider
import com.example.data.Teacher
import com.example.data.supabase
import com.example.ui.*
import com.example.ui.theme.MyApplicationTheme
import io.github.jan.supabase.gotrue.SessionStatus
import io.github.jan.supabase.gotrue.auth
import kotlinx.coroutines.launch

private data class AdminNavDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val testTag: String,
    val group: String = "الأساسية",
    val requiredAnyPermissions: Set<AdminPermission> = emptySet()
)

private val primaryBottomDestinations = listOf(
    AdminNavDestination("dashboard", "الرئيسية", Icons.Default.Dashboard, "nav_dashboard"),
    AdminNavDestination("teachers", "المدرسون", Icons.Default.Group, "nav_teachers"),
    AdminNavDestination("subscriptions", "الاشتراكات", Icons.Default.CardMembership, "nav_subscriptions"),
    AdminNavDestination("plans", "الخطط", Icons.Default.Layers, "nav_plans"),
    AdminNavDestination("payments", "الدفع", Icons.Default.Payments, "nav_payments")
)

private val railDestinations = primaryBottomDestinations + listOf(
    AdminNavDestination("students", "الطلاب", Icons.Default.School, "nav_students"),
    AdminNavDestination("notifications", "الإشعارات", Icons.Default.Notifications, "nav_notifications"),
    AdminNavDestination("support", "الدعم", Icons.Default.SupportAgent, "nav_support"),
    AdminNavDestination("reports", "التقارير", Icons.Default.Assessment, "nav_reports"),
    AdminNavDestination("audit_logs", "السجل", Icons.Default.History, "nav_audit_logs"),
    AdminNavDestination("settings", "الإعدادات", Icons.Default.Settings, "nav_settings")
)

private val allControlDrawerDestinations = listOf(
    AdminNavDestination("dashboard", "لوحة القيادة", Icons.Default.Dashboard, "drawer_dashboard", "العمليات الأساسية"),
    AdminNavDestination("teachers", "إدارة المدرسين", Icons.Default.Group, "drawer_teachers", "العمليات الأساسية", setOf(AdminPermission.TEACHERS_READ)),
    AdminNavDestination("students", "إدارة الطلاب", Icons.Default.School, "drawer_students", "العمليات الأساسية", setOf(AdminPermission.STUDENTS_READ)),
    AdminNavDestination("accounts", "حسابات مدار الأربعة", Icons.Default.Group, "drawer_accounts", "العمليات الأساسية", setOf(AdminPermission.SYSTEM_ACCOUNTS_READ)),
    AdminNavDestination("subscriptions", "إدارة الاشتراكات", Icons.Default.CardMembership, "drawer_subscriptions", "العمليات الأساسية", setOf(AdminPermission.SUBSCRIPTIONS_READ)),
    AdminNavDestination("plans", "إدارة الباقات", Icons.Default.Layers, "drawer_plans", "العمليات الأساسية", setOf(AdminPermission.PLANS_READ)),
    AdminNavDestination("payments", "المدفوعات والطلبات", Icons.Default.Payments, "drawer_payments", "العمليات الأساسية", setOf(AdminPermission.PAYMENTS_READ)),
    AdminNavDestination("notifications", "مركز الإشعارات والبث", Icons.Default.Notifications, "drawer_notifications", "التواصل والتحليل", setOf(AdminPermission.NOTIFICATIONS_READ, AdminPermission.NOTIFICATIONS_SEND)),
    AdminNavDestination("support", "مركز الدعم الفني", Icons.Default.SupportAgent, "drawer_support", "التواصل والتحليل", setOf(AdminPermission.SUPPORT_READ, AdminPermission.SUPPORT_WRITE)),
    AdminNavDestination("reports", "التقارير والتصدير", Icons.Default.Assessment, "drawer_reports", "التواصل والتحليل", setOf(AdminPermission.REPORTS_VIEW)),
    AdminNavDestination("roles", "المشرفون والصلاحيات", Icons.Default.AdminPanelSettings, "drawer_roles", "الحوكمة والنظام", setOf(AdminPermission.ADMINS_MANAGE, AdminPermission.AUDIT_READ)),
    AdminNavDestination("audit_logs", "سجل التدقيق", Icons.Default.History, "drawer_audit_logs", "الحوكمة والنظام", setOf(AdminPermission.AUDIT_READ)),
    AdminNavDestination("system_health", "صحة النظام والاتصال", Icons.Default.MonitorHeart, "drawer_system_health", "الحوكمة والنظام", setOf(AdminPermission.SYSTEM_HEALTH_READ)),
    AdminNavDestination("settings", "الإعدادات والحساب", Icons.Default.Settings, "drawer_settings", "الحوكمة والنظام")
)

class MainActivity : ComponentActivity() {
    private val pendingDeepLinkState = mutableStateOf<NotificationDeepLink.Destination?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        NotificationDeepLink.parse(intent)?.let { dest ->
            pendingDeepLinkState.value = dest
            NotificationDeepLink.clearExtras(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SupabaseClientProvider.initialize(applicationContext)
        SystemNotificationHelper.createNotificationChannels(applicationContext)
        NotificationDeepLink.parse(intent)?.let { dest ->
            pendingDeepLinkState.value = dest
            NotificationDeepLink.clearExtras(intent)
        }
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                val appContext = applicationContext
                val alertStore = remember(appContext) { DataStoreAlertDeduplicationStore(appContext) }
                val loginViewModel: LoginViewModel = viewModel()
                val dashboardViewModel: DashboardViewModel = viewModel(
                    factory = remember {
                        object : ViewModelProvider.Factory {
                            @Suppress("UNCHECKED_CAST")
                            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                                return DashboardViewModel(
                                    autoLoad = false,
                                    alertStore = alertStore,
                                    soundPlayer = AndroidInAppSoundPlayer(appContext)
                                ) as T
                            }
                        }
                    }
                )
                val opsViewModel: AdminOperationsViewModel = viewModel()

                val startupAuthState by loginViewModel.startupAuthState.collectAsState()
                val sessionPersistenceWarning by loginViewModel.sessionPersistenceWarning.collectAsState()
                val isLoggedIn = startupAuthState is StartupAuthState.Authenticated
                val coroutineScope = rememberCoroutineScope()
                val sessionStatus by supabase.auth.sessionStatus.collectAsState()
                val lifecycleOwner = LocalLifecycleOwner.current

                var hasPromptedNotificationPermission by remember { mutableStateOf(false) }
                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted && startupAuthState is StartupAuthState.Authenticated) {
                        coroutineScope.launch {
                            if (alertStore.isBackgroundAlertsEnabled()) {
                                BackgroundAlertScheduler.schedulePeriodicAlerts(appContext)
                            }
                            if (alertStore.isLiveMonitorEnabled()) {
                                AlertMonitorForegroundService.start(appContext)
                            }
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    loginViewModel.restoreSessionOnStartupIfNeeded()
                }

                // Load dashboard data and activate background notifications ONLY after admin authorization is confirmed
                LaunchedEffect(startupAuthState) {
                    when (startupAuthState) {
                        is StartupAuthState.Authenticated -> {
                            dashboardViewModel.loadData()
                            if (alertStore.isBackgroundAlertsEnabled()) {
                                BackgroundAlertScheduler.schedulePeriodicAlerts(appContext)
                            }
                            if (alertStore.isLiveMonitorEnabled() &&
                                SystemNotificationHelper.areAppNotificationsEnabled(appContext)
                            ) {
                                AlertMonitorForegroundService.start(appContext)
                            }
                            launch {
                                FcmTokenManager.syncTokenIfAvailable(appContext)
                            }
                            if (!hasPromptedNotificationPermission &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !SystemNotificationHelper.hasPostNotificationsPermission(appContext)
                            ) {
                                hasPromptedNotificationPermission = true
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        is StartupAuthState.Unauthenticated -> {
                            dashboardViewModel.clearAdminState()
                            AlertMonitorForegroundService.stop(appContext)
                            BackgroundAlertScheduler.cancelAlerts(appContext)
                        }
                        is StartupAuthState.Checking,
                        is StartupAuthState.TransientError -> {
                            dashboardViewModel.stopForegroundAlertPolling()
                        }
                    }
                }

                // Foreground-only lifecycle-bound polling + deterministic token refresh on resume
                DisposableEffect(lifecycleOwner, startupAuthState) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_START -> {
                                when (loginViewModel.startupAuthState.value) {
                                    is StartupAuthState.Authenticated -> {
                                        coroutineScope.launch {
                                            loginViewModel.ensureSessionFreshAndAuthorizedOnResume()
                                        }
                                        dashboardViewModel.startForegroundAlertPolling()
                                    }
                                    is StartupAuthState.TransientError -> {
                                        loginViewModel.retryStartupSessionCheck()
                                    }
                                    else -> Unit
                                }
                            }
                            Lifecycle.Event.ON_STOP -> {
                                dashboardViewModel.stopForegroundAlertPolling()
                                loginViewModel.pauseAutoRefreshOnBackground()
                            }
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    if (isLoggedIn && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        dashboardViewModel.startForegroundAlertPolling()
                    }
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                        dashboardViewModel.stopForegroundAlertPolling()
                    }
                }

                // Handle external session invalidation safely without dropping sessions on network outage
                LaunchedEffect(sessionStatus, startupAuthState) {
                    if (startupAuthState is StartupAuthState.Authenticated &&
                        sessionStatus is SessionStatus.NotAuthenticated
                    ) {
                        loginViewModel.handleExternalNotAuthenticated()
                    }
                }

                val performLogout: () -> Unit = {
                    coroutineScope.launch {
                        AlertMonitorForegroundService.stop(appContext)
                        BackgroundAlertScheduler.cancelAlerts(appContext)
                        FcmTokenManager.deactivateCurrentTokenOnLogout(appContext)
                        dashboardViewModel.clearAdminStateSuspend(clearPersistedAlerts = true)
                        loginViewModel.logout()
                    }
                }

                when (val state = startupAuthState) {
                    is StartupAuthState.Checking -> {
                        StartupCheckingScreen()
                    }
                    is StartupAuthState.TransientError -> {
                        StartupConnectionErrorScreen(
                            message = state.message,
                            isNetworkError = state.isNetworkError,
                            onRetry = { loginViewModel.retryStartupSessionCheck() },
                            onSwitchAccount = {
                                coroutineScope.launch {
                                    AlertMonitorForegroundService.stop(appContext)
                                    BackgroundAlertScheduler.cancelAlerts(appContext)
                                    FcmTokenManager.deactivateCurrentTokenOnLogout(appContext)
                                    dashboardViewModel.clearAdminStateSuspend(clearPersistedAlerts = true)
                                    loginViewModel.switchAccountAfterTransientError()
                                }
                            }
                        )
                    }
                    is StartupAuthState.Unauthenticated -> {
                        LoginScreen(
                            viewModel = loginViewModel,
                            noticeMessage = state.noticeMessage,
                            onLoginSuccess = {
                                loginViewModel.markAuthenticatedFromLogin()
                            }
                        )
                    }
                    is StartupAuthState.Authenticated -> {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            val navController = rememberNavController()
                            val navBackStackEntry by navController.currentBackStackEntryAsState()
                            val currentRoute = navBackStackEntry?.destination?.route ?: "dashboard"
                            val drawerState = rememberDrawerState(DrawerValue.Closed)

                            var selectedTeacherId by remember { mutableStateOf<String?>(null) }
                            var initialTeacherData by remember { mutableStateOf<Pair<Teacher, Int>?>(null) }
                            var pendingRequestId by remember { mutableStateOf<String?>(null) }
                            var pendingTicketId by remember { mutableStateOf<String?>(null) }

                            val navigateTopLevel: (String) -> Unit = { targetRoute ->
                                navController.navigate(targetRoute) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }

                            val openTeacherDetails: (Teacher) -> Unit = { teacher ->
                                val dashState = dashboardViewModel.uiState.value
                                val count = (dashState as? DashboardState.Success)?.studentCounts?.get(teacher.id) ?: 0
                                selectedTeacherId = teacher.id
                                initialTeacherData = teacher to count
                                navController.navigate("details")
                            }

                            val pendingDeepLink by pendingDeepLinkState
                            val dashUiState by dashboardViewModel.uiState.collectAsState()
                            val activePrincipal: AdminPrincipal? = remember(dashUiState) {
                                (dashUiState as? DashboardState.Success)?.adminAccountInfo?.principal
                            }

                            LaunchedEffect(pendingDeepLink, dashUiState) {
                                val target = pendingDeepLink ?: return@LaunchedEffect
                                when (target.route) {
                                    "payments" -> {
                                        pendingRequestId = target.requestId
                                        navigateTopLevel("payments")
                                        pendingDeepLinkState.value = null
                                    }
                                    "support" -> {
                                        pendingTicketId = target.requestId
                                        navigateTopLevel("support")
                                        pendingDeepLinkState.value = null
                                    }
                                    "notifications", "system_health", "students", "accounts", "reports", "roles" -> {
                                        navigateTopLevel(target.route)
                                        pendingDeepLinkState.value = null
                                    }
                                    "teachers" -> {
                                        val teacherId = target.teacherId
                                        if (teacherId != null) {
                                            when (val currentDash = dashUiState) {
                                                is DashboardState.Success -> {
                                                    val matched = currentDash.teachers.find { it.id == teacherId }
                                                    if (matched != null) {
                                                        openTeacherDetails(matched)
                                                    } else {
                                                        navigateTopLevel("teachers")
                                                    }
                                                    pendingDeepLinkState.value = null
                                                }
                                                is DashboardState.Error -> {
                                                    navigateTopLevel("teachers")
                                                    pendingDeepLinkState.value = null
                                                }
                                                is DashboardState.Loading -> Unit
                                            }
                                        } else {
                                            navigateTopLevel("teachers")
                                            pendingDeepLinkState.value = null
                                        }
                                    }
                                    else -> {
                                        navigateTopLevel("dashboard")
                                        pendingDeepLinkState.value = null
                                    }
                                }
                            }

                            val showChromeNav = currentRoute != "details"
                            val alertSnackbarHostState = remember { SnackbarHostState() }
                            val alertQueue by dashboardViewModel.inAppAlertQueue.collectAsState()
                            val paymentState by dashboardViewModel.paymentRequestsState.collectAsState()
                            val pendingPaymentCount = remember(paymentState) {
                                (paymentState as? PaymentRequestsLoadState.Success)
                                    ?.requests
                                    ?.count { it.normalizedStatus == "pending" }
                                    ?: 0
                            }

                            LaunchedEffect(alertQueue.firstOrNull()?.eventKey) {
                                val nextNotice = alertQueue.firstOrNull() ?: return@LaunchedEffect
                                try {
                                    alertSnackbarHostState.showSnackbar(
                                        message = nextNotice.message,
                                        duration = SnackbarDuration.Short
                                    )
                                } finally {
                                    dashboardViewModel.consumeInAppAlertNotice(nextNotice.eventKey)
                                }
                            }

                            val visibleDrawerItems = remember(activePrincipal) {
                                if (activePrincipal == null) {
                                    allControlDrawerDestinations
                                } else {
                                    allControlDrawerDestinations.filter { dest ->
                                        dest.requiredAnyPermissions.isEmpty() ||
                                            dest.requiredAnyPermissions.any { activePrincipal.has(it) }
                                    }
                                }
                            }

                            ModalNavigationDrawer(
                                drawerState = drawerState,
                                gesturesEnabled = showChromeNav,
                                drawerContent = {
                                    ModalDrawerSheet(modifier = Modifier.widthIn(max = 310.dp)) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .verticalScroll(rememberScrollState())
                                                .padding(vertical = 12.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    text = "MIDAR ADMIN",
                                                    style = MaterialTheme.typography.titleLarge,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                                Text(
                                                    text = (dashUiState as? DashboardState.Success)?.adminAccountInfo?.email
                                                        ?.takeIf { it.isNotBlank() } ?: "مركز القيادة والتحكم",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                activePrincipal?.let { p ->
                                                    Text(
                                                        text = p.role.labelAr,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                                            val grouped = remember(visibleDrawerItems) {
                                                visibleDrawerItems.groupBy { it.group }
                                            }
                                            grouped.forEach { (groupTitle, items) ->
                                                Text(
                                                    text = groupTitle,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                                                )
                                                items.forEach { dest ->
                                                    NavigationDrawerItem(
                                                        label = { Text(dest.label) },
                                                        icon = { Icon(dest.icon, contentDescription = dest.label) },
                                                        selected = currentRoute == dest.route,
                                                        onClick = {
                                                            coroutineScope.launch { drawerState.close() }
                                                            navigateTopLevel(dest.route)
                                                        },
                                                        modifier = Modifier
                                                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                                                            .testTag(dest.testTag)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            ) {
                            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                val useRail = maxWidth >= 600.dp

                                Scaffold(
                                    contentWindowInsets = WindowInsets(0),
                                    snackbarHost = { SnackbarHost(alertSnackbarHostState) },
                                    bottomBar = {
                                        if (!useRail && showChromeNav) {
                                            NavigationBar {
                                                primaryBottomDestinations.forEach { dest ->
                                                    NavigationBarItem(
                                                        selected = currentRoute == dest.route,
                                                        onClick = { navigateTopLevel(dest.route) },
                                                        icon = {
                                                            if (dest.route == "payments" && pendingPaymentCount > 0) {
                                                                BadgedBox(
                                                                    badge = {
                                                                        Badge { Text(pendingPaymentCount.toString()) }
                                                                    }
                                                                ) {
                                                                    Icon(dest.icon, contentDescription = dest.label)
                                                                }
                                                            } else {
                                                                Icon(dest.icon, contentDescription = dest.label)
                                                            }
                                                        },
                                                        label = { Text(dest.label, maxLines = 1) },
                                                        modifier = Modifier.testTag(dest.testTag)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                ) { innerPadding ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(innerPadding)
                                    ) {
                                        if (useRail && showChromeNav) {
                                            NavigationRail {
                                                IconButton(
                                                    onClick = { coroutineScope.launch { drawerState.open() } },
                                                    modifier = Modifier.testTag("rail_open_drawer_button")
                                                ) {
                                                    Icon(Icons.Default.Menu, contentDescription = "القائمة الكاملة")
                                                }
                                                Spacer(Modifier.height(4.dp))
                                                railDestinations.forEach { dest ->
                                                    NavigationRailItem(
                                                        selected = currentRoute == dest.route,
                                                        onClick = { navigateTopLevel(dest.route) },
                                                        icon = {
                                                            if (dest.route == "payments" && pendingPaymentCount > 0) {
                                                                BadgedBox(
                                                                    badge = {
                                                                        Badge { Text(pendingPaymentCount.toString()) }
                                                                    }
                                                                ) {
                                                                    Icon(dest.icon, contentDescription = dest.label)
                                                                }
                                                            } else {
                                                                Icon(dest.icon, contentDescription = dest.label)
                                                            }
                                                        },
                                                        label = { Text(dest.label) },
                                                        modifier = Modifier.testTag(dest.testTag)
                                                    )
                                                }
                                            }
                                        }

                                        Column(modifier = Modifier.weight(1f)) {
                                            if (showChromeNav) {
                                                Surface(
                                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                                    tonalElevation = 1.dp,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .windowInsetsPadding(WindowInsets.statusBars)
                                                        .consumeWindowInsets(WindowInsets.statusBars)
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            IconButton(
                                                                onClick = { coroutineScope.launch { drawerState.open() } },
                                                                modifier = Modifier.testTag("open_control_drawer_button")
                                                            ) {
                                                                Icon(Icons.Default.Menu, contentDescription = "فتح قائمة مركز القيادة")
                                                            }
                                                            Text(
                                                                text = "مركز قيادة مدار",
                                                                style = MaterialTheme.typography.titleSmall,
                                                                fontWeight = FontWeight.Bold
                                                            )
                                                        }
                                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                                            IconButton(
                                                                onClick = { navigateTopLevel("notifications") },
                                                                modifier = Modifier.testTag("quick_notifications_button")
                                                            ) {
                                                                Icon(Icons.Default.Notifications, contentDescription = "الإشعارات")
                                                            }
                                                            IconButton(
                                                                onClick = { navigateTopLevel("support") },
                                                                modifier = Modifier.testTag("quick_support_button")
                                                            ) {
                                                                Icon(Icons.Default.SupportAgent, contentDescription = "الدعم الفني")
                                                            }
                                                            IconButton(
                                                                onClick = { navigateTopLevel("system_health") },
                                                                modifier = Modifier.testTag("quick_health_button")
                                                            ) {
                                                                Icon(Icons.Default.MonitorHeart, contentDescription = "صحة النظام")
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            sessionPersistenceWarning?.let { warningText ->
                                                Surface(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                                        .testTag("session_persistence_warning_banner"),
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = MaterialTheme.colorScheme.errorContainer
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        Text(
                                                            text = warningText,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                        IconButton(
                                                            onClick = { loginViewModel.dismissPersistenceWarning() }
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Close,
                                                                contentDescription = "إغلاق التنبيه",
                                                                tint = MaterialTheme.colorScheme.onErrorContainer
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            NavHost(
                                                navController = navController,
                                                startDestination = "dashboard",
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                composable("dashboard") {
                                                    DashboardScreen(
                                                        viewModel = dashboardViewModel,
                                                        onNavigateToTeachers = { navigateTopLevel("teachers") },
                                                        onNavigateToSubscriptions = { navigateTopLevel("subscriptions") },
                                                        onNavigateToPlans = { navigateTopLevel("plans") },
                                                        onNavigateToPayments = { navigateTopLevel("payments") },
                                                        onNavigateToAuditLogs = { navController.navigate("audit_logs") },
                                                        onNavigateToSettings = { navController.navigate("settings") },
                                                        onLogout = performLogout
                                                    )
                                                }
                                                composable("teachers") {
                                                    TeachersScreen(
                                                        viewModel = dashboardViewModel,
                                                        onBack = null,
                                                        onTeacherClick = openTeacherDetails
                                                    )
                                                }
                                                composable("students") {
                                                    StudentsScreen(
                                                        dashboardViewModel = dashboardViewModel,
                                                        opsViewModel = opsViewModel,
                                                        onBack = { navigateTopLevel("dashboard") }
                                                    )
                                                }
                                                composable("accounts") {
                                                    MadarAccountsScreen(
                                                        dashboardViewModel = dashboardViewModel,
                                                        opsViewModel = opsViewModel,
                                                        onBack = { navigateTopLevel("dashboard") },
                                                        onTeacherClick = { teacherId ->
                                                            val teacher = (dashboardViewModel.uiState.value as? DashboardState.Success)
                                                                ?.teachers
                                                                ?.firstOrNull { it.id == teacherId }
                                                            if (teacher != null) openTeacherDetails(teacher)
                                                            else navigateTopLevel("teachers")
                                                        }
                                                    )
                                                }
                                                composable("subscriptions") {
                                                    SubscriptionsScreen(
                                                        viewModel = dashboardViewModel,
                                                        onOpenTeacherDetails = openTeacherDetails,
                                                        onBack = null
                                                    )
                                                }
                                                composable("plans") {
                                                    PlansScreen(
                                                        viewModel = dashboardViewModel,
                                                        onBack = null
                                                    )
                                                }
                                                composable("payments") {
                                                    PaymentRequestsScreen(
                                                        viewModel = dashboardViewModel,
                                                        onBack = null,
                                                        initialRequestId = pendingRequestId,
                                                        onInitialRequestConsumed = { pendingRequestId = null },
                                                        opsViewModel = opsViewModel
                                                    )
                                                }
                                                composable("notifications") {
                                                    NotificationsScreen(
                                                        dashboardViewModel = dashboardViewModel,
                                                        opsViewModel = opsViewModel,
                                                        onNavigateToTarget = { targetRoute, entityId ->
                                                            when (targetRoute) {
                                                                "payments" -> {
                                                                    pendingRequestId = entityId
                                                                    navigateTopLevel("payments")
                                                                }
                                                                "support" -> {
                                                                    pendingTicketId = entityId
                                                                    navigateTopLevel("support")
                                                                }
                                                                else -> navigateTopLevel(targetRoute)
                                                            }
                                                        },
                                                        onBack = { navigateTopLevel("dashboard") }
                                                    )
                                                }
                                                composable("support") {
                                                    SupportCenterScreen(
                                                        dashboardViewModel = dashboardViewModel,
                                                        opsViewModel = opsViewModel,
                                                        onBack = { navigateTopLevel("dashboard") },
                                                        initialTicketId = pendingTicketId,
                                                        onInitialTicketConsumed = { pendingTicketId = null }
                                                    )
                                                }
                                                composable("reports") {
                                                    ReportsScreen(
                                                        dashboardViewModel = dashboardViewModel,
                                                        opsViewModel = opsViewModel,
                                                        onBack = { navigateTopLevel("dashboard") }
                                                    )
                                                }
                                                composable("roles") {
                                                    AdminRolesScreen(
                                                        dashboardViewModel = dashboardViewModel,
                                                        opsViewModel = opsViewModel,
                                                        onBack = { navController.popBackStack() }
                                                    )
                                                }
                                                composable("system_health") {
                                                    SystemHealthScreen(
                                                        dashboardViewModel = dashboardViewModel,
                                                        opsViewModel = opsViewModel,
                                                        onBack = { navigateTopLevel("dashboard") }
                                                    )
                                                }
                                                composable("audit_logs") {
                                                    AuditLogsScreen(
                                                        viewModel = dashboardViewModel,
                                                        onBack = if (useRail) null else ({ navController.popBackStack() })
                                                    )
                                                }
                                                composable("settings") {
                                                    AdminSettingsScreen(
                                                        viewModel = dashboardViewModel,
                                                        onLogout = performLogout,
                                                        onBack = if (useRail) null else ({ navController.popBackStack() }),
                                                        opsViewModel = opsViewModel,
                                                        onNavigateToAdminRoles = { navigateTopLevel("roles") }
                                                    )
                                                }
                                                composable("details") {
                                                    val uiState by dashboardViewModel.uiState.collectAsState()
                                                    val currentTeacher = if (uiState is DashboardState.Success) {
                                                        val success = uiState as DashboardState.Success
                                                        success.teachers.find { it.id == selectedTeacherId } ?: initialTeacherData?.first
                                                    } else {
                                                        initialTeacherData?.first
                                                    }
                                                    val currentCount = if (uiState is DashboardState.Success) {
                                                        val success = uiState as DashboardState.Success
                                                        success.studentCounts[selectedTeacherId] ?: initialTeacherData?.second ?: 0
                                                    } else {
                                                        initialTeacherData?.second ?: 0
                                                    }

                                                    LaunchedEffect(currentTeacher, currentCount) {
                                                        if (currentTeacher != null) {
                                                            initialTeacherData = currentTeacher to currentCount
                                                        }
                                                    }

                                                    currentTeacher?.let { teacher ->
                                                        TeacherDetailsScreen(
                                                            teacher = teacher,
                                                            studentCount = currentCount,
                                                            isActive = dashboardViewModel.isSubscriptionActive(teacher),
                                                            viewModel = dashboardViewModel,
                                                            onBack = { navController.popBackStack() }
                                                        )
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
                }
            }
        }
    }
}

@Composable
private fun StartupCheckingScreen() {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(modifier = Modifier.testTag("startup_session_loader"))
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "جاري استعادة جلسة الإدارة والتحقق من الصلاحيات...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun StartupConnectionErrorScreen(
    message: String,
    isNetworkError: Boolean,
    onRetry: () -> Unit,
    onSwitchAccount: () -> Unit
) {
    var showSwitchDialog by remember { mutableStateOf(false) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 440.dp),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Icon(
                            imageVector = if (isNetworkError) Icons.Default.WifiOff else Icons.Default.CloudOff,
                            contentDescription = "تعذر الاتصال",
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )

                        Text(
                            text = if (isNetworkError) "تعذر الاتصال بالإنترنت" else "الخدمة غير متاحة مؤقتًا",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )

                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )

                        Button(
                            onClick = onRetry,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("retry_session_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("إعادة المحاولة", fontWeight = FontWeight.SemiBold)
                        }

                        TextButton(
                            onClick = { showSwitchDialog = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("switch_account_button")
                        ) {
                            Text("تسجيل الخروج والدخول بحساب آخر")
                        }
                    }
                }
            }
        }
    }

    if (showSwitchDialog) {
        AlertDialog(
            onDismissRequest = { showSwitchDialog = false },
            title = { Text("تأكيد إنهاء الجلسة المحفوظة") },
            text = { Text("جلستك الحالية ما زالت محفوظة بأمان. هل تريد مسحها للانتقال إلى شاشة تسجيل الدخول؟") },
            confirmButton = {
                Button(
                    onClick = {
                        showSwitchDialog = false
                        onSwitchAccount()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("متابعة")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSwitchDialog = false }) {
                    Text("إلغاء")
                }
            }
        )
    }
}
