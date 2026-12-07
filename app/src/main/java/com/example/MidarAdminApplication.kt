package com.example

import android.app.Application
import com.example.alerts.SystemNotificationHelper
import com.example.data.SupabaseClientProvider

class MidarAdminApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SupabaseClientProvider.initialize(applicationContext)
        SystemNotificationHelper.createNotificationChannels(applicationContext)
    }
}
