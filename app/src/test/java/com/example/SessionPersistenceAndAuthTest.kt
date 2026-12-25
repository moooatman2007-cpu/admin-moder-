package com.example

import com.example.data.AdminUser
import com.example.data.SecureSessionManager
import com.example.data.SessionCipher
import com.example.data.SessionKeyValueStore
import com.example.data.SessionSaveFailureReason
import com.example.data.SessionSaveResult
import com.example.repository.AdminRepository
import com.example.ui.LoginState
import com.example.ui.LoginViewModel
import com.example.ui.StartupAuthState
import com.example.ui.SupabaseAuthGateway
import com.example.ui.SupabaseLoginAuthService
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.gotrue.SessionSource
import io.github.jan.supabase.gotrue.exception.AuthRestException
import io.github.jan.supabase.gotrue.user.UserInfo
import io.github.jan.supabase.gotrue.user.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Instant
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@OptIn(ExperimentalCoroutinesApi::class)
class SessionPersistenceAndAuthTest {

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

    private class InMemoryCommitStore : SessionKeyValueStore {
        private val map = linkedMapOf<String, String>()
        var commitCount = 0
            private set
        var removeCommitCount = 0
            private set

        override suspend fun getString(key: String): String? = map[key]

        override suspend fun putStringCommit(key: String, value: String): Boolean {
            commitCount++
            map[key] = value
            return true
        }

        override suspend fun removeCommit(key: String): Boolean {
            removeCommitCount++
            map.remove(key)
            return true
        }

        fun rawValue(key: String): String? = map[key]
        fun seedRaw(key: String, value: String) {
            map[key] = value
        }
    }

    /**
     * Real AES-256-GCM cipher using standard JVM JCE so unit tests verify real encryption/decryption
     * without requiring Android KeyStore binder services in the headless container.
     */
    private class JvmAesGcmCipher : SessionCipher {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply {
            init(256)
        }.generateKey()
        private val random = SecureRandom()

        override fun encrypt(plainText: String): String {
            val iv = ByteArray(12).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
            val ivB64 = Base64.getEncoder().encodeToString(iv)
            val ctB64 = Base64.getEncoder().encodeToString(encrypted)
            return "v1:$ivB64:$ctB64"
        }

        override fun decrypt(cipherPayload: String): String? {
            return try {
                val parts = cipherPayload.split(':')
                if (parts.size != 3 || parts[0] != "v1") return null
                val iv = Base64.getDecoder().decode(parts[1])
                val ct = Base64.getDecoder().decode(parts[2])
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
                String(cipher.doFinal(ct), StandardCharsets.UTF_8)
            } catch (_: Exception) {
                null
            }
        }
    }

    private inner class FakeSupabaseAuthGateway(
        private val sessionManager: SecureSessionManager
    ) : SupabaseAuthGateway {
        var inMemorySession: UserSession? = null
        var inMemoryAuthenticated: Boolean = false
        var signInCallCount = 0
        var refreshCallCount = 0
        var signOutCallCount = 0
        var autoRefreshActive = false

        var nextSignInSessionFactory: ((email: String, password: String) -> UserSession)? = null
        var nextRefreshResult: ((refreshToken: String) -> UserSession)? = null
        var importSessionError: Exception? = null

        override fun currentSessionOrNull(): UserSession? = inMemorySession

        override fun currentUserIdOrNull(): String? = inMemorySession?.user?.id

        override fun isSessionStatusAuthenticated(): Boolean = inMemoryAuthenticated && inMemorySession != null

        override suspend fun loadStoredSession(): UserSession? = sessionManager.loadSession()

        override suspend fun saveStoredSession(session: UserSession) {
            sessionManager.saveSession(session)
        }

        override suspend fun saveStoredSessionVerified(session: UserSession): SessionSaveResult =
            sessionManager.saveSessionVerified(session)

        override suspend fun deleteStoredSession() {
            sessionManager.deleteSession()
        }

        override suspend fun signInWithEmail(email: String, password: String): String? {
            signInCallCount++
            val session = nextSignInSessionFactory?.invoke(email, password)
                ?: createSession(userId = "admin-uid-default", email = email, expiresAtEpoch = 2_000_000_000L)
            inMemorySession = session
            inMemoryAuthenticated = true
            sessionManager.saveSession(session)
            return session.user?.id
        }

        override suspend fun importSession(session: UserSession, autoRefresh: Boolean, source: SessionSource) {
            importSessionError?.let { throw it }
            inMemorySession = session
            inMemoryAuthenticated = true
            autoRefreshActive = autoRefresh
            sessionManager.saveSession(session)
        }

        override suspend fun refreshSession(refreshToken: String): UserSession {
            refreshCallCount++
            val refreshed = nextRefreshResult?.invoke(refreshToken)
                ?: error("nextRefreshResult not configured")
            inMemorySession = refreshed
            inMemoryAuthenticated = true
            return refreshed
        }

        override suspend fun retrieveUserIdForCurrentSession(): String? = inMemorySession?.user?.id

        override suspend fun startAutoRefresh() {
            if (inMemorySession != null) {
                autoRefreshActive = true
            }
        }

        override fun stopAutoRefresh() {
            autoRefreshActive = false
        }

        override suspend fun signOut() {
            signOutCallCount++
            inMemorySession = null
            inMemoryAuthenticated = false
            autoRefreshActive = false
            sessionManager.deleteSession()
        }
    }

