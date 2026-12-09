package com.example.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

enum class DashboardTimeFilter(val labelAr: String) {
    TODAY("اليوم"),
    WEEK("هذا الأسبوع"),
    MONTH("هذا الشهر"),
    YEAR("هذا العام"),
    ALL("الكل")
}

data class PlanRevenueSummary(
    val planName: String,
    val subscriberCount: Int,
    val approvedPaymentsCount: Int,
    val totalRevenue: Double
)

data class RecentPlatformActivity(
    val id: String,
    val title: String,
    val subtitle: String,
    val timestamp: String?,
    val category: String
)

data class ExtendedDashboardStats(
    val newTeachersToday: Int = 0,
    val newTeachersThisMonth: Int = 0,
    val incompleteRegistrationsCount: Int = 0,
    val freeSubscriptionsCount: Int = 0,
    val cancelledSubscriptionsCount: Int = 0,
    val revenueToday: Double = 0.0,
    val previousPeriodRevenue: Double = 0.0,
    val revenueByPlan: List<PlanRevenueSummary> = emptyList(),
    val recentRegistrations: List<RecentPlatformActivity> = emptyList(),
    val recentPayments: List<RecentPlatformActivity> = emptyList(),
    val recentAdminOperations: List<RecentPlatformActivity> = emptyList(),
    val lastUpdatedLabel: String = ""
)

data class TeacherStudentDistribution(
    val teacherId: String,
    val teacherName: String,
    val centerName: String?,
    val activeStudentsCount: Int,
    val deletedStudentsCount: Int,
    val planName: String?,
    val maxAllowedStudents: Int?
) {
    val isOverPlanLimit: Boolean
        get() = maxAllowedStudents != null && maxAllowedStudents > 0 && activeStudentsCount > maxAllowedStudents
}

data class StudentHealthDiagnostic(
    val id: String,
    val title: String,
    val details: String,
    val severity: String
)

data class StudentsOverview(
    val totalActiveStudents: Int = 0,
    val totalSoftDeletedStudents: Int = 0,
    val teachersWithOverLimitCount: Int = 0,
    val orphanedStudentsCount: Int = 0,
    val distributions: List<TeacherStudentDistribution> = emptyList(),
    val diagnostics: List<StudentHealthDiagnostic> = emptyList()
)

enum class NotificationEventType(val key: String, val labelAr: String, val defaultRoute: String) {
    NEW_TEACHER("new_teacher_registered", "تسجيل مدرس جديد", "teachers"),
    NEW_SUBSCRIPTION_REQUEST("teacher_subscription_request", "طلب اشتراك جديد", "payments"),
    NEW_PAYMENT_PROOF("payment_proof_uploaded", "إيصال دفع جديد", "payments"),
    TEACHER_ACCOUNT_APPROVED("teacher_account_approved", "اعتماد حساب مدرس", "teachers"),
    SUBSCRIPTION_EXPIRING("subscription_expiring", "اشتراك قريب من الانتهاء", "subscriptions"),
    SUBSCRIPTION_EXPIRED("subscription_expired", "اشتراك منتهي", "subscriptions"),
    SUPPORT_TICKET("new_support_ticket", "تذكرة دعم جديدة", "support"),
    CONNECTION_OR_SYSTEM_ALERT("system_alert", "تنبيه تقني أو اتصال", "system_health");

    companion object {
        fun fromKey(raw: String?): NotificationEventType {
            val clean = raw?.trim()?.lowercase() ?: return CONNECTION_OR_SYSTEM_ALERT
            return entries.firstOrNull { it.key == clean } ?: when {
                clean.contains("payment") || clean.contains("subscription_request") -> NEW_SUBSCRIPTION_REQUEST
                clean.contains("teacher_approved") -> TEACHER_ACCOUNT_APPROVED
                clean.contains("teacher") -> NEW_TEACHER
                clean.contains("expir") -> SUBSCRIPTION_EXPIRING
                clean.contains("support") || clean.contains("ticket") -> SUPPORT_TICKET
                else -> CONNECTION_OR_SYSTEM_ALERT
            }
        }
    }
}

data class AdminInboxNotification(
    val id: String,
    val eventType: NotificationEventType,
    val title: String,
    val body: String,
    val source: String,
    val targetRoute: String,
    val entityId: String? = null,
    val dedupeKey: String? = null,
    val isRead: Boolean = false,
    val createdAt: String? = null
) {
    companion object {
        fun fromJsonObject(obj: JsonObject): AdminInboxNotification {
            val typeStr = (obj["event_type"] as? JsonPrimitive)?.contentOrNull
            val evType = NotificationEventType.fromKey(typeStr)
            return AdminInboxNotification(
                id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: "",
                eventType = evType,
                title = (obj["title"] as? JsonPrimitive)?.contentOrNull ?: evType.labelAr,
                body = (obj["body"] as? JsonPrimitive)?.contentOrNull ?: "",
                source = (obj["source"] as? JsonPrimitive)?.contentOrNull ?: "النظام",
                targetRoute = (obj["target_route"] as? JsonPrimitive)?.contentOrNull ?: evType.defaultRoute,
                entityId = (obj["entity_id"] as? JsonPrimitive)?.contentOrNull,
                dedupeKey = (obj["dedupe_key"] as? JsonPrimitive)?.contentOrNull,
                isRead = (obj["is_read"] as? JsonPrimitive)?.booleanOrNull ?: false,
                createdAt = (obj["created_at"] as? JsonPrimitive)?.contentOrNull
            )
        }
    }
}

