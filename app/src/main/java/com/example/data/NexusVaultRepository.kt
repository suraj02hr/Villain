package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.local.AuditLogEntity
import com.example.data.local.ContactAliasEntity
import com.example.data.local.NexusVaultDao
import com.example.data.local.VoiceProfileEntity
import com.example.routines.NexusRoutine
import com.example.security.CryptoEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.nexusDataStore: DataStore<Preferences> by preferencesDataStore(name = "nexus_settings")

data class NexusSettings(
    val wakeWord: String = "Nexus",
    val ownerVoiceLockEnabled: Boolean = false,
    val voiceMatchThreshold: Float = 0.76f,
    val voiceLockStrictMode: Boolean = false,
    val voiceLockConsentAccepted: Boolean = false,
    val batteryGuardEnabled: Boolean = true,
    val proximityWaveEnabled: Boolean = true,
    val wristFlickEnabled: Boolean = false,
    val liveCameraGestureEnabled: Boolean = false,
    val backgroundServiceEnabled: Boolean = false,
    val speechLanguageCode: String = "AUTO",
    val ownerEditLockEnabled: Boolean = false,
    val autoSendMessagesEnabled: Boolean = true,
    val whatsappMediaFolderUri: String = "",
    val strictOnDeviceOnly: Boolean = false,
    val floatingMicSizeDp: Int = 48,
    val floatingMicIdleOpacity: Float = 0.58f,
    val floatingMicAutoEdgeSnap: Boolean = true
)

data class DecryptedContactAlias(
    val id: Long,
    val alias: String,
    val targetName: String,
    val phoneNumber: String
)

data class DecryptedAuditEntry(
    val id: Long,
    val commandText: String,
    val intentSummary: String,
    val outcome: String,
    val ownerVerified: Boolean,
    val timestampMillis: Long
)

data class OwnerVoiceProfile(
    val featureVector: FloatArray,
    val sampleCount: Int,
    val updatedAtMillis: Long,
    val featureStdDevs: FloatArray? = null,
    val calibratedThreshold: Float = 0.74f,
    val embeddingVersion: Int = 3
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OwnerVoiceProfile) return false
        return featureVector.contentEquals(other.featureVector) &&
            featureStdDevs.contentEquals(other.featureStdDevs) &&
            calibratedThreshold == other.calibratedThreshold &&
            embeddingVersion == other.embeddingVersion &&
            sampleCount == other.sampleCount &&
            updatedAtMillis == other.updatedAtMillis
    }

    override fun hashCode(): Int {
        var result = featureVector.contentHashCode()
        result = 31 * result + (featureStdDevs?.contentHashCode() ?: 0)
        result = 31 * result + calibratedThreshold.hashCode()
        result = 31 * result + embeddingVersion
        result = 31 * result + sampleCount
        result = 31 * result + updatedAtMillis.hashCode()
        return result
    }
}

