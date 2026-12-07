package com.example.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private fun JsonObject.str(vararg keys: String): String? {
    for (k in keys) {
        val el = this[k] ?: continue
        if (el is JsonNull) continue
        val v = (el as? JsonPrimitive)?.contentOrNull
        if (!v.isNullOrBlank()) return v
    }
    return null
}

private fun JsonObject.dbl(vararg keys: String): Double? {
    for (k in keys) {
        val el = this[k] ?: continue
        if (el is JsonNull) continue
        val p = el as? JsonPrimitive ?: continue
        p.doubleOrNull?.let { return it }
        p.contentOrNull?.toDoubleOrNull()?.let { return it }
    }
    return null
}

private fun JsonObject.intVal(vararg keys: String): Int? {
    for (k in keys) {
        val el = this[k] ?: continue
        if (el is JsonNull) continue
        val p = el as? JsonPrimitive ?: continue
        p.intOrNull?.let { return it }
        p.contentOrNull?.toIntOrNull()?.let { return it }
    }
    return null
}

private fun JsonObject.boolVal(vararg keys: String): Boolean? {
    for (k in keys) {
        val el = this[k] ?: continue
        if (el is JsonNull) continue
        val p = el as? JsonPrimitive ?: continue
        p.booleanOrNull?.let { return it }
        when (p.contentOrNull?.lowercase()) {
            "true", "1", "active", "enabled" -> return true
            "false", "0", "inactive", "disabled" -> return false
        }
    }
    return null
}

data class SubscriptionPlan(
    val id: String,
    val name: String,
    val description: String? = null,
    val price: Double = 0.0,
    val currency: String = "ج.م",
    val durationDays: Int = 30,
    val maxStudents: Int? = null,
    val features: List<String> = emptyList(),
    val isActive: Boolean = true,
    val sortOrder: Int = 0,
    val createdAt: String? = null,
    val rawKeys: Set<String> = emptySet(),
    val rawJson: JsonObject = JsonObject(emptyMap())
) {
    val nameColumnKey: String
        get() = listOf("name", "title", "name_ar", "plan_name").firstOrNull { it in rawKeys } ?: "name"

    val priceColumnKey: String
        get() = listOf("price", "monthly_price", "price_egp", "amount").firstOrNull { it in rawKeys } ?: "price"

    val descriptionColumnKey: String
        get() = listOf("description", "desc", "summary").firstOrNull { it in rawKeys } ?: "description"

    val durationColumnKey: String
        get() = listOf("duration_days", "billing_cycle_days", "days").firstOrNull { it in rawKeys } ?: "duration_days"

    val maxStudentsColumnKey: String?
        get() = listOf("max_students", "student_limit", "students_limit").firstOrNull { it in rawKeys }

    val activeColumnKey: String
        get() = listOf("is_active", "active", "enabled").firstOrNull { it in rawKeys } ?: "is_active"

    val featuresColumnKey: String?
        get() = listOf("features", "limits", "perks").firstOrNull { it in rawKeys }

    val sortOrderColumnKey: String?
        get() = listOf("sort_order", "display_order", "order_index").firstOrNull { it in rawKeys }

    companion object {
        fun fromJsonObject(obj: JsonObject): SubscriptionPlan {
            val rawFeatures = obj["features"] ?: obj["limits"] ?: obj["perks"]
            val parsedFeatures = parseFeatures(rawFeatures)
            val durationMonths = obj.intVal("duration_months", "months")
            val durationDays = obj.intVal("duration_days", "billing_cycle_days", "days")
                ?: ((durationMonths ?: 1) * 30)

            return SubscriptionPlan(
                id = obj.str("id") ?: "",
                name = obj.str("name", "title", "name_ar", "plan_name") ?: "خطة بدون اسم",
                description = obj.str("description", "desc", "summary"),
                price = obj.dbl("price", "monthly_price", "price_egp", "amount") ?: 0.0,
                currency = obj.str("currency") ?: "ج.م",
                durationDays = durationDays,
                maxStudents = obj.intVal("max_students", "student_limit", "students_limit"),
                features = parsedFeatures,
                isActive = obj.boolVal("is_active", "active", "enabled") ?: true,
                sortOrder = obj.intVal("sort_order", "display_order", "order_index") ?: 0,
                createdAt = obj.str("created_at"),
                rawKeys = obj.keys,
                rawJson = obj
            )
        }

        private fun parseFeatures(el: JsonElement?): List<String> {
            return when (el) {
                is JsonArray -> el.mapNotNull { item ->
                    when (item) {
                        is JsonPrimitive -> item.contentOrNull?.takeIf { it.isNotBlank() }
                        is JsonObject -> item.str("title", "name", "label", "description") ?: item.toString()
                        else -> null
                    }
                }
                is JsonObject -> el.entries.map { (k, v) ->
                    val valStr = (v as? JsonPrimitive)?.contentOrNull ?: v.toString()
                    "$k: $valStr"
                }
                is JsonPrimitive -> el.contentOrNull
                    ?.split("\n", ",", "•")
                    ?.map { it.trim() }
                    ?.filter { it.isNotBlank() }
                    ?: emptyList()
                else -> emptyList()
            }
        }
    }
}