enum class BroadcastTargetScope(val key: String, val labelAr: String) {
    ALL("all", "جميع المدرسين"),
    TEACHER("teacher", "مدرس محدد"),
    PLAN("plan", "حسب الباقة"),
    STATUS("status", "حسب حالة الحساب/الاشتراك")
}

data class TeacherBroadcastResult(
    val success: Boolean,
    val broadcastId: String? = null,
    val expectedRecipients: Int = 0,
    val sentCount: Int = 0,
    val failedCount: Int = 0,
    val noTokenCount: Int = 0,
    val queuedCount: Int = 0,
    val status: String = "queued",
    val message: String? = null
)

data class TeacherBroadcastLogItem(
    val id: String,
    val targetScope: String,
    val title: String,
    val body: String,
    val expectedRecipients: Int,
    val sentCount: Int,
    val failedCount: Int = 0,
    val noTokenCount: Int = 0,
    val queuedCount: Int = 0,
    val status: String,
    val createdAt: String?
) {
    companion object {
        fun fromJsonObject(obj: JsonObject): TeacherBroadcastLogItem {
            return TeacherBroadcastLogItem(
                id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: "",
                targetScope = (obj["target_scope"] as? JsonPrimitive)?.contentOrNull ?: "all",
                title = (obj["title"] as? JsonPrimitive)?.contentOrNull ?: "",
                body = (obj["body"] as? JsonPrimitive)?.contentOrNull ?: "",
                expectedRecipients = (obj["expected_recipients"] as? JsonPrimitive)?.intOrNull ?: 0,
                sentCount = (obj["sent_count"] as? JsonPrimitive)?.intOrNull ?: 0,
                failedCount = (obj["failed_count"] as? JsonPrimitive)?.intOrNull ?: 0,
                noTokenCount = (obj["no_token_count"] as? JsonPrimitive)?.intOrNull ?: 0,
                queuedCount = (obj["queued_count"] as? JsonPrimitive)?.intOrNull ?: 0,
                status = (obj["status"] as? JsonPrimitive)?.contentOrNull ?: "queued",
                createdAt = (obj["created_at"] as? JsonPrimitive)?.contentOrNull
            )
        }
    }
}

enum class SupportTicketStatus(val key: String, val labelAr: String) {
    NEW("new", "جديد"),
    IN_PROGRESS("in_progress", "قيد المراجعة"),
    NEEDS_INFO("needs_info", "يحتاج معلومات"),
    RESOLVED("resolved", "تم الحل"),
    CLOSED("closed", "مغلق");

    companion object {
        fun fromRaw(raw: String?): SupportTicketStatus {
            val clean = raw?.trim()?.lowercase()
            return entries.firstOrNull { it.key == clean } ?: NEW
        }
    }
}

data class SupportTicket(
    val id: String,
    val ticketNumber: String,
    val teacherId: String? = null,
    val teacherName: String? = null,
    val issueType: String = "general",
    val subject: String = "",
    val description: String = "",
    val status: SupportTicketStatus = SupportTicketStatus.NEW,
    val priority: String = "normal",
    val assignedAdminId: String? = null,
    val assignedAdminName: String? = null,
    val attachmentUrl: String? = null,
    val closeReason: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null
) {
    val safeAttachmentUrl: String?
        get() = attachmentUrl?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) }

    companion object {
        fun fromJsonObject(obj: JsonObject): SupportTicket {
            return SupportTicket(
                id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: "",
                ticketNumber = (obj["ticket_number"] as? JsonPrimitive)?.contentOrNull ?: "TKT",
                teacherId = (obj["teacher_id"] as? JsonPrimitive)?.contentOrNull,
                teacherName = (obj["teacher_name"] as? JsonPrimitive)?.contentOrNull,
                issueType = (obj["issue_type"] as? JsonPrimitive)?.contentOrNull ?: "عام",
                subject = (obj["subject"] as? JsonPrimitive)?.contentOrNull ?: "تذكرة دعم",
                description = (obj["description"] as? JsonPrimitive)?.contentOrNull ?: "",
                status = SupportTicketStatus.fromRaw((obj["status"] as? JsonPrimitive)?.contentOrNull),
                priority = (obj["priority"] as? JsonPrimitive)?.contentOrNull ?: "normal",
                assignedAdminId = (obj["assigned_admin_id"] as? JsonPrimitive)?.contentOrNull,
                assignedAdminName = (obj["assigned_admin_name"] as? JsonPrimitive)?.contentOrNull,
                attachmentUrl = (obj["attachment_url"] as? JsonPrimitive)?.contentOrNull,
                closeReason = (obj["close_reason"] as? JsonPrimitive)?.contentOrNull,
                createdAt = (obj["created_at"] as? JsonPrimitive)?.contentOrNull,
                updatedAt = (obj["updated_at"] as? JsonPrimitive)?.contentOrNull
            )
        }
    }
}

