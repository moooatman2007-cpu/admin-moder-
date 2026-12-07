package com.example.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import io.github.jan.supabase.gotrue.SessionManager
import io.github.jan.supabase.gotrue.user.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class SessionSaveFailureReason {
    INVALID_SESSION,
    CIPHER_ERROR,
    COMMIT_FAILED,
    UNEXPECTED_ERROR;

    fun toArabicDescription(): String = when (this) {
        INVALID_SESSION -> "بيانات الجلسة غير مكتملة"
        CIPHER_ERROR -> "خطأ في التشفير أو مخزن المفاتيح (Keystore)"
        COMMIT_FAILED -> "فشل الكتابة الفورية على التخزين المحلي (commit=false)"
        UNEXPECTED_ERROR -> "خطأ غير متوقع في الحفظ"
    }
}

sealed class SessionSaveResult {
    object Success : SessionSaveResult()
    data class Failure(
        val reason: SessionSaveFailureReason,
        val causeName: String? = null
    ) : SessionSaveResult()

    val isSuccess: Boolean get() = this is Success
}

interface SessionCipher {
    fun encrypt(plainText: String): String
    fun decrypt(cipherPayload: String): String?
}

interface SessionKeyValueStore {
    suspend fun getString(key: String): String?
    suspend fun putStringCommit(key: String, value: String): Boolean
    suspend fun removeCommit(key: String): Boolean
}

class CommitSharedPreferencesStore(
    context: Context,
    prefsName: String = SECURE_PREFS_FILE_NAME
) : SessionKeyValueStore {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override suspend fun getString(key: String): String? = withContext(Dispatchers.IO) {
        prefs.getString(key, null)
    }

    override suspend fun putStringCommit(key: String, value: String): Boolean =
        withContext(Dispatchers.IO) {
            prefs.edit().putString(key, value).commit()
        }

    override suspend fun removeCommit(key: String): Boolean =
        withContext(Dispatchers.IO) {
            prefs.edit().remove(key).commit()
        }

    companion object {
        const val SECURE_PREFS_FILE_NAME = "midar_admin_secure_auth_prefs"
    }
}

class AndroidKeystoreSessionCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : SessionCipher {

    override fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encryptedBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val cipherB64 = Base64.encodeToString(encryptedBytes, Base64.NO_WRAP)
        return "$PAYLOAD_VERSION:$ivB64:$cipherB64"
    }

    override fun decrypt(cipherPayload: String): String? {
        return try {
            val parts = cipherPayload.split(':')
            if (parts.size != 3 || parts[0] != PAYLOAD_VERSION) {
                return null
            }
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val encryptedBytes = Base64.decode(parts[2], Base64.NO_WRAP)
            val key = getExistingSecretKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            val plainBytes = cipher.doFinal(encryptedBytes)
            String(plainBytes, StandardCharsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decrypt persisted session: ${e.javaClass.simpleName}")
            null
        }
    }

    @Synchronized
    private fun getExistingSecretKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(keyAlias, null) as? SecretKey
    }

    @Synchronized
    private fun getOrCreateSecretKey(): SecretKey {
        getExistingSecretKey()?.let { return it }
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val TAG = "KeystoreSessionCipher"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "midar_admin_session_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val PAYLOAD_VERSION = "v1"
    }
}

