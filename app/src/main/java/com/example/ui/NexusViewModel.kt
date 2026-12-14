package com.example.ui

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.example.automation.ExecutionResult
import com.example.automation.InstalledAppInfo
import com.example.automation.NexusDeviceController
import com.example.data.DecryptedAuditEntry
import com.example.data.DecryptedContactAlias
import com.example.data.NexusSettings
import com.example.data.NexusVaultRepository
import com.example.data.OwnerVoiceProfile
import com.example.data.local.NexusDatabase
import com.example.gesture.DetectedGesture
import com.example.gesture.HandGestureController
import com.example.security.AndroidKeystoreCryptoEngine
import com.example.security.SecuritySelfTestResult
import com.example.service.NexusAssistantService
import com.example.voice.DesiredToggleState
import com.example.voice.DetectedLanguage
import com.example.voice.NexusCommand
import com.example.voice.NexusIntentParser
import com.example.voice.NexusSpeechEngine
import com.example.voice.SpeechEngineState
import com.example.voice.SystemControlTarget
import com.example.voice.VoicePrintEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PermissionSnapshot(
    val micGranted: Boolean = false,
    val contactsGranted: Boolean = false,
    val callGranted: Boolean = false,
    val cameraGranted: Boolean = false,
    val overlayGranted: Boolean = false,
    val backgroundServiceActive: Boolean = false
)

data class VoiceEnrollmentState(
    val isCapturing: Boolean = false,
    val stepIndex: Int = 0,
    val liveRms: Float = 0f,
    val statusMessage: String = "Tap Record to enroll 3 short voice samples locally."
)

data class SpeakerAuthStatus(
    val isVerifying: Boolean = false,
    val isSessionUnlocked: Boolean = true,
    val lastSimilarityPercent: Int? = null,
    val liveRms: Float = 0f,
    val message: String = "Owner verification unlocked"
)

data class LastExecutionCard(
    val commandText: String,
    val intentLabel: String,
    val language: DetectedLanguage,
    val wakeWordMatched: Boolean,
    val result: ExecutionResult,
    val timestampMillis: Long = System.currentTimeMillis()
)

class NexusViewModel(application: Application) : AndroidViewModel(application) {

    private val cryptoEngine = AndroidKeystoreCryptoEngine()
    private val database = Room.databaseBuilder(
        application,
        NexusDatabase::class.java,
        "nexus_encrypted_vault.db"
    ).build()

    private val repository = NexusVaultRepository(
        context = application,
        dao = database.vaultDao(),
        crypto = cryptoEngine
    )

    val deviceController = NexusDeviceController(application)
    val gestureController = HandGestureController(application)

    private val _speechFallbackEvents = MutableSharedFlow<Intent>(extraBufferCapacity = 1)
    val speechFallbackEvents: SharedFlow<Intent> = _speechFallbackEvents.asSharedFlow()

    private val speechEngine = NexusSpeechEngine(
        context = application,
        onFinalTranscript = { transcript -> processTextCommand(transcript) },
        onNeedActivityFallback = { fallbackIntent -> _speechFallbackEvents.tryEmit(fallbackIntent) }
    )

