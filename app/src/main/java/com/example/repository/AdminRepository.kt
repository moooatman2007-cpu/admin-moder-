package com.example.repository

import android.util.Log
import com.example.BuildConfig
import com.example.data.AdminAccountInfo
import com.example.data.AdminInboxNotification
import com.example.data.AdminUser
import com.example.data.MadarAccountsResult
import com.example.data.MadarAccountDetails
import com.example.data.AuditLog
import com.example.data.ConnectionErrorRecord
import com.example.data.IndependentReviewResult
import com.example.data.IndependentSubscriptionRequest
import com.example.data.MIDAR_PROJECT_REF
import com.example.data.Student
import com.example.data.SubscriptionPaymentRequest
import com.example.data.SubscriptionPlan
import com.example.data.SupportTicket
import com.example.data.SupportTicketReply
import com.example.data.SystemHealthSnapshot
import com.example.data.SystemSettingItem
import com.example.data.Teacher
import com.example.data.TeacherDeletionPreview
import com.example.data.TeacherBroadcastLogItem
import com.example.data.TeacherBroadcastResult
import com.example.data.TeacherSubscription
import com.example.data.effectiveSupabaseUrl
import com.example.data.isSupabaseKeyConfigured
import com.example.data.supabase
import com.example.ui.AppSessionAuthServiceRegistry
import com.example.ui.LoginAuthService
import com.example.ui.SessionCoordinator
import com.example.ui.SessionPrepareResult
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonArray
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

interface IAdminRepository {
    suspend fun verifyAdmin(userId: String): AdminUser?
    suspend fun isAdmin(): Boolean
    suspend fun isAdminViaRpc(): Boolean = isAdmin()
    suspend fun getAdminAccountInfo(): AdminAccountInfo = AdminAccountInfo()
    suspend fun approveSubscription(teacherId: String, durationDays: Int, notes: String?)
    suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?)
    suspend fun suspendTeacher(teacherId: String, reason: String?)
    suspend fun reactivateTeacher(teacherId: String, reason: String?)
    suspend fun activateTeacher(teacherId: String, notes: String? = null) {}
    suspend fun rejectRequest(teacherId: String, reason: String?)
    suspend fun deleteTeacher(teacherId: String)
    suspend fun previewTeacherDeletion(teacherId: String): TeacherDeletionPreview? = null
    suspend fun getTeacherById(teacherId: String): Teacher?
    suspend fun getTeachers(): List<Teacher>
    suspend fun getStudents(): List<Student>
    suspend fun getSubscriptionPlans(): List<SubscriptionPlan> = emptyList()
    suspend fun createSubscriptionPlan(
        name: String,
        description: String?,
        price: Double,
        durationDays: Int,
        maxStudents: Int?,
        isActive: Boolean,
        samplePlan: SubscriptionPlan? = null
    ) {}
    suspend fun updateSubscriptionPlan(
        plan: SubscriptionPlan,
        name: String,
        description: String?,
        price: Double,
        durationDays: Int,
        maxStudents: Int?,
        isActive: Boolean
    ) {}
    suspend fun toggleSubscriptionPlanActive(plan: SubscriptionPlan, active: Boolean) {}
    suspend fun getSubscriptions(): List<TeacherSubscription> = emptyList()
    suspend fun getPaymentRequests(): List<SubscriptionPaymentRequest> = emptyList()
    suspend fun reviewPaymentRequest(requestId: String, approve: Boolean, notesOrReason: String?) {}
    suspend fun getIndependentRequests(): List<IndependentSubscriptionRequest> = emptyList()
    suspend fun reviewIndependentSubscriptionRequest(
        requestId: String,
        decision: String,
        reviewNote: String? = null
    ): IndependentReviewResult = IndependentReviewResult(success = true)
    suspend fun fetchServerDashboardStats(): JsonObject? = null
    suspend fun logAudit(teacherId: String?, operation: String, details: String, status: String)
    suspend fun getAuditLogs(): List<AuditLog>
    suspend fun upsertFcmToken(token: String, deviceLabel: String? = null): Boolean = false
    suspend fun deactivateFcmToken(token: String): Boolean = false
    suspend fun getRevenueSummary(): JsonObject? = null
    suspend fun getAllStudentsIncludingDeleted(): List<Student> = getStudents()
    suspend fun getExtendedDashboardStats(): JsonObject? = null
    suspend fun manageSubscription(
        teacherId: String,
        action: String,
        planId: String? = null,
        durationDays: Int = 30,
        reason: String
    ) {}
    suspend fun savePlanExtended(
        plan: SubscriptionPlan?,
        name: String,
        description: String?,
        price: Double,
        durationDays: Int,
        maxStudents: Int?,
        features: List<String>,
        sortOrder: Int,
        isActive: Boolean
    ) {}
    suspend fun getMadarAccounts(
        accountType: String = "all",
        status: String = "all",
        search: String = "",
        limit: Int = 100,
        offset: Int = 0
    ): MadarAccountsResult = MadarAccountsResult()

    suspend fun getMadarAccountDetails(
        accountType: String,
        accountId: String
    ): MadarAccountDetails? = null

    suspend fun setSecretaryTeacherLinkStatus(
        secretaryUserId: String, ownerTeacherId: String, newStatus: String, reason: String
    ): Boolean = false
    suspend fun setMadarAccountStatus(
        accountType: String,
        accountId: String,
        newStatus: String,
        reason: String
    ): Boolean = false

    suspend fun getAdminUsers(): List<AdminUser> = emptyList()
    suspend fun upsertAdminUser(
        userId: String,
        email: String,
        fullName: String?,
        role: String,
        permissions: List<String>,
        isActive: Boolean,
        reason: String?
    ): Boolean = false
    suspend fun recordAdminLogin() {}
    suspend fun getAdminNotifications(): List<AdminInboxNotification> = emptyList()
    suspend fun markAdminNotificationRead(notificationId: String? = null, markAll: Boolean = false) {}
    suspend fun sendTeacherBroadcast(
        scope: String,
        filterMap: Map<String, String>,
        title: String,
        body: String
    ): TeacherBroadcastResult = TeacherBroadcastResult(success = true)
    suspend fun getTeacherBroadcastHistory(): List<TeacherBroadcastLogItem> = emptyList()
    suspend fun getSupportTickets(): List<SupportTicket> = emptyList()
    suspend fun getSupportTicketReplies(ticketId: String): List<SupportTicketReply> = emptyList()
    suspend fun replyToSupportTicket(ticketId: String, message: String, attachmentUrl: String? = null): Boolean = false
    suspend fun updateSupportTicketStatus(
        ticketId: String,
        status: String,
        assignedAdminId: String? = null,
        reason: String? = null
    ): Boolean = false
    suspend fun getSystemSettings(): List<SystemSettingItem> = emptyList()
    suspend fun updateSystemSetting(key: String, category: String, value: JsonElement, reason: String? = null): Boolean = false
    suspend fun probeSystemHealth(
        recentErrors: List<ConnectionErrorRecord>,
        lastSyncLabel: String,
        fcmRegistered: Boolean
    ): SystemHealthSnapshot = SystemHealthSnapshot()
}

