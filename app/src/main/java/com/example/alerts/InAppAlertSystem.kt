package com.example.alerts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

enum class AlertSoundType {
    NEW_TEACHER,
    NEW_PAYMENT_REQUEST
}

data class InAppAlertNotice(
    val eventKey: String,
    val soundType: AlertSoundType,
    val message: String
)

interface AlertDeduplicationStore {
    suspend fun loadSeenPaymentRequestIds(): Set<String>
    suspend fun loadSeenTeacherIds(): Set<String>
    suspend fun addSeenPaymentRequestIds(ids: Collection<String>)
    suspend fun addSeenTeacherIds(ids: Collection<String>)
    suspend fun isPaymentBaselineInitialized(): Boolean = true
    suspend fun markPaymentBaselineInitialized() {}
    suspend fun isTeacherBaselineInitialized(): Boolean = true
    suspend fun markTeacherBaselineInitialized() {}
    suspend fun claimUnseenIds(
        isPayment: Boolean,
        candidateIds: Collection<String>,
        initializeBaselineIfNeeded: Boolean = true
    ): List<String> {
        val clean = candidateIds.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        val baselineReady = if (isPayment) isPaymentBaselineInitialized() else isTeacherBaselineInitialized()
        if (!baselineReady && initializeBaselineIfNeeded) {
            if (isPayment) {
                addSeenPaymentRequestIds(clean)
                markPaymentBaselineInitialized()
            } else {
                addSeenTeacherIds(clean)
                markTeacherBaselineInitialized()
            }
            return emptyList()
        }
        val existing = if (isPayment) loadSeenPaymentRequestIds() else loadSeenTeacherIds()
        val unseen = clean.filter { !existing.contains(it) }
        if (clean.isNotEmpty()) {
            if (isPayment) {
                addSeenPaymentRequestIds(clean)
            } else {
                addSeenTeacherIds(clean)
            }
        }
        return unseen
    }

    suspend fun clear()

    suspend fun loadSeenAdminInboxIds(): Set<String> = emptySet()
    suspend fun addSeenAdminInboxIds(ids: Collection<String>) {}
    suspend fun isAdminInboxBaselineInitialized(): Boolean = false
    suspend fun markAdminInboxBaselineInitialized() {}
    suspend fun claimUnseenAdminInboxIds(
        candidateIds: Collection<String>,
        initializeBaselineIfNeeded: Boolean = true
    ): List<String> {
        val clean = candidateIds.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        if (!isAdminInboxBaselineInitialized() && initializeBaselineIfNeeded) {
            if (clean.isNotEmpty()) addSeenAdminInboxIds(clean)
            markAdminInboxBaselineInitialized()
            return emptyList()
        }
        if (clean.isEmpty()) return emptyList()
        val existing = loadSeenAdminInboxIds()
        val unseen = clean.filterNot(existing::contains)
        addSeenAdminInboxIds(clean)
        return unseen
    }
}