    private class FakeAdminRepository(
        private val adminLookup: suspend (String) -> AdminUser?
    ) : AdminRepository() {
        var verifyAdminCalls = 0
        var lastVerifiedUserId: String? = null

        override suspend fun verifyAdmin(userId: String): AdminUser? {
            verifyAdminCalls++
            lastVerifiedUserId = userId
            return adminLookup(userId)
        }
    }

    private fun createSession(
        userId: String,
        email: String,
        accessToken: String = "access-jwt-$userId",
        refreshToken: String = "refresh-tok-$userId",
        expiresAtEpoch: Long = 2_000_000_000L
    ): UserSession {
        return UserSession(
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresIn = 3600L,
            tokenType = "bearer",
            user = UserInfo(
                aud = "authenticated",
                id = userId,
                email = email
            ),
            expiresAt = Instant.fromEpochSeconds(expiresAtEpoch)
        )
    }

    private fun activeAdmin(userId: String, email: String) = AdminUser(
        id = "row-$userId",
        user_id = userId,
        email = email,
        is_active = true
    )

    @Test
    fun secureSessionManager_encryptsWithCommitAndRecoversCorruptAndMigratesLegacy() = runTest(testDispatcher) {
        val secureStore = InMemoryCommitStore()
        val legacyStore = InMemoryCommitStore()
        val cipher = JvmAesGcmCipher()
        val legacyKey = "sb-https:--oknpfsvmopdsgsfbbdcs-supabase-co-session"

        val session = createSession(
            userId = "uid-sozan",
            email = "sozanatea61@gmail.com",
            accessToken = "super-secret-jwt-token",
            refreshToken = "super-secret-refresh-token"
        )

        val manager = SecureSessionManager(
            store = secureStore,
            cipher = cipher,
            legacyStore = legacyStore,
            legacySessionKey = legacyKey
        )

        manager.saveSession(session)
        assertEquals(1, secureStore.commitCount)

        val rawCipherText = secureStore.rawValue(SecureSessionManager.SESSION_PREF_KEY)
        assertNotNull(rawCipherText)
        assertTrue(rawCipherText!!.startsWith("v1:"))
        assertFalse("Access token must never be stored in plaintext", rawCipherText.contains("super-secret-jwt-token"))
        assertFalse("Refresh token must never be stored in plaintext", rawCipherText.contains("super-secret-refresh-token"))
        assertFalse("Email must never be stored in plaintext", rawCipherText.contains("sozanatea61@gmail.com"))

        // Fresh manager instance using same persisted store + cipher restores session
        val freshManagerAfterRestart = SecureSessionManager(
            store = secureStore,
            cipher = cipher,
            legacyStore = legacyStore,
            legacySessionKey = legacyKey
        )
        val restored = freshManagerAfterRestart.loadSession()
        assertNotNull(restored)
        assertEquals(session.accessToken, restored!!.accessToken)
        assertEquals(session.refreshToken, restored.refreshToken)
        assertEquals(session.user?.id, restored.user?.id)
        assertEquals(session.user?.email, restored.user?.email)

        // Corrupt ciphertext must be cleaned gracefully without throwing
        secureStore.seedRaw(SecureSessionManager.SESSION_PREF_KEY, "v1:bad_iv:corrupted_payload")
        assertNull(freshManagerAfterRestart.loadSession())
        assertNull(secureStore.rawValue(SecureSessionManager.SESSION_PREF_KEY))

        // Legacy plaintext session must migrate cleanly into encrypted store & purge plaintext
        val legacyJson = SecureSessionManager.defaultSessionJson.encodeToString(UserSession.serializer(), session)
        legacyStore.seedRaw(legacyKey, legacyJson)
        val migrated = freshManagerAfterRestart.loadSession()
        assertNotNull(migrated)
        assertEquals("super-secret-refresh-token", migrated!!.refreshToken)
        assertNull("Legacy plaintext entry must be removed after migration", legacyStore.rawValue(legacyKey))
        assertNotNull("Encrypted entry must exist after migration", secureStore.rawValue(SecureSessionManager.SESSION_PREF_KEY))

        // deleteSession clears secure storage synchronously
        freshManagerAfterRestart.deleteSession()
        assertNull(secureStore.rawValue(SecureSessionManager.SESSION_PREF_KEY))
    }