open class AdminRepository(
    private val sessionCoordinator: SessionCoordinator = AppSessionAuthServiceRegistry.defaultService,
    private val clientProvider: () -> SupabaseClient = { supabase }
) : IAdminRepository {
    private val TAG = "AdminRepository"
    private val TIMEOUT_MS = 15_000L
    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val controlBackend by lazy {
        AdminControlBackend(
            clientProvider = clientProvider,
            jsonParser = jsonParser,
            httpClient = httpClient,
            executeRead = { block -> executeReadWithSingle401Retry { client -> block(client) } },
            checkIsAdmin = { isAdmin() },
            logAudit = { tid, op, details, st -> logAudit(tid, op, details, st) }
        )
    }

    protected suspend fun <T> executeReadWithSingle401Retry(
        allowProactiveRefresh: Boolean = true,
        block: suspend (SupabaseClient) -> T
    ): T {
        if (allowProactiveRefresh) {
            when (val prep = sessionCoordinator.ensureFreshSession(forceRefresh = false)) {
                is SessionPrepareResult.Invalidated -> throw IllegalStateException(prep.message)
                SessionPrepareResult.NoSession -> throw IllegalStateException("جلسة الإدارة غير نشطة. يرجى تسجيل الدخول أولاً.")
                is SessionPrepareResult.TransientError,
                is SessionPrepareResult.Ready,
                null -> Unit
            }
        }
        val client = clientProvider()
        return try {
            block(client)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (LoginAuthService.isConfirmedExpiredJwtOnApi(e)) {
                when (val refreshed = sessionCoordinator.ensureFreshSession(forceRefresh = true)) {
                    is SessionPrepareResult.Ready -> block(clientProvider())
                    is SessionPrepareResult.TransientError -> throw IOException(refreshed.message, e)
                    is SessionPrepareResult.Invalidated,
                    SessionPrepareResult.NoSession,
                    null -> throw e
                }
            } else {
                throw e
            }
        }
    }

    fun parseAndValidateRpcResult(data: String) {
        Log.d(TAG, "Parsing RPC response")
        val trimmed = data.trim()
        if (trimmed.isEmpty() || trimmed == "null" || trimmed == "true") return

        if (trimmed == "false") {
            throw Exception("فشلت العملية في الخادم.")
        }

        try {
            val element = jsonParser.parseToJsonElement(trimmed)
            if (element is JsonObject) {
                val success = element["success"]?.jsonPrimitive?.booleanOrNull
                val ok = element["ok"]?.jsonPrimitive?.booleanOrNull

                if (success == false || ok == false) {
                    val errorMsg = extractErrorMessage(element) ?: "فشلت العملية في الخادم."
                    throw Exception(errorMsg)
                }

                val status = element["status"]?.jsonPrimitive?.contentOrNull
                if (status != null && (status.equals("error", ignoreCase = true) || status.equals("failed", ignoreCase = true))) {
                    val errorMsg = extractErrorMessage(element) ?: "فشلت العملية في الخادم."
                    throw Exception(errorMsg)
                }

                if ((element.containsKey("error") || element.containsKey("code")) && success != true && ok != true) {
                    val errorMsg = extractErrorMessage(element) ?: "فشلت العملية في الخادم."
                    throw Exception(errorMsg)
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.serialization.SerializationException) {
                if (trimmed.startsWith("error", ignoreCase = true)) {
                    throw Exception(trimmed)
                }
            } else {
                throw e
            }
        }
    }

    private fun extractErrorMessage(element: JsonObject): String? {
        val errorElem = element["error"]
        if (errorElem != null) {
            when (errorElem) {
                is JsonPrimitive -> if (errorElem.content.isNotBlank()) return errorElem.content
                is JsonObject -> {
                    val msg = errorElem["message"]?.jsonPrimitive?.contentOrNull
                        ?: errorElem["details"]?.jsonPrimitive?.contentOrNull
                    if (!msg.isNullOrBlank()) return msg
                }
                else -> {}
            }
        }
        val msg = element["message"]?.jsonPrimitive?.contentOrNull
        if (!msg.isNullOrBlank()) return msg

        val details = element["details"]?.jsonPrimitive?.contentOrNull
        if (!details.isNullOrBlank()) return details

        val hint = element["hint"]?.jsonPrimitive?.contentOrNull
        if (!hint.isNullOrBlank()) return hint

        val code = element["code"]?.jsonPrimitive?.contentOrNull
        if (!code.isNullOrBlank()) return "خطأ في الخادم (كود: $code)"

        return null
    }

    private suspend fun isAdminViaRpcInternal(client: SupabaseClient): Boolean {
        return withTimeout(TIMEOUT_MS) {
            val response = client.postgrest.rpc("is_admin")
            val trimmed = response.data.trim()
            when {
                trimmed == "true" -> true
                trimmed == "false" || trimmed == "null" || trimmed.isEmpty() -> false
                else -> {
                    try {
                        val el = jsonParser.parseToJsonElement(trimmed)
                        when (el) {
                            is JsonPrimitive -> el.booleanOrNull ?: false
                            is JsonObject -> el["is_admin"]?.jsonPrimitive?.booleanOrNull
                                ?: el["result"]?.jsonPrimitive?.booleanOrNull
                                ?: false
                            else -> false
                        }
                    } catch (_: Exception) {
                        false
                    }
                }
            }
        }
    }

    override suspend fun isAdminViaRpc(): Boolean {
        return executeReadWithSingle401Retry { client ->
            isAdminViaRpcInternal(client)
        }
    }

    override suspend fun verifyAdmin(userId: String): AdminUser? {
        return executeReadWithSingle401Retry(allowProactiveRefresh = false) { client ->
            withTimeout(TIMEOUT_MS) {
                val result = client.from("admin_users")
                    .select {
                        filter {
                            eq("user_id", userId)
                        }
                    }.decodeSingleOrNull<AdminUser>()

                if (result == null || !result.is_active) {
                    return@withTimeout null
                }

                // Enforce server-side is_admin() RPC verification in addition to admin_users table
                val rpcVerified = try {
                    isAdminViaRpcInternal(client)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val codePart = (e as? RestException)?.let { " status=${it.statusCode}" } ?: ""
                    Log.e(TAG, "is_admin() RPC verification failed: ${e.javaClass.simpleName}$codePart")
                    throw e
                }

                if (rpcVerified) result else null
            }
        }
    }

    override suspend fun isAdmin(): Boolean {
        val prep = sessionCoordinator.ensureFreshSession(forceRefresh = false)
        if (prep is SessionPrepareResult.Invalidated || prep is SessionPrepareResult.NoSession) {
            return false
        }
        val client = clientProvider()
        val userId = client.auth.currentUserOrNull()?.id
            ?: client.auth.currentSessionOrNull()?.user?.id
            ?: (prep as? SessionPrepareResult.Ready)?.userId
            ?: return false
        return verifyAdmin(userId) != null
    }

    override suspend fun getAdminAccountInfo(): AdminAccountInfo {
        val prep = sessionCoordinator.ensureFreshSession(forceRefresh = false)
        val client = clientProvider()
        val currentUser = client.auth.currentUserOrNull()
        val currentSessionUser = client.auth.currentSessionOrNull()?.user
        val userId = currentUser?.id ?: currentSessionUser?.id ?: (prep as? SessionPrepareResult.Ready)?.userId ?: ""
        val email = currentUser?.email ?: currentSessionUser?.email ?: ""
        val lastSignIn = currentUser?.lastSignInAt?.toString()
        if (userId.isBlank()) {
            return AdminAccountInfo(
                email = email,
                userId = userId,
                isAuthenticated = false,
                projectRef = MIDAR_PROJECT_REF,
                projectUrl = effectiveSupabaseUrl
            )
        }
        val adminRow = try {
            executeReadWithSingle401Retry(allowProactiveRefresh = false) { activeClient ->
                activeClient.from("admin_users")
                    .select { filter { eq("user_id", userId) } }
                    .decodeSingleOrNull<AdminUser>()
            }
        } catch (_: Exception) {
            null
        }
        val rpcVerified = try {
            executeReadWithSingle401Retry(allowProactiveRefresh = false) { activeClient ->
                isAdminViaRpcInternal(activeClient)
            }
        } catch (_: Exception) {
            false
        }
        return AdminAccountInfo(
            email = email.ifBlank { adminRow?.email ?: "" },
            userId = userId,
            fullName = adminRow?.full_name,
            role = adminRow?.role,
            isAuthenticated = true,
            isAdminInTable = adminRow?.is_active == true,
            isAdminRpcVerified = rpcVerified,
            lastSignInAt = lastSignIn,
            projectRef = MIDAR_PROJECT_REF,
            projectUrl = effectiveSupabaseUrl,
            permissions = adminRow?.permissions.orEmpty()
        )
    }

    override suspend fun approveSubscription(teacherId: String, durationDays: Int, notes: String?) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (teacherId.isBlank()) throw IllegalArgumentException("معرّف المدرس غير صالح.")
        if (durationDays <= 0) throw IllegalArgumentException("مدة الاشتراك يجب أن تكون أكبر من صفر.")
        withTimeout(TIMEOUT_MS) {
            val rpcParams = buildJsonObject {
                put("p_teacher_id", teacherId)
                put("p_duration_days", durationDays)
                if (!notes.isNullOrBlank()) {
                    put("p_notes", notes)
                } else {
                    put("p_notes", JsonNull)
                }
            }
            val response = clientProvider().postgrest.rpc(
                "admin_approve_subscription",
                rpcParams
            )
            parseAndValidateRpcResult(response.data)
        }
    }

    override suspend fun renewSubscription(teacherId: String, durationDays: Int, notes: String?) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (teacherId.isBlank()) throw IllegalArgumentException("معرّف المدرس غير صالح.")
        if (durationDays <= 0) throw IllegalArgumentException("مدة الاشتراك يجب أن تكون أكبر من صفر.")
        withTimeout(TIMEOUT_MS) {
            val rpcParams = buildJsonObject {
                put("p_teacher_id", teacherId)
                put("p_duration_days", durationDays)
                if (!notes.isNullOrBlank()) {
                    put("p_notes", notes)
                } else {
                    put("p_notes", JsonNull)
                }
            }
            val response = clientProvider().postgrest.rpc(
                "admin_renew_subscription",
                rpcParams
            )
            parseAndValidateRpcResult(response.data)
        }
    }

    override suspend fun suspendTeacher(teacherId: String, reason: String?) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (teacherId.isBlank()) throw IllegalArgumentException("معرّف المدرس غير صالح.")
        withTimeout(TIMEOUT_MS) {
            val rpcParams = buildJsonObject {
                put("p_teacher_id", teacherId)
                if (!reason.isNullOrBlank()) {
                    put("p_reason", reason)
                } else {
                    put("p_reason", JsonNull)
                }
            }
            val response = clientProvider().postgrest.rpc(
                "admin_suspend_teacher",
                rpcParams
            )
            parseAndValidateRpcResult(response.data)
        }
    }

    override suspend fun reactivateTeacher(teacherId: String, reason: String?) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (teacherId.isBlank()) throw IllegalArgumentException("معرّف المدرس غير صالح.")
        withTimeout(TIMEOUT_MS) {
            val rpcParams = buildJsonObject {
                put("p_teacher_id", teacherId)
                if (!reason.isNullOrBlank()) {
                    put("p_reason", reason)
                } else {
                    put("p_reason", JsonNull)
                }
            }
            val response = clientProvider().postgrest.rpc(
                "admin_reactivate_teacher",
                rpcParams
            )
            parseAndValidateRpcResult(response.data)
        }
    }

    override suspend fun activateTeacher(teacherId: String, notes: String?) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (teacherId.isBlank()) throw IllegalArgumentException("معرّف المدرس غير صالح.")
        withTimeout(TIMEOUT_MS) {
            val client = clientProvider()
            val response = try {
                val paramsWithNotes = buildJsonObject {
                    put("p_teacher_id", teacherId)
                    if (!notes.isNullOrBlank()) put("p_notes", notes) else put("p_notes", JsonNull)
                }
                client.postgrest.rpc("admin_activate_teacher", paramsWithNotes)
            } catch (e: Exception) {
                val msg = e.message?.lowercase() ?: ""
                if (msg.contains("pgrst202") || msg.contains("could not find the function")) {
                    val paramsOnlyId = buildJsonObject {
                        put("p_teacher_id", teacherId)
                    }
                    client.postgrest.rpc("admin_activate_teacher", paramsOnlyId)
                } else {
                    throw e
                }
            }
            parseAndValidateRpcResult(response.data)
        }
    }

    override suspend fun rejectRequest(teacherId: String, reason: String?) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (teacherId.isBlank()) throw IllegalArgumentException("معرّف المدرس غير صالح.")
        withTimeout(TIMEOUT_MS) {
            val rpcParams = buildJsonObject {
                put("p_teacher_id", teacherId)
                if (!reason.isNullOrBlank()) {
                    put("p_reason", reason)
                } else {
                    put("p_reason", JsonNull)
                }
            }
            val response = clientProvider().postgrest.rpc(
                "admin_reject_request",
                rpcParams
            )
            parseAndValidateRpcResult(response.data)
        }
    }

    override suspend fun deleteTeacher(teacherId: String) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (teacherId.isBlank()) throw IllegalArgumentException("معرّف المدرس غير صالح.")
        if (!isSupabaseKeyConfigured) {
            throw Exception("مفتاح Supabase Anon غير مُهيّأ في إعدادات البناء.")
        }

        val token = clientProvider().auth.currentAccessTokenOrNull()
            ?: throw Exception("جلسة المسؤول غير صالحة أو منتهية. يرجى تسجيل الدخول مجدداً.")

        val baseUrl = effectiveSupabaseUrl.trimEnd('/')
        val apiKey = BuildConfig.SUPABASE_KEY
        val endpoint = "$baseUrl/functions/v1/admin-delete-teacher"

        val jsonPayload = buildJsonObject {
            put("teacher_id", teacherId)
        }.toString()

        val request = Request.Builder()
            .url(endpoint)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("apikey", apiKey)
            .addHeader("Content-Type", "application/json")
            .post(jsonPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val responseBodyString = withContext(Dispatchers.IO) {
            val response = try {
                httpClient.newCall(request).execute()
            } catch (e: Exception) {
                Log.e(TAG, "Network error calling admin-delete-teacher: ${e.javaClass.simpleName}")
                throw Exception("تعذر الاتصال بخادم الحذف (Edge Function). يرجى التحقق من اتصال الإنترنت.")
            }

            val body = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                val errorMsg = try {
                    val element = jsonParser.parseToJsonElement(body)
                    if (element is JsonObject) {
                        extractErrorMessage(element) ?: "خطأ في معالجة الحذف (${response.code})"
                    } else {
                        "خطأ في معالجة الحذف (${response.code})"
                    }
                } catch (_: Exception) {
                    "خطأ في معالجة الحذف (${response.code})"
                }
                throw Exception(errorMsg)
            }
            body
        }

        parseAndValidateRpcResult(responseBodyString)
    }

    private fun requireAuthenticatedSession(client: SupabaseClient) {
        val token = client.auth.currentAccessTokenOrNull()
        if (token.isNullOrBlank()) {
            throw IllegalStateException("جلسة الإدارة غير نشطة. يرجى تسجيل الدخول أولاً.")
        }
    }

    override suspend fun getTeacherById(teacherId: String): Teacher? {
        return executeReadWithSingle401Retry { client ->
            requireAuthenticatedSession(client)
            withTimeout(TIMEOUT_MS) {
                client.from("teachers")
                    .select { filter { eq("id", teacherId) } }
                    .decodeSingleOrNull<Teacher>()
            }
        }
    }

    override suspend fun getTeachers(): List<Teacher> {
        return executeReadWithSingle401Retry { client ->
            requireAuthenticatedSession(client)
            Log.d(TAG, "Starting getTeachers request")
            val result = withTimeout(TIMEOUT_MS) {
                client.from("teachers").select().decodeList<Teacher>()
            }
            Log.d(TAG, "Completed getTeachers request, count: ${result.size}")
            result
        }
    }

    override suspend fun getStudents(): List<Student> {
        return executeReadWithSingle401Retry { client ->
            requireAuthenticatedSession(client)
            Log.d(TAG, "Starting getStudents request")
            val result = withTimeout(TIMEOUT_MS) {
                try {
                    client.from("students")
                        .select {
                            filter {
                                filter("deleted_at", FilterOperator.IS, null)
                            }
                        }.decodeList<Student>()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RestException) {
                    if (e.statusCode == 401) throw e
                    Log.w(TAG, "Filtered getStudents query failed: status=${e.statusCode}, falling back")
                    client.from("students").select().decodeList<Student>()
                        .filter { it.deleted_at == null }
                } catch (e: Exception) {
                    Log.w(TAG, "Filtered getStudents query failed: ${e.javaClass.simpleName}, falling back")
                    client.from("students").select().decodeList<Student>()
                        .filter { it.deleted_at == null }
                }
            }
            Log.d(TAG, "Completed getStudents request, count: ${result.size}")
            result
        }
    }

    override suspend fun getSubscriptionPlans(): List<SubscriptionPlan> {
        return executeReadWithSingle401Retry { client ->
            requireAuthenticatedSession(client)
            withTimeout(TIMEOUT_MS) {
                val rows = client.from("subscription_plans")
                    .select()
                    .decodeList<JsonObject>()
                rows.map { SubscriptionPlan.fromJsonObject(it) }
                    .sortedBy { it.price }
            }
        }
    }

    override suspend fun createSubscriptionPlan(
        name: String,
        description: String?,
        price: Double,
        durationDays: Int,
        maxStudents: Int?,
        isActive: Boolean,
        samplePlan: SubscriptionPlan?
    ) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (name.isBlank()) throw IllegalArgumentException("اسم الخطة مطلوب.")
        if (price < 0) throw IllegalArgumentException("سعر الخطة لا يمكن أن يكون سالباً.")
        if (durationDays <= 0) throw IllegalArgumentException("مدة الخطة يجب أن تكون أكبر من صفر.")

        val nameKey = samplePlan?.nameColumnKey ?: "name"
        val priceKey = samplePlan?.priceColumnKey ?: "price"
        val descKey = samplePlan?.descriptionColumnKey ?: "description"
        val durationKey = samplePlan?.durationColumnKey ?: "duration_days"
        val maxStudentsKey = samplePlan?.maxStudentsColumnKey ?: "max_students"
        val activeKey = samplePlan?.activeColumnKey ?: "is_active"

        val payload = buildJsonObject {
            put(nameKey, name.trim())
            if (!description.isNullOrBlank()) put(descKey, description.trim()) else put(descKey, JsonNull)
            put(priceKey, price)
            put(durationKey, durationDays)
            if (maxStudents != null && maxStudents > 0) {
                put(maxStudentsKey, maxStudents)
            }
            put(activeKey, isActive)
        }

        withTimeout(TIMEOUT_MS) {
            clientProvider().from("subscription_plans").insert(payload)
        }
        logAudit(
            teacherId = null,
            operation = "CREATE_PLAN",
            details = "إضافة خطة: $name ($price ج.م / $durationDays يوم)",
            status = "SUCCESS"
        )
    }

    override suspend fun updateSubscriptionPlan(
        plan: SubscriptionPlan,
        name: String,
        description: String?,
        price: Double,
        durationDays: Int,
        maxStudents: Int?,
        isActive: Boolean
    ) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (plan.id.isBlank()) throw IllegalArgumentException("معرّف الخطة غير صالح.")
        if (name.isBlank()) throw IllegalArgumentException("اسم الخطة مطلوب.")
        if (price < 0) throw IllegalArgumentException("سعر الخطة لا يمكن أن يكون سالباً.")
        if (durationDays <= 0) throw IllegalArgumentException("مدة الخطة يجب أن تكون أكبر من صفر.")

        val payload = buildJsonObject {
            put(plan.nameColumnKey, name.trim())
            if (!description.isNullOrBlank()) put(plan.descriptionColumnKey, description.trim()) else put(plan.descriptionColumnKey, JsonNull)
            put(plan.priceColumnKey, price)
            if (plan.durationColumnKey in plan.rawKeys || plan.rawKeys.isEmpty()) {
                put(plan.durationColumnKey, durationDays)
            }
            plan.maxStudentsColumnKey?.let { key ->
                if (maxStudents != null && maxStudents > 0) put(key, maxStudents) else put(key, JsonNull)
            }
            put(plan.activeColumnKey, isActive)
        }

        withTimeout(TIMEOUT_MS) {
            clientProvider().from("subscription_plans").update(payload) {
                filter { eq("id", plan.id) }
            }
        }
        logAudit(
            teacherId = null,
            operation = "UPDATE_PLAN",
            details = "تحديث خطة: $name (السعر: $price، الحالة: ${if (isActive) "مفعلة" else "معطلة"})",
            status = "SUCCESS"
        )
    }

    override suspend fun toggleSubscriptionPlanActive(plan: SubscriptionPlan, active: Boolean) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (plan.id.isBlank()) throw IllegalArgumentException("معرّف الخطة غير صالح.")

        val payload = buildJsonObject {
            put(plan.activeColumnKey, active)
        }
        withTimeout(TIMEOUT_MS) {
            clientProvider().from("subscription_plans").update(payload) {
                filter { eq("id", plan.id) }
            }
        }
        logAudit(
            teacherId = null,
            operation = "TOGGLE_PLAN",
            details = "${if (active) "تفعيل" else "تعطيل"} خطة: ${plan.name}",
            status = "SUCCESS"
        )
    }

    override suspend fun getSubscriptions(): List<TeacherSubscription> {
        return executeReadWithSingle401Retry { client ->
            requireAuthenticatedSession(client)
            withTimeout(TIMEOUT_MS) {
                val rows = try {
                    client.from("subscriptions")
                        .select { order("created_at", order = Order.DESCENDING) }
                        .decodeList<JsonObject>()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RestException) {
                    if (e.statusCode == 401) throw e
                    Log.w(TAG, "Ordered subscriptions query returned status=${e.statusCode}, falling back")
                    client.from("subscriptions").select().decodeList<JsonObject>()
                } catch (e: Exception) {
                    Log.w(TAG, "Ordered subscriptions query failed: ${e.javaClass.simpleName}, falling back")
                    client.from("subscriptions").select().decodeList<JsonObject>()
                }
                rows.map { TeacherSubscription.fromJsonObject(it) }
            }
        }
    }

    override suspend fun getPaymentRequests(): List<SubscriptionPaymentRequest> {
        return executeReadWithSingle401Retry { client ->
            requireAuthenticatedSession(client)
            withTimeout(TIMEOUT_MS) {
                val rows = try {
                    client.from("subscription_payment_requests")
                        .select { order("created_at", order = Order.DESCENDING) }
                        .decodeList<JsonObject>()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RestException) {
                    if (e.statusCode == 400) {
                        Log.w(TAG, "Ordered payment requests query returned HTTP 400, falling back to unordered select")
                        client.from("subscription_payment_requests").select().decodeList<JsonObject>()
                    } else {
                        throw e
                    }
                }
                rows.map { SubscriptionPaymentRequest.fromJsonObject(it) }
            }
        }
    }

    override suspend fun reviewPaymentRequest(
        requestId: String,
        approve: Boolean,
        notesOrReason: String?
    ) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (requestId.isBlank()) throw IllegalArgumentException("معرّف طلب الدفع غير صالح.")
        if (!approve && notesOrReason.isNullOrBlank()) {
            throw IllegalArgumentException("يرجى إدخال سبب رفض طلب الدفع.")
        }

        val actionStr = if (approve) "approve" else "reject"
        val cleanNote = notesOrReason?.trim()?.takeIf { it.isNotBlank() }

        withTimeout(TIMEOUT_MS) {
            val candidates = listOf(
                buildJsonObject {
                    put("p_request_id", requestId)
                    put("p_action", actionStr)
                    if (cleanNote != null) put("p_notes", cleanNote) else put("p_notes", JsonNull)
                },
                buildJsonObject {
                    put("p_payment_request_id", requestId)
                    put("p_status", if (approve) "approved" else "rejected")
                    if (cleanNote != null) put("p_rejection_reason", cleanNote) else put("p_rejection_reason", JsonNull)
                },
                buildJsonObject {
                    put("p_request_id", requestId)
                    put("p_decision", actionStr)
                    if (cleanNote != null) put("p_reason", cleanNote) else put("p_reason", JsonNull)
                }
            )

            var lastException: Exception? = null
            val client = clientProvider()
            for (params in candidates) {
                try {
                    val response = client.postgrest.rpc("admin_review_subscription_payment", params)
                    parseAndValidateRpcResult(response.data)
                    return@withTimeout
                } catch (e: Exception) {
                    val msg = e.message?.lowercase() ?: ""
                    if (msg.contains("pgrst202") || msg.contains("could not find the function")) {
                        lastException = e
                        continue
                    } else {
                        throw e
                    }
                }
            }
            throw Exception(
                "تعذر مطابقة معاملات دالة مراجعة طلبات الدفع (admin_review_subscription_payment) في الخادم. " +
                    (lastException?.message ?: "")
            )
        }
    }

    fun parseIndependentRequestsJson(data: String): List<IndependentSubscriptionRequest> {
        val trimmed = data.trim()
        if (trimmed.isEmpty() || trimmed == "null") return emptyList()
        val parsed = jsonParser.parseToJsonElement(trimmed)
        val array = parsed as? JsonArray
            ?: throw IllegalStateException("استجابة دالة get_independent_requests غير صالحة.")
        return array.mapNotNull { it as? JsonObject }
            .map { IndependentSubscriptionRequest.fromJsonObject(it) }
    }

    fun parseIndependentReviewResult(data: String): IndependentReviewResult {
        val trimmed = data.trim()
        if (trimmed.isEmpty() || trimmed == "null") {
            return IndependentReviewResult(
                success = false,
                message = "لم يُرجع الخادم تأكيد نجاح المراجعة (success=true)."
            )
        }
        return try {
            val element = jsonParser.parseToJsonElement(trimmed)
            val obj = element as? JsonObject
                ?: return IndependentReviewResult(
                    success = false,
                    message = "تنسيق استجابة المراجعة من الخادم غير صالح."
                )
            val success = obj["success"]?.jsonPrimitive?.booleanOrNull == true
            val message = if (success) {
                obj["message"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            } else {
                extractErrorMessage(obj) ?: "تعذر إتمام مراجعة الطلب."
            }
            IndependentReviewResult(success = success, message = message)
        } catch (_: Exception) {
            IndependentReviewResult(
                success = false,
                message = "تعذر قراءة استجابة المراجعة من الخادم."
            )
        }
    }

    override suspend fun getIndependentRequests(): List<IndependentSubscriptionRequest> {
        return executeReadWithSingle401Retry { client ->
            requireAuthenticatedSession(client)
            withTimeout(TIMEOUT_MS) {
                val response = client.postgrest.rpc("get_independent_requests")
                val requests = parseIndependentRequestsJson(response.data)
                Log.d(TAG, "Completed get_independent_requests count=${requests.size}")
                requests
            }
        }
    }

    override suspend fun reviewIndependentSubscriptionRequest(
        requestId: String,
        decision: String,
        reviewNote: String?
    ): IndependentReviewResult {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (requestId.isBlank()) throw IllegalArgumentException("معرّف الطلب غير صالح.")

        val client = clientProvider()
        requireAuthenticatedSession(client)

        val normalizedDecision = decision.trim().lowercase()
        if (normalizedDecision != "approved" && normalizedDecision != "rejected") {
            throw IllegalArgumentException("قرار المراجعة غير صالح: يجب أن يكون approved أو rejected.")
        }

        val cleanNote = reviewNote?.trim()?.takeIf { it.isNotBlank() }
        val rpcParams = buildJsonObject {
            put("p_request_id", requestId.trim())
            put("p_decision", normalizedDecision)
            if (cleanNote != null) put("p_review_note", cleanNote) else put("p_review_note", JsonNull)
        }

        return withTimeout(TIMEOUT_MS) {
            val response = client.postgrest.rpc(
                "admin_review_teacher_subscription_request",
                rpcParams
            )
            val result = parseIndependentReviewResult(response.data)
            Log.d(
                TAG,
                "Completed admin_review_teacher_subscription_request decision=$normalizedDecision success=${result.success}"
            )
            result
        }
    }

    override suspend fun fetchServerDashboardStats(): JsonObject? {
        return try {
            executeReadWithSingle401Retry { client ->
                withTimeout(TIMEOUT_MS) {
                    val response = client.postgrest.rpc("get_admin_dashboard_stats")
                    val trimmed = response.data.trim()
                    if (trimmed.isBlank() || trimmed == "null") null
                    else jsonParser.parseToJsonElement(trimmed) as? JsonObject
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "get_admin_dashboard_stats optional call skipped: ${e.javaClass.simpleName}")
            null
        }
    }

    override suspend fun logAudit(
        teacherId: String?,
        operation: String,
        details: String,
        status: String
    ) {
        val client = clientProvider()
        val adminId = client.auth.currentUserOrNull()?.id ?: return
        try {
            val detailsObj = buildJsonObject {
                put("summary", details)
                put("result_status", status)
                put("source", "midar_admin_android")
                if (!teacherId.isNullOrBlank()) {
                    put("teacher_id", teacherId)
                }
            }
            val auditParams = buildJsonObject {
                put("admin_id", adminId)
                if (!teacherId.isNullOrBlank()) {
                    put("target_teacher_id", teacherId)
                } else {
                    put("target_teacher_id", JsonNull)
                }
                put("action", operation)
                put("details", detailsObj)
            }
            client.from("admin_audit_logs").insert(auditParams)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to log audit operation: ${e.javaClass.simpleName}")
        }
    }

    override suspend fun getAuditLogs(): List<AuditLog> {
        return executeReadWithSingle401Retry { client ->
            requireAuthenticatedSession(client)
            withTimeout(TIMEOUT_MS) {
                val rows = try {
                    client.from("admin_audit_logs")
                        .select { order("created_at", order = Order.DESCENDING) }
                        .decodeList<JsonObject>()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RestException) {
                    if (e.statusCode == 401) throw e
                    Log.w(TAG, "Direct admin_audit_logs query failed: status=${e.statusCode}, trying get_admin_audit_logs RPC")
                    val rpcResp = client.postgrest.rpc("get_admin_audit_logs")
                    val parsed = jsonParser.parseToJsonElement(rpcResp.data.trim())
                    if (parsed is kotlinx.serialization.json.JsonArray) {
                        parsed.mapNotNull { it as? JsonObject }
                    } else {
                        emptyList()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Direct admin_audit_logs query failed: ${e.javaClass.simpleName}, trying get_admin_audit_logs RPC")
                    val rpcResp = client.postgrest.rpc("get_admin_audit_logs")
                    val parsed = jsonParser.parseToJsonElement(rpcResp.data.trim())
                    if (parsed is kotlinx.serialization.json.JsonArray) {
                        parsed.mapNotNull { it as? JsonObject }
                    } else {
                        emptyList()
                    }
                }
                rows.map { AuditLog.fromJsonObject(it) }
            }
        }
    }

    override suspend fun upsertFcmToken(token: String, deviceLabel: String?): Boolean {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) return false
        return try {
            executeReadWithSingle401Retry { client ->
                requireAuthenticatedSession(client)
                withTimeout(TIMEOUT_MS) {
                    val params = buildJsonObject {
                        put("p_device_token", cleanToken)
                        put("p_platform", "android")
                    }
                    client.postgrest.rpc("upsert_push_notification_token", params)
                    true
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "upsert_push_notification_token skipped or failed: ${e.javaClass.simpleName}")
            false
        }
    }

    override suspend fun deactivateFcmToken(token: String): Boolean {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) return false
        return try {
            val client = clientProvider()
            if (client.auth.currentAccessTokenOrNull().isNullOrBlank()) return false
            withTimeout(TIMEOUT_MS) {
                val params = buildJsonObject {
                    put("p_device_token", cleanToken)
                }
                client.postgrest.rpc("deactivate_push_notification_token", params)
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "deactivate_push_notification_token skipped or failed: ${e.javaClass.simpleName}")
            false
        }
    }

    override suspend fun getRevenueSummary(): JsonObject? {
        return try {
            executeReadWithSingle401Retry { client ->
                withTimeout(TIMEOUT_MS) {
                    val response = client.postgrest.rpc("get_admin_revenue_summary")
                    val trimmed = response.data.trim()
                    if (trimmed.isBlank() || trimmed == "null") null
                    else jsonParser.parseToJsonElement(trimmed) as? JsonObject
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "get_admin_revenue_summary call failed or skipped: ${e.javaClass.simpleName}")
            null
        }
    }

    override suspend fun getAllStudentsIncludingDeleted(): List<Student> =
        controlBackend.getAllStudentsIncludingDeleted()

    override suspend fun getExtendedDashboardStats(): JsonObject? =
        controlBackend.getExtendedDashboardStats()

    override suspend fun manageSubscription(
        teacherId: String,
        action: String,
        planId: String?,
        durationDays: Int,
        reason: String
    ) = controlBackend.manageSubscription(teacherId, action, planId, durationDays, reason)

    override suspend fun savePlanExtended(
        plan: SubscriptionPlan?,
        name: String,
        description: String?,
        price: Double,
        durationDays: Int,
        maxStudents: Int?,
        features: List<String>,
        sortOrder: Int,
        isActive: Boolean
    ) {
        if (!isAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (name.isBlank()) throw IllegalArgumentException("اسم الخطة مطلوب.")
        if (price < 0) throw IllegalArgumentException("سعر الخطة لا يمكن أن يكون سالباً.")
        if (durationDays <= 0) throw IllegalArgumentException("مدة الخطة يجب أن تكون أكبر من صفر.")

        val nameKey = plan?.nameColumnKey ?: "name"
        val priceKey = plan?.priceColumnKey ?: "price"
        val descKey = plan?.descriptionColumnKey ?: "description"
        val durationKey = plan?.durationColumnKey ?: "duration_days"
        val maxStudentsKey = plan?.maxStudentsColumnKey ?: "max_students"
        val activeKey = plan?.activeColumnKey ?: "is_active"
        val featuresKey = plan?.featuresColumnKey
        val sortKey = plan?.sortOrderColumnKey

        val payload = buildJsonObject {
            put(nameKey, name.trim())
            if (!description.isNullOrBlank()) put(descKey, description.trim()) else put(descKey, JsonNull)
            put(priceKey, price)
            if (plan == null || durationKey in plan.rawKeys || plan.rawKeys.isEmpty()) {
                put(durationKey, durationDays)
            }
            if (maxStudents != null && maxStudents > 0) {
                put(maxStudentsKey, maxStudents)
            } else if (plan?.maxStudentsColumnKey != null) {
                put(maxStudentsKey, JsonNull)
            }
            if (featuresKey != null) {
                put(featuresKey, buildJsonArray { features.forEach { add(JsonPrimitive(it)) } })
            }
            if (sortKey != null) {
                put(sortKey, sortOrder)
            }
            put(activeKey, isActive)
        }

        withTimeout(TIMEOUT_MS) {
            if (plan == null) {
                clientProvider().from("subscription_plans").insert(payload)
            } else {
                clientProvider().from("subscription_plans").update(payload) {
                    filter { eq("id", plan.id) }
                }
            }
        }
        logAudit(
            teacherId = null,
            operation = if (plan == null) "CREATE_PLAN" else "UPDATE_PLAN",
            details = "${if (plan == null) "إنشاء" else "تحديث"} خطة: $name (السعر: $price، المزايا: ${features.size})",
            status = "SUCCESS"
        )
    }

    override suspend fun getMadarAccounts(
        accountType: String,
        status: String,
        search: String,
        limit: Int,
        offset: Int
    ): MadarAccountsResult = controlBackend.getMadarAccounts(accountType, status, search, limit, offset)

    override suspend fun previewTeacherDeletion(teacherId: String): TeacherDeletionPreview =
        controlBackend.previewTeacherDeletion(teacherId)
    override suspend fun getMadarAccountDetails(
        accountType: String,
        accountId: String
    ): MadarAccountDetails = controlBackend.getMadarAccountDetails(accountType, accountId)

    override suspend fun setSecretaryTeacherLinkStatus(
        secretaryUserId: String, ownerTeacherId: String, newStatus: String, reason: String
    ): Boolean = controlBackend.setSecretaryTeacherLinkStatus(secretaryUserId, ownerTeacherId, newStatus, reason)
    override suspend fun setMadarAccountStatus(
        accountType: String,
        accountId: String,
        newStatus: String,
        reason: String
    ): Boolean = controlBackend.setMadarAccountStatus(accountType, accountId, newStatus, reason)

    override suspend fun getAdminUsers(): List<AdminUser> = controlBackend.getAdminUsers()

    override suspend fun upsertAdminUser(
        userId: String,
        email: String,
        fullName: String?,
        role: String,
        permissions: List<String>,
        isActive: Boolean,
        reason: String?
    ): Boolean = controlBackend.upsertAdminUser(userId, email, fullName, role, permissions, isActive, reason)

    override suspend fun recordAdminLogin() = controlBackend.recordAdminLogin()

    override suspend fun getAdminNotifications(): List<AdminInboxNotification> =
        controlBackend.getAdminNotifications()

    override suspend fun markAdminNotificationRead(notificationId: String?, markAll: Boolean) =
        controlBackend.markAdminNotificationRead(notificationId, markAll)

    override suspend fun sendTeacherBroadcast(
        scope: String,
        filterMap: Map<String, String>,
        title: String,
        body: String
    ): TeacherBroadcastResult = controlBackend.sendTeacherBroadcast(scope, filterMap, title, body)

    override suspend fun getTeacherBroadcastHistory(): List<TeacherBroadcastLogItem> =
        controlBackend.getTeacherBroadcastHistory()

    override suspend fun getSupportTickets(): List<SupportTicket> =
        controlBackend.getSupportTickets()

    override suspend fun getSupportTicketReplies(ticketId: String): List<SupportTicketReply> =
        controlBackend.getSupportTicketReplies(ticketId)

    override suspend fun replyToSupportTicket(ticketId: String, message: String, attachmentUrl: String?): Boolean =
        controlBackend.replyToSupportTicket(ticketId, message, attachmentUrl)

    override suspend fun updateSupportTicketStatus(
        ticketId: String,
        status: String,
        assignedAdminId: String?,
        reason: String?
    ): Boolean = controlBackend.updateSupportTicketStatus(ticketId, status, assignedAdminId, reason)

    override suspend fun getSystemSettings(): List<SystemSettingItem> =
        controlBackend.getSystemSettings()

    override suspend fun updateSystemSetting(
        key: String,
        category: String,
        value: JsonElement,
        reason: String?
    ): Boolean = controlBackend.updateSystemSetting(key, category, value, reason)

    override suspend fun probeSystemHealth(
        recentErrors: List<ConnectionErrorRecord>,
        lastSyncLabel: String,
        fcmRegistered: Boolean
    ): SystemHealthSnapshot = controlBackend.probeSystemHealth(recentErrors, lastSyncLabel, fcmRegistered)
}
