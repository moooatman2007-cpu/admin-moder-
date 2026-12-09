package com.example.alerts

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.data.SupabaseClientProvider
import com.example.repository.AdminRepository
import com.example.ui.AppSessionAuthServiceRegistry
import com.example.ui.SessionPrepareResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AlertMonitorForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == SystemNotificationHelper.ACTION_STOP_LIVE_MONITOR) {
            serviceScope.launch {
                DataStoreAlertDeduplicationStore(applicationContext).setLiveMonitorEnabled(false)
            }
            stopServiceCleanly()
            return START_NOT_STICKY
        }

        SupabaseClientProvider.initialize(applicationContext)
        SystemNotificationHelper.createNotificationChannels(applicationContext)
        promoteToForeground(statusLine = "جاري مراقبة طلبات الدفع والمدرسين كل 30 ثانية")

        if (monitorJob?.isActive != true) {
            _isRunningFlow.value = true
            monitorJob = serviceScope.launch {
                runMonitorLoop()
            }
        }
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.i(TAG, "Foreground service timeout reached for type=$fgsType, stopping cleanly")
        stopServiceCleanly()
    }

    override fun onDestroy() {
        _isRunningFlow.value = false
        monitorJob?.cancel()
        monitorJob = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground(statusLine: String?) {
        val notification = SystemNotificationHelper.buildLiveMonitorOngoingNotification(
            context = applicationContext,
            statusLine = statusLine
        )
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            SystemNotificationHelper.LIVE_MONITOR_NOTIFICATION_ID,
            notification,
            type
        )
    }

    private suspend fun runMonitorLoop() {
        val store = DataStoreAlertDeduplicationStore(applicationContext)
        val repository = AdminRepository()
        val engine = BackgroundAlertEngine(repository = repository, store = store)

        try {
            // Brief initial delay so UI interactions settle cleanly
            delay(2_000L)
            while (serviceScope.isActive) {
                if (!store.isLiveMonitorEnabled()) {
                    stopServiceCleanly()
                    return
                }

                val prep = AppSessionAuthServiceRegistry.defaultService.prepareStoredSession(forceRefresh = false)
                when (prep) {
                    is SessionPrepareResult.Invalidated,
                    SessionPrepareResult.NoSession,
                    null -> {
                        store.setLiveMonitorEnabled(false)
                        stopServiceCleanly()
                        return
                    }
                    is SessionPrepareResult.TransientError -> {
                        updateOngoingStatus("بانتظار عودة الاتصال بالإنترنت...")
                    }
                    is SessionPrepareResult.Ready -> {
                        val result = engine.checkOnce()
                        if (result.authInvalidated) {
                            store.setLiveMonitorEnabled(false)
                            stopServiceCleanly()
                            return
                        }
                        if (result.paymentFetchSucceeded || result.teacherFetchSucceeded || result.adminInboxFetchSucceeded) {
                            store.recordBackgroundCheckTimestamp()
                            val formattedTime = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                            updateOngoingStatus("آخر فحص ناجح: $formattedTime")
                        }
                        result.notifications.forEach { payload ->
                            SystemNotificationHelper.showPayloadNotification(applicationContext, payload)
                        }
                    }
                }

                delay(POLL_INTERVAL_MS)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Live monitor loop ended unexpectedly: ${e.javaClass.simpleName}")
            stopServiceCleanly()
        }
    }

    private fun updateOngoingStatus(statusLine: String) {
        if (!SystemNotificationHelper.areAppNotificationsEnabled(applicationContext)) return
        try {
            val notification = SystemNotificationHelper.buildLiveMonitorOngoingNotification(
                context = applicationContext,
                statusLine = statusLine
            )
            NotificationManagerCompat.from(applicationContext).notify(
                SystemNotificationHelper.LIVE_MONITOR_NOTIFICATION_ID,
                notification
            )
        } catch (_: SecurityException) {
            // Ignored if permission was revoked while running
        }
    }

    private fun stopServiceCleanly() {
        _isRunningFlow.value = false
        monitorJob?.cancel()
        monitorJob = null
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        stopSelf()
    }

    companion object {
        private const val TAG = "AlertMonitorFGS"
        private const val POLL_INTERVAL_MS = 30_000L

        private val _isRunningFlow = MutableStateFlow(false)
        val isRunningFlow: StateFlow<Boolean> = _isRunningFlow.asStateFlow()

        fun start(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, AlertMonitorForegroundService::class.java)
            ContextCompat.startForegroundService(appContext, intent)
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            _isRunningFlow.value = false
            appContext.stopService(Intent(appContext, AlertMonitorForegroundService::class.java))
        }
    }
}
