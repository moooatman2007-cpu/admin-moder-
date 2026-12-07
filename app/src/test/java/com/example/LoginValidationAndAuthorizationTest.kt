package com.example

import com.example.data.AdminUser
import com.example.repository.AdminRepository
import com.example.ui.LoginAuthService
import com.example.ui.LoginState
import com.example.ui.LoginViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class LoginValidationAndAuthorizationTest {

    private lateinit var testDispatcher: TestDispatcher

    @Before
    fun setUp() {
        testDispatcher = StandardTestDispatcher()
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    class MockAuthService(
        var mockUserId: String? = "user-123",
        var shouldThrowAuthException: Exception? = null
    ) : LoginAuthService() {
        var signInCallCount = 0
        var signOutCallCount = 0
        var awaitAuthInitCallCount = 0
        var lastSignInEmail: String? = null

        override suspend fun signIn(email: String, password: String): String? {
            signInCallCount++
            lastSignInEmail = email
            shouldThrowAuthException?.let { throw it }
            return mockUserId
        }

        override suspend fun awaitAuthInit() {
            awaitAuthInitCallCount++
        }

        override suspend fun getSessionUserId(): String? {
            return mockUserId
        }

        override suspend fun signOut() {
            signOutCallCount++
        }
    }

    class MockAdminRepo(
        var mockAdminUser: AdminUser? = null,
        var shouldThrowVerifyException: Exception? = null
    ) : AdminRepository() {
        var verifyAdminCallCount = 0

        override suspend fun verifyAdmin(userId: String): AdminUser? {
            verifyAdminCallCount++
            shouldThrowVerifyException?.let { throw it }
            return mockAdminUser
        }
    }

    @Test
    fun validateInput_emptyEmail_returnsClearArabicError() {
        val viewModel = LoginViewModel()
        val error = viewModel.validateInput("", "password123")
        assertEquals("يرجى إدخال البريد الإلكتروني.", error)
    }

    @Test
    fun validateInput_invalidEmailFormat_returnsClearArabicError() {
        val viewModel = LoginViewModel()
        val errorNoAt = viewModel.validateInput("invalidemail.com", "password123")
        assertEquals("صيغة البريد الإلكتروني غير صحيحة.", errorNoAt)

        val errorNoDomain = viewModel.validateInput("user@", "password123")
        assertEquals("صيغة البريد الإلكتروني غير صحيحة.", errorNoDomain)
    }

    @Test
    fun validateInput_emptyPassword_returnsClearArabicError() {
        val viewModel = LoginViewModel()
        val error = viewModel.validateInput("admin@madar.com", "")
        assertEquals("يرجى إدخال كلمة المرور.", error)
    }

    @Test
    fun validateInput_validCredentials_returnsNull() {
        val viewModel = LoginViewModel()
        val error = viewModel.validateInput(" admin@madar.com ", "secure_password")
        assertNull("Valid trimmed email and password should produce no validation error", error)
    }

    @Test
    fun login_validationFailure_doesNotTriggerNetworkRequest() = runTest(testDispatcher) {
        val mockAuth = MockAuthService()
        val mockRepo = MockAdminRepo()
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        viewModel.login("", "")
        testScheduler.advanceUntilIdle()

        assertEquals("No network auth should be sent when validation fails", 0, mockAuth.signInCallCount)
        assertTrue(viewModel.uiState.value is LoginState.Error)
        assertEquals("يرجى إدخال البريد الإلكتروني.", (viewModel.uiState.value as LoginState.Error).message)
    }

    @Test
    fun login_authenticatedUserAndActiveAdmin_transitionsToSuccess() = runTest(testDispatcher) {
        val mockAuth = MockAuthService(mockUserId = "admin-uuid-1")
        val mockRepo = MockAdminRepo(
            mockAdminUser = AdminUser(
                id = "admin-row-1",
                user_id = "admin-uuid-1",
                email = "admin@madar.com",
                is_active = true
            )
        )
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        viewModel.login(" admin@madar.com ", "correct_password")
        testScheduler.advanceUntilIdle()

        assertEquals(1, mockAuth.signInCallCount)
        assertEquals("admin@madar.com", mockAuth.lastSignInEmail) // trimmed!
        assertEquals(1, mockRepo.verifyAdminCallCount)
        assertEquals(0, mockAuth.signOutCallCount)
        assertTrue(viewModel.uiState.value is LoginState.Success)
    }

    @Test
    fun login_authenticatedUserButNonAdmin_signsOutImmediatelyAndShowsForbiddenError() = runTest(testDispatcher) {
        val mockAuth = MockAuthService(mockUserId = "regular-user-uuid")
        val mockRepo = MockAdminRepo(mockAdminUser = null) // Not in admin_users!
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        viewModel.login("user@madar.com", "valid_auth_password")
        testScheduler.advanceUntilIdle()

        assertEquals(1, mockAuth.signInCallCount)
        assertEquals(1, mockRepo.verifyAdminCallCount)
        assertEquals("Must sign out immediately when user is not an admin", 1, mockAuth.signOutCallCount)
        assertTrue(viewModel.uiState.value is LoginState.Error)
        assertEquals("هذا الحساب غير مصرح له بالدخول إلى لوحة الإدارة.", (viewModel.uiState.value as LoginState.Error).message)
    }

    @Test
    fun login_authenticatedUserButInactiveAdmin_signsOutImmediatelyAndShowsForbiddenError() = runTest(testDispatcher) {
        val mockAuth = MockAuthService(mockUserId = "inactive-admin-uuid")
        val mockRepo = MockAdminRepo(
            mockAdminUser = AdminUser(
                id = "admin-row-2",
                user_id = "inactive-admin-uuid",
                email = "inactive@madar.com",
                is_active = false // Inactive admin!
            )
        )
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        viewModel.login("inactive@madar.com", "password")
        testScheduler.advanceUntilIdle()

        assertEquals(1, mockAuth.signInCallCount)
        assertEquals("Must sign out immediately when admin is inactive", 1, mockAuth.signOutCallCount)
        assertTrue(viewModel.uiState.value is LoginState.Error)
        assertEquals("هذا الحساب غير مصرح له بالدخول إلى لوحة الإدارة.", (viewModel.uiState.value as LoginState.Error).message)
    }

    @Test
    fun login_invalidCredentials_showsUserFriendlyArabicError() = runTest(testDispatcher) {
        val mockAuth = MockAuthService(
            shouldThrowAuthException = RuntimeException("Invalid login credentials")
        )
        val mockRepo = MockAdminRepo()
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        viewModel.login("admin@madar.com", "wrong_password")
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value is LoginState.Error)
        assertEquals("البريد الإلكتروني أو كلمة المرور غير صحيحة.", (viewModel.uiState.value as LoginState.Error).message)
    }

    @Test
    fun login_networkFailure_showsUserFriendlyArabicError() = runTest(testDispatcher) {
        val mockAuth = MockAuthService(
            shouldThrowAuthException = IOException("Failed to connect to /auth/v1/token")
        )
        val mockRepo = MockAdminRepo()
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        viewModel.login("admin@madar.com", "password123")
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value is LoginState.Error)
        assertEquals("تعذر الاتصال بالخادم. يرجى التحقق من اتصال الإنترنت.", (viewModel.uiState.value as LoginState.Error).message)
    }

    @Test
    fun checkSessionOnStartup_validSessionAndActiveAdmin_returnsTrueAndDoesNotSignOut() = runTest(testDispatcher) {
        val mockAuth = MockAuthService(mockUserId = "admin-uuid-1")
        val mockRepo = MockAdminRepo(
            mockAdminUser = AdminUser(
                id = "admin-row-1",
                user_id = "admin-uuid-1",
                email = "admin@madar.com",
                is_active = true
            )
        )
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        val result = viewModel.checkSessionOnStartup()

        assertEquals("Should await auth initialization", 1, mockAuth.awaitAuthInitCallCount)
        assertEquals("Should verify admin for user", 1, mockRepo.verifyAdminCallCount)
        assertEquals("Active admin must not be signed out", 0, mockAuth.signOutCallCount)
        assertTrue("Active admin with valid session should return true", result)
    }

    @Test
    fun checkSessionOnStartup_validSessionButNonAdmin_returnsFalseAndSignsOut() = runTest(testDispatcher) {
        val mockAuth = MockAuthService(mockUserId = "regular-user-uuid")
        val mockRepo = MockAdminRepo(mockAdminUser = null)
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        val result = viewModel.checkSessionOnStartup()

        assertEquals("Should await auth initialization", 1, mockAuth.awaitAuthInitCallCount)
        assertEquals("Should attempt admin verification", 1, mockRepo.verifyAdminCallCount)
        assertEquals("Non-admin must be signed out immediately", 1, mockAuth.signOutCallCount)
        assertTrue("Non-admin should return false", !result)
    }

    @Test
    fun checkSessionOnStartup_validSessionButInactiveAdmin_returnsFalseAndSignsOut() = runTest(testDispatcher) {
        val mockAuth = MockAuthService(mockUserId = "inactive-admin-uuid")
        val mockRepo = MockAdminRepo(
            mockAdminUser = AdminUser(
                id = "admin-row-2",
                user_id = "inactive-admin-uuid",
                email = "inactive@madar.com",
                is_active = false
            )
        )
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        val result = viewModel.checkSessionOnStartup()

        assertEquals("Should await auth initialization", 1, mockAuth.awaitAuthInitCallCount)
        assertEquals("Should attempt admin verification", 1, mockRepo.verifyAdminCallCount)
        assertEquals("Inactive admin must be signed out immediately", 1, mockAuth.signOutCallCount)
        assertTrue("Inactive admin should return false", !result)
    }

    @Test
    fun checkSessionOnStartup_networkErrorDuringVerifyAdmin_returnsFalseWithoutSignOut() = runTest(testDispatcher) {
        val mockAuth = MockAuthService(mockUserId = "admin-uuid-1")
        val mockRepo = MockAdminRepo(
            shouldThrowVerifyException = IOException("Connection timed out to Supabase Postgrest")
        )
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        val result = viewModel.checkSessionOnStartup()

        assertEquals("Should await auth initialization", 1, mockAuth.awaitAuthInitCallCount)
        assertEquals("Should attempt admin verification", 1, mockRepo.verifyAdminCallCount)
        assertEquals("CRITICAL: Network error on startup must NOT call signOut() or delete stored session", 0, mockAuth.signOutCallCount)
        assertTrue("Startup check must return false on network error without deleting session", !result)
    }

    @Test
    fun checkSessionOnStartup_noStoredSession_returnsFalseWithoutSignOut() = runTest(testDispatcher) {
        val mockAuth = MockAuthService(mockUserId = null)
        val mockRepo = MockAdminRepo()
        val viewModel = LoginViewModel(repository = mockRepo, authService = mockAuth)

        val result = viewModel.checkSessionOnStartup()

        assertEquals("Should await auth initialization", 1, mockAuth.awaitAuthInitCallCount)
        assertEquals("Should not query repository if no user in session", 0, mockRepo.verifyAdminCallCount)
        assertEquals("No user session must not trigger signOut", 0, mockAuth.signOutCallCount)
        assertTrue("No session should return false", !result)
    }
}
