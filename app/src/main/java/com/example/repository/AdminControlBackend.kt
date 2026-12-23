package com.example.repository

import android.util.Log
import com.example.BuildConfig
import com.example.data.AdminInboxNotification
import com.example.data.MadarAccountDetails
import com.example.data.TeacherDeletionPreview
import com.example.data.MadarAccountsResult
import com.example.data.AdminUser
import com.example.data.ConnectionErrorRecord
import com.example.data.Student
import com.example.data.SupportTicket
import com.example.data.SupportTicketReply
import com.example.data.SystemHealthSnapshot
import com.example.data.SystemSettingItem
import com.example.data.TeacherBroadcastLogItem
import com.example.data.TeacherBroadcastResult
import com.example.data.effectiveSupabaseUrl
import com.example.data.isSupabaseKeyConfigured
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class AdminControlBackend(
    private val clientProvider: () -> SupabaseClient,
    private val jsonParser: Json,
    private val httpClient: OkHttpClient,
    private val executeRead: suspend (suspend (SupabaseClient) -> Any?) -> Any?,
    private val checkIsAdmin: suspend () -> Boolean,
    private val logAudit: suspend (String?, String, String, String) -> Unit
) {
    private val tag = "AdminControlBackend"
    private val timeoutMs = 15_000L

    private fun parseJsonArrayOrEmpty(raw: String): List<JsonObject> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "null") return emptyList()
        return try {
            val el = jsonParser.parseToJsonElement(trimmed)
            (el as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun isMissingBackendObjectError(e: Exception): Boolean {
        val msg = e.message?.lowercase() ?: ""
        val restErr = (e as? RestException)?.error?.lowercase() ?: ""
        val status = (e as? RestException)?.statusCode
        return status == 404 ||
            msg.contains("pgrst202") ||
            msg.contains("pgrst205") ||
            restErr.contains("pgrst202") ||
            restErr.contains("pgrst205") ||
            msg.contains("could not find the function") ||
            msg.contains("relation") && msg.contains("does not exist")
    }

    suspend fun getAllStudentsIncludingDeleted(): List<Student> {
        @Suppress("UNCHECKED_CAST")
        return executeRead { client ->
            withTimeout(timeoutMs) {
                client.from("students").select().decodeList<Student>()
            }
        } as List<Student>
    }

    suspend fun getExtendedDashboardStats(): JsonObject? {
        return try {
            executeRead { client ->
                withTimeout(timeoutMs) {
                    val resp = client.postgrest.rpc("get_admin_dashboard_extended")
                    val trimmed = resp.data.trim()
                    if (trimmed.isBlank() || trimmed == "null") null
                    else jsonParser.parseToJsonElement(trimmed) as? JsonObject
                }
            } as? JsonObject
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(tag, "get_admin_dashboard_extended unavailable: ${e.javaClass.simpleName}")
            null
        }
    }

    suspend fun manageSubscription(
        teacherId: String,
        action: String,
        planId: String?,
        durationDays: Int,
        reason: String
    ) {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بتنفيذ هذه العملية.")
        if (teacherId.isBlank()) throw IllegalArgumentException("معرّف المدرس غير صالح.")
        if (reason.isBlank()) throw IllegalArgumentException("سبب التعديل إلزامي.")

        val params = buildJsonObject {
            put("p_teacher_id", teacherId)
            put("p_action", action)
            if (!planId.isNullOrBlank()) put("p_plan_id", planId) else put("p_plan_id", JsonNull)
            put("p_duration_days", durationDays)
            put("p_reason", reason.trim())
        }
        withTimeout(timeoutMs) {
            val resp = clientProvider().postgrest.rpc("admin_manage_subscription", params)
            val parsed = resp.data.trim()
            if (parsed.startsWith("{")) {
                val obj = jsonParser.parseToJsonElement(parsed) as? JsonObject
                if (obj?.get("success")?.jsonPrimitive?.booleanOrNull == false) {
                    throw Exception(obj["error"]?.jsonPrimitive?.contentOrNull ?: "فشل تحديث الاشتراك.")
                }
            }
        }
    }


    suspend fun getMadarAccounts(
        accountType: String = "all",
        status: String = "all",
        search: String = "",
        limit: Int = 100,
        offset: Int = 0
    ): MadarAccountsResult {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بعرض حسابات مدار.")
        val params = buildJsonObject {
            put("p_account_type", accountType)
            put("p_status", status)
            if (search.isBlank()) put("p_search", JsonNull) else put("p_search", search.trim())
            put("p_limit", limit.coerceIn(1, 200))
            put("p_offset", offset.coerceAtLeast(0))
        }
        return withTimeout(timeoutMs) {
            val response = clientProvider().postgrest.rpc("admin_list_madar_accounts", params)
            val root = jsonParser.parseToJsonElement(response.data) as? JsonObject
                ?: throw IllegalStateException("استجابة قائمة الحسابات غير صالحة.")
            MadarAccountsResult.fromJsonObject(root)
        }
    }

    suspend fun previewTeacherDeletion(teacherId: String): TeacherDeletionPreview {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بمعاينة حذف المدرس.")
        if (teacherId.isBlank()) throw IllegalArgumentException("معرّف المدرس غير صالح.")
        val params = buildJsonObject { put("p_teacher_id", teacherId.trim()) }
        return withTimeout(timeoutMs) {
            val response = clientProvider().postgrest.rpc("admin_preview_teacher_deletion", params)
            val root = jsonParser.parseToJsonElement(response.data) as? JsonObject
                ?: throw IllegalStateException("استجابة معاينة الحذف غير صالحة.")
            TeacherDeletionPreview.fromJsonObject(root)
        }
    }
    suspend fun getMadarAccountDetails(
        accountType: String,
        accountId: String
    ): MadarAccountDetails {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بعرض تفاصيل الحساب.")
        if (accountType !in setOf("parent", "student", "secretary") || accountId.isBlank()) {
            throw IllegalArgumentException("نوع الحساب أو معرّفه غير صالح.")
        }
        val params = buildJsonObject {
            put("p_account_type", accountType)
            put("p_account_id", accountId.trim())
        }
        return withTimeout(timeoutMs) {
            val response = clientProvider().postgrest.rpc("admin_get_madar_account_details", params)
            val root = jsonParser.parseToJsonElement(response.data) as? JsonObject
                ?: throw IllegalStateException("استجابة تفاصيل الحساب غير صالحة.")
            MadarAccountDetails.fromJsonObject(root)
        }
    }

    suspend fun setSecretaryTeacherLinkStatus(
        secretaryUserId: String,
        ownerTeacherId: String,
        newStatus: String,
        reason: String
    ): Boolean {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بتعديل ارتباطات السكرتارية.")
        if (secretaryUserId.isBlank() || ownerTeacherId.isBlank()) {
            throw IllegalArgumentException("معرّف السكرتير أو المدرس غير صالح.")
        }
        if (newStatus !in setOf("active", "revoked") || reason.trim().length < 4) {
            throw IllegalArgumentException("الحالة أو سبب الإجراء غير صالح.")
        }
        val params = buildJsonObject {
            put("p_secretary_user_id", secretaryUserId.trim())
            put("p_owner_teacher_id", ownerTeacherId.trim())
            put("p_new_status", newStatus)
            put("p_reason", reason.trim())
        }
        return withTimeout(timeoutMs) {
            val response = clientProvider().postgrest.rpc("admin_set_secretary_teacher_link_status", params)
            val raw = response.data.trim()
            if (raw.startsWith("{")) {
                val result = jsonParser.parseToJsonElement(raw) as? JsonObject
                if (result?.get("success")?.jsonPrimitive?.booleanOrNull == false) {
                    throw IllegalStateException(result["error"]?.jsonPrimitive?.contentOrNull ?: "تعذر تحديث ارتباط السكرتارية.")
                }
            }
            true
        }
    }
    suspend fun setMadarAccountStatus(
        accountType: String,
        accountId: String,
        newStatus: String,
        reason: String
    ): Boolean {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بتعديل حسابات مدار.")
        if (accountId.isBlank()) throw IllegalArgumentException("معرّف الحساب غير صالح.")
        if (reason.trim().length < 4) throw IllegalArgumentException("سبب الإجراء مطلوب.")
        val params = buildJsonObject {
            put("p_account_type", accountType)
            put("p_account_id", accountId.trim())
            put("p_new_status", newStatus)
            put("p_reason", reason.trim())
        }
        return withTimeout(timeoutMs) {
            val response = clientProvider().postgrest.rpc("admin_set_madar_account_status", params)
            val raw = response.data.trim()
            if (raw.startsWith("{")) {
                val result = jsonParser.parseToJsonElement(raw) as? JsonObject
                if (result?.get("success")?.jsonPrimitive?.booleanOrNull == false) {
                    throw IllegalStateException(
                        result["error"]?.jsonPrimitive?.contentOrNull ?: "تعذر تحديث حالة الحساب."
                    )
                }
            }
            true
        }
    }

    suspend fun getAdminUsers(): List<AdminUser> {
        @Suppress("UNCHECKED_CAST")
        return try {
            executeRead { client ->
                withTimeout(timeoutMs) {
                    try {
                        val resp = client.postgrest.rpc("admin_get_users")
                        parseJsonArrayOrEmpty(resp.data).mapNotNull { obj ->
                            try {
                                jsonParser.decodeFromJsonElement(AdminUser.serializer(), obj)
                            } catch (_: Exception) {
                                null
                            }
                        }
                    } catch (e: Exception) {
                        if (isMissingBackendObjectError(e)) {
                            client.from("admin_users").select().decodeList<AdminUser>()
                        } else {
                            throw e
                        }
                    }
                }
            } as List<AdminUser>
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(tag, "getAdminUsers failed: ${e.message}")
            throw e
        }
    }

    suspend fun upsertAdminUser(
        userId: String,
        email: String,
        fullName: String?,
        role: String,
        permissions: List<String>,
        isActive: Boolean,
        reason: String?
    ): Boolean {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بإدارة المشرفين.")
        val params = buildJsonObject {
            put("p_user_id", userId.trim())
            put("p_email", email.trim())
            if (!fullName.isNullOrBlank()) put("p_full_name", fullName.trim()) else put("p_full_name", JsonNull)
            put("p_role", role.trim())
            put("p_permissions", buildJsonArray { permissions.forEach { add(JsonPrimitive(it)) } })
            put("p_is_active", isActive)
            if (!reason.isNullOrBlank()) put("p_reason", reason.trim()) else put("p_reason", JsonNull)
        }
        return withTimeout(timeoutMs) {
            val resp = clientProvider().postgrest.rpc("admin_upsert_user", params)
            val obj = jsonParser.parseToJsonElement(resp.data.trim()) as? JsonObject
            if (obj?.get("success")?.jsonPrimitive?.booleanOrNull == false) {
                throw Exception(obj["error"]?.jsonPrimitive?.contentOrNull ?: "تعذر حفظ بيانات المشرف.")
            }
            true
        }
    }

    suspend fun recordAdminLogin() {
        try {
            executeRead { client ->
                withTimeout(timeoutMs) {
                    client.postgrest.rpc("admin_record_login")
                }
            }
        } catch (_: Exception) {
            // Best-effort telemetry if migration is not yet applied
        }
    }

    suspend fun getAdminNotifications(): List<AdminInboxNotification> {
        @Suppress("UNCHECKED_CAST")
        return executeRead { client ->
            withTimeout(timeoutMs) {
                try {
                    val resp = client.postgrest.rpc("get_admin_notifications", buildJsonObject { put("p_limit", 120) })
                    parseJsonArrayOrEmpty(resp.data).map { AdminInboxNotification.fromJsonObject(it) }
                } catch (e: Exception) {
                    if (isMissingBackendObjectError(e)) emptyList() else throw e
                }
            }
        } as List<AdminInboxNotification>
    }

    suspend fun markAdminNotificationRead(notificationId: String?, markAll: Boolean) {
        try {
            executeRead { client ->
                withTimeout(timeoutMs) {
                    client.postgrest.rpc(
                        "mark_admin_notification_read",
                        buildJsonObject {
                            if (!notificationId.isNullOrBlank()) put("p_notification_id", notificationId) else put("p_notification_id", JsonNull)
                            put("p_mark_all", markAll)
                        }
                    )
                }
            }
        } catch (e: Exception) {
            if (!isMissingBackendObjectError(e)) throw e
        }
    }

    suspend fun sendTeacherBroadcast(
        scope: String,
        filterMap: Map<String, String>,
        title: String,
        body: String
    ): TeacherBroadcastResult {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بإرسال الإشعارات.")
        if (title.isBlank() || body.isBlank()) throw IllegalArgumentException("عنوان الإشعار ونصه مطلوبان.")

        val client = clientProvider()
        val token = client.auth.currentAccessTokenOrNull()
            ?: throw IllegalStateException("جلسة الإدارة غير نشطة.")

        // Reuse one idempotency key across Edge Function and RPC fallback.
        val requestKey = java.util.UUID.randomUUID().toString()

        // Try Edge Function first (handles DB log + FCM queue/delivery dispatch)
        if (isSupabaseKeyConfigured) {
            val endpoint = "${effectiveSupabaseUrl.trimEnd('/')}/functions/v1/send-teacher-broadcast"
            val payload = buildJsonObject {
                put("target_scope", scope)
                put("target_filter", buildJsonObject { filterMap.forEach { (k, v) -> put(k, v) } })
                put("title", title.trim())
                put("body", body.trim())
                put("request_key", requestKey)
            }.toString()

            val req = Request.Builder()
                .url(endpoint)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("apikey", BuildConfig.SUPABASE_KEY)
                .addHeader("Content-Type", "application/json")
                .addHeader("Idempotency-Key", requestKey)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val edgeResult = withContext(Dispatchers.IO) {
                try {
                    val res = httpClient.newCall(req).execute()
                    val text = res.body?.string() ?: ""
                    if (res.isSuccessful) {
                        val obj = jsonParser.parseToJsonElement(text) as? JsonObject
                        val status = obj?.get("status")?.jsonPrimitive?.contentOrNull ?: "queued"
                        val expected = obj?.get("expected_recipients")?.jsonPrimitive?.intOrNull ?: 0
                        val sent = obj?.get("sent_count")?.jsonPrimitive?.intOrNull ?: 0
                        val failed = obj?.get("failed_count")?.jsonPrimitive?.intOrNull ?: 0
                        val noToken = obj?.get("no_token_count")?.jsonPrimitive?.intOrNull ?: 0
                        val queued = obj?.get("queued_count")?.jsonPrimitive?.intOrNull ?: 0
                        val message = when {
                            expected == 0 -> "لا يوجد مدرسون ضمن النطاق المحدد؛ لم يتم إرسال إشعار."
                            status == "completed" -> "قبل Firebase الإرسال إلى الأجهزة المسجلة ($sent/$expected). هذا لا يؤكد فتح الإشعار على الهاتف."
                            status == "completed_with_errors" -> "اكتملت المعالجة مع مشاكل: مقبول من Firebase $sent، فشل $failed، بلا جهاز مسجل $noToken."
                            else -> "تم تسجيل الإشعار في طابور الإرسال. المتبقي بالانتظار: $queued من $expected. لم يكتمل الإرسال بعد."
                        }
                        TeacherBroadcastResult(
                            success = true,
                            broadcastId = obj?.get("broadcast_id")?.jsonPrimitive?.contentOrNull,
                            expectedRecipients = expected,
                            sentCount = sent,
                            failedCount = failed,
                            noTokenCount = noToken,
                            queuedCount = queued,
                            status = status,
                            message = message
                        )
                    } else if (res.code == 404) {
                        null // Fall back to RPC below
                    } else {
                        val obj = try { jsonParser.parseToJsonElement(text) as? JsonObject } catch (_: Exception) { null }
                        throw Exception(obj?.get("error")?.jsonPrimitive?.contentOrNull ?: "فشل إرسال الإشعار (${res.code})")
                    }
                } catch (e: Exception) {
                    if (e.message?.contains("فشل إرسال") == true) throw e
                    null
                }
            }
            if (edgeResult != null) return edgeResult
        }

        // Fallback to RPC queuing
        return withTimeout(timeoutMs) {
            val resp = client.postgrest.rpc(
                "send_teacher_broadcast_notification",
                buildJsonObject {
                    put("p_target_scope", scope)
                    put("p_target_filter", buildJsonObject { filterMap.forEach { (k, v) -> put(k, v) } })
                    put("p_title", title.trim())
                    put("p_body", body.trim())
                    put("p_request_key", requestKey)
                }
            )
            val obj = jsonParser.parseToJsonElement(resp.data.trim()) as? JsonObject
            val expected = obj?.get("expected_recipients")?.jsonPrimitive?.intOrNull ?: 0
            val queued = obj?.get("queued_count")?.jsonPrimitive?.intOrNull ?: expected
            TeacherBroadcastResult(
                success = true,
                broadcastId = obj?.get("broadcast_id")?.jsonPrimitive?.contentOrNull,
                expectedRecipients = expected,
                sentCount = obj?.get("sent_count")?.jsonPrimitive?.intOrNull ?: 0,
                failedCount = obj?.get("failed_count")?.jsonPrimitive?.intOrNull ?: 0,
                noTokenCount = obj?.get("no_token_count")?.jsonPrimitive?.intOrNull ?: 0,
                queuedCount = queued,
                status = obj?.get("status")?.jsonPrimitive?.contentOrNull ?: "queued",
                message = if (expected == 0) "لا يوجد مدرسون ضمن النطاق المحدد." else "تم تسجيل الإشعار في طابور الإرسال. المتبقي بالانتظار: $queued من $expected. لم يكتمل الإرسال بعد."
            )
        }
    }

    suspend fun getTeacherBroadcastHistory(): List<TeacherBroadcastLogItem> {
        @Suppress("UNCHECKED_CAST")
        return executeRead { client ->
            withTimeout(timeoutMs) {
                try {
                    val rows = client.from("teacher_broadcast_notifications")
                        .select { order("created_at", order = Order.DESCENDING) }
                        .decodeList<JsonObject>()
                    rows.map { TeacherBroadcastLogItem.fromJsonObject(it) }
                } catch (e: Exception) {
                    if (isMissingBackendObjectError(e)) emptyList() else throw e
                }
            }
        } as List<TeacherBroadcastLogItem>
    }

    suspend fun getSupportTickets(): List<SupportTicket> {
        @Suppress("UNCHECKED_CAST")
        return executeRead { client ->
            withTimeout(timeoutMs) {
                try {
                    val resp = client.postgrest.rpc("get_support_tickets")
                    parseJsonArrayOrEmpty(resp.data).map { SupportTicket.fromJsonObject(it) }
                } catch (e: Exception) {
                    if (isMissingBackendObjectError(e)) emptyList() else throw e
                }
            }
        } as List<SupportTicket>
    }

    suspend fun getSupportTicketReplies(ticketId: String): List<SupportTicketReply> {
        @Suppress("UNCHECKED_CAST")
        return executeRead { client ->
            withTimeout(timeoutMs) {
                try {
                    val rows = client.from("support_ticket_replies")
                        .select {
                            filter { eq("ticket_id", ticketId) }
                            order("created_at", order = Order.ASCENDING)
                        }
                        .decodeList<JsonObject>()
                    rows.map { SupportTicketReply.fromJsonObject(it) }
                } catch (e: Exception) {
                    if (isMissingBackendObjectError(e)) emptyList() else throw e
                }
            }
        } as List<SupportTicketReply>
    }

    suspend fun replyToSupportTicket(ticketId: String, message: String, attachmentUrl: String?): Boolean {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بالرد على التذاكر.")
        if (message.isBlank()) throw IllegalArgumentException("نص الرد مطلوب.")
        val safeUrl = attachmentUrl?.trim()?.takeIf { it.isNotEmpty() }
        if (safeUrl != null && !safeUrl.startsWith("https://", ignoreCase = true)) {
            throw IllegalArgumentException("رابط المرفق يجب أن يبدأ بـ https:// فقط.")
        }
        return withTimeout(timeoutMs) {
            clientProvider().postgrest.rpc(
                "admin_reply_support_ticket",
                buildJsonObject {
                    put("p_ticket_id", ticketId)
                    put("p_message", message.trim())
                    if (safeUrl != null) put("p_attachment_url", safeUrl) else put("p_attachment_url", JsonNull)
                }
            )
            true
        }
    }

    suspend fun updateSupportTicketStatus(
        ticketId: String,
        status: String,
        assignedAdminId: String?,
        reason: String?
    ): Boolean {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بتعديل حالة التذكرة.")
        return withTimeout(timeoutMs) {
            clientProvider().postgrest.rpc(
                "admin_update_support_ticket",
                buildJsonObject {
                    put("p_ticket_id", ticketId)
                    put("p_status", status.trim())
                    if (!assignedAdminId.isNullOrBlank()) put("p_assigned_admin_id", assignedAdminId) else put("p_assigned_admin_id", JsonNull)
                    if (!reason.isNullOrBlank()) put("p_reason", reason.trim()) else put("p_reason", JsonNull)
                }
            )
            true
        }
    }

    suspend fun getSystemSettings(): List<SystemSettingItem> {
        @Suppress("UNCHECKED_CAST")
        return executeRead { client ->
            withTimeout(timeoutMs) {
                try {
                    val resp = client.postgrest.rpc("get_system_settings")
                    parseJsonArrayOrEmpty(resp.data).map { SystemSettingItem.fromJsonObject(it) }
                } catch (e: Exception) {
                    if (isMissingBackendObjectError(e)) emptyList() else throw e
                }
            }
        } as List<SystemSettingItem>
    }

    suspend fun updateSystemSetting(key: String, category: String, value: JsonElement, reason: String?): Boolean {
        if (!checkIsAdmin()) throw Exception("غير مصرح لك بتعديل إعدادات النظام.")
        return withTimeout(timeoutMs) {
            clientProvider().postgrest.rpc(
                "update_system_setting",
                buildJsonObject {
                    put("p_key", key.trim())
                    put("p_category", category.trim())
                    put("p_value", value)
                    if (!reason.isNullOrBlank()) put("p_reason", reason.trim()) else put("p_reason", JsonNull)
                }
            )
            true
        }
    }

    suspend fun probeSystemHealth(
        recentErrors: List<ConnectionErrorRecord>,
        lastSyncLabel: String,
        fcmRegistered: Boolean
    ): SystemHealthSnapshot {
        val startMs = System.currentTimeMillis()
        var reachable = false
        var serverMsg = "متصل ويعمل بكفاءة"
        val tableStatuses = linkedMapOf<String, Boolean>()
        val missingCaps = mutableListOf<String>()

        try {
            executeRead { client ->
                withTimeout(10_000L) {
                    reachable = try {
                        client.postgrest.rpc("is_admin")
                        true
                    } catch (_: Exception) {
                        false
                    }
                    val probes = listOf(
                        "admin_notifications" to "جدول مركز الإشعارات (admin_notifications)",
                        "support_tickets" to "جدول تذاكر الدعم (support_tickets)",
                        "system_settings" to "جدول إعدادات النظام (system_settings)",
                        "push_notification_tokens" to "جدول أجهزة FCM (push_notification_tokens)"
                    )
                    for ((tableName, label) in probes) {
                        val ok = try {
                            client.from(tableName).select { limit(1) }
                            true
                        } catch (e: Exception) {
                            if (isMissingBackendObjectError(e)) {
                                missingCaps.add(label)
                                false
                            } else {
                                true
                            }
                        }
                        tableStatuses[tableName] = ok
                    }
                }
            }
        } catch (e: Exception) {
            reachable = false
            serverMsg = e.message ?: "تعذر الوصول إلى خادم Supabase"
        }

        val latency = if (reachable) (System.currentTimeMillis() - startMs).coerceAtLeast(1L) else null
        val timestampNow = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        return SystemHealthSnapshot(
            isSupabaseReachable = reachable,
            latencyMs = latency,
            serverCheckStatus = if (reachable) "$serverMsg ($timestampNow)" else serverMsg,
            backendTablesStatus = tableStatuses,
            missingBackendCapabilities = missingCaps,
            fcmTokenRegistered = fcmRegistered,
            lastSyncLabel = lastSyncLabel.ifBlank { timestampNow },
            appVersion = BuildConfig.VERSION_NAME,
            connectionErrors = recentErrors
        )
    }
}