class InMemoryAlertDeduplicationStore(
    initialPaymentIds: Set<String> = emptySet(),
    initialTeacherIds: Set<String> = emptySet(),
    initialPaymentBaselineReady: Boolean = initialPaymentIds.isNotEmpty(),
    initialTeacherBaselineReady: Boolean = initialTeacherIds.isNotEmpty()
) : AlertDeduplicationStore {
    private val lock = Any()
    private val paymentIds = LinkedHashSet<String>(initialPaymentIds)
    private val teacherIds = LinkedHashSet<String>(initialTeacherIds)
    private val adminInboxIds = LinkedHashSet<String>()
    private var paymentBaselineReady = initialPaymentBaselineReady
    private var teacherBaselineReady = initialTeacherBaselineReady
    private var adminInboxBaselineReady = false

    override suspend fun loadSeenPaymentRequestIds(): Set<String> = synchronized(lock) {
        paymentIds.toSet()
    }

    override suspend fun loadSeenTeacherIds(): Set<String> = synchronized(lock) {
        teacherIds.toSet()
    }

    override suspend fun addSeenPaymentRequestIds(ids: Collection<String>) {
        val clean = ids.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (clean.isEmpty()) return
        synchronized(lock) {
            paymentIds.addAll(clean)
            trimOldestIfNeeded(paymentIds)
        }
    }

    override suspend fun addSeenTeacherIds(ids: Collection<String>) {
        val clean = ids.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (clean.isEmpty()) return
        synchronized(lock) {
            teacherIds.addAll(clean)
            trimOldestIfNeeded(teacherIds)
        }
    }

    override suspend fun isPaymentBaselineInitialized(): Boolean = synchronized(lock) {
        paymentBaselineReady
    }

    override suspend fun markPaymentBaselineInitialized() {
        synchronized(lock) {
            paymentBaselineReady = true
        }
    }

    override suspend fun isTeacherBaselineInitialized(): Boolean = synchronized(lock) {
        teacherBaselineReady
    }

    override suspend fun markTeacherBaselineInitialized() {
        synchronized(lock) {
            teacherBaselineReady = true
        }
    }

    override suspend fun claimUnseenIds(
        isPayment: Boolean,
        candidateIds: Collection<String>,
        initializeBaselineIfNeeded: Boolean
    ): List<String> = synchronized(lock) {
        val clean = candidateIds.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        val targetSet = if (isPayment) paymentIds else teacherIds
        val baselineReady = if (isPayment) paymentBaselineReady else teacherBaselineReady

        if (!baselineReady && initializeBaselineIfNeeded) {
            targetSet.addAll(clean)
            trimOldestIfNeeded(targetSet)
            if (isPayment) paymentBaselineReady = true else teacherBaselineReady = true
            return@synchronized emptyList()
        }

        val unseen = clean.filter { targetSet.add(it) }
        trimOldestIfNeeded(targetSet)
        unseen
    }

    override suspend fun loadSeenAdminInboxIds(): Set<String> = synchronized(lock) {
        adminInboxIds.toSet()
    }

    override suspend fun addSeenAdminInboxIds(ids: Collection<String>) {
        val clean = ids.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        synchronized(lock) {
            adminInboxIds.addAll(clean)
            trimOldestIfNeeded(adminInboxIds)
        }
    }

    override suspend fun isAdminInboxBaselineInitialized(): Boolean = synchronized(lock) {
        adminInboxBaselineReady
    }

    override suspend fun markAdminInboxBaselineInitialized() {
        synchronized(lock) { adminInboxBaselineReady = true }
    }

    override suspend fun claimUnseenAdminInboxIds(
        candidateIds: Collection<String>,
        initializeBaselineIfNeeded: Boolean
    ): List<String> = synchronized(lock) {
        val clean = candidateIds.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        if (!adminInboxBaselineReady && initializeBaselineIfNeeded) {
            adminInboxIds.addAll(clean)
            trimOldestIfNeeded(adminInboxIds)
            adminInboxBaselineReady = true
            return@synchronized emptyList()
        }
        if (clean.isEmpty()) return@synchronized emptyList()
        val unseen = clean.filter { adminInboxIds.add(it) }
        trimOldestIfNeeded(adminInboxIds)
        unseen
    }

    override suspend fun clear() {
        synchronized(lock) {
            paymentIds.clear()
            teacherIds.clear()
            adminInboxIds.clear()
            paymentBaselineReady = false
            teacherBaselineReady = false
            adminInboxBaselineReady = false
        }
    }

    private fun trimOldestIfNeeded(set: LinkedHashSet<String>, maxSize: Int = 500) {
        while (set.size > maxSize) {
            val first = set.firstOrNull() ?: break
            set.remove(first)
        }
    }
}

private val Context.midarAlertsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "midar_admin_in_app_alerts"
)