data class TeacherSubscription(
    val id: String,
    val teacherId: String,
    val planId: String? = null,
    val planName: String? = null,
    val status: String? = null,
    val price: Double? = null,
    val durationDays: Int? = null,
    val startDate: String? = null,
    val endDate: String? = null,
    val paymentRequestId: String? = null,
    val notes: String? = null,
    val createdAt: String? = null,
    val rawJson: JsonObject = JsonObject(emptyMap())
) {
    fun remainingDays(now: Instant = Instant.now()): Long? {
        val end = parseInstantFlexible(endDate, endOfDay = true) ?: return null
        return ChronoUnit.DAYS.between(
            now.atZone(ZoneId.systemDefault()).toLocalDate(),
            end.atZone(ZoneId.systemDefault()).toLocalDate()
        )
    }

    fun normalizedStatus(now: Instant = Instant.now()): String {
        val raw = status?.trim()?.lowercase()
        if (raw == "suspended" || raw == "موقوف") return "suspended"
        if (raw == "cancelled" || raw == "canceled" || raw == "ملغي") return "cancelled"
        val end = parseInstantFlexible(endDate, endOfDay = true)
        if (end != null && now.isAfter(end)) return "expired"
        if (raw == "trial" || raw == "تجريبي") return "trial"
        if (raw == "expired" || raw == "منتهي") return "expired"
        if (raw == "active" || raw == "paid" || raw == "نشط") return "active"
        return raw ?: "unknown"
    }

    companion object {
        fun fromJsonObject(obj: JsonObject): TeacherSubscription {
            return TeacherSubscription(
                id = obj.str("id") ?: "",
                teacherId = obj.str("teacher_id") ?: "",
                planId = obj.str("plan_id", "subscription_plan_id"),
                planName = obj.str("plan_name", "plan_title"),
                status = obj.str("status", "subscription_status"),
                price = obj.dbl("amount", "price", "paid_amount", "price_paid"),
                durationDays = obj.intVal("duration_days", "days"),
                startDate = obj.str("start_date", "starts_at", "subscription_start_date"),
                endDate = obj.str("end_date", "ends_at", "subscription_end_date"),
                paymentRequestId = obj.str("payment_request_id"),
                notes = obj.str("notes", "admin_notes"),
                createdAt = obj.str("created_at"),
                rawJson = obj
            )
        }
    }
}

