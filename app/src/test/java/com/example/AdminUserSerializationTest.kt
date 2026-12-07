package com.example

import com.example.data.AdminUser
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AdminUserSerializationTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun serialize_and_deserialize_validAdminUserWithUUID() {
        val rawJson = """
            {
                "id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "user_id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "email": "admin@example.com",
                "full_name": "المدير العام",
                "is_active": true
            }
        """.trimIndent()

        val admin = json.decodeFromString<AdminUser>(rawJson)

        assertEquals("2395febb-2a1c-42f7-8ce4-355153262eb5", admin.id)
        assertEquals("2395febb-2a1c-42f7-8ce4-355153262eb5", admin.user_id)
        assertEquals("admin@example.com", admin.email)
        assertEquals("المدير العام", admin.full_name)
        assertTrue(admin.is_active)
    }

    @Test
    fun deserialize_adminUser_withNullFullName() {
        val rawJson = """
            {
                "id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "user_id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                "email": "admin@example.com",
                "is_active": false
            }
        """.trimIndent()

        val admin = json.decodeFromString<AdminUser>(rawJson)

        assertEquals("2395febb-2a1c-42f7-8ce4-355153262eb5", admin.id)
        assertNull(admin.full_name)
        assertFalse(admin.is_active)
    }

    @Test
    fun deserialize_fromPostgrestListResponse() {
        val rawJsonList = """
            [
                {
                    "id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                    "user_id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                    "email": "admin@example.com",
                    "full_name": "المدير",
                    "is_active": true
                }
            ]
        """.trimIndent()

        val admins = json.decodeFromString<List<AdminUser>>(rawJsonList)

        assertEquals(1, admins.size)
        assertEquals("2395febb-2a1c-42f7-8ce4-355153262eb5", admins[0].id)
        assertTrue(admins[0].is_active)
    }
}
