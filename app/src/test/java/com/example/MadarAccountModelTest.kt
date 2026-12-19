package com.example

import com.example.data.MadarAccount
import com.example.data.MadarAccountType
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
        assertEquals("revoked", secretary.nextAdministrativeStatus)
        assertEquals("approved", teacher.nextAdministrativeStatus)
        assertTrue(parent.canBeManagedHere)
        assertFalse(teacher.canBeManagedHere)
        assertEquals("active", account("student","archived").nextAdministrativeStatus)
    }

    private fun account(type: String,status: String): MadarAccount =
        MadarAccount("id-1",MadarAccountType.fromKey(type),"اسم",null,null,status,null)
}
