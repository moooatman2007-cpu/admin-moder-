package com.example.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

data class TeacherDeletionDependency(
    val schema: String,
    val table: String,
    val constraint: String,
    val count: Long
) {
    val displayName: String
        get() = when (table) {
            "students" -> "طلاب المدرس"
            "organizations" -> "مؤسسات المدرس"
            "groups" -> "مجموعات"
            "attendance", "attendance_sessions" -> "سجلات الحضور"
            "exams", "assessments", "assessment_attempts" -> "الاختبارات والتقييمات"
            "homework", "homework_assignments", "homework_submissions" -> "الواجبات"
            "recitations", "recitation_attempts" -> "التسميع"
            "subscription_receipts", "subscription_payment_requests", "teacher_subscriptions" -> "السجلات المالية والاشتراكات"
            "support_tickets", "support_ticket_replies" -> "تذاكر الدعم"
            else -> table
        }

    companion object {
        fun fromJsonObject(obj: JsonObject): TeacherDeletionDependency {
            fun text(key: String) = (obj[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val count = text("count").toLongOrNull() ?: 0L
            return TeacherDeletionDependency(
                schema = text("schema"),
                table = text("table"),
                constraint = text("constraint"),
                count = count
            )
        }
    }
}

data class TeacherDeletionPreview(
    val teacherId: String,
    val teacherName: String,
    val email: String?,
    val accountStatus: String?,
    val subscriptionStatus: String?,
    val canDelete: Boolean,
    val dependencyTableCount: Int,
    val totalLinkedRows: Long,
    val dependencies: List<TeacherDeletionDependency>,
    val eligibilityReasons: List<String>,
    val policy: String?
) {
    companion object {
        fun fromJsonObject(root: JsonObject): TeacherDeletionPreview {
            val teacher = root["teacher"] as? JsonObject
                ?: throw IllegalArgumentException("بيانات معاينة الحذف غير مكتملة.")
            fun text(obj: JsonObject, key: String) =
                (obj[key] as? JsonPrimitive)?.contentOrNull
            val rows = (root["dependencies"] as? JsonArray)
                ?.mapNotNull { it as? JsonObject }
                ?.map(TeacherDeletionDependency::fromJsonObject)
                .orEmpty()
            val reasons = (root["eligibility_reasons"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
                .orEmpty()
            return TeacherDeletionPreview(
                teacherId = text(teacher, "id").orEmpty(),
                teacherName = text(teacher, "full_name").orEmpty(),
                email = text(teacher, "email"),
                accountStatus = text(teacher, "account_status"),
                subscriptionStatus = text(teacher, "subscription_status"),
                canDelete = (root["can_delete"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                dependencyTableCount = (root["dependency_table_count"] as? JsonPrimitive)?.intOrNull ?: rows.size,
                totalLinkedRows = (root["total_linked_rows"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: rows.sumOf { it.count },
                dependencies = rows,
                eligibilityReasons = reasons,
                policy = text(root, "policy")
            )
        }
    }
}