    @Test
    fun scenarios1To4_loginPersistCloseReopenForceStopAndRebootRestoreDirectAuthenticated() = runTest(testDispatcher) {
        val persistedStore = InMemoryCommitStore()
        val cipher = JvmAesGcmCipher()
        val fixedNow = 1_700_000_000L
        val validSession = createSession(
            userId = "admin-uid-1",
            email = "sozanatea61@gmail.com",
            accessToken = "jwt-1",
            refreshToken = "rt-1",
            expiresAtEpoch = fixedNow + 3600L
        )

        // Scenario 1: First-time login persists encrypted session synchronously
        val manager1 = SecureSessionManager(persistedStore, cipher)
        val gateway1 = FakeSupabaseAuthGateway(manager1).apply {
            nextSignInSessionFactory = { _, _ -> validSession }
        }
        val repo = FakeAdminRepository { uid -> activeAdmin(uid, "sozanatea61@gmail.com") }
        val vm1 = LoginViewModel(repo, SupabaseLoginAuthService(gateway1) { fixedNow })

        vm1.login("sozanatea61@gmail.com", "strong-pass")
        runCurrent()
        vm1.pauseAutoRefreshOnBackground()

        assertTrue(vm1.uiState.value is LoginState.Success)
        assertTrue(vm1.startupAuthState.value is StartupAuthState.Authenticated)
        assertTrue("Session must be committed synchronously before returning", persistedStore.commitCount >= 1)

        // Scenario 2 & 3: App closed / force-stopped from Recent Apps -> fresh process / fresh gateway
        val manager2 = SecureSessionManager(persistedStore, cipher)
        val gateway2 = FakeSupabaseAuthGateway(manager2) // inMemorySession is null (cold start)
        val vm2 = LoginViewModel(repo, SupabaseLoginAuthService(gateway2) { fixedNow + 60 })

        vm2.restoreSessionOnStartupIfNeeded()
        runCurrent()
        vm2.pauseAutoRefreshOnBackground()

        assertEquals(StartupAuthState.Authenticated, vm2.startupAuthState.value)
        assertEquals("Should not require sign-in again", 0, gateway2.signInCallCount)
        assertEquals("jwt-1", gateway2.inMemorySession?.accessToken)

        // Scenario 4: Device reboot -> completely fresh SecureSessionManager, gateway, auth service, ViewModel
        val managerAfterReboot = SecureSessionManager(persistedStore, cipher)
        val gatewayAfterReboot = FakeSupabaseAuthGateway(managerAfterReboot)
        val vmAfterReboot = LoginViewModel(repo, SupabaseLoginAuthService(gatewayAfterReboot) { fixedNow + 120 })

        vmAfterReboot.restoreSessionOnStartupIfNeeded()
        runCurrent()
        vmAfterReboot.pauseAutoRefreshOnBackground()

        assertEquals(StartupAuthState.Authenticated, vmAfterReboot.startupAuthState.value)
        assertEquals("admin-uid-1", gatewayAfterReboot.currentUserIdOrNull())
        assertFalse(
            "gotrue-kt internal autoRefresh must stay disabled so app foreground timer coordinates mutex-safe refresh",
            gatewayAfterReboot.autoRefreshActive
        )
    }

