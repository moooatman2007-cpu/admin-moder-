package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SecureSessionManager
import com.example.data.SessionSaveResult
import com.example.data.SupabaseClientProvider
import com.example.data.isSupabaseKeyConfigured
import com.example.data.supabase
import com.example.repository.AdminRepository
import com.example.repository.IAdminRepository
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.gotrue.SessionSource
import io.github.jan.supabase.gotrue.SessionStatus
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.gotrue.exception.AuthErrorCode
import io.github.jan.supabase.gotrue.exception.AuthRestException
import io.github.jan.supabase.gotrue.providers.builtin.Email
import io.github.jan.supabase.gotrue.user.UserSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.Clock
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

sealed class SessionPrepareResult {
    data class Ready(val userId: String) : SessionPrepareResult()
    data class TransientError(val message: String, val isNetworkError: Boolean = true) : SessionPrepareResult()
    data class Invalidated(val message: String) : SessionPrepareResult()
    object NoSession : SessionPrepareResult()
}

interface SessionCoordinator {
    suspend fun ensureFreshSession(forceRefresh: Boolean = false): SessionPrepareResult?
}

sealed class StartupSessionResult {
    data class Authenticated(val userId: String) : StartupSessionResult()
    data class TransientError(val message: String, val isNetworkError: Boolean = true) : StartupSessionResult()
    data class SessionInvalidated(val message: String) : StartupSessionResult()
    data class Unauthorized(val message: String) : StartupSessionResult()
    object NoSession : StartupSessionResult()
}

sealed class StartupAuthState {
    object Checking : StartupAuthState()
    object Authenticated : StartupAuthState()
    data class TransientError(val message: String, val isNetworkError: Boolean = true) : StartupAuthState()
    data class Unauthenticated(val noticeMessage: String? = null) : StartupAuthState()
}

interface SupabaseAuthGateway {
    fun currentSessionOrNull(): UserSession?
    fun currentUserIdOrNull(): String?
    fun isSessionStatusAuthenticated(): Boolean
    suspend fun loadStoredSession(): UserSession?
    suspend fun saveStoredSession(session: UserSession)
    suspend fun saveStoredSessionVerified(session: UserSession): SessionSaveResult {
        saveStoredSession(session)
        return SessionSaveResult.Success
    }
    suspend fun deleteStoredSession()
    suspend fun signInWithEmail(email: String, password: String): String?
    suspend fun importSession(session: UserSession, autoRefresh: Boolean, source: SessionSource)
    suspend fun refreshSession(refreshToken: String): UserSession
    suspend fun retrieveUserIdForCurrentSession(): String?
    suspend fun startAutoRefresh()
    fun stopAutoRefresh()
    suspend fun signOut()
}

object RealSupabaseAuthGateway : SupabaseAuthGateway {
    override fun currentSessionOrNull(): UserSession? =
        supabase.auth.currentSessionOrNull()
            ?: (supabase.auth.sessionStatus.value as? SessionStatus.Authenticated)?.session

    override fun currentUserIdOrNull(): String? =
        supabase.auth.currentUserOrNull()?.id
            ?: currentSessionOrNull()?.user?.id

    override fun isSessionStatusAuthenticated(): Boolean =
        supabase.auth.sessionStatus.value is SessionStatus.Authenticated

    override suspend fun loadStoredSession(): UserSession? =
        SupabaseClientProvider.activeSessionManager.loadSession()

    override suspend fun saveStoredSession(session: UserSession) {
        SupabaseClientProvider.activeSessionManager.saveSession(session)
    }

    override suspend fun saveStoredSessionVerified(session: UserSession): SessionSaveResult {
        val manager = SupabaseClientProvider.activeSessionManager
        return if (manager is SecureSessionManager) {
            manager.saveSessionVerified(session)
        } else {
            manager.saveSession(session)
            SessionSaveResult.Success
        }
    }

    override suspend fun deleteStoredSession() {
        SupabaseClientProvider.activeSessionManager.deleteSession()
    }

    override suspend fun signInWithEmail(email: String, password: String): String? {
        if (!isSupabaseKeyConfigured) {
            throw IllegalStateException("إعدادات الاتصال بخادم Supabase غير مكتملة (SUPABASE_KEY مفقود).")
        }
        supabase.auth.signInWith(Email) {
            this.email = email
            this.password = password
        }
        return currentUserIdOrNull()
            ?: supabase.auth.retrieveUserForCurrentSession(updateSession = true).id
    }

