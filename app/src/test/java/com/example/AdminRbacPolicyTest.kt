package com.example

import com.example.data.AdminPermission
import com.example.data.AdminRole
import com.example.data.AdminRbacPolicy
import com.example.data.AdminUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminRbacPolicyTest {

    @Test
    fun missingAndUnknownRolesFailClosedToViewer() {
        assertEquals(AdminRole.VIEWER_AUDITOR, AdminRole.fromRaw(null))
        assertEquals(AdminRole.VIEWER_AUDITOR, AdminRole.fromRaw(""))
        assertEquals(AdminRole.VIEWER_AUDITOR, AdminRole.fromRaw("   "))
        assertEquals(AdminRole.VIEWER_AUDITOR, AdminRole.fromRaw("unrecognized_role"))
    }

    @Test
    fun legacySuperAdminAliasesRemainRecognized() {
        assertEquals(AdminRole.SUPER_ADMIN, AdminRole.fromRaw("super_admin"))
        assertEquals(AdminRole.SUPER_ADMIN, AdminRole.fromRaw("owner"))
        assertEquals(AdminRole.SUPER_ADMIN, AdminRole.fromRaw("admin"))
        assertEquals(AdminRole.SUPER_ADMIN, AdminRole.fromRaw("platform_admin"))
    }

    @Test
    fun viewerCannotDeleteTeachersButSuperAdminCan() {
        val viewer = AdminRbacPolicy.resolvePrincipal(
            AdminUser(
                id = "admin-row-viewer",
                user_id = "user-viewer",
                email = "viewer@example.com",
                is_active = true,
                role = "viewer_auditor"
            )
        )
        val superAdmin = AdminRbacPolicy.resolvePrincipal(
            AdminUser(
                id = "admin-row-owner",
                user_id = "user-owner",
                email = "owner@example.com",
                is_active = true,
                role = "super_admin"
            )
        )

        assertFalse(viewer.has(AdminPermission.TEACHERS_DELETE))
        assertTrue(superAdmin.has(AdminPermission.TEACHERS_DELETE))
    }

    @Test
    fun inactiveSuperAdminHasNoPermissions() {
        val inactive = AdminRbacPolicy.resolvePrincipal(
            AdminUser(
                id = "admin-row-inactive",
                user_id = "user-inactive",
                email = "inactive@example.com",
                is_active = false,
                role = "super_admin"
            )
        )

        assertFalse(inactive.has(AdminPermission.DASHBOARD_VIEW))
        assertFalse(inactive.has(AdminPermission.TEACHERS_DELETE))
    }

    @Test
    fun customPermissionsAreAdditiveButDoNotElevateUnknownRoles() {
        val principal = AdminRbacPolicy.resolvePrincipal(
            AdminUser(
                id = "admin-row-custom",
                user_id = "user-custom",
                email = "custom@example.com",
                is_active = true,
                role = "unexpected",
                permissions = listOf("teachers_read")
            )
        )

        assertEquals(AdminRole.VIEWER_AUDITOR, principal.role)
        assertTrue(principal.has(AdminPermission.TEACHERS_READ))
        assertFalse(principal.has(AdminPermission.TEACHERS_DELETE))
    }
}