    @Test
    fun scenario5_expiredAccessTokenRefreshesRotatesAndSucceedsOnStartupAndApi401() = runTest(testDispatcher) {
        val persistedStore = InMemoryCommitStore()
        val cipher = JvmAesGcmCipher()
        val manager = SecureSessionManager(persistedStore, cipher)

        val nowSec = 1_700_005_000L
        val expiredSession = createSession(
            userId = "admin-uid-1",
            email = "sozanatea61@gmail.com",
            accessToken = "expired-jwt",
            refreshToken = "old-refresh-token",
            expiresAtEpoch = nowSec - 120L
        )
        val rotatedSession = createSession(
            userId = "admin-uid-1",
            email = "sozanatea61@gmail.com",
            accessToken = "fresh-rotated-jwt",
            refreshToken = "new-rotated-refresh-token",
            expiresAtEpoch = nowSec + 3600L
        )
        manager.saveSession(expiredSession)

        val gateway = FakeSupabaseAuthGateway(manager).apply {
            nextRefreshResult = { token ->
                assertEquals("old-refresh-token", token)
                rotatedSession
            }
        }
        val repo = FakeAdminRepository { uid -> activeAdmin(uid, "sozanatea61@gmail.com") }
        val vm = LoginViewModel(repo, SupabaseLoginAuthService(gateway) { nowSec })

        vm.restoreSessionOnStartupIfNeeded()
        runCurrent()
        vm.pauseAutoRefreshOnBackground()

        assertEquals(StartupAuthState.Authenticated, vm.startupAuthState.value)
        assertEquals(1, gateway.refreshCallCount)
        assertEquals("new-rotated-refresh-token", manager.loadSession()?.refreshToken)

        // Also test case where local clock wasn't past expiry yet, but verifyAdmin gets HTTP 401 JWT expired
        val staleJwtSession = createSession(
            userId = "admin-uid-1",
            email = "sozanatea61@gmail.com",
            accessToken = "server-rejected-jwt",
            refreshToken = "refresh-for-401-retry",
            expiresAtEpoch = nowSec + 600L
        )
        manager.saveSession(staleJwtSession)
        val gateway401 = FakeSupabaseAuthGateway(manager).apply {
            nextRefreshResult = { token ->
                assertEquals("refresh-for-401-retry", token)
                rotatedSession
            }
        }
        var verifyAttempt = 0
        val repo401ThenOk = FakeAdminRepository { uid ->
            verifyAttempt++
            if (verifyAttempt == 1) {
                throw RestException("JWT expired", "JWT expired", 401, "JWT expired")
            }
            activeAdmin(uid, "sozanatea61@gmail.com")
        }
        val vm401 = LoginViewModel(repo401ThenOk, SupabaseLoginAuthService(gateway401) { nowSec })
        vm401.restoreSessionOnStartupIfNeeded()
        runCurrent()
        vm401.pauseAutoRefreshOnBackground()

        assertEquals(StartupAuthState.Authenticated, vm401.startupAuthState.value)
        assertEquals(1, gateway401.refreshCallCount)
        assertEquals(2, verifyAttempt)
    }

