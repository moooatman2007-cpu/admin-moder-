package com.example

import com.example.repository.AdminRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class RpcResponseValidationTest {

    private val repository = AdminRepository()

    @Test
    fun testRpcSuccessTrueDoesNotThrow() {
        repository.parseAndValidateRpcResult("""{"success": true, "message": "تمت العملية بنجاح"}""")
    }

    @Test
    fun testRpcSuccessFalseThrowsServerErrorMessage() {
        try {
            repository.parseAndValidateRpcResult("""{"success": false, "error": "المدرس غير موجود"}""")
            fail("Expected exception when success is false")
        } catch (e: Exception) {
            assertEquals("المدرس غير موجود", e.message)
        }
    }

    @Test
    fun testRpcSuccessFalseWithMessageThrowsMessage() {
        try {
            repository.parseAndValidateRpcResult("""{"success": false, "message": "لا يمكن تجديد اشتراك ملغي"}""")
            fail("Expected exception when success is false")
        } catch (e: Exception) {
            assertEquals("لا يمكن تجديد اشتراك ملغي", e.message)
        }
    }

    @Test
    fun testRpcScalarFalseThrows() {
        try {
            repository.parseAndValidateRpcResult("false")
            fail("Expected exception for boolean false")
        } catch (e: Exception) {
            assertEquals("فشلت العملية في الخادم.", e.message)
        }
    }

    @Test
    fun testRpcScalarTrueDoesNotThrow() {
        repository.parseAndValidateRpcResult("true")
    }

    @Test
    fun testRpcStatusErrorThrows() {
        try {
            repository.parseAndValidateRpcResult("""{"status": "error", "error": "غير مصرح للمشرف"}""")
            fail("Expected exception when status is error")
        } catch (e: Exception) {
            assertEquals("غير مصرح للمشرف", e.message)
        }
    }

    @Test
    fun testRpcEmptyOrNullDoesNotThrow() {
        repository.parseAndValidateRpcResult("")
        repository.parseAndValidateRpcResult("null")
    }
}
