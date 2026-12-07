package com.example.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.example.data.IndependentSubscriptionRequest
import com.example.data.formatArabicDateShort
import com.example.data.formatCurrencyEgp
import com.example.ui.theme.StatusSuccessBg
import com.example.ui.theme.StatusSuccessFg
import com.example.ui.theme.StatusWarningBg
import com.example.ui.theme.StatusWarningFg

sealed class PaymentRequestsUiMode {
    object Loading : PaymentRequestsUiMode()
    data class Error(
        val kind: PaymentLoadErrorKind,
        val message: String,
        val diagnosticLabel: String?
    ) : PaymentRequestsUiMode()
    object EmptyTable : PaymentRequestsUiMode()
    data class Content(val requests: List<IndependentSubscriptionRequest>) : PaymentRequestsUiMode()
}

fun resolvePaymentRequestsUiMode(
    paymentState: PaymentRequestsLoadState
): PaymentRequestsUiMode {
    return when (paymentState) {
        is PaymentRequestsLoadState.Idle,
        is PaymentRequestsLoadState.Loading -> PaymentRequestsUiMode.Loading
        is PaymentRequestsLoadState.Error -> PaymentRequestsUiMode.Error(
            kind = paymentState.kind,
            message = paymentState.message,
            diagnosticLabel = paymentState.diagnosticLabel
        )
        is PaymentRequestsLoadState.Success -> {
            if (paymentState.requests.isEmpty()) {
                PaymentRequestsUiMode.EmptyTable
            } else {
                PaymentRequestsUiMode.Content(paymentState.requests)
            }
        }
    }
}

fun formatBillingPeriodArabic(period: String?): String? {
    val clean = period?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return when (clean.lowercase()) {
        "monthly", "month" -> "شهري"
        "quarterly", "quarter" -> "ربع سنوي"
        "semi_annual", "semiannual", "6_months", "half_yearly" -> "نصف سنوي"
        "yearly", "annual", "year" -> "سنوي"
        "term", "semester" -> "فصل دراسي"
        "lifetime" -> "مدى الحياة"
        "trial" -> "تجريبي"
        "free" -> "مجاني"
        else -> clean
    }
}

