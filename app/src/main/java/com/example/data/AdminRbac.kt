package com.example.data

enum class AdminRole(
    val key: String,
    val labelAr: String,
    val descriptionAr: String
) {
    SUPER_ADMIN(
        key = "super_admin",
        labelAr = "مدير عام (Super Admin)",
        descriptionAr = "كامل الصلاحيات وإدارة المشرفين وإعدادات النظام الحساسة"
    ),
    OPERATIONS_ADMIN(
        key = "operations_admin",
        labelAr = "مشرف تشغيل (Operations)",
        descriptionAr = "إدارة المدرسين والطلاب والاشتراكات والتذاكر والتنبيهات"
    ),
    FINANCE_ADMIN(
        key = "finance_admin",
        labelAr = "مشرف مالي (Finance)",
        descriptionAr = "مراجعة طلبات الدفع والخطط والإيرادات والتقارير المالية"
    ),
    SUPPORT_ADMIN(
        key = "support_admin",
        labelAr = "مشرف دعم فني (Support)",
        descriptionAr = "إدارة تذاكر الدعم والردود ومراجعة بيانات المدرسين والطلاب للقراءة"
    ),
    VIEWER_AUDITOR(
        key = "viewer_auditor",
        labelAr = "مراقب / مدقق (Viewer)",
        descriptionAr = "صلاحية قراءة فقط للمؤشرات والسجلات والتقارير دون أي تعديل"
    );

    companion object {
        fun fromRaw(rawRole: String?): AdminRole {
            return when (rawRole?.trim()?.lowercase()) {
                "super_admin", "owner", "admin", "platform_admin", "", null -> SUPER_ADMIN
                "operations_admin", "operations", "ops" -> OPERATIONS_ADMIN
                "finance_admin", "finance", "accounting" -> FINANCE_ADMIN
                "support_admin", "support" -> SUPPORT_ADMIN
                "viewer_auditor", "viewer", "auditor", "readonly" -> VIEWER_AUDITOR
                else -> VIEWER_AUDITOR
            }
        }
    }
}

enum class AdminPermission(
    val key: String,
    val labelAr: String
) {
    DASHBOARD_VIEW("dashboard_view", "عرض لوحة القيادة"),
    TEACHERS_READ("teachers_read", "عرض المدرسين"),
    TEACHERS_WRITE("teachers_write", "تعديل وإيقاف وتفعيل المدرسين"),
    TEACHERS_DELETE("teachers_delete", "حذف حسابات المدرسين"),
    STUDENTS_READ("students_read", "عرض إحصائيات الطلاب"),
    STUDENTS_PII_READ("students_pii_read", "كشف البيانات التفصيلية للطلاب"),
    SUBSCRIPTIONS_READ("subscriptions_read", "عرض الاشتراكات"),
    SUBSCRIPTIONS_WRITE("subscriptions_write", "منح وتجديد وترقية وإلغاء الاشتراكات"),
    PLANS_READ("plans_read", "عرض الباقات"),
    PLANS_WRITE("plans_write", "إنشاء وتعديل وتعطيل الباقات"),
    PAYMENTS_READ("payments_read", "عرض طلبات الدفع"),
    PAYMENTS_REVIEW("payments_review", "اعتماد أو رفض طلبات الدفع"),
    REVENUE_READ("revenue_read", "عرض الإيرادات المالية"),
    NOTIFICATIONS_READ("notifications_read", "عرض مركز الإشعارات"),
    NOTIFICATIONS_SEND("notifications_send", "إرسال إشعارات للمدرسين"),
    SUPPORT_READ("support_read", "عرض تذاكر الدعم الفني"),
    SUPPORT_WRITE("support_write", "الرد على التذاكر وتحديث حالتها"),
    REPORTS_VIEW("reports_view", "عرض التقارير والتحليلات"),
    REPORTS_EXPORT("reports_export", "تصدير التقارير (CSV / PDF)"),
    AUDIT_READ("audit_read", "عرض سجل التدقيق"),
    ADMINS_MANAGE("admins_manage", "إدارة المشرفين والصلاحيات"),
    SETTINGS_MANAGE("settings_manage", "تعديل إعدادات النظام الحساسة"),
    SYSTEM_HEALTH_READ("system_health_read", "مراقبة حالة النظام والاتصال"),
    SYSTEM_ACCOUNTS_READ("system_accounts_read", "عرض حسابات مدار الأربعة"),
    SYSTEM_ACCOUNTS_WRITE("system_accounts_write", "إيقاف وإعادة تفعيل حسابات الأسرة والسكرتارية");

    companion object {
        fun fromKey(rawKey: String?): AdminPermission? {
            val clean = rawKey?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.key == clean }
        }
    }
}

data class AdminPrincipal(
    val userId: String = "",
    val email: String = "",
    val fullName: String? = null,
    val role: AdminRole = AdminRole.VIEWER_AUDITOR,
    val permissions: Set<AdminPermission> = emptySet(),
    val isActive: Boolean = false
) {
    fun has(permission: AdminPermission): Boolean {
        if (!isActive) return false
        return role == AdminRole.SUPER_ADMIN || permission in permissions
    }

    fun hasAny(vararg perms: AdminPermission): Boolean = perms.any { has(it) }
}

data class AdminMutationValidation(
    val allowed: Boolean,
    val reason: String? = null
)