class SecureSessionManager(
    private val store: SessionKeyValueStore,
    private val cipher: SessionCipher,
    private val legacyStore: SessionKeyValueStore? = null,
    private val legacySessionKey: String? = null,
    private val json: Json = defaultSessionJson
) : SessionManager {

    private val mutex = Mutex()
    private val _lastPersistenceWarning = MutableStateFlow<String?>(null)
    val lastPersistenceWarning: StateFlow<String?> = _lastPersistenceWarning.asStateFlow()

    fun clearPersistenceWarning() {
        _lastPersistenceWarning.value = null
    }

    override suspend fun saveSession(session: UserSession) {
        saveSessionVerified(session)
    }

    suspend fun saveSessionVerified(session: UserSession): SessionSaveResult = mutex.withLock {
        if (session.accessToken.isBlank() || session.refreshToken.isBlank()) {
            val failure = SessionSaveResult.Failure(SessionSaveFailureReason.INVALID_SESSION)
            _lastPersistenceWarning.value =
                "تعذر حفظ الجلسة محليًا (${failure.reason.toArabicDescription()}). قد يُطلب منك إعادة تسجيل الدخول لاحقًا."
            return@withLock failure
        }

        val encrypted = try {
            val encoded = json.encodeToString(UserSession.serializer(), session)
            cipher.encrypt(encoded)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to encrypt session before save: ${e.javaClass.simpleName}")
            val failure = SessionSaveResult.Failure(
                reason = SessionSaveFailureReason.CIPHER_ERROR,
                causeName = e.javaClass.simpleName
            )
            _lastPersistenceWarning.value =
                "تعذر تشفير الجلسة وحفظها على الجهاز (${failure.reason.toArabicDescription()}). ستبقى جلستك نشطة حاليًا، وقد تحتاج لإعادة الدخول عند إغلاق التطبيق."
            return@withLock failure
        }

        return@withLock try {
            var committed = store.putStringCommit(SESSION_PREF_KEY, encrypted)
            if (!committed) {
                Log.w(TAG, "SharedPreferences commit returned false on first attempt; retrying once")
                committed = store.putStringCommit(SESSION_PREF_KEY, encrypted)
            }
            if (!committed) {
                Log.w(TAG, "SharedPreferences commit returned false after retry while saving session")
                val failure = SessionSaveResult.Failure(SessionSaveFailureReason.COMMIT_FAILED)
                _lastPersistenceWarning.value =
                    "تعذر كتابة الجلسة المشفرة على التخزين المحلي. ستبقى الجلسة نشطة حاليًا، لكن قد لا تُحفظ بعد إغلاق التطبيق."
                return@withLock failure
            }
            if (legacyStore != null && !legacySessionKey.isNullOrBlank()) {
                try {
                    legacyStore.removeCommit(legacySessionKey)
                } catch (_: Exception) {}
            }
            _lastPersistenceWarning.value = null
            SessionSaveResult.Success
        } catch (e: Exception) {
            Log.e(TAG, "Failed to commit encrypted session: ${e.javaClass.simpleName}")
            val failure = SessionSaveResult.Failure(
                reason = SessionSaveFailureReason.UNEXPECTED_ERROR,
                causeName = e.javaClass.simpleName
            )
            _lastPersistenceWarning.value =
                "حدث خطأ غير متوقع أثناء حفظ الجلسة على الجهاز. ستبقى الجلسة نشطة حاليًا فقط."
            failure
        }
    }

    override suspend fun loadSession(): UserSession? = mutex.withLock {
        val encrypted = store.getString(SESSION_PREF_KEY)
        if (!encrypted.isNullOrBlank()) {
            val decrypted = cipher.decrypt(encrypted)
            if (!decrypted.isNullOrBlank()) {
                return@withLock decodeSession(decrypted)
            }
            // Corrupt/unrecoverable ciphertext (e.g., OS key reset); remove broken blob cleanly
            store.removeCommit(SESSION_PREF_KEY)
            return@withLock null
        }

        // One-time migration from legacy unencrypted multiplatform-settings SharedPreferences
        if (legacyStore != null && !legacySessionKey.isNullOrBlank()) {
            val legacyRaw = legacyStore.getString(legacySessionKey)
            if (!legacyRaw.isNullOrBlank()) {
                val migrated = decodeSession(legacyRaw)
                if (migrated != null) {
                    try {
                        val encryptedMigrated = cipher.encrypt(legacyRaw)
                        if (store.putStringCommit(SESSION_PREF_KEY, encryptedMigrated)) {
                            legacyStore.removeCommit(legacySessionKey)
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Legacy session encryption migration skipped: ${e.javaClass.simpleName}")
                    }
                    return@withLock migrated
                }
            }
        }
        null
    }

    override suspend fun deleteSession() {
        mutex.withLock {
            _lastPersistenceWarning.value = null
            try {
                store.removeCommit(SESSION_PREF_KEY)
                if (legacyStore != null && !legacySessionKey.isNullOrBlank()) {
                    legacyStore.removeCommit(legacySessionKey)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to clear persisted session: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun decodeSession(rawJson: String): UserSession? {
        return try {
            json.decodeFromString(UserSession.serializer(), rawJson)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to deserialize persisted session: ${e.javaClass.simpleName}")
            null
        }
    }

    companion object {
        private const val TAG = "SecureSessionManager"
        const val SESSION_PREF_KEY = "midar_admin_encrypted_user_session"

        val defaultSessionJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            coerceInputValues = true
        }

        fun createAndroidDefault(context: Context, supabaseUrl: String): SecureSessionManager {
            val appCtx = context.applicationContext
            val secureStore = CommitSharedPreferencesStore(
                context = appCtx,
                prefsName = CommitSharedPreferencesStore.SECURE_PREFS_FILE_NAME
            )
            val legacyPrefsName = "${appCtx.packageName}_preferences"
            val legacyStore = CommitSharedPreferencesStore(
                context = appCtx,
                prefsName = legacyPrefsName
            )
            val sanitizedUrlKey = "sb-" + supabaseUrl
                .removeSuffix("/")
                .replace('/', '-')
                .replace('.', '-') + "-session"

            return SecureSessionManager(
                store = secureStore,
                cipher = AndroidKeystoreSessionCipher(),
                legacyStore = legacyStore,
                legacySessionKey = sanitizedUrlKey
            )
        }
    }
}