fun formatPaymentMethodArabic(method: String?, isFreePlan: Boolean): String {
    val clean = method?.trim()?.takeIf { it.isNotBlank() }
    if (clean == null) {
        return if (isFreePlan) "باقة مجانية — بدون دفع" else "غير محددة"
    }
    return when (clean.lowercase()) {
        "vodafone_cash", "vodafone" -> "فودافون كاش"
        "instapay" -> "إنستاباي (InstaPay)"
        "bank_transfer", "bank" -> "تحويل بنكي"
        "orange_cash", "orange" -> "أورنج كاش"
        "etisalat_cash", "etisalat" -> "اتصالات كاش"
        "wallet" -> "محفظة إلكترونية"
        "cash" -> "نقدي"
        "free" -> "مجانية"
        else -> clean
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentRequestsScreen(
    viewModel: DashboardViewModel,
    onBack: (() -> Unit)? = null,
    initialRequestId: String? = null,
    onInitialRequestConsumed: () -> Unit = {},
    opsViewModel: AdminOperationsViewModel? = null
) {
    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    LaunchedEffect(Unit) {
        viewModel.loadPaymentRequests()
    }

    val dashState by viewModel.uiState.collectAsState()
    val canReviewPayments = remember(dashState) {
        val success = dashState as? DashboardState.Success ?: return@remember true
        success.adminAccountInfo.principal.has(com.example.data.AdminPermission.PAYMENTS_REVIEW)
    }

    val paymentState by viewModel.paymentRequestsState.collectAsState()
    val historicalPayments by (opsViewModel?.historicalPayments?.collectAsState()
        ?: remember { mutableStateOf(emptyList<com.example.data.SubscriptionPaymentRequest>()) })
    val isRefreshing by viewModel.isRefreshingPaymentRequests.collectAsState()
    val isReviewing by viewModel.isReviewingPaymentRequest.collectAsState()
    val mutationState by viewModel.mutationState.collectAsState()
    val reviewSuccessMessage by viewModel.reviewSuccessMessage.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var selectedStatusFilter by remember { mutableStateOf("الكل") }
    var showHistoricalSection by remember { mutableStateOf(false) }

    var reviewTarget by remember { mutableStateOf<Pair<IndependentSubscriptionRequest, String>?>(null) }
    var detailsTarget by remember { mutableStateOf<IndependentSubscriptionRequest?>(null) }

    LaunchedEffect(paymentState, initialRequestId) {
        val targetId = initialRequestId?.trim()?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        val successState = paymentState as? PaymentRequestsLoadState.Success ?: return@LaunchedEffect
        val matched = successState.requests.find { it.id.trim() == targetId }
        if (matched != null) {
            detailsTarget = matched
        }
        onInitialRequestConsumed()
    }

    LaunchedEffect(mutationState) {
        when (val m = mutationState) {
            is MutationState.Success -> {
                reviewTarget = null
                snackbarHostState.showSnackbar(
                    reviewSuccessMessage ?: "تم تنفيذ المراجعة بنجاح."
                )
                viewModel.resetMutationState()
                if (showHistoricalSection) {
                    opsViewModel?.loadHistoricalPayments()
                }
            }
            is MutationState.Error -> {
                reviewTarget = null
                snackbarHostState.showSnackbar(m.message)
                viewModel.resetMutationState()
            }
            else -> Unit
        }
    }

    val isBusyReviewing = isReviewing || mutationState is MutationState.Loading
    val uiMode = remember(paymentState) {
        resolvePaymentRequestsUiMode(paymentState)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("إدارة المدفوعات وطلبات الاشتراك", fontWeight = FontWeight.Bold)
                        Text(
                            "تحويلات يدوية بانتظار المراجعة • سجل المراجعات",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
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
                            viewModel.loadPaymentRequests()
                            if (showHistoricalSection) opsViewModel?.loadHistoricalPayments()
                        },
                        enabled = !isBusyReviewing,
                        modifier = Modifier.testTag("payment_requests_refresh_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "تحديث الطلبات")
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
            Column(modifier = Modifier.fillMaxSize()) {
                if (isRefreshing || isBusyReviewing) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("payment_requests_refreshing_indicator")
                    )
                }

                when (uiMode) {
                    is PaymentRequestsUiMode.Loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("payment_requests_loading"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = "جاري تحميل طلبات اشتراك المدرسين المستقلين...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    is PaymentRequestsUiMode.Error -> {
                        val fullMessage = if (uiMode.diagnosticLabel != null) {
                            "${uiMode.message}\n(${uiMode.diagnosticLabel})"
                        } else {
                            uiMode.message
                        }
                        ErrorRetryCard(
                            message = fullMessage,
                            onRetry = { viewModel.loadPaymentRequests() },
                            modifier = Modifier.testTag("payment_requests_error_card")
                        )
                    }

                    is PaymentRequestsUiMode.EmptyTable,
                    is PaymentRequestsUiMode.Content -> {
                        val allRequests = (paymentState as PaymentRequestsLoadState.Success).requests
                        val pendingTotalValue = remember(allRequests) {
                            allRequests.sumOf { it.amount }
                        }

                        val q = searchQuery.trim()
                        val filteredQueue = remember(allRequests, q, selectedStatusFilter) {
                            allRequests.filter { req ->
                                val matchesSearch = q.isBlank() ||
                                    (req.teacherName?.contains(q, ignoreCase = true) == true) ||
                                    (req.planName?.contains(q, ignoreCase = true) == true) ||
                                    (req.transferReference?.contains(q, ignoreCase = true) == true) ||
                                    (req.paymentMethod?.contains(q, ignoreCase = true) == true)
                                val matchesStatus = when (selectedStatusFilter) {
                                    "معلق" -> req.normalizedStatus == "pending"
                                    "معتمد" -> req.normalizedStatus == "approved"
                                    "مرفوض" -> req.normalizedStatus == "rejected"
                                    else -> true
                                }
                                matchesSearch && matchesStatus
                            }
                        }

                        val filteredHistorical = remember(historicalPayments, q, selectedStatusFilter) {
                            historicalPayments.filter { req ->
                                val matchesSearch = q.isBlank() ||
                                    (req.teacherName?.contains(q, ignoreCase = true) == true) ||
                                    (req.planName?.contains(q, ignoreCase = true) == true) ||
                                    (req.referenceNumber?.contains(q, ignoreCase = true) == true) ||
                                    req.teacherId.contains(q, ignoreCase = true)
                                val matchesStatus = when (selectedStatusFilter) {
                                    "معلق" -> req.normalizedStatus in setOf("pending", "under_review")
                                    "معتمد" -> req.normalizedStatus == "approved"
                                    "مرفوض" -> req.normalizedStatus == "rejected"
                                    else -> true
                                }
                                matchesSearch && matchesStatus
                            }
                        }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 900.dp)
                                .align(Alignment.CenterHorizontally),
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = StatusWarningBg.copy(alpha = 0.65f))
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Default.Payments, contentDescription = null, tint = StatusWarningFg)
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = "الطلبات المعلقة حالياً: ${allRequests.size} • الإجمالي: ${formatCurrencyEgp(pendingTotalValue)}",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = StatusWarningFg
                                            )
                                            Text(
                                                text = if (canReviewPayments) {
                                                    "حماية ضد المراجعة المكررة مفعلة • الدفع يتم بالتحويل اليدوي (فودافون كاش / إنستاباي / بنكي)."
                                                } else {
                                                    "وضع القراءة فقط — لا تملك صلاحية اعتماد أو رفض طلبات الدفع."
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = StatusWarningFg
                                            )
                                        }
                                    }
                                }
                            }

                            item {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text("ابحث باسم المدرس، الباقة، أو رقم المرجع...") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("payment_requests_search_input")
                                )
                            }

                            item {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    listOf("الكل", "معلق", "معتمد", "مرفوض").forEach { tab ->
                                        FilterChip(
                                            selected = selectedStatusFilter == tab,
                                            onClick = {
                                                selectedStatusFilter = tab
                                                if (tab in setOf("معتمد", "مرفوض", "الكل") && opsViewModel != null && historicalPayments.isEmpty()) {
                                                    showHistoricalSection = true
                                                    opsViewModel.loadHistoricalPayments()
                                                }
                                            },
                                            label = { Text(tab) }
                                        )
                                    }
                                }
                            }

                            if (opsViewModel != null) {
                                item {
                                    OutlinedButton(
                                        onClick = {
                                            showHistoricalSection = !showHistoricalSection
                                            if (showHistoricalSection && historicalPayments.isEmpty()) {
                                                opsViewModel.loadHistoricalPayments()
                                            }
                                        },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Text(
                                            if (showHistoricalSection) "إخفاء سجل المدفوعات التاريخي"
                                            else "عرض سجل المدفوعات التاريخي والمراجعة (${historicalPayments.size})"
                                        )
                                    }
                                }
                            }

                            if (uiMode is PaymentRequestsUiMode.EmptyTable && !showHistoricalSection) {
                                item {
                                    EmptyStateCard(
                                        title = "لا توجد طلبات معلقة للمدرسين المستقلين",
                                        subtitle = "لا توجد طلبات اشتراك معلقة بانتظار المراجعة حالياً.",
                                        modifier = Modifier.testTag("payment_requests_empty_card")
                                    )
                                }
                            } else if (filteredQueue.isEmpty() && !showHistoricalSection) {
                                item {
                                    EmptyStateCard(
                                        title = "لا توجد نتائج مطابقة",
                                        subtitle = "جرّب تعديل نص البحث أو اختيار تبويب حالة آخر."
                                    )
                                }
                            } else if (filteredQueue.isNotEmpty()) {
                                items(
                                    items = filteredQueue,
                                    key = { it.id }
                                ) { request ->
                                    IndependentPaymentRequestCard(
                                        request = request,
                                        isMutating = isBusyReviewing,
                                        canReviewPayments = canReviewPayments,
                                        onOpenDetails = { detailsTarget = request },
                                        onApprove = { reviewTarget = request to "approved" },
                                        onReject = { reviewTarget = request to "rejected" },
                                        onOpenReceiptUrl = { httpsUrl ->
                                            try {
                                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(httpsUrl))
                                                context.startActivity(intent)
                                            } catch (_: ActivityNotFoundException) {
                                                coroutineScope.launch {
                                                    snackbarHostState.showSnackbar("لا يوجد تطبيق متاح لفتح رابط إثبات الدفع.")
                                                }
                                            }
                                        }
                                    )
                                }
                            }

                            if (showHistoricalSection) {
                                item {
                                    Text(
                                        text = "سجل المدفوعات التاريخي (المعتمدة والمرفوضة)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (filteredHistorical.isEmpty()) {
                                    item {
                                        EmptyStateCard(
                                            title = "لا توجد سجلات تاريخية مطابقة",
                                            subtitle = "قد يكون جدول subscription_payment_requests فارغاً أو لا يطابق البحث."
                                        )
                                    }
                                } else {
                                    items(filteredHistorical, key = { "hist_${it.id}" }) { hist ->
                                        HistoricalPaymentCard(payment = hist)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    detailsTarget?.let { req ->
        val safeHttpsReceipt = req.receiptPath?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }
        val billingLabel = formatBillingPeriodArabic(req.billingPeriod)
        val methodLabel = formatPaymentMethodArabic(req.paymentMethod, req.isFreePlan)

        AlertDialog(
            onDismissRequest = { detailsTarget = null },
            title = { Text("تفاصيل طلب الاشتراك") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = req.teacherName?.takeIf { it.isNotBlank() } ?: "مدرس غير محدد",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    req.teacherPhone?.takeIf { it.isNotBlank() }?.let { Text("هاتف المدرس: $it") }
                    req.teacherEmail?.takeIf { it.isNotBlank() }?.let { Text("بريد المدرس: $it") }
                    Text("الباقة: ${req.planName?.takeIf { it.isNotBlank() } ?: "باقة اشتراك"}")
                    Text(
                        text = if (req.isFreePlan) "المبلغ: مجانية" else "المبلغ: ${formatCurrencyEgp(req.amount)}",
                        fontWeight = FontWeight.Bold
                    )
                    billingLabel?.let { Text("فترة الاشتراك: $it") }
                    Text("وسيلة الدفع: $methodLabel")
                    Text(
                        text = if (req.isFreePlan) "النوع: تفعيل مجاني" else "النوع: تحويل يدوي (يتطلب مطابقة الإيصال)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    req.payerPhone?.takeIf { it.isNotBlank() }?.let { Text("هاتف المحوّل: $it") }
                    req.transferReference?.takeIf { it.isNotBlank() }?.let { Text("رقم التحويل: $it") }
                    Text("تاريخ الطلب: ${formatArabicDateShort(req.createdAt)}")
                    Text("الحالة: ${if (req.normalizedStatus == "pending") "معلق" else req.status}")

                    when {
                        req.isFreePlan -> {
                            Text(
                                text = "باقة مجانية — لا يتطلب إثبات دفع.",
                                style = MaterialTheme.typography.bodySmall,
                                color = StatusSuccessFg
                            )
                        }
                        safeHttpsReceipt != null -> {
                            OutlinedButton(
                                onClick = {
                                    try {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeHttpsReceipt))
                                        context.startActivity(intent)
                                    } catch (_: ActivityNotFoundException) {
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar("لا يوجد تطبيق متاح لفتح رابط إثبات الدفع.")
                                        }
                                    }
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("فتح إثبات الدفع")
                            }
                        }
                        !req.receiptPath.isNullOrBlank() -> {
                            Text(
                                text = "مسار إثبات الدفع: ${req.receiptPath}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        else -> {
                            Text(
                                text = "لم يُرفق إثبات دفع.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { detailsTarget = null }) { Text("إغلاق") }
            }
        )
    }

    reviewTarget?.let { (req, decision) ->
        val isApprove = decision == "approved"
        var reviewNote by remember(req.id, decision) { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = {
                if (!isBusyReviewing) reviewTarget = null
            },
            title = {
                Text(if (isApprove) "الموافقة على طلب الاشتراك" else "رفض طلب الاشتراك")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val teacherLabel = req.teacherName?.takeIf { it.isNotBlank() } ?: "المدرس"
                    val amountText = if (req.isFreePlan) "مجانية" else formatCurrencyEgp(req.amount)
                    Text(
                        if (isApprove) {
                            "تأكيد الموافقة على طلب $teacherLabel (${req.planName ?: "الباقة"} - $amountText)؟"
                        } else {
                            "تأكيد رفض طلب $teacherLabel (${req.planName ?: "الباقة"} - $amountText)؟"
                        }
                    )
                    OutlinedTextField(
                        value = reviewNote,
                        onValueChange = { reviewNote = it },
                        enabled = !isBusyReviewing,
                        label = { Text("ملاحظة المراجعة (اختياري)") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("independent_review_note_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.submitIndependentRequestReview(
                            requestId = req.id,
                            decision = decision,
                            reviewNote = reviewNote.trim().ifBlank { null }
                        )
                    },
                    enabled = !isBusyReviewing,
                    colors = if (isApprove) {
                        ButtonDefaults.buttonColors()
                    } else {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("confirm_independent_review_button")
                ) {
                    if (isBusyReviewing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (isApprove) "موافقة" else "رفض")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { reviewTarget = null },
                    enabled = !isBusyReviewing
                ) {
                    Text("إلغاء")
                }
            }
        )
    }
}

@Composable
private fun IndependentPaymentRequestCard(
    request: IndependentSubscriptionRequest,
    isMutating: Boolean,
    canReviewPayments: Boolean,
    onOpenDetails: () -> Unit,
    onApprove: () -> Unit,
    onReject: () -> Unit,
    onOpenReceiptUrl: (String) -> Unit
) {
    val teacherLabel = request.teacherName?.takeIf { it.isNotBlank() } ?: "مدرس غير محدد"
    val planLabel = request.planName?.takeIf { it.isNotBlank() } ?: "باقة اشتراك"
    val billingLabel = formatBillingPeriodArabic(request.billingPeriod)
    val methodLabel = formatPaymentMethodArabic(request.paymentMethod, request.isFreePlan)
    val safeHttpsReceipt = request.receiptPath?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }

    Card(
        onClick = onOpenDetails,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("independent_request_card_${request.id}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(teacherLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(planLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                PaymentStatusBadge(normalizedStatus = request.normalizedStatus)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (request.isFreePlan) {
                    StatusPill(
                        text = "مجانية",
                        backgroundColor = StatusSuccessBg,
                        contentColor = StatusSuccessFg
                    )
                } else {
                    Text(
                        text = formatCurrencyEgp(request.amount),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = formatArabicDateShort(request.createdAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val metaParts = buildList {
                billingLabel?.let { add("الفترة: $it") }
                add("الوسيلة: $methodLabel")
                add(if (request.isFreePlan) "مجانية" else "تحويل يدوي")
                request.transferReference?.takeIf { it.isNotBlank() }?.let { add("رقم التحويل: $it") }
            }.joinToString(" • ")

            if (metaParts.isNotBlank()) {
                Text(
                    text = metaParts,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            when {
                request.isFreePlan -> {
                    Text(
                        text = "باقة مجانية — لا يتطلب إثبات دفع",
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusSuccessFg
                    )
                }
                safeHttpsReceipt != null -> {
                    OutlinedButton(
                        onClick = { onOpenReceiptUrl(safeHttpsReceipt) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("عرض إثبات الدفع")
                    }
                }
                !request.receiptPath.isNullOrBlank() -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "إثبات الدفع مرفق (${request.receiptPath})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val canReview = request.normalizedStatus == "pending" && canReviewPayments
            when {
                canReview -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onApprove,
                            enabled = !isMutating,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("approve_request_${request.id}")
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("موافقة")
                        }
                        OutlinedButton(
                            onClick = onReject,
                            enabled = !isMutating,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("reject_request_${request.id}")
                        ) {
                            Icon(Icons.Default.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("رفض")
                        }
                    }
                }
                request.normalizedStatus == "pending" -> {
                    Text(
                        text = "للعرض فقط — تحتاج صلاحية المراجعة لاعتماد أو رفض الطلب.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> {
                    Text(
                        text = "تمت مراجعة هذا الطلب مسبقاً.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoricalPaymentCard(
    payment: com.example.data.SubscriptionPaymentRequest
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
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
                    text = payment.teacherName?.takeIf { it.isNotBlank() } ?: payment.teacherId.take(10),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                PaymentStatusBadge(normalizedStatus = payment.normalizedStatus)
            }
            Text(
                text = "${payment.planName ?: "باقة"} • ${formatCurrencyEgp(payment.amount, payment.currency)}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            payment.referenceNumber?.takeIf { it.isNotBlank() }?.let {
                Text("المرجع: $it", style = MaterialTheme.typography.bodySmall)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "المراجع: ${payment.reviewedBy?.take(8) ?: "-"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "تاريخ المراجعة: ${formatArabicDateShort(payment.reviewedAt ?: payment.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            payment.rejectionReason?.takeIf { it.isNotBlank() }?.let { reason ->
                Text("سبب الرفض: $reason", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