    @Test
    fun scenarios6And7_offlineStartupAndTransient5xxPreserveSessionAndRecoverOnRetry() = runTest(testDispatcher) {
        val persistedStore = InMemoryCommitStore()
        val cipher = JvmAesGcmCipher()
        val manager = SecureSessionManager(persistedStore, cipher)
        val nowSec = 1_700_010_000L

        val expiredSession = createSession(
            userId = "admin-uid-1",
            email = "sozanatea61@gmail.com",
            accessToken = "old-jwt",
            refreshToken = "valid-rt-offline",
            expiresAtEpoch = nowSec - 60L
        )
        val recoveredSession = createSession(
            userId = "admin-uid-1",
            email = "sozanatea61@gmail.com",
            accessToken = "new-jwt",
            refreshToken = "new-rt-online",
            expiresAtEpoch = nowSec + 3600L
        )
        manager.saveSession(expiredSession)

        var online = false
        val gateway = FakeSupabaseAuthGateway(manager).apply {
            nextRefreshResult = {
                if (!online) throw UnknownHostException("Unable to resolve host")
                recoveredSession
            }
        }
        val repo = FakeAdminRepository { uid ->
            if (!online) throw SocketTimeoutException("Timeout")
            activeAdmin(uid, "sozanatea61@gmail.com")
        }

        val vm = LoginViewModel(repo, SupabaseLoginAuthService(gateway) { nowSec })

        // Scenario 6: Offline on cold start
        vm.restoreSessionOnStartupIfNeeded()
        advanceUntilIdle()

        assertTrue(vm.startupAuthState.value is StartupAuthState.TransientError)
        assertTrue((vm.startupAuthState.value as StartupAuthState.TransientError).isNetworkError)
        assertEquals("Offline startup must NEVER call signOut", 0, gateway.signOutCallCount)
        assertNotNull("Stored session must remain encrypted on disk", manager.loadSession())

        // Scenario 7: Network comes back -> user/ON_START retries -> Authenticated directly without login screen
        online = true
        vm.retryStartupSessionCheck()
        runCurrent()
        vm.pauseAutoRefreshOnBackground()

        assertEquals(StartupAuthState.Authenticated, vm.startupAuthState.value)
        assertEquals("new-rt-online", manager.loadSession()?.refreshToken)

        // Also ensure resume check keeps Authenticated state if network drops temporarily while inside app
        online = false
        val gatewayUnexpired = FakeSupabaseAuthGateway(manager).apply {
            inMemorySession = recoveredSession
            inMemoryAuthenticated = true
        }
        val vmInApp = LoginViewModel(repo, SupabaseLoginAuthService(gatewayUnexpired) { nowSec + 100 })
        vmInApp.markAuthenticatedFromLogin()
        vmInApp.ensureSessionFreshAndAuthorizedOnResume()
        assertEquals(StartupAuthState.Authenticated, vmInApp.startupAuthState.value)
        assertEquals(0, gatewayUnexpired.signOutCallCount)
        vmInApp.pauseAutoRefreshOnBackground()
    }

    @Test
    fun scenario8_confirmedRefreshInvalidationClearsSessionWhile503PreservesSession() = runTest(testDispatcher) {
        val persistedStore = InMemoryCommitStore()
        val cipher = JvmAesGcmCipher()
        val manager = SecureSessionManager(persistedStore, cipher)
        val nowSec = 1_700_020_000L

        val expiredSession = createSession(
            userId = "admin-uid-1",
            email = "sozanatea61@gmail.com",
            expiresAtEpoch = nowSec - 10L
        )

        // First: HTTP 503 during refresh must NOT delete stored session
        manager.saveSession(expiredSession)
        val gateway503 = FakeSupabaseAuthGateway(manager).apply {
            nextRefreshResult = {
                throw RestException("service_unavailable", "Upstream 503", 503, "HTTP 503")
            }
        }
        val repo = FakeAdminRepository { uid -> activeAdmin(uid, "sozanatea61@gmail.com") }
        val vm503 = LoginViewModel(repo, SupabaseLoginAuthService(gateway503) { nowSec })
        vm503.restoreSessionOnStartupIfNeeded()
        advanceUntilIdle()

        assertTrue(vm503.startupAuthState.value is StartupAuthState.TransientError)
        assertEquals("HTTP 503 must NOT sign out", 0, gateway503.signOutCallCount)
        assertNotNull("HTTP 503 must preserve encrypted session", manager.loadSession())

        // Second: HTTP 400 invalid_grant / Already Used IS a confirmed refresh token invalidation -> clear & prompt login
        val gatewayRevoked = FakeSupabaseAuthGateway(manager).apply {
            nextRefreshResult = {
                throw AuthRestException("invalid_grant", "Invalid Refresh Token: Already Used", 400)
            }
        }
        val vmRevoked = LoginViewModel(repo, SupabaseLoginAuthService(gatewayRevoked) { nowSec })
        vmRevoked.restoreSessionOnStartupIfNeeded()
        advanceUntilIdle()

        assertTrue(vmRevoked.startupAuthState.value is StartupAuthState.Unauthenticated)
        assertNotNull((vmRevoked.startupAuthState.value as StartupAuthState.Unauthenticated).noticeMessage)
        assertEquals(1, gatewayRevoked.signOutCallCount)
        assertNull("Confirmed revoked refresh token must clear stored session", manager.loadSession())
    }