    override suspend fun importSession(session: UserSession, autoRefresh: Boolean, source: SessionSource) {
        supabase.auth.importSession(session, autoRefresh = autoRefresh, source = source)
    }

    override suspend fun refreshSession(refreshToken: String): UserSession =
        supabase.auth.refreshSession(refreshToken)

    override suspend fun retrieveUserIdForCurrentSession(): String? =
        supabase.auth.retrieveUserForCurrentSession(updateSession = true).id

    override suspend fun startAutoRefresh() {
        // SDK AuthImpl.sessionJob is intentionally disabled (alwaysAutoRefresh=false);
        // foreground refresh is coordinated deterministically by SupabaseLoginAuthService.
    }

    override fun stopAutoRefresh() {
        try {
            supabase.auth.stopAutoRefreshForCurrentSession()
        } catch (_: Exception) {}
    }

    override suspend fun signOut() {
        supabase.auth.signOut()
    }
}

open class LoginAuthService : SessionCoordinator {
    protected val sessionMutex = Mutex()
    protected val _persistenceWarning = MutableStateFlow<String?>(null)
    open val persistenceWarning: StateFlow<String?> = _persistenceWarning.asStateFlow()

    protected val _sessionInvalidatedEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    open val sessionInvalidatedEvents: SharedFlow<String> = _sessionInvalidatedEvents.asSharedFlow()

    open fun clearPersistenceWarning() {
        _persistenceWarning.value = null
    }

    override suspend fun ensureFreshSession(forceRefresh: Boolean): SessionPrepareResult? =
        prepareStoredSession(forceRefresh = forceRefresh)

    open suspend fun signIn(email: String, password: String): String? {
        return RealSupabaseAuthGateway.signInWithEmail(email, password)
    }

    open suspend fun awaitAuthInit() {
        supabase.auth.awaitInitialization()
    }

