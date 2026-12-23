package com.example

import com.example.data.MadarAccount
import com.example.data.MadarAccountType
import com.example.data.MadarAccountDetails
import com.example.data.TeacherDeletionPreview
import com.example.data.MadarAccountsResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MadarAccountModelTest {
    @Test
    fun parses_all_four_platform_account_types_and_summary_counts() {
        val result = MadarAccountsResult.fromJsonObject(
            Json.parseToJsonElement(
                """
                {
                  "accounts": [
                    {"account_type":"teacher","account_id":"teacher-1","full_name":"مدرس","status":"approved"},
                    {"account_type":"student","account_id":"student-1","full_name":"طالب","status":"active","related_count":2},
                    {"account_type":"parent","account_id":"parent-1","full_name":"ولي أمر","status":"suspended"},
                    {"account_type":"secretary","account_id":"secretary-1","full_name":"سكرتارية","status":"revoked"}
                  ],
                  "summary": {
                    "all_count":4,"teachers_count":1,"students_count":1,
                    "parents_count":1,"secretaries_count":1,"inactive_count":2,"pending_count":0
                  },
                  "filtered_count":4
                }
                """.trimIndent()
            ).jsonObject
        )
        assertEquals(4, result.accounts.size)
        assertEquals(setOf("teacher","student","parent","secretary"), result.accounts.map { it.type.key }.toSet())
        assertEquals(1, result.summary.teachersCount)
        assertEquals(1, result.summary.parentsCount)
        assertEquals(4, result.filteredCount)
        assertEquals(2, result.accounts.first { it.type == MadarAccountType.STUDENT }.relatedCount)
    }

    @Test
    fun maps_account_disable_targets_without_hard_deleting_identities() {
        val parent = account("parent","active")
        val student = account("student","active")
        val secretary = account("secretary","active")
        val teacher = account("teacher","approved")
        assertEquals("suspended", parent.nextAdministrativeStatus)
        assertEquals("archived", student.nextAdministrativeStatus)
        assertEquals("active", secretary.nextAdministrativeStatus)
        assertEquals("إدارة ارتباطات المدرسين", secretary.actionLabel)
        assertEquals("approved", teacher.nextAdministrativeStatus)
        assertTrue(parent.canBeManagedHere)
        assertFalse(teacher.canBeManagedHere)
        assertEquals("active", account("student","archived").nextAdministrativeStatus)
    }


    @Test
    fun parses_parent_and_student_relationship_details_from_rpc_payload() {
        val parent = MadarAccountDetails.fromJsonObject(
            Json.parseToJsonElement(
                """
                {
                  "account": {"id":"parent-1","account_type":"parent","full_name":"ولي أمر","status":"active"},
                  "summary": {"children_count":2,"active_children_count":1,"linked_teachers_count":3},
                  "relationships": [
                    {"kind":"student","id":"student-1","full_name":"طالب","status":"active","detail":"father","secondary":"مدرس أول، مدرس ثان"}
                  ]
                }
                """.trimIndent()
            ).jsonObject
        )
        assertEquals("parent-1", parent.id)
        assertEquals(2, parent.summary["children_count"])
        assertEquals(1, parent.relationships.size)
        assertEquals("student", parent.relationships.single().kind)
        assertEquals("مدرس أول، مدرس ثان", parent.relationships.single().secondary)

        val student = MadarAccountDetails.fromJsonObject(
            Json.parseToJsonElement(
                """
                {
                  "account": {"id":"student-1","account_type":"student","full_name":"طالب","status":"active"},
                  "summary": {"parents_count":1,"teachers_count":2},
                  "relationships": [
                    {"kind":"parent","id":"parent-1","full_name":"ولي أمر","status":"active","detail":"father","secondary":"ولي الأمر الأساسي"},
                    {"kind":"teacher","id":"teacher-1","full_name":"مدرس","status":"active","detail":"ST-10"}
                  ]
                }
                """.trimIndent()
            ).jsonObject
        )
        assertEquals(MadarAccountType.STUDENT, student.accountType)
        assertEquals(1, student.summary["parents_count"])
        assertEquals(2, student.summary["teachers_count"])
        assertEquals(listOf("parent", "teacher"), student.relationships.map { it.kind })
    }

    @Test
    fun parses_secretary_teacher_relationships_and_scoped_status_labels() {
        val details = MadarAccountDetails.fromJsonObject(
            Json.parseToJsonElement(
                """
                {
                  "account": {"id":"secretary-1","account_type":"secretary","full_name":"سكرتير","status":"active"},
                  "summary": {"teachers_count":2,"active_links_count":1},
                  "relationships": [
                    {"kind":"teacher","id":"teacher-1","full_name":"مدرس نشط","status":"active","detail":"ارتباط خاص بهذا المدرس","secondary":"صلاحيات مخصصة لهذا المدرس"},
                    {"kind":"teacher","id":"teacher-2","full_name":"مدرس موقوف","status":"revoked","detail":"ارتباط خاص بهذا المدرس"}
                  ]
                }
                """.trimIndent()
            ).jsonObject
        )
        assertEquals(MadarAccountType.SECRETARY, details.accountType)
        assertEquals(2, details.summary["teachers_count"])
        assertEquals(1, details.summary["active_links_count"])
        assertEquals("teacher-1", details.relationships.first().id)
        assertEquals("نشط", details.relationships.first().statusLabel)
        assertEquals("ملغي", details.relationships.last().statusLabel)
        assertEquals(2, details.relationships.size)
    }

    @Test
    fun labels_pending_accounts_as_activation_not_reactivation() {
        assertEquals("تفعيل الحساب", account("parent", "pending").actionLabel)
        assertEquals("إيقاف الحساب", account("student", "active").actionLabel)
        assertEquals("إعادة التفعيل", account("student", "archived").actionLabel)
    }

    @Test
    fun parses_teacher_deletion_preview_and_blocks_when_dependencies_exist() {
        val preview = TeacherDeletionPreview.fromJsonObject(
            Json.parseToJsonElement(
                """
                {
                  "teacher": {"id":"teacher-1","full_name":"مدرس","account_status":"active"},
                  "can_delete": false,
                  "dependency_table_count": 2,
                  "total_linked_rows": 7,
                  "dependencies": [
                    {"schema":"public","table":"students","constraint":"students_teacher_id_fkey","count":5},
                    {"schema":"public","table":"subscription_receipts","constraint":"receipts_teacher_id_fkey","count":2}
                  ],
                  "eligibility_reasons": ["حالة الحساب غير مؤهلة", "توجد سجلات مرتبطة"],
                  "policy":"الحذف يحتاج إلى عدم وجود سجلات مرتبطة"
                }
                """.trimIndent()
            ).jsonObject
        )
        assertEquals("teacher-1", preview.teacherId)
        assertFalse(preview.canDelete)
        assertEquals(2, preview.dependencyTableCount)
        assertEquals(7L, preview.totalLinkedRows)
        assertEquals(2, preview.eligibilityReasons.size)
        assertEquals("حالة الحساب غير مؤهلة", preview.eligibilityReasons.first())
        assertEquals(listOf("طلاب المدرس", "السجلات المالية والاشتراكات"), preview.dependencies.map { it.displayName })
    }

    @Test
    fun allows_delete_preview_only_when_dependency_scan_is_empty() {
        val preview = TeacherDeletionPreview.fromJsonObject(
            Json.parseToJsonElement(
                """
                {
                  "teacher": {"id":"teacher-2","full_name":"مدرس"},
                  "can_delete": true,
                  "dependency_table_count": 0,
                  "total_linked_rows": 0,
                  "dependencies": []
                }
                """.trimIndent()
            ).jsonObject
        )
        assertTrue(preview.canDelete)
        assertEquals(0, preview.totalLinkedRows)
        assertTrue(preview.dependencies.isEmpty())
    }

    private fun account(type: String,status: String): MadarAccount =
        MadarAccount("id-1",MadarAccountType.fromKey(type),"اسم",null,null,status,null)
}