    @Test
    fun scenario9_manualLogoutClearsSessionAndReopenStaysUnauthenticated() = runTest(testDispatcher) {
        val persistedStore = InMemoryCommitStore()
        val cipher = JvmAesGcmCipher()
        val nowSec = 1_700_030_000L
        val session = createSession(
            userId = "admin-uid-1",
            email = "sozanatea61@gmail.com",
            expiresAtEpoch = nowSec + 3600L
        )
        val manager1 = SecureSessionManager(persistedStore, cipher)
        val gateway1 = FakeSupabaseAuthGateway(manager1).apply {
            nextSignInSessionFactory = { _, _ -> session }
        }
        val repo = FakeAdminRepository { uid -> activeAdmin(uid, "sozanatea61@gmail.com") }
        val vm1 = LoginViewModel(repo, SupabaseLoginAuthService(gateway1) { nowSec })

        vm1.login("sozanatea61@gmail.com", "password123")
        runCurrent()
        vm1.pauseAutoRefreshOnBackground()
        assertEquals(StartupAuthState.Authenticated, vm1.startupAuthState.value)
        assertNotNull(manager1.loadSession())

        vm1.logout()
        assertTrue(vm1.startupAuthState.value is StartupAuthState.Unauthenticated)
        assertEquals(1, gateway1.signOutCallCount)
        assertNull("Manual logout must delete persisted session", manager1.loadSession())

        // Reopen app -> stays Unauthenticated
        val manager2 = SecureSessionManager(persistedStore, cipher)
        val gateway2 = FakeSupabaseAuthGateway(manager2)
        val vm2 = LoginViewModel(repo, SupabaseLoginAuthService(gateway2) { nowSec + 10 })
        vm2.restoreSessionOnStartupIfNeeded()
        advanceUntilIdle()

        assertTrue(vm2.startupAuthState.value is StartupAuthState.Unauthenticated)
    }

    @Test
    fun scenario10_disabledOrRemovedAdminSignsOutAndShowsLogin() = runTest(testDispatcher) {
        val persistedStore = InMemoryCommitStore()
        val cipher = JvmAesGcmCipher()
        val nowSec = 1_700_040_000L
        val manager = SecureSessionManager(persistedStore, cipher)
        val session = createSession(
            userId = "disabled-admin-uid",
            email = "old-admin@madar.com",
            expiresAtEpoch = nowSec + 3600L
        )
        manager.saveSession(session)

        val gateway = FakeSupabaseAuthGateway(manager)
        val disabledRepo = FakeAdminRepository { uid ->
            AdminUser(id = "row-1", user_id = uid, email = "old-admin@madar.com", is_active = false)
        }
        val vm = LoginViewModel(disabledRepo, SupabaseLoginAuthService(gateway) { nowSec })

        vm.restoreSessionOnStartupIfNeeded()
        advanceUntilIdle()

        assertTrue(vm.startupAuthState.value is StartupAuthState.Unauthenticated)
        assertNotNull((vm.startupAuthState.value as StartupAuthState.Unauthenticated).noticeMessage)
        assertEquals(1, gateway.signOutCallCount)
        assertNull(manager.loadSession())
    }

