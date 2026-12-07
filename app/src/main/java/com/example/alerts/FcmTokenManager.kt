package com.example.alerts

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.repository.AdminRepository
import com.example.repository.IAdminRepository
import com.example.ui.AppSessionAuthServiceRegistry
import com.example.ui.SessionPrepareResult
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

object FcmTokenManager {
    private const val TAG = "FcmTokenManager"

    fun isFirebaseConfigured(context: Context): Boolean {
        return try {
            FirebaseApp.getApps(context.applicationContext).isNotEmpty()
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun syncTokenIfAvailable(
        context: Context,
        repository: IAdminRepository = AdminRepository()
    ): Boolean {
        val appContext = context.applicationContext
        if (!isFirebaseConfigured(appContext)) {
            return false
        }
        val token = fetchCurrentToken() ?: return false
        return syncSpecificToken(appContext, token, repository)
    }

    suspend fun syncSpecificToken(
        context: Context,
        token: String,
        repository: IAdminRepository = AdminRepository()
    ): Boolean {
        val cleanToken = token.trim()
        if (cleanToken.isEmpty()) return false

        val appContext = context.applicationContext
        val store = DataStoreAlertDeduplicationStore(appContext)
        val alreadySynced = store.getLastSyncedFcmToken()
        if (alreadySynced == cleanToken) {
            return true
        }

        val prep = AppSessionAuthServiceRegistry.defaultService.prepareStoredSession(forceRefresh = false)
        if (prep !is SessionPrepareResult.Ready) {
            return false
        }

        return try {
            val deviceLabel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
            val saved = repository.upsertFcmToken(cleanToken, deviceLabel)
            if (saved) {
                store.setLastSyncedFcmToken(cleanToken)
            }
            saved
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "FCM token sync deferred: ${e.javaClass.simpleName}")
            false
        }
    }

    suspend fun deactivateCurrentTokenOnLogout(
        context: Context,
        repository: IAdminRepository = AdminRepository()
    ) {
        val appContext = context.applicationContext
        val store = DataStoreAlertDeduplicationStore(appContext)
        val cachedToken = store.getLastSyncedFcmToken()
        val tokenToDeactivate = cachedToken ?: if (isFirebaseConfigured(appContext)) fetchCurrentToken() else null
        if (!tokenToDeactivate.isNullOrBlank()) {
            try {
                repository.deactivateFcmToken(tokenToDeactivate)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        store.setLastSyncedFcmToken(null)
    }

    private suspend fun fetchCurrentToken(): String? = suspendCancellableCoroutine { cont ->
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (!cont.isActive) return@addOnCompleteListener
                if (task.isSuccessful) {
                    cont.resume(task.result?.trim()?.takeIf { it.isNotEmpty() })
                } else {
                    cont.resume(null)
                }
            }
        } catch (_: Throwable) {
            if (cont.isActive) cont.resume(null)
        }
    }
}