data class SubscriptionPaymentRequest(
    val id: String,
    val teacherId: String,
    val teacherName: String? = null,
    val planId: String? = null,
    val planName: String? = null,
    val amount: Double = 0.0,
    val currency: String = "ج.م",
    val status: String = "pending",
    val paymentMethod: String? = null,
    val proofUrl: String? = null,
    val referenceNumber: String? = null,
    val teacherNotes: String? = null,
    val adminNotes: String? = null,
    val rejectionReason: String? = null,
    val subscriptionId: String? = null,
    val reviewedBy: String? = null,
    val reviewedAt: String? = null,
    val createdAt: String? = null,
    val rawJson: JsonObject = JsonObject(emptyMap())
) {
    val normalizedStatus: String
        get() = when (status.trim().lowercase()) {
            "new", "pending", "submitted", "معلق", "جديد" -> "pending"
            "under_review", "in_review", "reviewing", "قيد_المراجعة", "تحت_المراجعة" -> "under_review"
            "approved", "accepted", "confirmed", "paid", "مقبول", "معتمد" -> "approved"
            "rejected", "declined", "cancelled", "مرفوض" -> "rejected"
            else -> status.trim().lowercase()
        }

    companion object {
        fun fromJsonObject(obj: JsonObject): SubscriptionPaymentRequest {
            return SubscriptionPaymentRequest(
                id = obj.str("id") ?: "",
                teacherId = obj.str("teacher_id") ?: "",
                teacherName = obj.str("teacher_name"),
                planId = obj.str("plan_id", "subscription_plan_id"),
                planName = obj.str("plan_name"),
                amount = obj.dbl("amount", "price", "paid_amount", "total_amount") ?: 0.0,
                currency = obj.str("currency") ?: "ج.م",
                status = obj.str("status", "request_status") ?: "pending",
                paymentMethod = obj.str("payment_method", "method", "provider"),
                proofUrl = obj.str("payment_proof_url", "proof_url", "receipt_url", "screenshot_url", "image_url"),
                referenceNumber = obj.str("reference_number", "transaction_ref", "transfer_reference", "wallet_number"),
                teacherNotes = obj.str("notes", "teacher_notes", "sender_phone"),
                adminNotes = obj.str("admin_notes", "review_notes"),
                rejectionReason = obj.str("rejection_reason"),
                subscriptionId = obj.str("subscription_id", "created_subscription_id"),
                reviewedBy = obj.str("reviewed_by", "admin_id"),
                reviewedAt = obj.str("reviewed_at"),
                createdAt = obj.str("created_at"),
                rawJson = obj
            )
        }
    }
}

data class IndependentSubscriptionRequest(
    val id: String,
    val teacherId: String,
    val planId: String? = null,
    val amount: Double = 0.0,
    val billingPeriod: String? = null,
    val paymentMethod: String? = null,
    val payerPhone: String? = null,
    val transferReference: String? = null,
    val receiptPath: String? = null,
    val status: String = "pending",
    val createdAt: String? = null,
    val planName: String? = null,
    val teacherName: String? = null,
    val teacherEmail: String? = null,
    val teacherPhone: String? = null
) {
    val isFreePlan: Boolean
        get() = amount <= 0.0

    val normalizedStatus: String
        get() = when (status.trim().lowercase()) {
            "new", "pending", "submitted", "معلق", "جديد" -> "pending"
            "approved", "accepted", "confirmed", "paid", "مقبول", "معتمد" -> "approved"
            "rejected", "declined", "cancelled", "مرفوض" -> "rejected"
            else -> status.trim().lowercase()
        }

    companion object {
        fun fromJsonObject(obj: JsonObject): IndependentSubscriptionRequest {
            return IndependentSubscriptionRequest(
                id = obj.str("id") ?: "",
                teacherId = obj.str("teacher_id") ?: "",
                planId = obj.str("plan_id"),
                amount = obj.dbl("amount") ?: 0.0,
                billingPeriod = obj.str("billing_period"),
                paymentMethod = obj.str("payment_method"),
                payerPhone = obj.str("payer_phone"),
                transferReference = obj.str("transfer_reference"),
                receiptPath = obj.str("receipt_path"),
                status = obj.str("status") ?: "pending",
                createdAt = obj.str("created_at"),
                planName = obj.str("plan_name"),
                teacherName = obj.str("teacher_name"),
                teacherEmail = obj.str("teacher_email"),
                teacherPhone = obj.str("teacher_phone")
            )
        }
    }
}

data class IndependentReviewResult(
    val success: Boolean,
    val message: String? = null
)

