package com.example

import com.example.data.Student
import com.example.data.Teacher
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class TeacherAndStudentSerializationTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Test
    fun serialize_and_deserialize_teacherWithUUID() {
        val rawJson = """
            [
                {
                    "id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                    "full_name": "أحمد محمود",
                    "phone_number": "01012345678",
                    "email": "teacher@example.com",
                    "subject": "رياضيات",
                    "center_name": "سنتر النجاح",
                    "educational_stage": "ثانوية عامة",
                    "account_status": "approved",
                    "subscription_status": "active",
                    "subscription_start_date": "2026-01-01",
                    "subscription_end_date": "2026-12-31",
                    "created_at": "2026-01-01T00:00:00Z"
                }
            ]
        """.trimIndent()

        val teachers = json.decodeFromString<List<Teacher>>(rawJson)
        assertEquals(1, teachers.size)
        assertEquals("2395febb-2a1c-42f7-8ce4-355153262eb5", teachers[0].id)
        assertEquals("أحمد محمود", teachers[0].full_name)
    }

    @Test
    fun serialize_and_deserialize_studentWithUUID() {
        val rawJson = """
            [
                {
                    "id": "9995febb-2a1c-42f7-8ce4-355153262e00",
                    "teacher_id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                    "full_name": "طالب مجتهد",
                    "deleted_at": null
                }
            ]
        """.trimIndent()

        val students = json.decodeFromString<List<Student>>(rawJson)
        assertEquals(1, students.size)
        assertEquals("9995febb-2a1c-42f7-8ce4-355153262e00", students[0].id)
        assertEquals("2395febb-2a1c-42f7-8ce4-355153262eb5", students[0].teacher_id)
    }

    @Test
    fun testRpcParamsSerialization_withJsonObject_doesNotThrowSerializerAnyNotFound() {
        val approveParams = kotlinx.serialization.json.buildJsonObject {
            put("p_teacher_id", kotlinx.serialization.json.JsonPrimitive("teacher-uuid-123"))
            put("p_duration_days", kotlinx.serialization.json.JsonPrimitive(30))
            put("p_notes", kotlinx.serialization.json.JsonPrimitive("ملاحظات"))
        }

        val jsonString = json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), approveParams)
        assertTrue(jsonString.contains(""""p_teacher_id":"teacher-uuid-123""""))
        assertTrue(jsonString.contains(""""p_duration_days":30"""))
        assertTrue(jsonString.contains(""""p_notes":"ملاحظات""""))
    }

    @Test
    fun testRpcParamsSerialization_withNullNotes_serializesNullCorrectly() {
        val renewParams = kotlinx.serialization.json.buildJsonObject {
            put("p_teacher_id", kotlinx.serialization.json.JsonPrimitive("teacher-uuid-456"))
            put("p_duration_days", kotlinx.serialization.json.JsonPrimitive(60))
            put("p_notes", kotlinx.serialization.json.JsonNull)
        }

        val jsonString = json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), renewParams)
        assertTrue(jsonString.contains(""""p_teacher_id":"teacher-uuid-456""""))
        assertTrue(jsonString.contains(""""p_duration_days":60"""))
        assertTrue(jsonString.contains(""""p_notes":null"""))
    }

    @Test
    fun testRpcParamsSerialization_withNullReason_serializesNullCorrectly() {
        val suspendParams = kotlinx.serialization.json.buildJsonObject {
            put("p_teacher_id", kotlinx.serialization.json.JsonPrimitive("teacher-uuid-789"))
            put("p_reason", kotlinx.serialization.json.JsonNull)
        }

        val jsonString = json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), suspendParams)
        assertTrue(jsonString.contains(""""p_teacher_id":"teacher-uuid-789""""))
        assertTrue(jsonString.contains(""""p_reason":null"""))
    }

    @Test
    fun serialize_and_deserialize_studentWithNullFullName_succeeds() {
        val rawJson = """
            [
                {
                    "id": "1111febb-2a1c-42f7-8ce4-355153262e00",
                    "teacher_id": "2395febb-2a1c-42f7-8ce4-355153262eb5",
                    "full_name": null,
                    "deleted_at": null
                }
            ]
        """.trimIndent()

        val students = json.decodeFromString<List<Student>>(rawJson)
        assertEquals(1, students.size)
        assertEquals("1111febb-2a1c-42f7-8ce4-355153262e00", students[0].id)
        assertNull(students[0].full_name)
    }

    @Test
    fun testAuditLogParamsSerialization_serializesCleanly() {
        val auditParams = kotlinx.serialization.json.buildJsonObject {
            put("admin_id", kotlinx.serialization.json.JsonPrimitive("admin-uuid"))
            put("target_teacher_id", kotlinx.serialization.json.JsonPrimitive("teacher-uuid"))
            put("operation_type", kotlinx.serialization.json.JsonPrimitive("تفعيل الاشتراك"))
            put("operation_details", kotlinx.serialization.json.JsonPrimitive("شهر واحد"))
            put("result_status", kotlinx.serialization.json.JsonPrimitive("Success"))
        }

        val jsonString = json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), auditParams)
        assertTrue(jsonString.contains(""""admin_id":"admin-uuid""""))
        assertTrue(jsonString.contains(""""result_status":"Success""""))
    }
}
