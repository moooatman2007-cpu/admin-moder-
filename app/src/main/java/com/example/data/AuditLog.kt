package com.example.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class AuditLog(
    val id: String? = null,
    val admin_id: String? = null,
    val action: String = "",
    val target_teacher_id: String? = null,
    val details: JsonElement? = null,
    val created_at: String? = null
) {
    private val detailsObj: JsonObject?
        get() = when (details) {
            is JsonObject -> details
            is JsonPrimitive -> try {
                Json.parseToJsonElement(details.content).jsonObject
            } catch (_: Exception) {
                null
            }
            else -> null
        }

    val stage: String?
        get() = detailsObj?.get("stage")?.jsonPrimitive?.contentOrNull

    val resultStatus: String
        get() = detailsObj?.get("result_status")?.jsonPrimitive?.contentOrNull
            ?: detailsObj?.get("status")?.jsonPrimitive?.contentOrNull
            ?: when (stage?.uppercase()) {
                "COMPLETED", "COMPLETED_FALLBACK" -> "SUCCESS"
                "AUTH_DELETION_FAILED" -> "FAILED"
                "DB_DELETION_FAILED", "AUDIT_NULLIFY_FAILED" -> "PARTIAL_FAILURE"
                else -> "RECORDED"
            }

    val teacherIdFromDetails: String?
        get() = target_teacher_id
            ?: detailsObj?.get("teacher_id")?.jsonPrimitive?.contentOrNull

    val teacherNameFromDetails: String?
        get() = detailsObj?.get("teacher_name")?.jsonPrimitive?.contentOrNull

    val entityType: String?
        get() = detailsObj?.get("entity_type")?.jsonPrimitive?.contentOrNull

    val entityId: String?
        get() = detailsObj?.get("entity_id")?.jsonPrimitive?.contentOrNull
            ?: target_teacher_id

    val reasonText: String?
        get() = detailsObj?.get("reason")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }

    val requestId: String?
        get() = detailsObj?.get("request_id")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }

    val previousValueSummary: String?
        get() = detailsObj?.get("previous_value")?.toString()?.takeIf { it != "{}" && it != "null" }

    val newValueSummary: String?
        get() = detailsObj?.get("new_value")?.toString()?.takeIf { it != "{}" && it != "null" }

    val summaryText: String
        get() {
            val obj = detailsObj
            if (obj != null) {
                val explicitSummary = obj["summary"]?.jsonPrimitive?.contentOrNull
                    ?: obj["notes"]?.jsonPrimitive?.contentOrNull
                    ?: obj["reason"]?.jsonPrimitive?.contentOrNull
                    ?: obj["message"]?.jsonPrimitive?.contentOrNull
                    ?: obj["error"]?.jsonPrimitive?.contentOrNull
                if (!explicitSummary.isNullOrBlank()) return explicitSummary

                val parts = mutableListOf<String>()
                obj["teacher_name"]?.jsonPrimitive?.contentOrNull?.let { parts.add("المدرس: $it") }
                obj["plan_name"]?.jsonPrimitive?.contentOrNull?.let { parts.add("الخطة: $it") }
                obj["duration_days"]?.jsonPrimitive?.contentOrNull?.let { parts.add("المدة: $it يوم") }
                obj["amount"]?.jsonPrimitive?.contentOrNull?.let { parts.add("المبلغ: $it") }
                obj["stage"]?.jsonPrimitive?.contentOrNull?.let { parts.add("المرحلة: $it") }
                if (parts.isNotEmpty()) return parts.joinToString(" • ")
            }
            return (details as? JsonPrimitive)?.contentOrNull ?: "لا توجد تفاصيل إضافية"
        }

    val actionLabelArabic: String
        get() = when (action.uppercase()) {
            "DELETE_TEACHER" -> "حذف حساب مدرس"
            "DELETE_TEACHER_INITIATED" -> "بدء حذف حساب مدرس"
            "APPROVE_SUBSCRIPTION", "ADMIN_APPROVE_SUBSCRIPTION" -> "منح / تفعيل اشتراك"
            "RENEW_SUBSCRIPTION", "ADMIN_RENEW_SUBSCRIPTION" -> "تجديد اشتراك"
            "SUBSCRIPTION_UPGRADE", "SUBSCRIPTION_DOWNGRADE", "SUBSCRIPTION_CHANGE_PLAN" -> "تغيير / ترقية باقة"
            "SUBSCRIPTION_GRANT_GRACE" -> "منح فترة سماح للاشتراك"
            "SUBSCRIPTION_CANCEL" -> "إلغاء اشتراك مدرس"
            "SUSPEND_TEACHER", "ADMIN_SUSPEND_TEACHER" -> "إيقاف حساب مدرس"
            "REACTIVATE_TEACHER", "ADMIN_REACTIVATE_TEACHER" -> "إعادة تفعيل مدرس"
            "ACTIVATE_TEACHER", "ADMIN_ACTIVATE_TEACHER" -> "اعتماد حساب مدرس"
            "REJECT_REQUEST", "ADMIN_REJECT_REQUEST" -> "رفض طلب مدرس"
            "REVIEW_PAYMENT_APPROVED", "APPROVE_PAYMENT_REQUEST" -> "اعتماد طلب دفع"
            "REVIEW_PAYMENT_REJECTED", "REJECT_PAYMENT_REQUEST" -> "رفض طلب دفع"
            "CREATE_PLAN", "UPDATE_PLAN", "TOGGLE_PLAN" -> "تحديث خطط الاشتراك"
            "CREATE_ADMIN_USER", "UPDATE_ADMIN_USER" -> "إدارة صلاحيات مشرف"
            "ADMIN_LOGIN" -> "تسجيل دخول مشرف"
            "UPDATE_SYSTEM_SETTING" -> "تعديل إعدادات النظام"
            "SEND_TEACHER_BROADCAST" -> "إرسال إشعار جماعي للمدرسين"
            "REPLY_SUPPORT_TICKET", "UPDATE_SUPPORT_TICKET", "CLOSE_SUPPORT_TICKET" -> "إدارة تذكرة دعم فني"
            "VIEW_STUDENT_PII" -> "كشف بيانات طالب حساسة"
            "ADMIN_ACCOUNT_STATUS_CHANGED" -> "تحديث حالة حساب مدار"
            "EXPORT_REPORT" -> "تصدير تقرير إداري"
            else -> action.ifBlank { "عملية إدارية" }
        }

    companion object {
        fun fromJsonObject(obj: JsonObject): AuditLog {
            val actionVal = obj["action"]?.jsonPrimitive?.contentOrNull
                ?: obj["operation_type"]?.jsonPrimitive?.contentOrNull
                ?: ""
            val detailsVal = obj["details"] ?: obj["operation_details"]
            return AuditLog(
                id = obj["id"]?.jsonPrimitive?.contentOrNull,
                admin_id = obj["admin_id"]?.jsonPrimitive?.contentOrNull,
                action = actionVal,
                target_teacher_id = obj["target_teacher_id"]?.jsonPrimitive?.contentOrNull,
                details = detailsVal,
                created_at = obj["created_at"]?.jsonPrimitive?.contentOrNull
            )
        }
    }
}