class DataStoreAlertDeduplicationStore(
    context: Context
) : AlertDeduplicationStore {
    private val appContext = context.applicationContext

    val backgroundAlertsEnabledFlow: Flow<Boolean> = appContext.midarAlertsDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_BACKGROUND_ALERTS_ENABLED] ?: true }

    val liveMonitorEnabledFlow: Flow<Boolean> = appContext.midarAlertsDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_LIVE_MONITOR_ENABLED] ?: false }

    val lastBackgroundCheckEpochMsFlow: Flow<Long> = appContext.midarAlertsDataStore.data
        .catch { exception ->
            if (exception is IOException) emit(emptyPreferences()) else throw exception
        }
        .map { prefs -> prefs[KEY_LAST_BACKGROUND_CHECK_MS] ?: 0L }

    suspend fun isBackgroundAlertsEnabled(): Boolean = backgroundAlertsEnabledFlow.first()

    suspend fun setBackgroundAlertsEnabled(enabled: Boolean) {
        safeEdit { prefs ->
            prefs[KEY_BACKGROUND_ALERTS_ENABLED] = enabled
        }
    }

    suspend fun isLiveMonitorEnabled(): Boolean = liveMonitorEnabledFlow.first()

    suspend fun setLiveMonitorEnabled(enabled: Boolean) {
        safeEdit { prefs ->
            prefs[KEY_LIVE_MONITOR_ENABLED] = enabled
        }
    }

    suspend fun recordBackgroundCheckTimestamp(epochMs: Long = System.currentTimeMillis()) {
        safeEdit { prefs ->
            prefs[KEY_LAST_BACKGROUND_CHECK_MS] = epochMs
        }
    }

    suspend fun getLastSyncedFcmToken(): String? {
        return readPreferences()[KEY_LAST_SYNCED_FCM_TOKEN]
    }

    suspend fun setLastSyncedFcmToken(token: String?) {
        safeEdit { prefs ->
            if (token.isNullOrBlank()) {
                prefs.remove(KEY_LAST_SYNCED_FCM_TOKEN)
            } else {
                prefs[KEY_LAST_SYNCED_FCM_TOKEN] = token
            }
        }
    }

    override suspend fun loadSeenPaymentRequestIds(): Set<String> {
        return readSet(KEY_SEEN_PAYMENT_REQUEST_IDS)
    }

    override suspend fun loadSeenTeacherIds(): Set<String> {
        return readSet(KEY_SEEN_TEACHER_IDS)
    }

    override suspend fun addSeenPaymentRequestIds(ids: Collection<String>) {
        appendIds(KEY_SEEN_PAYMENT_REQUEST_IDS, ids)
    }

    override suspend fun addSeenTeacherIds(ids: Collection<String>) {
        appendIds(KEY_SEEN_TEACHER_IDS, ids)
    }

    override suspend fun isPaymentBaselineInitialized(): Boolean {
        return readPreferences()[KEY_PAYMENT_BASELINE_READY] ?: false
    }

    override suspend fun markPaymentBaselineInitialized() {
        safeEdit { prefs ->
            prefs[KEY_PAYMENT_BASELINE_READY] = true
        }
    }

    override suspend fun isTeacherBaselineInitialized(): Boolean {
        return readPreferences()[KEY_TEACHER_BASELINE_READY] ?: false
    }

    override suspend fun markTeacherBaselineInitialized() {
        safeEdit { prefs ->
            prefs[KEY_TEACHER_BASELINE_READY] = true
        }
    }

    override suspend fun claimUnseenIds(
        isPayment: Boolean,
        candidateIds: Collection<String>,
        initializeBaselineIfNeeded: Boolean
    ): List<String> {
        val clean = candidateIds.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        val setKey = if (isPayment) KEY_SEEN_PAYMENT_REQUEST_IDS else KEY_SEEN_TEACHER_IDS
        val baselineKey = if (isPayment) KEY_PAYMENT_BASELINE_READY else KEY_TEACHER_BASELINE_READY

        var result: List<String> = emptyList()
        try {
            appContext.midarAlertsDataStore.edit { prefs ->
                val current = prefs[setKey]?.toMutableList() ?: mutableListOf()
                val existingSet = current.toHashSet()
                val baselineReady = prefs[baselineKey] ?: false

                if (!baselineReady && initializeBaselineIfNeeded) {
                    for (id in clean) {
                        if (existingSet.add(id)) {
                            current.add(id)
                        }
                    }
                    prefs[setKey] = boundList(current).toSet()
                    prefs[baselineKey] = true
                    result = emptyList()
                } else {
                    val unseen = mutableListOf<String>()
                    for (id in clean) {
                        if (existingSet.add(id)) {
                            current.add(id)
                            unseen.add(id)
                        }
                    }
                    if (unseen.isNotEmpty()) {
                        prefs[setKey] = boundList(current).toSet()
                    }
                    result = unseen
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Failed to claim alert IDs: ${e.javaClass.simpleName}")
        }
        return result
    }

    override suspend fun loadSeenAdminInboxIds(): Set<String> =
        readSet(KEY_SEEN_ADMIN_INBOX_IDS)

    override suspend fun addSeenAdminInboxIds(ids: Collection<String>) =
        appendIds(KEY_SEEN_ADMIN_INBOX_IDS, ids)

    override suspend fun isAdminInboxBaselineInitialized(): Boolean =
        readPreferences()[KEY_ADMIN_INBOX_BASELINE_READY] ?: false

    override suspend fun markAdminInboxBaselineInitialized() {
        safeEdit { prefs -> prefs[KEY_ADMIN_INBOX_BASELINE_READY] = true }
    }

    override suspend fun claimUnseenAdminInboxIds(
        candidateIds: Collection<String>,
        initializeBaselineIfNeeded: Boolean
    ): List<String> {
        val clean = candidateIds.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()
        var result: List<String> = emptyList()
        try {
            appContext.midarAlertsDataStore.edit { prefs ->
                val current = prefs[KEY_SEEN_ADMIN_INBOX_IDS]?.toMutableList() ?: mutableListOf()
                val existing = current.toHashSet()
                val baselineReady = prefs[KEY_ADMIN_INBOX_BASELINE_READY] ?: false
                if (!baselineReady && initializeBaselineIfNeeded) {
                    clean.forEach { if (existing.add(it)) current.add(it) }
                    prefs[KEY_SEEN_ADMIN_INBOX_IDS] = boundList(current).toSet()
                    prefs[KEY_ADMIN_INBOX_BASELINE_READY] = true
                    result = emptyList()
                } else if (clean.isNotEmpty()) {
                    val unseen = clean.filter { existing.add(it).also { added -> if (added) current.add(it) } }
                    if (unseen.isNotEmpty()) prefs[KEY_SEEN_ADMIN_INBOX_IDS] = boundList(current).toSet()
                    result = unseen
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Failed to claim admin inbox alert IDs: ${e.javaClass.simpleName}")
        }
        return result
    }

    override suspend fun clear() {
        safeEdit { prefs ->
            prefs.remove(KEY_SEEN_PAYMENT_REQUEST_IDS)
            prefs.remove(KEY_SEEN_TEACHER_IDS)
            prefs.remove(KEY_SEEN_ADMIN_INBOX_IDS)
            prefs.remove(KEY_PAYMENT_BASELINE_READY)
            prefs.remove(KEY_TEACHER_BASELINE_READY)
            prefs.remove(KEY_ADMIN_INBOX_BASELINE_READY)
            prefs.remove(KEY_LAST_SYNCED_FCM_TOKEN)
            prefs.remove(KEY_LAST_BACKGROUND_CHECK_MS)
            prefs[KEY_LIVE_MONITOR_ENABLED] = false
        }
    }

    private suspend fun readPreferences(): Preferences {
        return appContext.midarAlertsDataStore.data
            .catch { exception ->
                if (exception is IOException) {
                    emit(emptyPreferences())
                } else {
                    throw exception
                }
            }
            .first()
    }

    private suspend fun readSet(key: Preferences.Key<Set<String>>): Set<String> {
        return readPreferences()[key]?.toSet() ?: emptySet()
    }

    private suspend fun appendIds(key: Preferences.Key<Set<String>>, ids: Collection<String>) {
        val clean = ids.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (clean.isEmpty()) return
        safeEdit { prefs ->
            val current = prefs[key]?.toMutableList() ?: mutableListOf()
            val existingSet = current.toHashSet()
            for (id in clean) {
                if (existingSet.add(id)) {
                    current.add(id)
                }
            }
            prefs[key] = boundList(current).toSet()
        }
    }

    private fun boundList(items: List<String>): List<String> {
        return if (items.size > MAX_STORED_IDS) items.takeLast(MAX_STORED_IDS) else items
    }

    private suspend fun safeEdit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        try {
            appContext.midarAlertsDataStore.edit(block)
        } catch (e: IOException) {
            Log.w(TAG, "DataStore alert persistence error: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        private const val TAG = "AlertDeduplicationStore"
        private const val MAX_STORED_IDS = 500
        private val KEY_SEEN_PAYMENT_REQUEST_IDS = stringSetPreferencesKey("seen_payment_request_uuids")
        private val KEY_SEEN_TEACHER_IDS = stringSetPreferencesKey("seen_teacher_uuids")
        private val KEY_SEEN_ADMIN_INBOX_IDS = stringSetPreferencesKey("seen_admin_inbox_notification_uuids")
        private val KEY_PAYMENT_BASELINE_READY = booleanPreferencesKey("payment_baseline_initialized")
        private val KEY_TEACHER_BASELINE_READY = booleanPreferencesKey("teacher_baseline_initialized")
        private val KEY_ADMIN_INBOX_BASELINE_READY = booleanPreferencesKey("admin_inbox_baseline_initialized")
        private val KEY_BACKGROUND_ALERTS_ENABLED = booleanPreferencesKey("background_alerts_enabled")
        private val KEY_LIVE_MONITOR_ENABLED = booleanPreferencesKey("live_monitor_enabled")
        private val KEY_LAST_BACKGROUND_CHECK_MS = longPreferencesKey("last_background_check_ms")
        private val KEY_LAST_SYNCED_FCM_TOKEN = stringPreferencesKey("last_synced_fcm_token")
    }
}

interface InAppAlertSoundPlayer {
    fun play(type: AlertSoundType)
    fun stopAndRelease()
}

object NoOpAlertSoundPlayer : InAppAlertSoundPlayer {
    override fun play(type: AlertSoundType) = Unit
    override fun stopAndRelease() = Unit
}

class AndroidInAppSoundPlayer(
    context: Context
) : InAppAlertSoundPlayer {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val queue = ArrayDeque<AlertSoundType>()
    private var activePlayer: MediaPlayer? = null
    private var isPlaying = false

    override fun play(type: AlertSoundType) {
        if (!canPlayNotificationSound()) {
            return
        }
        mainHandler.post {
            synchronized(lock) {
                if (queue.size < 4) {
                    queue.addLast(type)
                }
                if (!isPlaying) {
                    playNextLocked()
                }
            }
        }
    }

    override fun stopAndRelease() {
        mainHandler.post {
            synchronized(lock) {
                queue.clear()
                releaseActivePlayerLocked()
                isPlaying = false
            }
        }
    }

    private fun canPlayNotificationSound(): Boolean {
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return true
        if (audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
            return false
        }
        return audioManager.getStreamVolume(AudioManager.STREAM_NOTIFICATION) > 0
    }

    private fun playNextLocked() {
        val next = queue.removeFirstOrNull()
        if (next == null) {
            isPlaying = false
            return
        }
        if (!canPlayNotificationSound()) {
            queue.clear()
            isPlaying = false
            return
        }
        val resId = when (next) {
            AlertSoundType.NEW_TEACHER -> R.raw.new_teacher_alert
            AlertSoundType.NEW_PAYMENT_REQUEST -> R.raw.new_payment_request_alert
        }
        releaseActivePlayerLocked()
        isPlaying = true
        var createdPlayer: MediaPlayer? = null
        try {
            val afd = appContext.resources.openRawResourceFd(resId)
            if (afd == null) {
                isPlaying = false
                playNextLocked()
                return
            }
            val player = MediaPlayer()
            createdPlayer = player
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            afd.use { descriptor ->
                player.setDataSource(descriptor.fileDescriptor, descriptor.startOffset, descriptor.length)
            }
            player.setVolume(1.0f, 1.0f)
            player.setOnCompletionListener {
                synchronized(lock) {
                    releaseActivePlayerLocked()
                    playNextLocked()
                }
            }
            player.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "MediaPlayer playback error what=$what extra=$extra")
                synchronized(lock) {
                    releaseActivePlayerLocked()
                    playNextLocked()
                }
                true
            }
            player.prepare()
            activePlayer = player
            player.start()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to play alert sound: ${e.javaClass.simpleName}")
            if (activePlayer == null) {
                try {
                    createdPlayer?.release()
                } catch (_: Exception) {}
            }
            releaseActivePlayerLocked()
            isPlaying = false
        }
    }

    private fun releaseActivePlayerLocked() {
        try {
            activePlayer?.let { p ->
                if (p.isPlaying) {
                    p.stop()
                }
                p.reset()
                p.release()
            }
        } catch (_: Exception) {
            // Ignore cleanup exceptions
        } finally {
            activePlayer = null
        }
    }

    companion object {
        private const val TAG = "AndroidInAppSoundPlayer"
    }
}