data class RevenuePeriodPoint(
    val periodLabel: String,
    val collectedAmount: Double,
    val pendingRequestAmount: Double,
    val approvedCount: Int
)

data class AdminDashboardStats(
    val totalTeachers: Int = 0,
    val activeTeachers: Int = 0,
    val pendingTeachers: Int = 0,
    val suspendedTeachers: Int = 0,
    val rejectedTeachers: Int = 0,
    val activeSubscriptions: Int = 0,
    val trialSubscriptions: Int = 0,
    val expiredSubscriptions: Int = 0,
    val expiringSoonSubscriptions: Int = 0,
    val suspendedSubscriptions: Int = 0,
    val newSubscriptionRequests: Int = 0,
    val pendingPaymentRequestsCount: Int = 0,
    val underReviewPaymentRequestsCount: Int = 0,
    val approvedPaymentRequestsCount: Int = 0,
    val pendingPaymentRequestsValue: Double = 0.0,
    val collectedRevenue: Double? = null,
    val monthlyRevenue: Double = 0.0,
    val monthlyCount: Int = 0,
    val annualRevenue: Double = 0.0,
    val annualCount: Int = 0,
    val totalStudents: Int = 0,
    val revenueSeries: List<RevenuePeriodPoint> = emptyList()
)

data class AdminAccountInfo(
    val email: String = "",
    val userId: String = "",
    val fullName: String? = null,
    val role: String? = null,
    val isAuthenticated: Boolean = false,
    val isAdminInTable: Boolean = false,
    val isAdminRpcVerified: Boolean = false,
    val lastSignInAt: String? = null,
    val projectRef: String = MIDAR_PROJECT_REF,
    val projectUrl: String = MIDAR_PRODUCTION_URL,
    val permissions: List<String> = emptyList()
) {
    val adminRole: AdminRole
        get() = AdminRole.fromRaw(role)

    val principal: AdminPrincipal
        get() = AdminRbacPolicy.resolvePrincipal(
            AdminUser(
                id = userId,
                user_id = userId,
                email = email,
                full_name = fullName,
                is_active = isAdminInTable && isAdminRpcVerified,
                role = role,
                permissions = permissions
            )
        )
}

fun parseInstantFlexible(dateStr: String?, endOfDay: Boolean = false): Instant? {
    if (dateStr.isNullOrBlank()) return null
    val trimmed = dateStr.trim()
    val zone = ZoneId.systemDefault()
    return try {
        when {
            trimmed.contains("T") -> {
                try {
                    Instant.parse(trimmed)
                } catch (_: Exception) {
                    try {
                        OffsetDateTime.parse(trimmed).toInstant()
                    } catch (_: Exception) {
                        LocalDateTime.parse(trimmed).atZone(zone).toInstant()
                    }
                }
            }
            trimmed.contains(" ") && trimmed.length > 10 -> {
                val iso = trimmed.replace(" ", "T")
                try {
                    OffsetDateTime.parse(iso).toInstant()
                } catch (_: Exception) {
                    LocalDateTime.parse(iso.take(19)).atZone(zone).toInstant()
                }
            }
            else -> {
                val d = LocalDate.parse(trimmed.take(10))
                if (endOfDay) d.atTime(23, 59, 59).atZone(zone).toInstant()
                else d.atStartOfDay(zone).toInstant()
            }
        }
    } catch (_: Exception) {
        null
    }
}

fun formatArabicDateShort(dateStr: String?): String {
    if (dateStr.isNullOrBlank()) return "غير محدد"
    val instant = parseInstantFlexible(dateStr) ?: return dateStr.take(10)
    val localDate = instant.atZone(ZoneId.systemDefault()).toLocalDate()
    return "${localDate.year}-${localDate.monthValue.toString().padStart(2, '0')}-${localDate.dayOfMonth.toString().padStart(2, '0')}"
}

fun formatCurrencyEgp(amount: Double, currency: String = "ج.م"): String {
    val formatted = if (amount % 1.0 == 0.0) amount.toLong().toString() else String.format(java.util.Locale.US, "%.2f", amount)
    return "$formatted $currency"
}