object AdminRbacPolicy {
    fun defaultPermissionsForRole(role: AdminRole): Set<AdminPermission> {
        return when (role) {
            AdminRole.SUPER_ADMIN -> AdminPermission.entries.toSet()
            AdminRole.OPERATIONS_ADMIN -> setOf(
                AdminPermission.DASHBOARD_VIEW,
                AdminPermission.TEACHERS_READ,
                AdminPermission.TEACHERS_WRITE,
                AdminPermission.STUDENTS_READ,
                AdminPermission.SUBSCRIPTIONS_READ,
                AdminPermission.SUBSCRIPTIONS_WRITE,
                AdminPermission.PLANS_READ,
                AdminPermission.NOTIFICATIONS_READ,
                AdminPermission.NOTIFICATIONS_SEND,
                AdminPermission.SUPPORT_READ,
                AdminPermission.SUPPORT_WRITE,
                AdminPermission.REPORTS_VIEW,
                AdminPermission.REPORTS_EXPORT,
                AdminPermission.AUDIT_READ,
                AdminPermission.SYSTEM_HEALTH_READ
            )
            AdminRole.FINANCE_ADMIN -> setOf(
                AdminPermission.DASHBOARD_VIEW,
                AdminPermission.REVENUE_READ,
                AdminPermission.PAYMENTS_READ,
                AdminPermission.PAYMENTS_REVIEW,
                AdminPermission.PLANS_READ,
                AdminPermission.PLANS_WRITE,
                AdminPermission.SUBSCRIPTIONS_READ,
                AdminPermission.TEACHERS_READ,
                AdminPermission.NOTIFICATIONS_READ,
                AdminPermission.REPORTS_VIEW,
                AdminPermission.REPORTS_EXPORT,
                AdminPermission.AUDIT_READ,
                AdminPermission.SYSTEM_HEALTH_READ
            )
            AdminRole.SUPPORT_ADMIN -> setOf(
                AdminPermission.DASHBOARD_VIEW,
                AdminPermission.TEACHERS_READ,
                AdminPermission.STUDENTS_READ,
                AdminPermission.SUBSCRIPTIONS_READ,
                AdminPermission.SUPPORT_READ,
                AdminPermission.SUPPORT_WRITE,
                AdminPermission.NOTIFICATIONS_READ,
                AdminPermission.NOTIFICATIONS_SEND,
                AdminPermission.AUDIT_READ,
                AdminPermission.SYSTEM_HEALTH_READ
            )
            AdminRole.VIEWER_AUDITOR -> setOf(
                AdminPermission.DASHBOARD_VIEW,
                AdminPermission.REVENUE_READ,
                AdminPermission.TEACHERS_READ,
                AdminPermission.STUDENTS_READ,
                AdminPermission.SUBSCRIPTIONS_READ,
                AdminPermission.PLANS_READ,
                AdminPermission.PAYMENTS_READ,
                AdminPermission.NOTIFICATIONS_READ,
                AdminPermission.SUPPORT_READ,
                AdminPermission.REPORTS_VIEW,
                AdminPermission.AUDIT_READ,
                AdminPermission.SYSTEM_HEALTH_READ
            )
        }
    }

    fun resolvePrincipal(adminUser: AdminUser?): AdminPrincipal {
        if (adminUser == null) return AdminPrincipal()
        val role = AdminRole.fromRaw(adminUser.role)
        val defaults = defaultPermissionsForRole(role)
        val overrides = adminUser.permissions
            .orEmpty()
            .mapNotNull { AdminPermission.fromKey(it) }
            .toSet()
        return AdminPrincipal(
            userId = adminUser.user_id,
            email = adminUser.email,
            fullName = adminUser.full_name,
            role = role,
            permissions = defaults + overrides,
            isActive = adminUser.is_active
        )
    }

    fun validateAdminMutation(
        actor: AdminPrincipal,
        targetAdmin: AdminUser?,
        newRole: AdminRole,
        newIsActive: Boolean,
        allAdmins: List<AdminUser>
    ): AdminMutationValidation {
        if (!actor.isActive || actor.role != AdminRole.SUPER_ADMIN) {
            return AdminMutationValidation(false, "فقط المدير العام (Super Admin) يملك صلاحية إدارة حسابات المشرفين.")
        }
        if (targetAdmin != null) {
            if (targetAdmin.user_id == actor.userId && !newIsActive) {
                return AdminMutationValidation(false, "لا يمكن تعطيل حسابك النشط بنفسك.")
            }
            if (targetAdmin.user_id == actor.userId && newRole != AdminRole.SUPER_ADMIN) {
                return AdminMutationValidation(false, "لا يمكن تخفيض رتبة حسابك الحالي كمدير عام.")
            }
            val wasSuperAdmin = targetAdmin.is_active && AdminRole.fromRaw(targetAdmin.role) == AdminRole.SUPER_ADMIN
            val losesSuperAdmin = !newIsActive || newRole != AdminRole.SUPER_ADMIN
            if (wasSuperAdmin && losesSuperAdmin) {
                val otherActiveSupers = allAdmins.count {
                    it.user_id != targetAdmin.user_id &&
                        it.is_active &&
                        AdminRole.fromRaw(it.role) == AdminRole.SUPER_ADMIN
                }
                if (otherActiveSupers == 0) {
                    return AdminMutationValidation(false, "لا يمكن تعطيل أو تخفيض آخر مدير عام نشط في المنصة.")
                }
            }
        }
        return AdminMutationValidation(true)
    }
}