data class SupportTicketReply(
    val id: String,
    val ticketId: String,
    val senderType: String,
    val senderName: String,
    val message: String,
    val attachmentUrl: String? = null,
    val createdAt: String? = null
) {
    companion object {
        fun fromJsonObject(obj: JsonObject): SupportTicketReply {
            return SupportTicketReply(
                id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: "",
                ticketId = (obj["ticket_id"] as? JsonPrimitive)?.contentOrNull ?: "",
                senderType = (obj["sender_type"] as? JsonPrimitive)?.contentOrNull ?: "admin",
                senderName = (obj["sender_name"] as? JsonPrimitive)?.contentOrNull ?: "الدعم الفني",
                message = (obj["message"] as? JsonPrimitive)?.contentOrNull ?: "",
                attachmentUrl = (obj["attachment_url"] as? JsonPrimitive)?.contentOrNull,
                createdAt = (obj["created_at"] as? JsonPrimitive)?.contentOrNull
            )
        }
    }
}

data class SystemSettingItem(
    val key: String,
    val category: String,
    val value: JsonElement = JsonNull,
    val description: String? = null,
    val updatedAt: String? = null
) {
    fun asBoolean(field: String, default: Boolean = false): Boolean {
        val obj = value as? JsonObject ?: return (value as? JsonPrimitive)?.booleanOrNull ?: default
        return (obj[field] as? JsonPrimitive)?.booleanOrNull ?: default
    }

    fun asInt(field: String, default: Int = 0): Int {
        val obj = value as? JsonObject ?: return (value as? JsonPrimitive)?.intOrNull ?: default
        return (obj[field] as? JsonPrimitive)?.intOrNull ?: default
    }

    fun asString(field: String, default: String = ""): String {
        val obj = value as? JsonObject ?: return (value as? JsonPrimitive)?.contentOrNull ?: default
        return (obj[field] as? JsonPrimitive)?.contentOrNull ?: default
    }

    companion object {
        fun fromJsonObject(obj: JsonObject): SystemSettingItem {
            return SystemSettingItem(
                key = (obj["key"] as? JsonPrimitive)?.contentOrNull ?: "",
                category = (obj["category"] as? JsonPrimitive)?.contentOrNull ?: "general",
                value = obj["value"] ?: JsonNull,
                description = (obj["description"] as? JsonPrimitive)?.contentOrNull,
                updatedAt = (obj["updated_at"] as? JsonPrimitive)?.contentOrNull
            )
        }
    }
}

data class ConnectionErrorRecord(
    val id: String,
    val source: String,
    val message: String,
    val timestampLabel: String
)

data class SystemHealthSnapshot(
    val isSupabaseReachable: Boolean = false,
    val latencyMs: Long? = null,
    val serverCheckStatus: String = "غير مفحوص",
    val backendTablesStatus: Map<String, Boolean> = emptyMap(),
    val missingBackendCapabilities: List<String> = emptyList(),
    val fcmTokenRegistered: Boolean = false,
    val lastSyncLabel: String = "غير متاح",
    val appVersion: String = "1.0",
    val connectionErrors: List<ConnectionErrorRecord> = emptyList()
)

enum class ReportCategory(val key: String, val titleAr: String, val isFinancial: Boolean) {
    REVENUE("revenue", "تقرير الإيرادات", true),
    MONTHLY_SUBSCRIPTIONS("monthly_subs", "تقرير الاشتراكات الشهرية", true),
    ANNUAL_SUBSCRIPTIONS("annual_subs", "تقرير الاشتراكات السنوية", true),
    TRIAL_CONVERSIONS("trial_conversions", "تقرير التجارب وتحويلها لمدفوعة", false),
    EXPIRING_AND_EXPIRED("expiring_expired", "تقرير الاشتراكات المنتهية والقريبة من الانتهاء", false),
    APPROVED_PAYMENTS("approved_payments", "تقرير المدفوعات المعتمدة", true),
    REJECTED_PAYMENTS("rejected_payments", "تقرير المدفوعات المرفوضة", true),
    ACTIVE_VS_SUSPENDED("active_vs_suspended", "تقرير المدرسين النشطين مقابل الموقوفين", false),
    TEACHER_GROWTH("teacher_growth", "تقرير نمو المدرسين", false),
    STUDENT_GROWTH("student_growth", "تقرير نمو الطلاب", false),
    MOST_SUBSCRIBED_PLANS("popular_plans", "تقرير الباقات الأكثر اشتراكاً", true)
}

enum class ReportTimeRange(val labelAr: String) {
    TODAY("اليوم"),
    WEEK("أسبوع"),
    MONTH("شهر"),
    YEAR("سنة"),
    ALL("الكل")
}

data class GeneratedReportTable(
    val category: ReportCategory,
    val range: ReportTimeRange,
    val headers: List<String>,
    val rows: List<List<String>>,
    val summaryMetrics: List<Pair<String, String>>,
    val generatedAtLabel: String
)
