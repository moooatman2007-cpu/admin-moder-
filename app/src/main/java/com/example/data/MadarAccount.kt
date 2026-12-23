package com.example.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

enum class MadarAccountType(val key: String, val labelAr: String) {
    TEACHER("teacher", "مدرس"),
    STUDENT("student", "طالب"),
    PARENT("parent", "ولي أمر"),
    SECRETARY("secretary", "سكرتارية");

    companion object {
        fun fromKey(raw: String?): MadarAccountType =
            entries.firstOrNull { it.key == raw?.trim()?.lowercase() } ?: TEACHER
    }
}

data class MadarAccount(
    val id: String,
    val type: MadarAccountType,
    val fullName: String,
    val email: String?,
    val phone: String?,
    val status: String,
    val createdAt: String?,
    val relatedCount: Int = 0,
    val relationLabel: String? = null
) {
    val isActive: Boolean
        get() = status.equals("active", true) || status.equals("approved", true) ||
            status == "نشط" || status == "مفعل"
    val canBeManagedHere: Boolean get() = type != MadarAccountType.TEACHER
    val nextAdministrativeStatus: String
        get() = when (type) {
            MadarAccountType.PARENT -> if (isActive) "suspended" else "active"
            MadarAccountType.STUDENT -> if (isActive) "archived" else "active"
            MadarAccountType.SECRETARY -> if (isActive) "revoked" else "active"
            MadarAccountType.TEACHER -> status
        }
    val actionLabel: String
        get() = when {
            isActive -> "إيقاف الحساب"
            status.equals("pending", true) || status.equals("invited", true) ||
                status.equals("new", true) || status.equals("submitted", true) -> "تفعيل الحساب"
            type == MadarAccountType.SECRETARY -> "إعادة تفعيل الارتباط"
            else -> "إعادة التفعيل"
        }
    val statusLabelAr: String
        get() = when (status.trim().lowercase()) {
            "active", "approved" -> "نشط"
            "pending", "invited", "new", "submitted" -> "قيد المراجعة"
            "suspended" -> "موقوف"
            "archived" -> "مؤرشف"
            "revoked" -> "تم إلغاء الارتباط"
            "rejected" -> "مرفوض"
            "expired" -> "منتهي"
            else -> status.ifBlank { "غير محدد" }
        }

    companion object {
        fun fromJsonObject(obj: JsonObject): MadarAccount {
            fun text(key: String): String? = obj[key]?.let { (it as? JsonPrimitive)?.contentOrNull }
            return MadarAccount(
                id = text("account_id").orEmpty(),
                type = MadarAccountType.fromKey(text("account_type")),
                fullName = text("full_name").orEmpty().ifBlank { "حساب بدون اسم" },
                email = text("email")?.takeIf { it.isNotBlank() },
                phone = text("phone")?.takeIf { it.isNotBlank() },
                status = text("status").orEmpty(),
                createdAt = text("created_at"),
                relatedCount = obj["related_count"]?.jsonPrimitive?.intOrNull ?: 0,
                relationLabel = text("relation_label")?.takeIf { it.isNotBlank() }
            )
        }
    }
}

data class MadarAccountsSummary(
    val allCount: Int = 0,
    val teachersCount: Int = 0,
    val studentsCount: Int = 0,
    val parentsCount: Int = 0,
    val secretariesCount: Int = 0,
    val inactiveCount: Int = 0,
    val pendingCount: Int = 0
) {
    companion object {
        fun fromJsonObject(obj: JsonObject?): MadarAccountsSummary {
            if (obj == null) return MadarAccountsSummary()
            fun count(key: String): Int = obj[key]?.jsonPrimitive?.intOrNull ?: 0
            return MadarAccountsSummary(
                allCount = count("all_count"),
                teachersCount = count("teachers_count"),
                studentsCount = count("students_count"),
                parentsCount = count("parents_count"),
                secretariesCount = count("secretaries_count"),
                inactiveCount = count("inactive_count"),
                pendingCount = count("pending_count")
            )
        }
    }
}

data class MadarAccountsResult(
    val accounts: List<MadarAccount> = emptyList(),
    val summary: MadarAccountsSummary = MadarAccountsSummary(),
    val filteredCount: Int = 0
) {
    companion object {
        fun fromJsonObject(obj: JsonObject): MadarAccountsResult {
            val accounts = (obj["accounts"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.let(MadarAccount::fromJsonObject) }.orEmpty()
            return MadarAccountsResult(
                accounts = accounts,
                summary = MadarAccountsSummary.fromJsonObject(obj["summary"] as? JsonObject),
                filteredCount = obj["filtered_count"]?.jsonPrimitive?.intOrNull ?: accounts.size
            )
        }
    }
}