    val settings: StateFlow<NexusSettings> = repository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NexusSettings()
    )

    val permittedApps: StateFlow<Set<String>> = repository.permittedAppsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptySet()
    )

    val ownerProfile: StateFlow<OwnerVoiceProfile?> = repository.ownerProfileFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    val contactAliases: StateFlow<List<DecryptedContactAlias>> = repository.contactAliasesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val auditLogs: StateFlow<List<DecryptedAuditEntry>> = repository.auditLogsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val speechState: StateFlow<SpeechEngineState> = speechEngine.state

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _appIcons = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val appIcons: StateFlow<Map<String, ImageBitmap>> = _appIcons.asStateFlow()

    private val _permissions = MutableStateFlow(PermissionSnapshot())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _lastExecution = MutableStateFlow<LastExecutionCard?>(null)
    val lastExecution: StateFlow<LastExecutionCard?> = _lastExecution.asStateFlow()

    private val _lastGesture = MutableStateFlow<DetectedGesture?>(null)
    val lastGesture: StateFlow<DetectedGesture?> = _lastGesture.asStateFlow()

    private val _enrollmentState = MutableStateFlow(VoiceEnrollmentState())
    val enrollmentState: StateFlow<VoiceEnrollmentState> = _enrollmentState.asStateFlow()

    private val _speakerAuth = MutableStateFlow(SpeakerAuthStatus())
    val speakerAuth: StateFlow<SpeakerAuthStatus> = _speakerAuth.asStateFlow()

    private val _selfTestResult = MutableStateFlow<SecuritySelfTestResult?>(null)
    val selfTestResult: StateFlow<SecuritySelfTestResult?> = _selfTestResult.asStateFlow()

    private val _batteryPercent = MutableStateFlow(100)
    val batteryPercent: StateFlow<Int> = _batteryPercent.asStateFlow()

    private val _torchOn = MutableStateFlow(false)
    val torchOn: StateFlow<Boolean> = _torchOn.asStateFlow()

    private val _isEditSessionUnlocked = MutableStateFlow(true)
    val isEditSessionUnlocked: StateFlow<Boolean> = _isEditSessionUnlocked.asStateFlow()

    private var hasInitializedEditLock = false
    private val enrollmentSamples = mutableListOf<FloatArray>()

    init {
        speechEngine.warmUp()
        refreshSystemSnapshot()
        loadInstalledApps()
        runSecuritySelfTest()

        viewModelScope.launch {
            settings.collectLatest { cfg ->
                gestureController.updateRegistration(
                    enableProximity = cfg.proximityWaveEnabled,
                    enableWristFlick = cfg.wristFlickEnabled
                )
                val hasProfile = repository.getOwnerProfileSync() != null
                if (cfg.ownerVoiceLockEnabled && hasProfile && _speakerAuth.value.lastSimilarityPercent == null) {
                    _speakerAuth.value = _speakerAuth.value.copy(
                        isSessionUnlocked = false,
                        message = "Owner Voice Lock active — verify voiceprint to unlock."
                    )
                } else if (!cfg.ownerVoiceLockEnabled) {
                    _speakerAuth.value = _speakerAuth.value.copy(
                        isSessionUnlocked = true,
                        message = "Open command mode"
                    )
                }
                if (!hasInitializedEditLock) {
                    hasInitializedEditLock = true
                    _isEditSessionUnlocked.value = !(cfg.ownerEditLockEnabled && isDeviceScreenLockSet())
                } else if (!cfg.ownerEditLockEnabled) {
                    _isEditSessionUnlocked.value = true
                }
            }
        }

        viewModelScope.launch {
            gestureController.gestures.collect { gesture ->
                handleDetectedGesture(gesture)
            }
        }

        viewModelScope.launch {
            NexusAssistantService.isServiceRunning.collect { running ->
                _permissions.value = _permissions.value.copy(backgroundServiceActive = running)
            }
        }
    }

    fun refreshSystemSnapshot() {
        val ctx = getApplication<Application>()
        _permissions.value = PermissionSnapshot(
            micGranted = deviceController.hasPermission(Manifest.permission.RECORD_AUDIO),
            contactsGranted = deviceController.hasPermission(Manifest.permission.READ_CONTACTS),
            callGranted = deviceController.hasPermission(Manifest.permission.CALL_PHONE),
            cameraGranted = deviceController.hasPermission(Manifest.permission.CAMERA),
            overlayGranted = Settings.canDrawOverlays(ctx),
            backgroundServiceActive = NexusAssistantService.isServiceRunning.value
        )
        if (NexusAssistantService.isServiceRunning.value && Settings.canDrawOverlays(ctx)) {
            runCatching { NexusAssistantService.refreshOverlay(ctx) }
        }
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        _batteryPercent.value = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: 100
        _torchOn.value = deviceController.isTorchOn()
        if (_permissions.value.contactsGranted) {
            viewModelScope.launch { deviceController.warmContactCache() }
        }
    }

    fun loadInstalledApps() {
        viewModelScope.launch {
            val apps = deviceController.queryInstalledApps()
            _installedApps.value = apps
            // Preload icons asynchronously on IO so LazyColumn scrolls at 60fps with zero lag
            val iconMap = _appIcons.value.toMutableMap()
            apps.forEach { app ->
                if (!iconMap.containsKey(app.packageName)) {
                    deviceController.loadAppIcon(app.packageName)?.let { bmp ->
                        iconMap[app.packageName] = bmp
                    }
                }
            }
            _appIcons.value = iconMap
        }
    }

    fun toggleAppPermission(packageName: String) {
        viewModelScope.launch {
            repository.togglePermittedApp(packageName)
        }
    }

    fun grantAllInstalledApps() {
        viewModelScope.launch {
            repository.setPermittedApps(_installedApps.value.map { it.packageName }.toSet())
        }
    }

    fun revokeAllInstalledApps() {
        viewModelScope.launch {
            repository.setPermittedApps(emptySet())
        }
    }

    fun grantAndLaunchApp(packageName: String, label: String) {
        viewModelScope.launch {
            val updated = permittedApps.value + packageName
            repository.setPermittedApps(updated)
            val result = deviceController.launchAppByPackage(packageName, label, updated)
            _lastExecution.value = LastExecutionCard(
                commandText = "Open $label",
                intentLabel = "Launch • $label",
                language = DetectedLanguage.ENGLISH,
                wakeWordMatched = false,
                result = result
            )
        }
    }

    fun toggleListening() {
        if (speechState.value.isListening) {
            speechEngine.stopListening()
        } else {
            activateAgentAndListen()
        }
    }

    fun startListening() {
        if (!speechState.value.isListening) {
            activateAgentAndListen()
        }
    }

    fun activateAgentAndListen() {
        val ctx = getApplication<Application>()
        if (deviceController.hasPermission(Manifest.permission.RECORD_AUDIO) &&
            !_permissions.value.backgroundServiceActive
        ) {
            runCatching {
                NexusAssistantService.start(ctx)
                _permissions.value = _permissions.value.copy(backgroundServiceActive = true)
            }
        }
        speechEngine.startListening(settings.value.speechLanguageCode)
    }

    fun onSpeechFallbackResult(matches: List<String>?) {
        speechEngine.handleActivityFallbackResult(matches)
    }

    fun processTextCommand(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return

        viewModelScope.launch {
            val cfg = settings.value
            val parsed = NexusIntentParser.parse(trimmed, cfg.wakeWord)

            if (cfg.ownerVoiceLockEnabled && ownerProfile.value != null && !_speakerAuth.value.isSessionUnlocked) {
                val blockedResult = ExecutionResult(
                    success = false,
                    title = "Blocked by Owner Voice Lock",
                    detail = "Verify your voiceprint before executing commands."
                )
                _lastExecution.value = LastExecutionCard(
                    commandText = trimmed,
                    intentLabel = describeCommand(parsed),
                    language = parsed.language,
                    wakeWordMatched = parsed.wakeWordMatched,
                    result = blockedResult
                )
                repository.logEncryptedAudit(
                    commandText = trimmed,
                    intentSummary = describeCommand(parsed),
                    outcome = "Blocked (Unverified Speaker)",
                    ownerVerified = false
                )
                return@launch
            }

            val result = deviceController.executeCommand(
                command = parsed,
                encryptedAliases = contactAliases.value,
                permittedPackages = permittedApps.value
            )
            _torchOn.value = deviceController.isTorchOn()
            _lastExecution.value = LastExecutionCard(
                commandText = trimmed,
                intentLabel = describeCommand(parsed),
                language = parsed.language,
                wakeWordMatched = parsed.wakeWordMatched,
                result = result
            )
            viewModelScope.launch(Dispatchers.IO) {
                repository.logEncryptedAudit(
                    commandText = trimmed,
                    intentSummary = describeCommand(parsed),
                    outcome = result.title,
                    ownerVerified = true
                )
            }
        }
    }

    fun executeQuickSystemControl(target: SystemControlTarget) {
        val result = deviceController.executeSystemControl(target, DesiredToggleState.TOGGLE)
        _torchOn.value = deviceController.isTorchOn()
        _lastExecution.value = LastExecutionCard(
            commandText = target.displayName,
            intentLabel = "System • ${target.displayName}",
            language = DetectedLanguage.ENGLISH,
            wakeWordMatched = false,
            result = result
        )
    }

    fun handleDetectedGesture(gesture: DetectedGesture) {
        _lastGesture.value = gesture
        when (gesture) {
            DetectedGesture.PROXIMITY_WAVE, DetectedGesture.AIR_PALM_HOLD -> {
                if (deviceController.hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    startListening()
                }
            }
            DetectedGesture.WRIST_FLICK -> executeQuickSystemControl(SystemControlTarget.FLASHLIGHT)
            DetectedGesture.AIR_SWIPE_LEFT -> executeQuickSystemControl(SystemControlTarget.NAV_BACK)
            DetectedGesture.AIR_SWIPE_RIGHT -> executeQuickSystemControl(SystemControlTarget.QUICK_SETTINGS)
        }
    }

    fun recordEnrollmentSample() {
        if (_enrollmentState.value.isCapturing) return
        viewModelScope.launch {
            val step = _enrollmentState.value.stepIndex
            _enrollmentState.value = _enrollmentState.value.copy(
                isCapturing = true,
                statusMessage = "Listening for phrase ${step + 1}/3... Speak clearly."
            )
            val result = VoicePrintEngine.captureVoiceSample(durationMillis = 2200L) { rms ->
                _enrollmentState.value = _enrollmentState.value.copy(liveRms = rms)
            }
            val vec = result.featureVector
            if (vec == null) {
                _enrollmentState.value = _enrollmentState.value.copy(
                    isCapturing = false,
                    liveRms = 0f,
                    statusMessage = result.errorMessage ?: "Sample failed. Try again."
                )
                return@launch
            }

            enrollmentSamples.add(vec)
            if (enrollmentSamples.size >= 3) {
                val merged = VoicePrintEngine.averageVectors(enrollmentSamples)
                repository.saveOwnerVoiceProfile(merged, enrollmentSamples.size)
                repository.updateOwnerVoiceLock(true)
                enrollmentSamples.clear()
                _speakerAuth.value = SpeakerAuthStatus(
                    isVerifying = false,
                    isSessionUnlocked = true,
                    lastSimilarityPercent = 100,
                    message = "Owner voiceprint encrypted & enrolled."
                )
                _enrollmentState.value = VoiceEnrollmentState(
                    isCapturing = false,
                    stepIndex = 0,
                    liveRms = 0f,
                    statusMessage = "Enrolled 3/3 samples! Encrypted with AES-256-GCM."
                )
            } else {
                val nextStep = enrollmentSamples.size
                _enrollmentState.value = VoiceEnrollmentState(
                    isCapturing = false,
                    stepIndex = nextStep,
                    liveRms = 0f,
                    statusMessage = "Sample $nextStep/3 captured. Tap Record for next phrase."
                )
            }
        }
    }

    fun verifyOwnerVoiceNow() {
        val profile = ownerProfile.value ?: return
        if (_speakerAuth.value.isVerifying) return

        viewModelScope.launch {
            _speakerAuth.value = _speakerAuth.value.copy(
                isVerifying = true,
                message = "Speak your wake phrase (2s scan)..."
            )
            val capture = VoicePrintEngine.captureVoiceSample(durationMillis = 2000L) { rms ->
                _speakerAuth.value = _speakerAuth.value.copy(liveRms = rms)
            }
            val vec = capture.featureVector
            if (vec == null) {
                _speakerAuth.value = _speakerAuth.value.copy(
                    isVerifying = false,
                    liveRms = 0f,
                    message = capture.errorMessage ?: "Voice scan too quiet."
                )
                return@launch
            }

            val score = VoicePrintEngine.cosineSimilarity(profile.featureVector, vec)
            val pct = (score * 100).toInt().coerceIn(0, 100)
            val threshold = settings.value.voiceMatchThreshold
            val matched = score >= threshold
            _speakerAuth.value = SpeakerAuthStatus(
                isVerifying = false,
                isSessionUnlocked = matched,
                lastSimilarityPercent = pct,
                liveRms = 0f,
                message = if (matched) "Owner verified ($pct%)." else "Rejected ($pct% < ${(threshold * 100).toInt()}%)."
            )
        }
    }

    fun lockVoiceSession() {
        if (settings.value.ownerVoiceLockEnabled && ownerProfile.value != null) {
            _speakerAuth.value = _speakerAuth.value.copy(
                isSessionUnlocked = false,
                message = "Session locked."
            )
        }
    }

    fun deleteOwnerVoiceprint() {
        viewModelScope.launch {
            enrollmentSamples.clear()
            repository.deleteOwnerVoiceProfile()
            _enrollmentState.value = VoiceEnrollmentState()
            _speakerAuth.value = SpeakerAuthStatus(isSessionUnlocked = true, message = "Voiceprint removed.")
        }
    }

    fun saveContactAlias(alias: String, targetName: String, phone: String) {
        viewModelScope.launch { repository.saveContactAlias(alias, targetName, phone) }
    }

    fun deleteContactAlias(id: Long) {
        viewModelScope.launch { repository.deleteContactAlias(id) }
    }

    fun updateWakeWord(word: String) {
        val clean = word.trim().replaceFirstChar {
            if (it.isLowerCase()) it.titlecase() else it.toString()
        }.ifEmpty { "Nexus" }
        viewModelScope.launch { repository.updateWakeWord(clean) }
    }

    fun setOwnerVoiceLock(enabled: Boolean) {
        viewModelScope.launch { repository.updateOwnerVoiceLock(enabled) }
    }

    fun isDeviceScreenLockSet(): Boolean {
        val km = getApplication<Application>().getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return km?.isDeviceSecure == true
    }

    fun setOwnerEditLock(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateOwnerEditLock(enabled)
            _isEditSessionUnlocked.value = !enabled
        }
    }

    fun unlockEditSession() {
        _isEditSessionUnlocked.value = true
    }

    fun lockEditSession() {
        if (settings.value.ownerEditLockEnabled && isDeviceScreenLockSet()) {
            _isEditSessionUnlocked.value = false
        }
    }

    fun setProximityWave(enabled: Boolean) {
        viewModelScope.launch { repository.updateProximityWave(enabled) }
    }

    fun setWristFlick(enabled: Boolean) {
        viewModelScope.launch { repository.updateWristFlick(enabled) }
    }

    fun setSpeechLanguage(code: String) {
        viewModelScope.launch { repository.updateSpeechLanguage(code) }
    }

    fun toggleBackgroundService(enable: Boolean) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            repository.updateBackgroundService(enable)
            if (enable) NexusAssistantService.start(ctx) else NexusAssistantService.stop(ctx)
            refreshSystemSnapshot()
        }
    }

    fun runSecuritySelfTest() {
        viewModelScope.launch {
            _selfTestResult.value = cryptoEngine.runSelfTest()
        }
    }

    fun wipeAllVaultData() {
        viewModelScope.launch {
            repository.wipeAllVaultData()
            repository.setPermittedApps(emptySet())
            _lastExecution.value = null
            _isEditSessionUnlocked.value = true
            _speakerAuth.value = SpeakerAuthStatus(
                isSessionUnlocked = true,
                message = "Vault wiped cleanly."
            )
        }
    }

    private fun describeCommand(cmd: NexusCommand): String = when (cmd) {
        is NexusCommand.GoogleSearch -> "Google Search • ${cmd.query}"
        is NexusCommand.CallContact -> "Call • ${cmd.contactQuery}"
        is NexusCommand.WhatsAppMessage -> "${cmd.platform.replaceFirstChar { it.uppercase() }} • ${cmd.recipientQuery}"
        is NexusCommand.SnapchatSelfieFilter -> "Snapchat • ${cmd.filterStyle}"
        is NexusCommand.SystemControl -> "System • ${cmd.target.displayName}"
        is NexusCommand.OpenApp -> "Launch • ${cmd.appQuery}"
        is NexusCommand.AgentWake -> "Wake • ${cmd.agentName}"
        is NexusCommand.SetAlarmOrTimer -> if (cmd.isTimer) "Timer" else "Alarm"
        is NexusCommand.NavigateMaps -> "Navigate • ${cmd.destination}"
        is NexusCommand.YouTubeSearch -> "YouTube • ${cmd.query}"
        is NexusCommand.OpenCamera -> if (cmd.frontFacing) "Selfie Camera" else "Camera"
        is NexusCommand.MediaAction -> "Media • ${cmd.action}"
        is NexusCommand.LegalBlocked -> "Blocked • Safety Guard"
        is NexusCommand.Unknown -> "Unparsed Input"
    }

    override fun onCleared() {
        speechEngine.destroy()
        gestureController.release()
        super.onCleared()
    }
}
