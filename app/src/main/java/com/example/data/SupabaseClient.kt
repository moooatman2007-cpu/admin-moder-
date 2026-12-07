package com.example.data

import android.content.Context
import com.example.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.gotrue.Auth
import io.github.jan.supabase.gotrue.MemorySessionManager
import io.github.jan.supabase.gotrue.SessionManager
import io.github.jan.supabase.postgrest.Postgrest
import kotlin.time.Duration.Companion.seconds

const val MIDAR_PROJECT_REF = "oknpfsvmopdsgsfbbdcs"
const val MIDAR_PRODUCTION_URL = "https://oknpfsvmopdsgsfbbdcs.supabase.co"

val effectiveSupabaseUrl: String =
    BuildConfig.SUPABASE_URL
        .trim()
        .takeIf { it.startsWith("https://") && !it.contains("YOUR_SUPABASE_URL") }
        ?: MIDAR_PRODUCTION_URL

val isSupabaseKeyConfigured: Boolean =
    BuildConfig.SUPABASE_KEY.isNotBlank() &&
        BuildConfig.SUPABASE_KEY != "YOUR_SUPABASE_ANON_KEY" &&
        BuildConfig.SUPABASE_KEY != "placeholder-key"

object SupabaseClientProvider {
    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var customSessionManager: SessionManager? = null

    fun initialize(context: Context) {
        if (appContext == null) {
            synchronized(this) {
                if (appContext == null) {
                    appContext = context.applicationContext
                }
            }
        }
    }

    val activeSessionManager: SessionManager by lazy {
        customSessionManager ?: appContext?.let { ctx ->
            SecureSessionManager.createAndroidDefault(ctx, effectiveSupabaseUrl)
        } ?: MemorySessionManager()
    }

    val client: SupabaseClient by lazy {
        createSupabaseClient(
            supabaseUrl = effectiveSupabaseUrl,
            supabaseKey = if (isSupabaseKeyConfigured) BuildConfig.SUPABASE_KEY else "placeholder-key"
        ) {
            requestTimeout = 15.seconds
            install(Auth) {
                // Prevent gotrue-kt 2.6.1 dual init / AuthImpl.sessionJob races and prevent
                // tryImportingSession from wiping stored sessions on transient HTTP 429 / 5xx.
                // Deterministic loading, mutex-guarded refresh, and foreground timer are managed
                // by SupabaseLoginAuthService.
                autoLoadFromStorage = false
                autoSaveToStorage = true
                alwaysAutoRefresh = false
                enableLifecycleCallbacks = false
                sessionManager = activeSessionManager
            }
            install(Postgrest)
        }
    }
}

val supabase: SupabaseClient
    get() = SupabaseClientProvider.client