    open suspend fun getSessionUserId(): String? {
        return supabase.auth.currentUserOrNull()?.id
            ?: supabase.auth.currentSessionOrNull()?.user?.id
            ?: (supabase.auth.sessionStatus.value as? SessionStatus.Authenticated)?.session?.user?.id
            ?: run {
                try {
                    supabase.auth.retrieveUserForCurrentSession(updateSession = true).id
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
    }

    /**
     * Optional hook for concrete Supabase-backed auth services to deterministically load,
     * validate, and refresh persisted sessions before repository admin checks.
     * Returns null in legacy/mock subclasses so awaitAuthInit() + getSessionUserId() are used.
     */
    open suspend fun prepareStoredSession(forceRefresh: Boolean = false): SessionPrepareResult? = null

    open suspend fun hasPersistedSession(): Boolean = false

    open fun stopAutoRefresh() {}

    open suspend fun startAutoRefresh() {}

    open fun startForegroundAutoRefresh(
        scope: CoroutineScope,
        onInvalidated: (suspend (String) -> Unit)? = null
    ): Job? = null

    open fun isForegroundAutoRefreshActive(): Boolean = false

    open suspend fun restoreSessionResult(
        repository: IAdminRepository,
        forceRefresh: Boolean = false
    ): StartupSessionResult {
        return try {
            val prepared = prepareStoredSession(forceRefresh = forceRefresh)
            val userId = when (prepared) {
                is SessionPrepareResult.Ready -> prepared.userId
                is SessionPrepareResult.TransientError -> {
                    return StartupSessionResult.TransientError(prepared.message, prepared.isNetworkError)
                }
                is SessionPrepareResult.Invalidated -> {
                    return StartupSessionResult.SessionInvalidated(prepared.message)
                }
                SessionPrepareResult.NoSession -> {
                    return StartupSessionResult.NoSession
                }
                null -> {
                    try {
                        awaitAuthInit()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "awaitAuthInit encountered error: ${e.javaClass.simpleName}")
                    }
                    getSessionUserId()
                }
            }

            if (userId.isNullOrBlank()) {
                return StartupSessionResult.NoSession
            }

            verifyAdminWithSingleRefreshRetry(repository, userId, canRetryWithRefresh = prepared != null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error restoring session: ${e.javaClass.simpleName}")
            StartupSessionResult.TransientError(mapTransientSessionError(e), isNetworkError = isNetworkOrTimeoutException(e))
        }
    }

    private suspend fun verifyAdminWithSingleRefreshRetry(
        repository: IAdminRepository,
        userId: String,
        canRetryWithRefresh: Boolean
    ): StartupSessionResult {
        val admin = try {
            repository.verifyAdmin(userId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (canRetryWithRefresh && isConfirmedExpiredJwtOnApi(e)) {
                val refreshed = prepareStoredSession(forceRefresh = true)
                return when (refreshed) {
                    is SessionPrepareResult.Ready -> verifyAdminAfterRefresh(repository, refreshed.userId)
                    is SessionPrepareResult.TransientError ->
                        StartupSessionResult.TransientError(refreshed.message, refreshed.isNetworkError)
                    is SessionPrepareResult.Invalidated ->
                        StartupSessionResult.SessionInvalidated(refreshed.message)
                    SessionPrepareResult.NoSession, null ->
                        StartupSessionResult.SessionInvalidated("انتهت صلاحية الجلسة. يرجى تسجيل الدخول مجددًا.")
                }
            }
            Log.e(TAG, "Transient error verifying admin on startup: ${e.javaClass.simpleName}")
            // Do NOT call signOut() on network error/timeout/5xx; keep the stored session intact
            return StartupSessionResult.TransientError(
                message = mapTransientSessionError(e),
                isNetworkError = isNetworkOrTimeoutException(e)
            )
        }

        return if (admin != null && admin.is_active) {
            StartupSessionResult.Authenticated(userId)
        } else {
            // Verified that user is not authorized as an active Platform Admin -> sign out
            signOut()
            StartupSessionResult.Unauthorized("تم تعطيل صلاحية الإدارة لهذا الحساب أو لم يعد مصرحًا له بالدخول.")
        }
    }

    private suspend fun verifyAdminAfterRefresh(
        repository: IAdminRepository,
        userId: String
    ): StartupSessionResult {
        val admin = try {
            repository.verifyAdmin(userId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return StartupSessionResult.TransientError(
                message = mapTransientSessionError(e),
                isNetworkError = isNetworkOrTimeoutException(e)
            )
        }
        return if (admin != null && admin.is_active) {
            StartupSessionResult.Authenticated(userId)
        } else {
            signOut()
            StartupSessionResult.Unauthorized("تم تعطيل صلاحية الإدارة لهذا الحساب أو لم يعد مصرحًا له بالدخول.")
        }
    }

    open suspend fun checkExistingSessionAndVerifyAdmin(repository: IAdminRepository): Boolean {
        return restoreSessionResult(repository) is StartupSessionResult.Authenticated
    }

    open suspend fun signOut() {
        _persistenceWarning.value = null
        try {
            RealSupabaseAuthGateway.stopAutoRefresh()
        } catch (_: Exception) {}
        try {
            RealSupabaseAuthGateway.signOut()
        } catch (e: Exception) {
            Log.e(TAG, "SignOut cleanup error: ${e.javaClass.simpleName}")
        }
        try {
            RealSupabaseAuthGateway.deleteStoredSession()
        } catch (_: Exception) {}
    }

    companion object {
        private const val TAG = "LoginAuthService"

        fun isNetworkOrTimeoutException(e: Throwable): Boolean {
            if (e is TimeoutCancellationException ||
                e is UnknownHostException ||
                e is SocketTimeoutException ||
                e is ConnectException ||
                e is IOException
            ) {
                return true
            }
            val msg = e.message?.lowercase() ?: ""
            val cls = e.javaClass.simpleName.lowercase()
            return cls.contains("timeout") ||
                cls.contains("httprequest") ||
                msg.contains("timeout") ||
                msg.contains("timed out") ||
                msg.contains("unable to resolve host") ||
                msg.contains("failed to connect") ||
                msg.contains("connection") ||
                msg.contains("network") ||
                msg.contains("unreachable")
        }

        fun isConfirmedExpiredJwtOnApi(e: Throwable): Boolean {
            if (e is RestException && e.statusCode == 401) {
                return true
            }
            val msg = e.message?.lowercase() ?: ""
            return msg.contains("jwt expired") || msg.contains("invalid jwt")
        }

        fun isConfirmedRefreshTokenInvalidation(e: Throwable): Boolean {
            if (isNetworkOrTimeoutException(e)) return false
            if (e is AuthRestException) {
                if (e.statusCode == 429 || e.statusCode >= 500) return false
                when (e.errorCode) {
                    AuthErrorCode.SessionNotFound,
                    AuthErrorCode.UserNotFound,
                    AuthErrorCode.UserBanned,
                    AuthErrorCode.BadJwt,
                    AuthErrorCode.NoAuthorization -> return true
                    else -> Unit
                }
            }
            if (e is RestException) {
                if (e.statusCode == 429 || e.statusCode >= 500) return false
                val combined = "${e.error} ${e.message}".lowercase()
                if (e.statusCode in setOf(400, 401, 403)) {
                    if (combined.contains("invalid_grant") ||
                        combined.contains("invalid refresh token") ||
                        combined.contains("refresh token not found") ||
                        combined.contains("refresh_token_not_found") ||
                        combined.contains("already used") ||
                        combined.contains("refresh_token_already_used") ||
                        combined.contains("session_not_found") ||
                        combined.contains("session expired") ||
                        combined.contains("user_banned") ||
                        combined.contains("user not found") ||
                        combined.contains("bad_jwt") ||
                        e.statusCode == 401 ||
                        e.statusCode == 403
                    ) {
                        return true
                    }
                    if (combined.contains("refresh") || combined.contains("grant") || combined.contains("token")) {
                        return true
                    }
                }
            }
            return false
        }

        fun mapTransientSessionError(e: Throwable): String {
            return if (isNetworkOrTimeoutException(e)) {
                "تعذر الاتصال بالخادم للتحقق من جلسة الإدارة. يرجى التحقق من اتصال الإنترنت ثم إعادة المحاولة."
            } else if (e is RestException && (e.statusCode >= 500 || e.statusCode == 429)) {
                "خادم المصادقة غير متاح مؤقتًا (HTTP ${e.statusCode}). تم الاحتفاظ بجلستك؛ يرجى إعادة المحاولة."
            } else {
                "تعذر التحقق من الجلسة مؤقتًا. تم الاحتفاظ بجلستك؛ يرجى إعادة المحاولة."
            }
        }
    }
}

class SupabaseLoginAuthService(
    private val gateway: SupabaseAuthGateway = RealSupabaseAuthGateway,
    private val minAutoRefreshDelayMs: Long = DEFAULT_MIN_AUTO_REFRESH_DELAY_MS,
    private val transientRetryDelayMs: Long = DEFAULT_TRANSIENT_RETRY_DELAY_MS,
    private val nowEpochSecondsProvider: () -> Long = { Clock.System.now().epochSeconds }
) : LoginAuthService() {

    constructor(
        gateway: SupabaseAuthGateway,
        nowEpochSecondsProvider: () -> Long
    ) : this(
        gateway = gateway,
        minAutoRefreshDelayMs = DEFAULT_MIN_AUTO_REFRESH_DELAY_MS,
        transientRetryDelayMs = DEFAULT_TRANSIENT_RETRY_DELAY_MS,
        nowEpochSecondsProvider = nowEpochSecondsProvider
    )

    private var foregroundRefreshJob: Job? = null

    @Volatile
    private var isForegroundRefreshStopped: Boolean = false

    override suspend fun signIn(email: String, password: String): String? {
        return sessionMutex.withLock {
            val uid = gateway.signInWithEmail(email, password)
            val current = gateway.currentSessionOrNull()
            if (current != null) {
                val saveResult = gateway.saveStoredSessionVerified(current)
                applySaveResultWarning(saveResult, isRefresh = false)
            }
            uid
        }
    }

    override suspend fun hasPersistedSession(): Boolean {
        return gateway.currentSessionOrNull() != null || gateway.loadStoredSession() != null
    }

    override fun stopAutoRefresh() {
        isForegroundRefreshStopped = true
        foregroundRefreshJob?.cancel()
        foregroundRefreshJob = null
        try {
            gateway.stopAutoRefresh()
        } catch (_: Exception) {}
    }

    override suspend fun startAutoRefresh() {
        // No-op for SDK background job; foreground timer is started with lifecycle/viewmodel scope.
    }

    override fun isForegroundAutoRefreshActive(): Boolean = foregroundRefreshJob?.isActive == true

    override fun startForegroundAutoRefresh(
        scope: CoroutineScope,
        onInvalidated: (suspend (String) -> Unit)?
    ): Job {
        val existing = foregroundRefreshJob
        if (existing?.isActive == true && !isForegroundRefreshStopped) {
            return existing
        }
        isForegroundRefreshStopped = false
        val job = scope.launch {
            var retryDelayOverrideMs: Long? = null
            while (isActive && !isForegroundRefreshStopped) {
                // A transient failure must retry after its backoff, not after both the
                // backoff and the normal token-expiry interval.
                val delayMs = retryDelayOverrideMs ?: computeNextRefreshDelayMs()
                retryDelayOverrideMs = null
                if (delayMs == null) {
                    break
                }
                delay(delayMs)
                if (!isActive || isForegroundRefreshStopped) break

                when (val result = prepareStoredSession(forceRefresh = true)) {
                    is SessionPrepareResult.Ready -> {
                        // The rotated token determines the next normal refresh interval.
                    }
                    is SessionPrepareResult.TransientError -> {
                        // Preserve the stored session and schedule exactly one backoff delay.
                        retryDelayOverrideMs = transientRetryDelayMs
                    }
                    is SessionPrepareResult.Invalidated -> {
                        onInvalidated?.invoke(result.message)
                        break
                    }
                    SessionPrepareResult.NoSession -> {
                        onInvalidated?.invoke("انتهت صلاحية الجلسة. يرجى تسجيل الدخول مجددًا.")
                        break
                    }
                }
            }
        }
        foregroundRefreshJob = job
        return job
    }

    private suspend fun computeNextRefreshDelayMs(): Long? {
        val session = gateway.currentSessionOrNull() ?: gateway.loadStoredSession() ?: return null
        val nowSec = nowEpochSecondsProvider()
        val targetRefreshSec = session.expiresAt.epochSeconds - EXPIRY_SAFETY_MARGIN_SECONDS
        val waitMs = (targetRefreshSec - nowSec) * 1000L
        return maxOf(minAutoRefreshDelayMs, waitMs)
    }

    private fun applySaveResultWarning(result: SessionSaveResult, isRefresh: Boolean) {
        when (result) {
            is SessionSaveResult.Success -> _persistenceWarning.value = null
            is SessionSaveResult.Failure -> {
                val actionLabel = if (isRefresh) {
                    "تم تجديد الجلسة على الخادم، لكن تعذر حفظ رمز التحديث الجديد على الجهاز"
                } else {
                    "تم تسجيل الدخول بنجاح، لكن تعذر حفظ الجلسة في التخزين المشفر"
                }
                _persistenceWarning.value =
                    "$actionLabel (${result.reason.toArabicDescription()}). ستبقى الجلسة نشطة حاليًا، وقد تحتاج لإعادة الدخول عند إغلاق التطبيق."
            }
        }
    }

    override suspend fun prepareStoredSession(forceRefresh: Boolean): SessionPrepareResult {
        return sessionMutex.withLock {
            val inMemorySession = gateway.currentSessionOrNull()
            val storedSession = inMemorySession ?: gateway.loadStoredSession()
                ?: return@withLock SessionPrepareResult.NoSession

            val nowSec = nowEpochSecondsProvider()
            val expiresAtSec = storedSession.expiresAt.epochSeconds
            val needsRefresh = forceRefresh || expiresAtSec <= (nowSec + EXPIRY_SAFETY_MARGIN_SECONDS)

            if (!needsRefresh) {
                if (inMemorySession == null || !gateway.isSessionStatusAuthenticated()) {
                    try {
                        // autoRefresh = false guarantees gotrue-kt never spawns uncoordinated sessionJob
                        gateway.importSession(
                            session = storedSession,
                            autoRefresh = false,
                            source = SessionSource.Storage
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return@withLock handleRefreshOrImportFailure(e)
                    }
                }

                val uid = storedSession.user?.id
                    ?: gateway.currentUserIdOrNull()
                    ?: try {
                        gateway.retrieveUserIdForCurrentSession()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        return@withLock handleRefreshOrImportFailure(e)
                    }

                return@withLock if (uid.isNullOrBlank()) {
                    SessionPrepareResult.TransientError(
                        "تعذر قراءة بيانات حساب المدير من الجلسة. يرجى إعادة المحاولة.",
                        isNetworkError = false
                    )
                } else {
                    SessionPrepareResult.Ready(uid)
                }
            }

            // Access token is expired or near expiry -> refresh using Refresh Token
            if (storedSession.refreshToken.isBlank()) {
                clearSessionSafely()
                val msg = "انتهت صلاحية الجلسة. يرجى تسجيل الدخول مجددًا."
                _sessionInvalidatedEvents.tryEmit(msg)
                return@withLock SessionPrepareResult.Invalidated(msg)
            }

            return@withLock try {
                val refreshed = gateway.refreshSession(storedSession.refreshToken)
                gateway.importSession(
                    session = refreshed,
                    autoRefresh = false,
                    source = SessionSource.Refresh(storedSession)
                )
                // Verify synchronous encrypted persistence before considering rotation persisted
                val saveResult = gateway.saveStoredSessionVerified(refreshed)
                applySaveResultWarning(saveResult, isRefresh = true)

                val uid = refreshed.user?.id
                    ?: gateway.currentUserIdOrNull()
                    ?: gateway.retrieveUserIdForCurrentSession()
                if (uid.isNullOrBlank()) {
                    SessionPrepareResult.TransientError(
                        "تعذر تأكيد هوية المدير بعد تجديد الجلسة. يرجى إعادة المحاولة.",
                        isNetworkError = false
                    )
                } else {
                    SessionPrepareResult.Ready(uid)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleRefreshOrImportFailure(e)
            }
        }
    }

    private suspend fun handleRefreshOrImportFailure(e: Exception): SessionPrepareResult {
        if (isConfirmedRefreshTokenInvalidation(e)) {
            Log.w(TAG, "Confirmed refresh token invalidation (${e.javaClass.simpleName}); clearing session")
            clearSessionSafely()
            val msg = "انتهت صلاحية الجلسة أو تم إلغاؤها. يرجى تسجيل الدخول مجددًا."
            _sessionInvalidatedEvents.tryEmit(msg)
            return SessionPrepareResult.Invalidated(msg)
        }
        Log.w(TAG, "Transient failure restoring/refreshing session (${e.javaClass.simpleName}); keeping stored session")
        return SessionPrepareResult.TransientError(
            message = mapTransientSessionError(e),
            isNetworkError = isNetworkOrTimeoutException(e)
        )
    }

    private suspend fun clearSessionSafely() {
        stopAutoRefresh()
        _persistenceWarning.value = null
        try {
            gateway.signOut()
        } catch (_: Exception) {}
        try {
            gateway.deleteStoredSession()
        } catch (_: Exception) {}
    }

    override suspend fun signOut() {
        sessionMutex.withLock {
            clearSessionSafely()
        }
    }

    companion object {
        private const val TAG = "SupabaseLoginAuthSvc"
        private const val EXPIRY_SAFETY_MARGIN_SECONDS = 60L
        const val DEFAULT_MIN_AUTO_REFRESH_DELAY_MS = 5_000L
        const val DEFAULT_TRANSIENT_RETRY_DELAY_MS = 60_000L
    }
}

object AppSessionAuthServiceRegistry {
    val defaultService: SupabaseLoginAuthService by lazy {
        SupabaseLoginAuthService()
    }
}

class LoginViewModel(
    private val repository: IAdminRepository = AdminRepository(),
    private val authService: LoginAuthService = AppSessionAuthServiceRegistry.defaultService
) : ViewModel() {
    private val TAG = "LoginViewModel"
    private val _uiState = MutableStateFlow<LoginState>(LoginState.Idle)
    val uiState = _uiState.asStateFlow()

    private val _startupAuthState = MutableStateFlow<StartupAuthState>(StartupAuthState.Checking)
    val startupAuthState = _startupAuthState.asStateFlow()

    val sessionPersistenceWarning: StateFlow<String?> = authService.persistenceWarning

    @Volatile
    private var startupCheckStarted = false

    @Volatile
    private var isManualLogoutInProgress = false

    init {
        viewModelScope.launch {
            authService.sessionInvalidatedEvents.collect { msg ->
                if (!isManualLogoutInProgress && _startupAuthState.value is StartupAuthState.Authenticated) {
                    _uiState.value = LoginState.Idle
                    _startupAuthState.value = StartupAuthState.Unauthenticated(msg)
                }
            }
        }
    }

    fun dismissPersistenceWarning() {
        authService.clearPersistenceWarning()
    }

    fun validateInput(email: String, password: String): String? {
        val trimmedEmail = email.trim()
        if (trimmedEmail.isEmpty()) {
            return "يرجى إدخال البريد الإلكتروني."
        }
        val emailRegex = "^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\$".toRegex()
        if (!trimmedEmail.matches(emailRegex)) {
            return "صيغة البريد الإلكتروني غير صحيحة."
        }
        if (password.isEmpty()) {
            return "يرجى إدخال كلمة المرور."
        }
        return null
    }

    fun restoreSessionOnStartupIfNeeded() {
        if (startupCheckStarted && _startupAuthState.value !is StartupAuthState.Checking) {
            return
        }
        if (startupCheckStarted && _startupAuthState.value is StartupAuthState.Checking) {
            return
        }
        startupCheckStarted = true
        runStartupSessionRestore()
    }

    fun retryStartupSessionCheck() {
        if (_startupAuthState.value is StartupAuthState.Checking) return
        startupCheckStarted = true
        runStartupSessionRestore()
    }

    private fun startForegroundSessionRefreshLoop() {
        authService.startForegroundAutoRefresh(viewModelScope) { invalidMsg ->
            if (!isManualLogoutInProgress) {
                _uiState.value = LoginState.Idle
                _startupAuthState.value = StartupAuthState.Unauthenticated(invalidMsg)
            }
        }
    }

    private fun runStartupSessionRestore() {
        viewModelScope.launch {
            _startupAuthState.value = StartupAuthState.Checking
            val resolvedState = when (val result = authService.restoreSessionResult(repository)) {
                is StartupSessionResult.Authenticated -> StartupAuthState.Authenticated
                is StartupSessionResult.TransientError -> StartupAuthState.TransientError(
                    message = result.message,
                    isNetworkError = result.isNetworkError
                )
                is StartupSessionResult.SessionInvalidated -> StartupAuthState.Unauthenticated(result.message)
                is StartupSessionResult.Unauthorized -> StartupAuthState.Unauthenticated(result.message)
                StartupSessionResult.NoSession -> StartupAuthState.Unauthenticated(null)
            }
            _startupAuthState.value = resolvedState
            if (resolvedState is StartupAuthState.Authenticated) {
                startForegroundSessionRefreshLoop()
            } else {
                authService.stopAutoRefresh()
            }
        }
    }

    suspend fun checkSessionOnStartup(): Boolean {
        return authService.checkExistingSessionAndVerifyAdmin(repository)
    }

    suspend fun ensureSessionFreshAndAuthorizedOnResume() {
        if (_startupAuthState.value !is StartupAuthState.Authenticated) return
        when (val result = authService.restoreSessionResult(repository, forceRefresh = false)) {
            is StartupSessionResult.Authenticated -> {
                startForegroundSessionRefreshLoop()
            }
            is StartupSessionResult.TransientError -> {
                // Keep authenticated session intact on transient offline/5xx error while in app
                Log.w(TAG, "Resume session/admin check hit transient error; keeping session intact")
                startForegroundSessionRefreshLoop()
            }
            is StartupSessionResult.SessionInvalidated -> {
                authService.stopAutoRefresh()
                _uiState.value = LoginState.Idle
                _startupAuthState.value = StartupAuthState.Unauthenticated(result.message)
            }
            is StartupSessionResult.Unauthorized -> {
                authService.stopAutoRefresh()
                _uiState.value = LoginState.Idle
                _startupAuthState.value = StartupAuthState.Unauthenticated(result.message)
            }
            StartupSessionResult.NoSession -> {
                authService.stopAutoRefresh()
                _uiState.value = LoginState.Idle
                _startupAuthState.value = StartupAuthState.Unauthenticated(
                    "انتهت صلاحية الجلسة. يرجى تسجيل الدخول مجددًا."
                )
            }
        }
    }

    fun pauseAutoRefreshOnBackground() {
        authService.stopAutoRefresh()
    }

    suspend fun handleExternalNotAuthenticated() {
        if (isManualLogoutInProgress) return
        if (_startupAuthState.value !is StartupAuthState.Authenticated) return
        if (authService.hasPersistedSession()) {
            when (val result = authService.restoreSessionResult(repository, forceRefresh = true)) {
                is StartupSessionResult.Authenticated -> {
                    startForegroundSessionRefreshLoop()
                    return
                }
                is StartupSessionResult.TransientError -> {
                    authService.stopAutoRefresh()
                    _startupAuthState.value = StartupAuthState.TransientError(
                        message = result.message,
                        isNetworkError = result.isNetworkError
                    )
                    return
                }
                is StartupSessionResult.SessionInvalidated -> {
                    authService.stopAutoRefresh()
                    _uiState.value = LoginState.Idle
                    _startupAuthState.value = StartupAuthState.Unauthenticated(result.message)
                    return
                }
                is StartupSessionResult.Unauthorized -> {
                    authService.stopAutoRefresh()
                    _uiState.value = LoginState.Idle
                    _startupAuthState.value = StartupAuthState.Unauthenticated(result.message)
                    return
                }
                StartupSessionResult.NoSession -> Unit
            }
        }
        authService.stopAutoRefresh()
        _uiState.value = LoginState.Idle
        _startupAuthState.value = StartupAuthState.Unauthenticated(
            "انتهت صلاحية الجلسة أو تم إلغاؤها. يرجى تسجيل الدخول مجددًا."
        )
    }

    fun markAuthenticatedFromLogin() {
        startupCheckStarted = true
        _startupAuthState.value = StartupAuthState.Authenticated
        startForegroundSessionRefreshLoop()
    }

    suspend fun switchAccountAfterTransientError() {
        isManualLogoutInProgress = true
        try {
            authService.stopAutoRefresh()
            authService.signOut()
            _uiState.value = LoginState.Idle
            _startupAuthState.value = StartupAuthState.Unauthenticated(null)
        } finally {
            isManualLogoutInProgress = false
        }
    }

    fun login(email: String, password: String) {
        if (_uiState.value is LoginState.Loading) return

        val validationError = validateInput(email, password)
        if (validationError != null) {
            _uiState.value = LoginState.Error(validationError)
            return
        }

        val trimmedEmail = email.trim()

        viewModelScope.launch {
            _uiState.value = LoginState.Loading
            try {
                val userId = authService.signIn(trimmedEmail, password)
                if (userId.isNullOrBlank()) {
                    authService.signOut()
                    _uiState.value = LoginState.Error("تعذر التحقق من حساب المستخدم.")
                    return@launch
                }

                val admin = repository.verifyAdmin(userId)
                if (admin != null && admin.is_active) {
                    _uiState.value = LoginState.Success
                    _startupAuthState.value = StartupAuthState.Authenticated
                    startForegroundSessionRefreshLoop()
                } else {
                    authService.signOut()
                    _uiState.value = LoginState.Error("هذا الحساب غير مصرح له بالدخول إلى لوحة الإدارة.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val friendlyMessage = mapToUserFriendlyErrorMessage(e)
                _uiState.value = LoginState.Error(friendlyMessage)
            }
        }
    }

    fun mapToUserFriendlyErrorMessage(e: Exception): String {
        val msg = e.message?.lowercase() ?: ""
        return when {
            msg.contains("supabase_key") -> e.message ?: "إعدادات الخادم غير مكتملة."
            msg.contains("invalid login credentials") || msg.contains("invalid_grant") || msg.contains("invalid email or password") ->
                "البريد الإلكتروني أو كلمة المرور غير صحيحة."
            msg.contains("email not confirmed") ->
                "البريد الإلكتروني لم يتم تأكيده بعد."
            msg.contains("rate limit") || msg.contains("too many requests") || msg.contains("429") ->
                "تم تجاوز الحد المسموح من المحاولات. يرجى المحاولة لاحقاً."
            e is UnknownHostException || e is SocketTimeoutException || e is IOException ||
                msg.contains("timeout") || msg.contains("network") || msg.contains("connect") || msg.contains("resolve host") ->
                "تعذر الاتصال بالخادم. يرجى التحقق من اتصال الإنترنت."
            msg.contains("500") || msg.contains("502") || msg.contains("503") || msg.contains("internal") ->
                "حدث خطأ في خادم النظام. يرجى المحاولة لاحقاً."
            else ->
                "حدث خطأ أثناء تسجيل الدخول. يرجى المحاولة مرة أخرى."
        }
    }

    suspend fun logout() {
        isManualLogoutInProgress = true
        try {
            authService.stopAutoRefresh()
            authService.signOut()
            _uiState.value = LoginState.Idle
            _startupAuthState.value = StartupAuthState.Unauthenticated(null)
        } finally {
            isManualLogoutInProgress = false
        }
    }

    override fun onCleared() {
        authService.stopAutoRefresh()
        super.onCleared()
    }

    fun resetState() {
        _uiState.value = LoginState.Idle
    }
}

sealed class LoginState {
    object Idle : LoginState()
    object Loading : LoginState()
    object Success : LoginState()
    data class Error(val message: String) : LoginState()
}