    @Test
    fun scenario11_switchingAdminAccountsReplacesPersistedSessionCleanly() = runTest(testDispatcher) {
        val persistedStore = InMemoryCommitStore()
        val cipher = JvmAesGcmCipher()
        val nowSec = 1_700_050_000L
        val sessionA = createSession(
            userId = "admin-A",
            email = "adminA@madar.com",
            accessToken = "jwt-A",
            refreshToken = "rt-A",
            expiresAtEpoch = nowSec + 3600L
        )
        val sessionB = createSession(
            userId = "admin-B",
            email = "adminB@madar.com",
            accessToken = "jwt-B",
            refreshToken = "rt-B",
            expiresAtEpoch = nowSec + 3600L
        )

        val manager1 = SecureSessionManager(persistedStore, cipher)
        val gateway1 = FakeSupabaseAuthGateway(manager1).apply {
            nextSignInSessionFactory = { email, _ ->
                if (email == "adminA@madar.com") sessionA else sessionB
            }
        }
        val repo = FakeAdminRepository { uid ->
            when (uid) {
                "admin-A" -> activeAdmin("admin-A", "adminA@madar.com")
                "admin-B" -> activeAdmin("admin-B", "adminB@madar.com")
                else -> null
            }
        }
        val vm1 = LoginViewModel(repo, SupabaseLoginAuthService(gateway1) { nowSec })

        // Admin A logs in
        vm1.login("adminA@madar.com", "passA")
        runCurrent()
        vm1.pauseAutoRefreshOnBackground()
        assertEquals("admin-A", manager1.loadSession()?.user?.id)

        // Admin A logs out
        vm1.logout()
        assertNull(manager1.loadSession())

        // Admin B logs in
        vm1.login("adminB@madar.com", "passB")
        runCurrent()
        vm1.pauseAutoRefreshOnBackground()
        assertEquals(StartupAuthState.Authenticated, vm1.startupAuthState.value)
        assertEquals("admin-B", manager1.loadSession()?.user?.id)

        // Reopen app -> restores Admin B, not Admin A
        val manager2 = SecureSessionManager(persistedStore, cipher)
        val gateway2 = FakeSupabaseAuthGateway(manager2)
        val vm2 = LoginViewModel(repo, SupabaseLoginAuthService(gateway2) { nowSec + 10 })
        vm2.restoreSessionOnStartupIfNeeded()
        runCurrent()
        vm2.pauseAutoRefreshOnBackground()

        assertEquals(StartupAuthState.Authenticated, vm2.startupAuthState.value)
        assertEquals("admin-B", gateway2.currentUserIdOrNull())
        assertEquals("adminB@madar.com", gateway2.inMemorySession?.user?.email)
    }

    @Test
    fun foregroundAutoRefreshLoop_rotatesTokenPreserves429AndLogsOutOnInvalidGrant() = runTest(testDispatcher) {
        val persistedStore = InMemoryCommitStore()
        val cipher = JvmAesGcmCipher()
        val manager = SecureSessionManager(persistedStore, cipher)
        var clockSec = 1_700_100_000L

        val initialSession = createSession(
            userId = "admin-uid-fg",
            email = "fg@madar.com",
            accessToken = "jwt-fg-1",
            refreshToken = "rt-fg-1",
            expiresAtEpoch = clockSec + 65L // triggers refresh in 5 seconds (65 - 60 margin = 5s)
        )
        val rotatedSession = createSession(
            userId = "admin-uid-fg",
            email = "fg@madar.com",
            accessToken = "jwt-fg-2",
            refreshToken = "rt-fg-2",
            expiresAtEpoch = clockSec + 3600L
        )
        manager.saveSession(initialSession)

        var step = 0
        val gateway = FakeSupabaseAuthGateway(manager).apply {
            nextRefreshResult = { token ->
                step++
                when (step) {
                    1 -> {
                        assertEquals("rt-fg-1", token)
                        throw RestException("rate_limit", "Too Many Requests", 429, "HTTP 429")
                    }
                    2 -> {
                        assertEquals("rt-fg-1", token)
                        rotatedSession
                    }
                    else -> throw AuthRestException("invalid_grant", "Refresh token revoked", 400)
                }
            }
        }
        val repo = FakeAdminRepository { uid -> activeAdmin(uid, "fg@madar.com") }
        val service = SupabaseLoginAuthService(
            gateway = gateway,
            minAutoRefreshDelayMs = 1_000L,
            transientRetryDelayMs = 2_000L,
            nowEpochSecondsProvider = { clockSec }
        )
        val vm = LoginViewModel(repo, service)

        vm.restoreSessionOnStartupIfNeeded()
        runCurrent()
        assertEquals(StartupAuthState.Authenticated, vm.startupAuthState.value)

        // Advance 5.5s -> triggers first refresh tick -> hits HTTP 429 -> preserves session & remains Authenticated
        advanceTimeBy(5_500L)
        runCurrent()
        assertEquals(1, step)
        assertEquals(StartupAuthState.Authenticated, vm.startupAuthState.value)
        assertEquals("rt-fg-1", manager.loadSession()?.refreshToken)

        // Advance 2.5s (past transientRetryDelayMs = 2000ms) -> next tick rotates to rt-fg-2
        advanceTimeBy(2_500L)
        runCurrent()
        assertEquals(2, step)

        vm.pauseAutoRefreshOnBackground()

        val persistedAfterRecovery = manager.loadSession()
        assertNotNull("Session must remain intact across HTTP 429 and subsequent rotation", persistedAfterRecovery)
        assertEquals("rt-fg-2", persistedAfterRecovery!!.refreshToken)
        assertEquals(StartupAuthState.Authenticated, vm.startupAuthState.value)

        // Advance clock near expiry of rotatedSession and resume foreground refresh -> hits invalid_grant
        clockSec += 3595L
        vm.ensureSessionFreshAndAuthorizedOnResume()
        advanceTimeBy(1_500L)
        runCurrent()

        assertTrue(vm.startupAuthState.value is StartupAuthState.Unauthenticated)
        assertNull(manager.loadSession())
    }