class NexusVaultRepository(
    private val context: Context,
    private val dao: NexusVaultDao,
    private val crypto: CryptoEngine
) {
    private object Keys {
        val WAKE_WORD = stringPreferencesKey("wake_word")
        val OWNER_LOCK = booleanPreferencesKey("owner_voice_lock")
        val MATCH_THRESHOLD = floatPreferencesKey("voice_match_threshold")
        val BATTERY_GUARD = booleanPreferencesKey("battery_guard")
        val PROXIMITY_WAVE = booleanPreferencesKey("proximity_wave")
        val WRIST_FLICK = booleanPreferencesKey("wrist_flick")
        val LIVE_CAMERA_GESTURE = booleanPreferencesKey("live_camera_gesture")
        val BACKGROUND_SERVICE = booleanPreferencesKey("background_service")
        val SPEECH_LANGUAGE = stringPreferencesKey("speech_language")
        val OWNER_EDIT_LOCK = booleanPreferencesKey("owner_edit_lock")
        val AUTO_SEND_MESSAGES = booleanPreferencesKey("auto_send_messages")
        val WHATSAPP_MEDIA_FOLDER_URI = stringPreferencesKey("whatsapp_media_folder_uri")
        val VOICELOCK_STRICT_MODE = booleanPreferencesKey("voicelock_strict_mode")
        val VOICELOCK_CONSENT = booleanPreferencesKey("voicelock_consent_accepted")
        val PERMITTED_APPS_ENC = stringPreferencesKey("permitted_apps_encrypted")
        val PERMITTED_APPS_INITIALIZED = booleanPreferencesKey("permitted_apps_initialized")
        val PINNED_FAVORITES = stringPreferencesKey("pinned_favorites_v1")
        val STRICT_ON_DEVICE_ONLY = booleanPreferencesKey("strict_on_device_only")
        val FLOATING_MIC_SIZE_DP = floatPreferencesKey("floating_mic_size_dp")
        val FLOATING_MIC_IDLE_OPACITY = floatPreferencesKey("floating_mic_idle_opacity")
        val FLOATING_MIC_AUTO_EDGE_SNAP = booleanPreferencesKey("floating_mic_auto_edge_snap")
        val CUSTOM_ROUTINES_JSON = stringPreferencesKey("custom_routines_json_v1")
        val HISTORY_RETENTION_HOURS = intPreferencesKey("history_retention_hours_v1")
    }

    val historyRetentionHoursFlow: Flow<Int> = context.nexusDataStore.data.map { prefs ->
        val raw = prefs[Keys.HISTORY_RETENTION_HOURS] ?: 168
        if (raw == 0 || raw == 24 || raw == 168) raw else 168
    }

    val customRoutinesFlow: Flow<List<NexusRoutine>> = context.nexusDataStore.data.map { prefs ->
        val raw = prefs[Keys.CUSTOM_ROUTINES_JSON].orEmpty()
        NexusRoutine.deserializeCustomList(raw)
    }

    val pinnedFavoritesFlow: Flow<List<String>> = context.nexusDataStore.data.map { prefs ->
        val raw = prefs[Keys.PINNED_FAVORITES].orEmpty()
        if (raw.isBlank()) emptyList()
        else raw.split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(12)
    }

    val permittedAppsFlow: Flow<Set<String>> = context.nexusDataStore.data.map { prefs ->
        val blob = prefs[Keys.PERMITTED_APPS_ENC] ?: return@map emptySet()
        runCatching {
            crypto.decrypt(blob)
                .split("|")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
        }.getOrDefault(emptySet())
    }

    val settingsFlow: Flow<NexusSettings> = context.nexusDataStore.data.map { prefs ->
        NexusSettings(
            wakeWord = prefs[Keys.WAKE_WORD]?.takeIf { it.isNotBlank() } ?: "Nexus",
            ownerVoiceLockEnabled = prefs[Keys.OWNER_LOCK] ?: false,
            voiceMatchThreshold = (prefs[Keys.MATCH_THRESHOLD] ?: 0.76f).coerceIn(0.72f, 0.92f),
            voiceLockStrictMode = prefs[Keys.VOICELOCK_STRICT_MODE] ?: false,
            voiceLockConsentAccepted = prefs[Keys.VOICELOCK_CONSENT] ?: false,
            batteryGuardEnabled = prefs[Keys.BATTERY_GUARD] ?: true,
            proximityWaveEnabled = prefs[Keys.PROXIMITY_WAVE] ?: true,
            wristFlickEnabled = prefs[Keys.WRIST_FLICK] ?: false,
            liveCameraGestureEnabled = prefs[Keys.LIVE_CAMERA_GESTURE] ?: false,
            backgroundServiceEnabled = prefs[Keys.BACKGROUND_SERVICE] ?: false,
            speechLanguageCode = prefs[Keys.SPEECH_LANGUAGE] ?: "AUTO",
            ownerEditLockEnabled = prefs[Keys.OWNER_EDIT_LOCK] ?: false,
            autoSendMessagesEnabled = prefs[Keys.AUTO_SEND_MESSAGES] ?: true,
            whatsappMediaFolderUri = prefs[Keys.WHATSAPP_MEDIA_FOLDER_URI].orEmpty(),
            strictOnDeviceOnly = prefs[Keys.STRICT_ON_DEVICE_ONLY] ?: false,
            floatingMicSizeDp = (prefs[Keys.FLOATING_MIC_SIZE_DP]?.toInt() ?: 48).coerceIn(44, 72),
            floatingMicIdleOpacity = (prefs[Keys.FLOATING_MIC_IDLE_OPACITY] ?: 0.58f).coerceIn(0.25f, 1.0f),
            floatingMicAutoEdgeSnap = prefs[Keys.FLOATING_MIC_AUTO_EDGE_SNAP] ?: true
        )
    }

    val ownerProfileFlow: Flow<OwnerVoiceProfile?> = dao.observeOwnerProfile().map { entity ->
        entity?.let { decryptVoiceProfile(it) }
    }

    val contactAliasesFlow: Flow<List<DecryptedContactAlias>> = dao.observeContactAliases().map { list ->
        list.mapNotNull { entity ->
            runCatching {
                DecryptedContactAlias(
                    id = entity.id,
                    alias = crypto.decrypt(entity.encryptedAlias),
                    targetName = crypto.decrypt(entity.encryptedTargetName),
                    phoneNumber = crypto.decrypt(entity.encryptedPhoneNumber)
                )
            }.getOrNull()
        }
    }

    val auditLogsFlow: Flow<List<DecryptedAuditEntry>> = dao.observeAuditLogs().map { list ->
        list.mapNotNull { entity ->
            runCatching {
                val raw = crypto.decrypt(entity.encryptedPayload)
                val parts = raw.split("||")
                if (parts.size >= 4) {
                    DecryptedAuditEntry(
                        id = entity.id,
                        commandText = parts[0],
                        intentSummary = parts[1],
                        outcome = parts[2],
                        ownerVerified = parts[3].toBooleanStrictOrNull() ?: true,
                        timestampMillis = entity.createdAtMillis
                    )
                } else null
            }.getOrNull()
        }
    }

    suspend fun getOwnerProfileSync(): OwnerVoiceProfile? {
        return dao.getOwnerProfile()?.let { decryptVoiceProfile(it) }
    }

    suspend fun saveOwnerVoiceProfile(
        vector: FloatArray,
        sampleCount: Int,
        stdDevs: FloatArray? = null,
        calibratedThreshold: Float = 0.74f
    ) {
        val vecBlob = vector.joinToString(",")
        val stdBlob = stdDevs?.joinToString(",").orEmpty()
        val safeThresh = calibratedThreshold.coerceIn(0.72f, 0.92f)
        val serialized = "VL3|$safeThresh|$vecBlob|$stdBlob"
        val encrypted = crypto.encrypt(serialized)
        dao.saveOwnerProfile(
            VoiceProfileEntity(
                id = 1,
                encryptedVectorBlob = encrypted,
                sampleCount = sampleCount,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
        updateVoiceMatchThreshold(safeThresh)
    }

    suspend fun deleteOwnerVoiceProfile() {
        dao.deleteOwnerProfile()
        updateOwnerVoiceLock(false)
    }

    suspend fun saveContactAlias(alias: String, targetName: String, phoneNumber: String) {
        val cleanAlias = alias.trim()
        val cleanTarget = targetName.trim()
        val cleanPhone = phoneNumber.trim()
        if (cleanAlias.isEmpty() || cleanPhone.isEmpty()) return

        dao.insertContactAlias(
            ContactAliasEntity(
                encryptedAlias = crypto.encrypt(cleanAlias),
                encryptedTargetName = crypto.encrypt(cleanTarget.ifEmpty { cleanAlias }),
                encryptedPhoneNumber = crypto.encrypt(cleanPhone),
                createdAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun deleteContactAlias(id: Long) = dao.deleteContactAlias(id)

    suspend fun logEncryptedAudit(
        commandText: String,
        intentSummary: String,
        outcome: String,
        ownerVerified: Boolean
    ) {
        val sanitizedCmd = commandText.replace("||", " ")
        val sanitizedIntent = intentSummary.replace("||", " ")
        val sanitizedOutcome = outcome.replace("||", " ")
        val payload = "$sanitizedCmd||$sanitizedIntent||$sanitizedOutcome||$ownerVerified"
        dao.insertAuditLog(
            AuditLogEntity(
                encryptedPayload = crypto.encrypt(payload),
                createdAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun wipeAllVaultData() {
        dao.deleteOwnerProfile()
        dao.deleteAllContactAliases()
        dao.clearAuditLogs()
        updateOwnerVoiceLock(false)
    }

    suspend fun clearAuditLogsOnly() = dao.clearAuditLogs()

    suspend fun updateHistoryRetentionHours(hours: Int) {
        val valid = if (hours == 0 || hours == 24 || hours == 168) hours else 168
        context.nexusDataStore.edit { it[Keys.HISTORY_RETENTION_HOURS] = valid }
        if (valid > 0) {
            pruneExpiredAuditLogs(valid)
        }
    }

    suspend fun pruneExpiredAuditLogs(retentionHours: Int) {
        if (retentionHours <= 0) return
        val cutoff = System.currentTimeMillis() - (retentionHours.toLong() * 3_600_000L)
        dao.deleteAuditLogsOlderThan(cutoff)
    }

    suspend fun updateWakeWord(wakeWord: String) {
        val normalized = wakeWord.trim().ifEmpty { "Nexus" }
        context.nexusDataStore.edit { it[Keys.WAKE_WORD] = normalized }
    }

    suspend fun updateOwnerVoiceLock(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.OWNER_LOCK] = enabled }
    }

    suspend fun updateVoiceMatchThreshold(threshold: Float) {
        context.nexusDataStore.edit { it[Keys.MATCH_THRESHOLD] = threshold.coerceIn(0.72f, 0.92f) }
    }

    suspend fun updateVoiceLockStrictMode(strict: Boolean) {
        context.nexusDataStore.edit { prefs ->
            prefs[Keys.VOICELOCK_STRICT_MODE] = strict
            val current = prefs[Keys.MATCH_THRESHOLD] ?: 0.74f
            prefs[Keys.MATCH_THRESHOLD] = if (strict) {
                maxOf(current, 0.82f)
            } else {
                current.coerceIn(0.74f, 0.78f)
            }
        }
    }

    suspend fun updateVoiceLockConsent(accepted: Boolean) {
        context.nexusDataStore.edit { it[Keys.VOICELOCK_CONSENT] = accepted }
    }

    suspend fun updateBatteryGuard(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.BATTERY_GUARD] = enabled }
    }

    suspend fun updateProximityWave(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.PROXIMITY_WAVE] = enabled }
    }

    suspend fun updateWristFlick(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.WRIST_FLICK] = enabled }
    }

    suspend fun updateLiveCameraGesture(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.LIVE_CAMERA_GESTURE] = enabled }
    }

    suspend fun updateBackgroundService(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.BACKGROUND_SERVICE] = enabled }
    }

    suspend fun updateSpeechLanguage(langCode: String) {
        context.nexusDataStore.edit { it[Keys.SPEECH_LANGUAGE] = langCode }
    }

    suspend fun updateOwnerEditLock(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.OWNER_EDIT_LOCK] = enabled }
    }

    suspend fun updateAutoSendMessages(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.AUTO_SEND_MESSAGES] = enabled }
    }

    suspend fun updateWhatsappMediaFolderUri(uriString: String) {
        context.nexusDataStore.edit { it[Keys.WHATSAPP_MEDIA_FOLDER_URI] = uriString }
    }

    suspend fun updateStrictOnDeviceOnly(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.STRICT_ON_DEVICE_ONLY] = enabled }
    }

    suspend fun updateFloatingMicSizeDp(sizeDp: Int) {
        context.nexusDataStore.edit { it[Keys.FLOATING_MIC_SIZE_DP] = sizeDp.coerceIn(44, 72).toFloat() }
    }

    suspend fun updateFloatingMicIdleOpacity(opacity: Float) {
        context.nexusDataStore.edit { it[Keys.FLOATING_MIC_IDLE_OPACITY] = opacity.coerceIn(0.25f, 1.0f) }
    }

    suspend fun updateFloatingMicAutoEdgeSnap(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.FLOATING_MIC_AUTO_EDGE_SNAP] = enabled }
    }

    suspend fun saveCustomRoutine(routine: NexusRoutine) {
        val cleanName = routine.name.trim().take(48)
        val cleanSteps = routine.steps.map { it.trim().take(96) }.filter { it.isNotEmpty() }.take(8)
        if (cleanName.isEmpty() || cleanSteps.isEmpty()) return
        val cleanTriggers = routine.triggerPhrases
            .map { it.trim().lowercase().take(48) }
            .filter { it.isNotEmpty() }
            .distinct()
            .ifEmpty { listOf(cleanName.lowercase()) }
        val normalized = routine.copy(
            id = routine.id.ifBlank { "custom_${System.currentTimeMillis()}" },
            name = cleanName,
            triggerPhrases = cleanTriggers,
            steps = cleanSteps,
            isBuiltIn = false
        )
        context.nexusDataStore.edit { prefs ->
            val current = NexusRoutine.deserializeCustomList(prefs[Keys.CUSTOM_ROUTINES_JSON].orEmpty())
                .toMutableList()
            val existingIdx = current.indexOfFirst { it.id == normalized.id }
            if (existingIdx >= 0) {
                current[existingIdx] = normalized
            } else {
                current.add(0, normalized)
            }
            prefs[Keys.CUSTOM_ROUTINES_JSON] = NexusRoutine.serializeCustomList(current.take(20))
        }
    }

    suspend fun deleteCustomRoutine(routineId: String) {
        if (routineId.isBlank()) return
        context.nexusDataStore.edit { prefs ->
            val updated = NexusRoutine.deserializeCustomList(prefs[Keys.CUSTOM_ROUTINES_JSON].orEmpty())
                .filterNot { it.id == routineId }
            prefs[Keys.CUSTOM_ROUTINES_JSON] = NexusRoutine.serializeCustomList(updated)
        }
    }

    suspend fun togglePermittedApp(packageName: String) {
        context.nexusDataStore.edit { prefs ->
            val current = prefs[Keys.PERMITTED_APPS_ENC]?.let { blob ->
                runCatching { crypto.decrypt(blob).split("|").filter { it.isNotEmpty() }.toMutableSet() }
                    .getOrNull()
            } ?: mutableSetOf()
            if (!current.add(packageName)) {
                current.remove(packageName)
            }
            prefs[Keys.PERMITTED_APPS_ENC] = if (current.isEmpty()) "" else crypto.encrypt(current.joinToString("|"))
        }
    }

    suspend fun setPermittedApps(packages: Set<String>) {
        context.nexusDataStore.edit { prefs ->
            prefs[Keys.PERMITTED_APPS_ENC] = if (packages.isEmpty()) "" else crypto.encrypt(packages.joinToString("|"))
            prefs[Keys.PERMITTED_APPS_INITIALIZED] = true
        }
    }

    suspend fun seedDefaultPermittedAppsIfNeeded(defaultPackages: Set<String>) {
        if (defaultPackages.isEmpty()) return
        context.nexusDataStore.edit { prefs ->
            val initialized = prefs[Keys.PERMITTED_APPS_INITIALIZED] ?: false
            val existingRaw = prefs[Keys.PERMITTED_APPS_ENC].orEmpty()
            if (!initialized && existingRaw.isBlank()) {
                prefs[Keys.PERMITTED_APPS_ENC] = crypto.encrypt(defaultPackages.joinToString("|"))
                prefs[Keys.PERMITTED_APPS_INITIALIZED] = true
            } else if (!initialized) {
                prefs[Keys.PERMITTED_APPS_INITIALIZED] = true
            }
        }
    }

    suspend fun togglePinnedFavorite(commandText: String) {
        val clean = commandText.trim().replace("\n", " ").take(96)
        if (clean.isEmpty()) return
        context.nexusDataStore.edit { prefs ->
            val current = prefs[Keys.PINNED_FAVORITES].orEmpty()
                .split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toMutableList()
            val idx = current.indexOfFirst { it.equals(clean, ignoreCase = true) }
            if (idx >= 0) {
                current.removeAt(idx)
            } else {
                current.add(0, clean)
            }
            prefs[Keys.PINNED_FAVORITES] = current.take(12).joinToString("\n")
        }
    }

    suspend fun removePinnedFavorite(commandText: String) {
        val clean = commandText.trim()
        if (clean.isEmpty()) return
        context.nexusDataStore.edit { prefs ->
            val updated = prefs[Keys.PINNED_FAVORITES].orEmpty()
                .split("\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals(clean, ignoreCase = true) }
            prefs[Keys.PINNED_FAVORITES] = updated.joinToString("\n")
        }
    }

    private fun decryptVoiceProfile(entity: VoiceProfileEntity): OwnerVoiceProfile? {
        return runCatching {
            val raw = crypto.decrypt(entity.encryptedVectorBlob)
            if (raw.startsWith("VL3|") || raw.startsWith("VL2|")) {
                val version = if (raw.startsWith("VL3|")) 3 else 2
                val parts = raw.split("|")
                val threshold = parts.getOrNull(1)?.toFloatOrNull()?.coerceIn(0.72f, 0.92f) ?: 0.74f
                val vec = parts.getOrNull(2).orEmpty()
                    .split(",")
                    .mapNotNull { it.toFloatOrNull() }
                    .toFloatArray()
                val std = parts.getOrNull(3).orEmpty()
                    .split(",")
                    .mapNotNull { it.toFloatOrNull() }
                    .toFloatArray()
                    .takeIf { it.size == vec.size }
                if (vec.isEmpty()) null
                else OwnerVoiceProfile(
                    featureVector = vec,
                    sampleCount = entity.sampleCount,
                    updatedAtMillis = entity.updatedAtMillis,
                    featureStdDevs = std,
                    calibratedThreshold = threshold,
                    embeddingVersion = version
                )
            } else {
                val floats = raw.split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
                if (floats.isEmpty()) null
                else OwnerVoiceProfile(
                    featureVector = floats,
                    sampleCount = entity.sampleCount,
                    updatedAtMillis = entity.updatedAtMillis,
                    featureStdDevs = null,
                    calibratedThreshold = 0.74f,
                    embeddingVersion = 1
                )
            }
        }.getOrNull()
    }
}
