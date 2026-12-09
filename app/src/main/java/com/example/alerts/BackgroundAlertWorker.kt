package com.example.alerts

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.SupabaseClientProvider
import com.example.repository.AdminRepository
import com.example.ui.AppSessionAuthServiceRegistry
import com.example.ui.SessionPrepareResult
import io.github.jan.supabase.exceptions.RestException
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.util.concurrent.TimeUnit

class BackgroundAlertWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            SupabaseClientProvider.initialize(applicationContext)
            SystemNotificationHelper.createNotificationChannels(applicationContext)

            val store = DataStoreAlertDeduplicationStore(applicationContext)
            if (!store.isBackgroundAlertsEnabled()) {
                return Result.success()
            }

            val authService = AppSessionAuthServiceRegistry.defaultService
            val prep = authService.prepareStoredSession(forceRefresh = false)
            when (prep) {
                is SessionPrepareResult.Ready -> Unit
                is SessionPrepareResult.TransientError -> return Result.retry()
                is SessionPrepareResult.Invalidated,
                SessionPrepareResult.NoSession,
                null -> return Result.success()
            }

            val repository = AdminRepository()
            val isAuthorizedAdmin = try {
                repository.isAdmin()
            } catch (e: CancellationException) {
                throw e
            } catch (e: RestException) {
                return if (e.statusCode == 401 || e.statusCode == 403) {
                    Result.success()
                } else {
                    Result.retry()
                }
            } catch (_: IOException) {
                return Result.retry()
            } catch (_: Exception) {
                return Result.retry()
            }

            if (!isAuthorizedAdmin) {
                return Result.success()
            }

            val engine = BackgroundAlertEngine(repository = repository, store = store)
            val result = engine.checkOnce()

            if (result.paymentFetchSucceeded || result.teacherFetchSucceeded || result.adminInboxFetchSucceeded) {
                store.recordBackgroundCheckTimestamp()
            }

            result.notifications.forEach { payload ->
                SystemNotificationHelper.showPayloadNotification(applicationContext, payload)
            }

            if (result.shouldRetryWork && runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "BackgroundAlertWorker failed: ${e.javaClass.simpleName}")
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.success()
        }
    }

    companion object {
        private const val TAG = "BackgroundAlertWorker"
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}

object BackgroundAlertScheduler {
    const val PERIODIC_WORK_NAME = "midar_admin_periodic_background_alerts"
    const val ONE_TIME_WORK_NAME = "midar_admin_immediate_background_check"

    fun schedulePeriodicAlerts(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<BackgroundAlertWorker>(
            15,
            TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun triggerImmediateCheck(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<BackgroundAlertWorker>()
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            ONE_TIME_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancelAlerts(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
        wm.cancelUniqueWork(ONE_TIME_WORK_NAME)
    }
}