    @Test
    fun saveSessionVerified_surfacesPersistenceWarningOnCommitOrCipherFailureWithoutFalseLogout() = runTest(testDispatcher) {
        val flakyCommitStore = object : SessionKeyValueStore {
            var shouldFailWrites = false
            private val map = linkedMapOf<String, String>()
            override suspend fun getString(key: String): String? = map[key]
            override suspend fun putStringCommit(key: String, value: String): Boolean {
                if (shouldFailWrites) return false
                map[key] = value
                return true
            }
            override suspend fun removeCommit(key: String): Boolean {
                map.remove(key)
                return true
            }
        }
        val flakyCipher = object : SessionCipher {
            var shouldThrow = false
            private val delegate = JvmAesGcmCipher()
            override fun encrypt(plainText: String): String {
                if (shouldThrow) throw IllegalStateException("KeyStore unavailable")
                return delegate.encrypt(plainText)
            }
            override fun decrypt(cipherPayload: String): String? = delegate.decrypt(cipherPayload)
        }

        val manager = SecureSessionManager(flakyCommitStore, flakyCipher)
        val nowSec = 1_700_200_000L
        val session = createSession(userId = "admin-uid-warn", email = "warn@madar.com", expiresAtEpoch = nowSec + 3600L)

        flakyCommitStore.shouldFailWrites = true
        val commitFailure = manager.saveSessionVerified(session)
        assertTrue(commitFailure is SessionSaveResult.Failure)
        assertEquals(SessionSaveFailureReason.COMMIT_FAILED, (commitFailure as SessionSaveResult.Failure).reason)
        assertNotNull(manager.lastPersistenceWarning.value)

        flakyCommitStore.shouldFailWrites = false
        flakyCipher.shouldThrow = true
        val cipherFailure = manager.saveSessionVerified(session)
        assertTrue(cipherFailure is SessionSaveResult.Failure)
        assertEquals(SessionSaveFailureReason.CIPHER_ERROR, (cipherFailure as SessionSaveResult.Failure).reason)

        // LoginViewModel login keeps admin authenticated and exposes persistence warning instead of false logout
        val gateway = FakeSupabaseAuthGateway(manager).apply {
            nextSignInSessionFactory = { _, _ -> session }
        }
        val repo = FakeAdminRepository { uid -> activeAdmin(uid, "warn@madar.com") }
        val vm = LoginViewModel(repo, SupabaseLoginAuthService(gateway) { nowSec })

        vm.login("warn@madar.com", "strong-pass")
        runCurrent()
        vm.pauseAutoRefreshOnBackground()

        assertEquals(StartupAuthState.Authenticated, vm.startupAuthState.value)
        assertNotNull(vm.sessionPersistenceWarning.value)

        flakyCipher.shouldThrow = false
        vm.dismissPersistenceWarning()
        assertNull(vm.sessionPersistenceWarning.value)
    }
}
