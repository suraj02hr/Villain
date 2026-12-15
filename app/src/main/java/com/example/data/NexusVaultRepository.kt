package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.local.AuditLogEntity
import com.example.data.local.ContactAliasEntity
import com.example.data.local.NexusVaultDao
import com.example.data.local.VoiceProfileEntity
import com.example.security.CryptoEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.nexusDataStore: DataStore<Preferences> by preferencesDataStore(name = "nexus_settings")

data class NexusSettings(
    val wakeWord: String = "Nexus",
    val ownerVoiceLockEnabled: Boolean = false,
    val voiceMatchThreshold: Float = 0.74f,
    val batteryGuardEnabled: Boolean = true,
    val proximityWaveEnabled: Boolean = true,
    val wristFlickEnabled: Boolean = false,
    val liveCameraGestureEnabled: Boolean = false,
    val backgroundServiceEnabled: Boolean = false,
    val speechLanguageCode: String = "AUTO",
    val ownerEditLockEnabled: Boolean = false,
    val autoSendMessagesEnabled: Boolean = true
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
    val updatedAtMillis: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OwnerVoiceProfile) return false
        return featureVector.contentEquals(other.featureVector) &&
            sampleCount == other.sampleCount &&
            updatedAtMillis == other.updatedAtMillis
    }

    override fun hashCode(): Int {
        var result = featureVector.contentHashCode()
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
        val PERMITTED_APPS_ENC = stringPreferencesKey("permitted_apps_encrypted")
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
            voiceMatchThreshold = prefs[Keys.MATCH_THRESHOLD] ?: 0.74f,
            batteryGuardEnabled = prefs[Keys.BATTERY_GUARD] ?: true,
            proximityWaveEnabled = prefs[Keys.PROXIMITY_WAVE] ?: true,
            wristFlickEnabled = prefs[Keys.WRIST_FLICK] ?: false,
            liveCameraGestureEnabled = prefs[Keys.LIVE_CAMERA_GESTURE] ?: false,
            backgroundServiceEnabled = prefs[Keys.BACKGROUND_SERVICE] ?: false,
            speechLanguageCode = prefs[Keys.SPEECH_LANGUAGE] ?: "AUTO",
            ownerEditLockEnabled = prefs[Keys.OWNER_EDIT_LOCK] ?: false,
            autoSendMessagesEnabled = prefs[Keys.AUTO_SEND_MESSAGES] ?: true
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

    suspend fun saveOwnerVoiceProfile(vector: FloatArray, sampleCount: Int) {
        val serialized = vector.joinToString(",")
        val encrypted = crypto.encrypt(serialized)
        dao.saveOwnerProfile(
            VoiceProfileEntity(
                id = 1,
                encryptedVectorBlob = encrypted,
                sampleCount = sampleCount,
                updatedAtMillis = System.currentTimeMillis()
            )
        )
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

    suspend fun updateWakeWord(wakeWord: String) {
        val normalized = wakeWord.trim().ifEmpty { "Nexus" }
        context.nexusDataStore.edit { it[Keys.WAKE_WORD] = normalized }
    }

    suspend fun updateOwnerVoiceLock(enabled: Boolean) {
        context.nexusDataStore.edit { it[Keys.OWNER_LOCK] = enabled }
    }

    suspend fun updateVoiceMatchThreshold(threshold: Float) {
        context.nexusDataStore.edit { it[Keys.MATCH_THRESHOLD] = threshold.coerceIn(0.55f, 0.92f) }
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
        }
    }

    private fun decryptVoiceProfile(entity: VoiceProfileEntity): OwnerVoiceProfile? {
        return runCatching {
            val raw = crypto.decrypt(entity.encryptedVectorBlob)
            val floats = raw.split(",").mapNotNull { it.toFloatOrNull() }.toFloatArray()
            if (floats.isEmpty()) null
            else OwnerVoiceProfile(floats, entity.sampleCount, entity.updatedAtMillis)
        }.getOrNull()
    }
}
