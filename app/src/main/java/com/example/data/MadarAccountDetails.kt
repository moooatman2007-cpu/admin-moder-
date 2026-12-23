package com.example.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

data class MadarAccountRelationship(
    val id: String,
    val kind: String,
    val fullName: String,
    val status: String,
    val detail: String? = null,
    val secondary: String? = null
) {
    val kindLabel: String
        get() = when (kind.lowercase()) {
            "student" -> "طالب / ابن"
            "parent" -> "ولي أمر"
            "teacher" -> "مدرس"
            else -> kind.ifBlank { "ارتباط" }
        }

    val statusLabel: String
        get() = when (status.lowercase()) {
            "active", "approved" -> "نشط"
            "pending", "invited" -> "قيد الانتظار"
            "suspended" -> "موقوف"
            "archived" -> "مؤرشف"
            "revoked" -> "ملغي"
            else -> status.ifBlank { "غير محدد" }
        }

    companion object {
        fun fromJsonObject(obj: JsonObject): MadarAccountRelationship {
            fun text(key: String) = (obj[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            return MadarAccountRelationship(
                id = text("id"),
                kind = text("kind"),
                fullName = text("full_name").ifBlank { "اسم غير متاح" },
                status = text("status"),
                detail = text("detail").takeIf { it.isNotBlank() },
                secondary = text("secondary").takeIf { it.isNotBlank() }
            )
        }
    }
}

data class MadarAccountDetails(
    val id: String,
    val accountType: MadarAccountType,
    val fullName: String,
    val email: String?,
    val phone: String?,
    val status: String,
    val summary: Map<String, Int>,
    val relationships: List<MadarAccountRelationship>
) {
    companion object {
        fun fromJsonObject(root: JsonObject): MadarAccountDetails {
            val account = root["account"] as? JsonObject
                ?: throw IllegalArgumentException("بيانات الحساب غير مكتملة.")
            fun text(obj: JsonObject, key: String) =
                (obj[key] as? JsonPrimitive)?.contentOrNull
            val summaryObj = root["summary"] as? JsonObject
            val summary = summaryObj?.mapNotNull { (key, value) ->
                (value as? JsonPrimitive)?.intOrNull?.let { key to it }
            }?.toMap().orEmpty()
            val relationships = (root["relationships"] as? JsonArray)
                ?.mapNotNull { it as? JsonObject }
                ?.map(MadarAccountRelationship::fromJsonObject)
                .orEmpty()
            return MadarAccountDetails(
                id = text(account, "id").orEmpty(),
                accountType = MadarAccountType.fromKey(text(account, "account_type")),
                fullName = text(account, "full_name").orEmpty().ifBlank { "حساب بدون اسم" },
                email = text(account, "email")?.takeIf { it.isNotBlank() },
                phone = text(account, "phone")?.takeIf { it.isNotBlank() },
                status = text(account, "status").orEmpty(),
                summary = summary,
                relationships = relationships
            )
        }
    }
}
