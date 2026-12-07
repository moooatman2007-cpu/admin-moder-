package com.example

import com.example.data.AdminUser
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AdminUserEdgeCasesTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun rejects_missing_id() {
        val rawJson = """
            {
                "user_id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "email": "admin@example.com",
                "is_active": true
            }
        """.trimIndent()

        try {
            json.decodeFromString<AdminUser>(rawJson)
            fail("Expected SerializationException for missing id")
        } catch (e: SerializationException) {
            assertTrue(e.message?.contains("id") == true || e.message != null)
        }
    }

    @Test
    fun rejects_missing_is_active() {
        val rawJson = """
            {
                "id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "user_id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "email": "admin@example.com"
            }
        """.trimIndent()

        try {
            json.decodeFromString<AdminUser>(rawJson)
            fail("Expected SerializationException for missing is_active")
        } catch (e: SerializationException) {
            assertTrue(e.message != null)
        }
    }

    @Test
    fun handles_empty_or_inactive_admin_status() {
        val rawActive = """
            {
                "id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "user_id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "email": "admin@example.com",
                "is_active": true
            }
        """.trimIndent()

        val rawInactive = """
            {
                "id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "user_id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "email": "admin@example.com",
                "is_active": false
            }
        """.trimIndent()

        val activeAdmin = json.decodeFromString<AdminUser>(rawActive)
        val inactiveAdmin = json.decodeFromString<AdminUser>(rawInactive)

        assertTrue(activeAdmin.is_active)
        assertFalse(inactiveAdmin.is_active)
    }
}
