package com.example.ui

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.example.accessibility.NexusAccessibilityService
import com.example.ai.AiInterpretationOutcome
import com.example.ai.AiMessageConversionOutcome
import com.example.ai.AiRepository
import com.example.ai.FirebaseAiIntentRepository
import com.example.automation.ExecutionResult
import com.example.automation.InstalledAppInfo
import com.example.automation.NexusDeviceController
import com.example.context.AmbiguityStatus
import com.example.context.ContextDashboardUiState
import com.example.context.ContextualActionType
import com.example.context.NexusContextManager
import com.example.data.DecryptedAuditEntry
import com.example.data.DecryptedContactAlias
import com.example.data.NexusSettings
import com.example.data.NexusVaultRepository
import com.example.data.OwnerVoiceProfile
import com.example.data.local.NexusDatabase
import com.example.gesture.DetectedGesture
import com.example.gesture.HandGestureController
import com.example.instagram.InstagramAction
import com.example.instagram.InstagramContextType
import com.example.instagram.InstagramTargetResolver
import com.example.messaging.DeliveryCapability
import com.example.messaging.LocalMessageStyleConverter
import com.example.messaging.MessageFollowUpAction
import com.example.messaging.MessageOutputStyle
import com.example.messaging.SocialMessageDispatchRequest
import com.example.messaging.SocialPlatform
import com.example.messaging.WhatsAppMediaAction
import com.example.messaging.WhatsAppMediaCandidate
import com.example.messaging.WhatsAppMediaType
import com.example.messaging.WhatsAppStatusAction
import com.example.security.AndroidKeystoreCryptoEngine
import com.example.security.SecuritySelfTestResult
import com.example.security.VoiceLockGateDecision
import com.example.security.VoiceLockPreset
import com.example.security.VoiceLockSecurityEngine
import com.example.security.VoiceLockSecurityLayer
import com.example.service.NexusAssistantService
import com.example.voice.AcousticCaptureResult
import com.example.voice.DesiredToggleState
import com.example.voice.DetectedLanguage
import com.example.voice.IntentAnalysis
import com.example.voice.NexusCommand
import com.example.voice.NexusCommandCache
import com.example.voice.NexusIntentParser
import com.example.voice.NexusSpeechEngine
import com.example.voice.NexusVoiceOutputEngine
import com.example.voice.SpeechEngineState
import com.example.voice.SpeechRecognitionOutcome
import com.example.voice.SystemControlTarget
import com.example.voice.VoicePipelinePhase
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val VOICELOCK_ENROLLMENT_PHRASES = listOf(
    "Hey Nexus, verify my voice now",
    "Mera naam aur aawaz sirf mere liye hai",
    "Open WhatsApp and check updates",
    "Aaj ka schedule aur messages dikhao"
)

data class PermissionSnapshot(
    val micGranted: Boolean = false,
    val contactsGranted: Boolean = false,
    val callGranted: Boolean = false,
    val cameraGranted: Boolean = false,
    val overlayGranted: Boolean = false,
    val backgroundServiceActive: Boolean = false,
    val accessibilityConnected: Boolean = false
)

data class VoiceEnrollmentState(
    val isCapturing: Boolean = false,
    val stepIndex: Int = 0,
    val totalSteps: Int = VOICELOCK_ENROLLMENT_PHRASES.size,
    val currentPrompt: String = VOICELOCK_ENROLLMENT_PHRASES.first(),
    val liveRms: Float = 0f,
    val lastSampleQuality: String? = null,
    val statusMessage: String = "Speak 4 short natural phrases to create your encrypted local VoiceLock profile."
)

data class SpeakerAuthStatus(
    val isVerifying: Boolean = false,
    val isSessionUnlocked: Boolean = true,
    val lastSimilarityPercent: Int? = null,
    val lastLivenessPercent: Int? = null,
    val lastGateDecision: VoiceLockGateDecision? = null,
    val liveRms: Float = 0f,
    val message: String = "Owner verification unlocked"
)

data class PendingStepUpCommand(
    val rawText: String,
    val command: NexusCommand,
    val confidence: Float,
    val spokenOverride: String?,
    val sourceLabel: String,
    val startedMs: Long,
    val fromVoice: Boolean,
    val asrConfidence: Float,
    val preGate: VoiceLockGateDecision
)

data class PendingMessageDraftMeta(
    val platform: SocialPlatform,
    val recipientQuery: String,
    val selectedContactName: String,
    val phoneOrHandle: String?,
    val rawMessage: String,
    val preparedMessage: String,
    val style: MessageOutputStyle,
    val isConverting: Boolean = false,
    val awaitingDictationForBody: Boolean = false,
    val isPlatformInstalled: Boolean = true,
    val capabilityNote: String = platform.capabilitySummary,
    val explicitStyleRequested: Boolean = false
)

data class PendingConfirmationUi(
    val command: NexusCommand,
    val summary: String,
    val language: DetectedLanguage,
    val candidates: List<Pair<String, String>> = emptyList(),
    val messageDraft: PendingMessageDraftMeta? = null,
    val autoSendUponSelection: Boolean = false
)

data class LastExecutionCard(
    val commandText: String,
    val intentLabel: String,
    val language: DetectedLanguage,
    val wakeWordMatched: Boolean,
    val result: ExecutionResult,
    val confidencePercent: Int? = null,
    val latencyMs: Long? = null,
    val sourceLabel: String = "Local NLU",
    val voiceLockDecision: VoiceLockGateDecision? = null,
    val timestampMillis: Long = System.currentTimeMillis()
)

data class ActiveWhatsAppMediaUi(
    val activeItem: WhatsAppMediaCandidate? = null,
    val activeThumbnail: ImageBitmap? = null,
    val candidateMatches: List<WhatsAppMediaCandidate> = emptyList(),
    val matchThumbnails: Map<String, ImageBitmap> = emptyMap(),
    val title: String = "",
    val subtitle: String = "",
    val folderLinked: Boolean = false,
    val suggestedChatContact: Pair<String, String>? = null,
    val pendingPostPickAction: WhatsAppMediaAction? = null,
    val pendingShareTargetName: String? = null,
    val isWorking: Boolean = false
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
    private val voiceOutput = NexusVoiceOutputEngine(application)
    private val aiRepository: AiRepository = FirebaseAiIntentRepository()
    private val commandCache = NexusCommandCache(maxEntries = 96)

    private val _speechFallbackEvents = MutableSharedFlow<Intent>(extraBufferCapacity = 1)
    val speechFallbackEvents: SharedFlow<Intent> = _speechFallbackEvents.asSharedFlow()

    private val _photoPickerEvents = MutableSharedFlow<WhatsAppMediaType>(extraBufferCapacity = 1)
    val photoPickerEvents: SharedFlow<WhatsAppMediaType> = _photoPickerEvents.asSharedFlow()

    private val _folderPickerEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val folderPickerEvents: SharedFlow<Unit> = _folderPickerEvents.asSharedFlow()

    private val _deviceStepUpEvents = MutableSharedFlow<PendingStepUpCommand>(extraBufferCapacity = 1)
    val deviceStepUpEvents: SharedFlow<PendingStepUpCommand> = _deviceStepUpEvents.asSharedFlow()

    private val speechEngine = NexusSpeechEngine(
        context = application,
        onBeforeStartListening = { voiceOutput.stopSpeaking() },
        onFinalRecognition = { outcome -> processVoiceOutcome(outcome) },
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
    val isSpeaking: StateFlow<Boolean> = voiceOutput.isSpeaking

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _appIcons = MutableStateFlow<Map<String, ImageBitmap>>(emptyMap())
    val appIcons: StateFlow<Map<String, ImageBitmap>> = _appIcons.asStateFlow()

    private val _permissions = MutableStateFlow(PermissionSnapshot())
    val permissions: StateFlow<PermissionSnapshot> = _permissions.asStateFlow()

    private val _lastExecution = MutableStateFlow<LastExecutionCard?>(null)
    val lastExecution: StateFlow<LastExecutionCard?> = _lastExecution.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<PendingConfirmationUi?>(null)
    val pendingConfirmation: StateFlow<PendingConfirmationUi?> = _pendingConfirmation.asStateFlow()

    private val _lastPipelineLatencyMs = MutableStateFlow<Long?>(null)
    val lastPipelineLatencyMs: StateFlow<Long?> = _lastPipelineLatencyMs.asStateFlow()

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

    private val _installedMessagingPlatforms = MutableStateFlow<Map<SocialPlatform, String?>>(emptyMap())
    val installedMessagingPlatforms: StateFlow<Map<SocialPlatform, String?>> = _installedMessagingPlatforms.asStateFlow()

    private val _whatsappMediaState = MutableStateFlow(ActiveWhatsAppMediaUi())
    val whatsappMediaState: StateFlow<ActiveWhatsAppMediaUi> = _whatsappMediaState.asStateFlow()

    val contextManager = NexusContextManager()

    private val _isInternetAvailable = MutableStateFlow(checkInternetOnline())
    val isInternetAvailable: StateFlow<Boolean> = _isInternetAvailable.asStateFlow()

    private val _contextDashboard = MutableStateFlow(ContextDashboardUiState())
    val contextDashboard: StateFlow<ContextDashboardUiState> = _contextDashboard.asStateFlow()

    private var hasInitializedEditLock = false
    private val enrollmentSamples = mutableListOf<FloatArray>()
    private val commandPipelineMutex = Mutex()
    private var lastProcessedUtteranceKey: String? = null
    private var lastProcessedUtteranceTimeMs: Long = 0L
    private var processingStatusLabel: String = "Ready"
    private var currentCommandLabel: String = "None"
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var hasExplicitLiveScanUnlock: Boolean = false
    private var pendingStepUpCommand: PendingStepUpCommand? = null
    @Volatile
    private var isDispatchingPending = false
    @Volatile
    private var isHandlingMediaAction = false
    private var lastMediaActionKey: String? = null
    private var lastMediaActionTimeMs: Long = 0L
    private var lastAutoDispatchKey: String? = null
    private var lastAutoDispatchTimeMs: Long = 0L

    init {
        speechEngine.warmUp()
        refreshSystemSnapshot()
        loadInstalledApps()
        runSecuritySelfTest()

        viewModelScope.launch {
            voiceOutput.isSpeaking.collect { speaking ->
                if (speaking) {
                    speechEngine.updatePhase(VoicePipelinePhase.SPEAKING)
                } else if (speechState.value.phase == VoicePipelinePhase.SPEAKING) {
                    val nextPhase = if (_pendingConfirmation.value != null) {
                        VoicePipelinePhase.AWAITING_CONFIRMATION
                    } else {
                        VoicePipelinePhase.IDLE
                    }
                    speechEngine.updatePhase(nextPhase)
                }
            }
        }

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
                        message = "VoiceLock armed — live speaker verification active"
                    )
                } else if (!cfg.ownerVoiceLockEnabled) {
                    _speakerAuth.value = _speakerAuth.value.copy(
                        isSessionUnlocked = true,
                        message = "Open command mode"
                    )
                }
                val folderValid = deviceController.whatsappMediaManager.hasValidLinkedMediaFolder(cfg.whatsappMediaFolderUri)
                if (_whatsappMediaState.value.folderLinked != folderValid) {
                    _whatsappMediaState.value = _whatsappMediaState.value.copy(folderLinked = folderValid)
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

        viewModelScope.launch {
            NexusAccessibilityService.isConnectedFlow.collect { connected ->
                _permissions.value = _permissions.value.copy(accessibilityConnected = connected)
                refreshContextDashboard()
            }
        }

        viewModelScope.launch {
            NexusAccessibilityService.screenContextFlow.collect { snap ->
                val cfg = settings.value
                val voiceLockUnlocked = !cfg.ownerVoiceLockEnabled || _speakerAuth.value.isSessionUnlocked
                if (NexusAccessibilityService.isConnected() && voiceLockUnlocked) {
                    val pkg = snap.foregroundPackage
                    val isPermittedOrUtility = pkg != null && (
                        pkg in permittedApps.value ||
                            pkg in setOf(
                                "com.android.settings",
                                "com.android.systemui",
                                "com.android.chrome",
                                "com.google.android.googlequicksearchbox",
                                "org.mozilla.firefox",
                                "com.microsoft.emmx",
                                "com.sec.android.app.sbrowser"
                            )
                        )
                    if (isPermittedOrUtility) {
                        contextManager.updateFromAccessibility(snap)
                        refreshContextDashboard()
                    }
                }
            }
        }

        viewModelScope.launch {
            speechState.collect {
                refreshContextDashboard()
            }
        }

        registerConnectivityMonitor()
        refreshContextDashboard()

        viewModelScope.launch {
            NexusAssistantService.screenLockedTimestamp.collect { ts ->
                if (ts > 0L) {
                    lockVoiceSession()
                    lockEditSession()
                }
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
            backgroundServiceActive = NexusAssistantService.isServiceRunning.value,
            accessibilityConnected = NexusAccessibilityService.isConnected()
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
        viewModelScope.launch(Dispatchers.IO) {
            _installedMessagingPlatforms.value = deviceController.detectInstalledMessagingPlatforms()
        }
    }

    fun loadInstalledApps() {
        viewModelScope.launch {
            val apps = deviceController.queryInstalledApps()
            _installedApps.value = apps
            _installedMessagingPlatforms.value = withContext(Dispatchers.IO) {
                deviceController.detectInstalledMessagingPlatforms()
            }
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
        viewModelScope.launch { repository.togglePermittedApp(packageName) }
    }

    fun grantAllInstalledApps() {
        viewModelScope.launch {
            repository.setPermittedApps(_installedApps.value.map { it.packageName }.toSet())
        }
    }

    fun revokeAllInstalledApps() {
        viewModelScope.launch { repository.setPermittedApps(emptySet()) }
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
                result = result,
                sourceLabel = "App Gate"
            )
            speakShortFeedback(result.title, DetectedLanguage.ENGLISH)
        }
    }

    fun toggleListening() {
        if (voiceOutput.isSpeaking.value) {
            voiceOutput.stopSpeaking()
        }
        if (speechState.value.isListening) {
            speechEngine.stopListening()
        } else {
            activateAgentAndListen()
        }
    }

    fun startListening() {
        if (voiceOutput.isSpeaking.value) {
            voiceOutput.stopSpeaking()
        }
        if (!speechState.value.isListening) {
            activateAgentAndListen()
        }
    }

    fun stopSpeaking() {
        voiceOutput.stopSpeaking()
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
        val armParallelTap = settings.value.ownerVoiceLockEnabled && ownerProfile.value != null
        speechEngine.startListening(
            languagePref = settings.value.speechLanguageCode,
            enableParallelVoiceLockTap = armParallelTap
        )
    }

    fun onSpeechFallbackResult(matches: List<String>?) {
        speechEngine.handleActivityFallbackResult(matches)
    }

    fun processTextCommand(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        processAnalyzedInput(
            bestText = trimmed,
            alternatives = listOf(trimmed),
            asrConfidence = 1.0f,
            fromVoice = false,
            liveCapture = null
        )
    }

    private fun processVoiceOutcome(outcome: SpeechRecognitionOutcome) {
        processAnalyzedInput(
            bestText = outcome.bestText,
            alternatives = outcome.alternatives,
            asrConfidence = outcome.confidence,
            fromVoice = true,
            liveCapture = outcome.liveAcousticCapture
        )
    }

    private fun processAnalyzedInput(
        bestText: String,
        alternatives: List<String>,
        asrConfidence: Float,
        fromVoice: Boolean,
        liveCapture: AcousticCaptureResult? = null
    ) {
        val trimmed = bestText.trim()
        if (trimmed.isEmpty()) return

        viewModelScope.launch {
            commandPipelineMutex.withLock {
                val nowMs = System.currentTimeMillis()
                val normalizedLower = trimmed.lowercase()
                val isRapidStepCommand = normalizedLower in setOf(
                    "next", "next one", "previous", "previous one", "agla", "pichla",
                    "volume up", "volume down"
                )
                val dedupWindowMs = if (isRapidStepCommand) 450L else 1200L
                val dedupKey = "${fromVoice}|$normalizedLower"
                if (_pendingConfirmation.value == null &&
                    lastProcessedUtteranceKey == dedupKey &&
                    (nowMs - lastProcessedUtteranceTimeMs) < dedupWindowMs
                ) {
                    return@withLock
                }
                lastProcessedUtteranceKey = dedupKey
                lastProcessedUtteranceTimeMs = nowMs

                currentCommandLabel = trimmed
                processingStatusLabel = "Verifying Security"
                refreshContextDashboard()

                val startedMs = nowMs
                val cfg = settings.value
                val profile = ownerProfile.value ?: repository.getOwnerProfileSync()
                val detectedLang = if (trimmed.any { it in '\u0900'..'\u097F' }) {
                    DetectedLanguage.HINDI
                } else {
                    DetectedLanguage.HINGLISH
                }

                // Layers 1-3: Speaker identity + Anti-spoofing + ASR confidence BEFORE parsing or Gemini AI
                if (cfg.ownerVoiceLockEnabled && fromVoice) {
                    speechEngine.updatePhase(VoicePipelinePhase.VERIFYING_SPEAKER)
                }

                val activePreset = if (cfg.voiceLockStrictMode) VoiceLockPreset.STRICT else VoiceLockPreset.BALANCED
                val preGate = withContext(Dispatchers.Default) {
                    VoiceLockSecurityEngine.evaluatePreParseSecurity(
                        voiceLockEnabled = cfg.ownerVoiceLockEnabled,
                        enrolledProfile = profile,
                        liveCapture = liveCapture,
                        asrConfidence = asrConfidence,
                        preset = activePreset,
                        configuredThreshold = cfg.voiceMatchThreshold,
                        sessionAlreadyVerified = if (fromVoice) {
                            hasExplicitLiveScanUnlock && _speakerAuth.value.isSessionUnlocked
                        } else {
                            _speakerAuth.value.isSessionUnlocked || _isEditSessionUnlocked.value
                        },
                        fromVoice = fromVoice,
                        language = detectedLang,
                        allowVerifiedSessionOnHardwareContention = hasExplicitLiveScanUnlock
                    )
                }

                if (cfg.ownerVoiceLockEnabled) {
                    val simPct = preGate.speakerSimilarity?.let { (it * 100f).toInt().coerceIn(0, 100) }
                        ?: _speakerAuth.value.lastSimilarityPercent
                    val livPct = preGate.antiSpoof?.livenessScore?.let { (it * 100f).toInt().coerceIn(0, 100) }
                        ?: _speakerAuth.value.lastLivenessPercent
                    val actualBiometricRejection = !preGate.authorized && (
                        preGate.speakerSimilarity != null ||
                            preGate.failedLayer == VoiceLockSecurityLayer.LAYER_2_ANTI_SPOOFING
                        )
                    val nextUnlocked = when {
                        preGate.authorized -> true
                        actualBiometricRejection -> false
                        else -> _speakerAuth.value.isSessionUnlocked
                    }
                    _speakerAuth.value = _speakerAuth.value.copy(
                        isSessionUnlocked = nextUnlocked,
                        lastSimilarityPercent = simPct,
                        lastLivenessPercent = livPct,
                        lastGateDecision = preGate,
                        message = preGate.userMessage
                    )
                }

                if (!preGate.authorized) {
                    val failedLabel = preGate.failedLayer?.label ?: "VoiceLock Guard"
                    if (preGate.speakerSimilarity != null ||
                        preGate.failedLayer == VoiceLockSecurityLayer.LAYER_2_ANTI_SPOOFING
                    ) {
                        hasExplicitLiveScanUnlock = false
                        contextManager.resetOnSecurityBoundary("Blocked by $failedLabel")
                    }
                    processingStatusLabel = "Blocked ($failedLabel)"
                    refreshContextDashboard()
                    val rejectedResult = ExecutionResult(
                        success = false,
                        title = "Blocked by $failedLabel",
                        detail = preGate.userMessage
                    )
                    _lastExecution.value = LastExecutionCard(
                        commandText = trimmed,
                        intentLabel = "VoiceLock • $failedLabel",
                        language = detectedLang,
                        wakeWordMatched = false,
                        result = rejectedResult,
                        confidencePercent = (asrConfidence * 100).toInt().coerceIn(0, 100),
                        latencyMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L),
                        sourceLabel = "VoiceLock Guard",
                        voiceLockDecision = preGate
                    )
                    speechEngine.updatePhase(VoicePipelinePhase.REJECTED, preGate.userMessage)
                    speakShortFeedback(preGate.spokenMessage, detectedLang)
                    viewModelScope.launch(Dispatchers.IO) {
                        repository.logEncryptedAudit(
                            commandText = trimmed,
                            intentSummary = "Blocked ($failedLabel)",
                            outcome = preGate.userMessage,
                            ownerVerified = false
                        )
                    }
                    return@withLock
                }

                // Step 1: Refresh permitted screen context (if accessibility active) + local NLU & ContextResolver
                if (NexusAccessibilityService.isConnected()) {
                    NexusAccessibilityService.getActiveInstance()
                        ?.capturePermittedScreenContext(permittedApps.value)
                        ?.let { contextManager.updateFromAccessibility(it) }
                }

                speechEngine.updatePhase(VoicePipelinePhase.UNDERSTANDING)
                processingStatusLabel = "Resolving Context & Intent"
                refreshContextDashboard()

                var sourceLabel = "Local NLU"
                val hadPendingConfirmation = _pendingConfirmation.value != null
                val contextSnap = contextManager.snapshot()
                var analysis: IntentAnalysis = withContext(Dispatchers.Default) {
                    val cached = if (!hadPendingConfirmation) commandCache.get(trimmed, cfg.wakeWord) else null
                    if (cached != null) {
                        sourceLabel = "Instant Cache"
                        cached
                    } else {
                        var bestAnalysis = NexusIntentParser.analyze(
                            rawInput = trimmed,
                            customWakeWord = cfg.wakeWord,
                            context = contextSnap,
                            asrConfidence = asrConfidence
                        )
                        // N-best ASR alternative fallback: check secondary ASR hypotheses if primary was uncertain
                        if (alternatives.size > 1 && (bestAnalysis.shouldConsultAi || bestAnalysis.command is NexusCommand.Unknown)) {
                            for (alt in alternatives.drop(1)) {
                                val altAnalysis = NexusIntentParser.analyze(
                                    rawInput = alt,
                                    customWakeWord = cfg.wakeWord,
                                    context = contextSnap,
                                    asrConfidence = asrConfidence
                                )
                                if (!altAnalysis.shouldConsultAi && altAnalysis.confidence >= 0.85f) {
                                    bestAnalysis = altAnalysis
                                    sourceLabel = "N-Best ASR"
                                    break
                                }
                            }
                        }
                        if (!hadPendingConfirmation) {
                            commandCache.put(trimmed, cfg.wakeWord, bestAnalysis)
                        }
                        bestAnalysis
                    }
                }

                // Resolve REPEAT_LAST_TASK / CONTINUE_TASK cleanly from temporary conversation history
                val currentCmd = analysis.command
                if (currentCmd is NexusCommand.ContextualAction &&
                    (currentCmd.action == ContextualActionType.REPEAT_LAST_TASK ||
                        currentCmd.action == ContextualActionType.CONTINUE_TASK)
                ) {
                    val prevUtterance = currentCmd.inputText ?: contextManager.getLastCommandText()
                    if (!prevUtterance.isNullOrBlank() && !prevUtterance.equals(trimmed, ignoreCase = true)) {
                        analysis = NexusIntentParser.analyze(
                            rawInput = prevUtterance,
                            customWakeWord = cfg.wakeWord,
                            context = contextSnap,
                            asrConfidence = asrConfidence
                        )
                        sourceLabel = "Context Repeat"
                    }
                }

                // Step 2: Handle Confirmation, Cancellation, Contact Disambiguation, & Messaging Follow-ups
                val pending = _pendingConfirmation.value
                if (pending != null) {
                    val draft = pending.messageDraft
                    if (draft != null) {
                        when (val cmd = analysis.command) {
                            is NexusCommand.CancelAction -> {
                                cancelPendingAction()
                                return@withLock
                            }
                            is NexusCommand.ConfirmAction -> {
                                if (draft.awaitingDictationForBody || draft.preparedMessage.isBlank()) {
                                    speakShortFeedback(
                                        "Say the message you want to prepare for ${draft.selectedContactName} first.",
                                        pending.language
                                    )
                                } else {
                                    confirmPendingAction()
                                }
                                return@withLock
                            }
                            is NexusCommand.MessageFollowUp -> {
                                when (cmd.action) {
                                    MessageFollowUpAction.CHANGE_MESSAGE -> requestDraftRedictate()
                                    MessageFollowUpAction.MAKE_HINGLISH -> changeDraftStyle(MessageOutputStyle.HINGLISH)
                                    MessageFollowUpAction.MAKE_ENGLISH -> changeDraftStyle(MessageOutputStyle.ENGLISH)
                                    MessageFollowUpAction.MAKE_HINDI -> changeDraftStyle(MessageOutputStyle.HINDI)
                                    MessageFollowUpAction.MAKE_SHORTER -> shortenDraftMessage()
                                    MessageFollowUpAction.SEND_IT -> {
                                        if (draft.awaitingDictationForBody || draft.preparedMessage.isBlank()) {
                                            speakShortFeedback(
                                                "Say the message text first before opening ${draft.platform.displayName}.",
                                                pending.language
                                            )
                                        } else {
                                            confirmPendingAction()
                                        }
                                    }
                                    MessageFollowUpAction.CANCEL -> cancelPendingAction()
                                }
                                return@withLock
                            }
                            else -> {
                                if (pending.candidates.size > 1) {
                                    val spokenLower = cmd.strippedText.lowercase()
                                    val matchedCandidate = pending.candidates.firstOrNull { (name, _) ->
                                        name.lowercase() == spokenLower ||
                                            name.lowercase().contains(spokenLower) ||
                                            spokenLower.contains(name.lowercase())
                                    }
                                    if (matchedCandidate != null) {
                                        selectAmbiguousContact(matchedCandidate.first, matchedCandidate.second)
                                        return@withLock
                                    }
                                }
                                val isUnrelatedExplicitIntent = cmd is NexusCommand.CallContact ||
                                    cmd is NexusCommand.OpenApp ||
                                    cmd is NexusCommand.SystemControl ||
                                    cmd is NexusCommand.LegalBlocked ||
                                    cmd is NexusCommand.GoogleSearch ||
                                    cmd is NexusCommand.YouTubeSearch ||
                                    cmd is NexusCommand.NavigateMaps ||
                                    cmd is NexusCommand.SetAlarmOrTimer ||
                                    cmd is NexusCommand.OpenCamera ||
                                    cmd is NexusCommand.WhatsAppMessage ||
                                    cmd is NexusCommand.MessageDraftNeeded ||
                                    cmd is NexusCommand.SensitiveActionRequest
                                if (draft.awaitingDictationForBody && !isUnrelatedExplicitIntent) {
                                    applyDictatedBodyToPendingDraft(trimmed, startedMs)
                                    return@withLock
                                }
                                _pendingConfirmation.value = null
                            }
                        }
                    } else {
                        when (val cmd = analysis.command) {
                            is NexusCommand.ConfirmAction -> {
                                confirmPendingAction()
                                return@withLock
                            }
                            is NexusCommand.CancelAction -> {
                                cancelPendingAction()
                                return@withLock
                            }
                            is NexusCommand.MessageFollowUp -> {
                                if (cmd.action == MessageFollowUpAction.CANCEL) {
                                    cancelPendingAction()
                                    return@withLock
                                } else if (cmd.action == MessageFollowUpAction.SEND_IT) {
                                    confirmPendingAction()
                                    return@withLock
                                }
                                _pendingConfirmation.value = null
                            }
                            else -> {
                                if (pending.candidates.isNotEmpty()) {
                                    val spokenLower = cmd.strippedText.lowercase()
                                    val matchedCandidate = pending.candidates.firstOrNull { (name, _) ->
                                        name.lowercase() == spokenLower ||
                                            name.lowercase().contains(spokenLower) ||
                                            spokenLower.contains(name.lowercase())
                                    }
                                    if (matchedCandidate != null) {
                                        selectAmbiguousContact(matchedCandidate.first, matchedCandidate.second)
                                        return@withLock
                                    }
                                }
                                _pendingConfirmation.value = null
                            }
                        }
                    }
                }

                // Step 3: Consult Gemini via Firebase AI Logic ONLY AFTER VoiceLock pre-parse passed AND online
                if (analysis.shouldConsultAi) {
                    if (!_isInternetAvailable.value) {
                        val offlineCmd = if (analysis.confidence < 0.60f || analysis.ambiguityStatus != AmbiguityStatus.CLEAR) {
                            NexusCommand.ClarificationNeeded(
                                rawText = trimmed,
                                strippedText = analysis.command.strippedText,
                                language = analysis.command.language,
                                wakeWordMatched = analysis.command.wakeWordMatched,
                                prompt = if (analysis.command.language == DetectedLanguage.ENGLISH) {
                                    "You're offline. Please speak a clear local command (e.g. Call, Message, Brightness, Open app)."
                                } else {
                                    "Abhi internet nahi hai. Kripya saaf local command bolen."
                                }
                            )
                        } else {
                            analysis.command
                        }
                        dispatchResolvedCommand(
                            rawText = trimmed,
                            command = offlineCmd,
                            confidence = analysis.confidence,
                            requiresConfirmation = false,
                            spokenOverride = null,
                            sourceLabel = "Offline Mode",
                            startedMs = startedMs,
                            fromVoice = fromVoice,
                            asrConfidence = asrConfidence,
                            preGate = preGate,
                            stepUpVerified = false
                        )
                        return@withLock
                    }

                    speechEngine.updatePhase(VoicePipelinePhase.UNDERSTANDING)
                    processingStatusLabel = "Consulting Gemini Fallback"
                    refreshContextDashboard()
                    val aiOutcome = withContext(Dispatchers.IO) {
                        aiRepository.interpretComplexCommand(
                            utterance = trimmed,
                            alternatives = alternatives,
                            contextSnapshot = contextSnap,
                            sampleAppNames = deviceController.getCachedAppNames(),
                            sampleContactNames = deviceController.getCachedContactNames()
                        )
                    }
                    when (aiOutcome) {
                        is AiInterpretationOutcome.Success -> {
                            val mappedCmd = mapAiInterpretationToCommand(
                                raw = trimmed,
                                lang = analysis.command.language,
                                wakeMatched = analysis.command.wakeWordMatched,
                                ai = aiOutcome.interpretation
                            )
                            val aiSensitive = aiOutcome.interpretation.needsConfirmation ||
                                mappedCmd is NexusCommand.CallContact ||
                                mappedCmd is NexusCommand.WhatsAppMessage
                            dispatchResolvedCommand(
                                rawText = trimmed,
                                command = mappedCmd,
                                confidence = aiOutcome.interpretation.confidence.toFloat(),
                                requiresConfirmation = aiSensitive,
                                spokenOverride = aiOutcome.interpretation.spokenReply,
                                sourceLabel = "Gemini AI",
                                startedMs = startedMs,
                                fromVoice = fromVoice,
                                asrConfidence = asrConfidence,
                                preGate = preGate,
                                stepUpVerified = false
                            )
                            return@withLock
                        }
                        is AiInterpretationOutcome.Error -> {
                            val fallbackSource = if (aiOutcome.isAppCheckOrAuthError) {
                                "Local Fallback (AI Auth)"
                            } else {
                                "Local Fallback"
                            }
                            dispatchResolvedCommand(
                                rawText = trimmed,
                                command = analysis.command,
                                confidence = analysis.confidence,
                                requiresConfirmation = analysis.requiresConfirmation,
                                spokenOverride = null,
                                sourceLabel = fallbackSource,
                                startedMs = startedMs,
                                fromVoice = fromVoice,
                                asrConfidence = asrConfidence,
                                preGate = preGate,
                                stepUpVerified = false
                            )
                            return@withLock
                        }
                    }
                }

                // Step 4: Execute deterministic local command through Layers 4 & 5
                dispatchResolvedCommand(
                    rawText = trimmed,
                    command = analysis.command,
                    confidence = analysis.confidence,
                    requiresConfirmation = analysis.requiresConfirmation,
                    spokenOverride = null,
                    sourceLabel = sourceLabel,
                    startedMs = startedMs,
                    fromVoice = fromVoice,
                    asrConfidence = asrConfidence,
                    preGate = preGate,
                    stepUpVerified = false
                )
            }
        }
    }

    fun completeStepUpAuth(approved: Boolean) {
        val pending = pendingStepUpCommand ?: return
        pendingStepUpCommand = null
        viewModelScope.launch {
            if (!approved) {
                val res = ExecutionResult(
                    success = false,
                    title = "Device verification cancelled",
                    detail = "Phone Biometric/PIN confirmation was not completed. Sensitive action blocked."
                )
                finishExecution(
                    rawText = pending.rawText,
                    command = pending.command,
                    result = res,
                    confidence = pending.confidence,
                    sourceLabel = "Step-Up Auth Guard",
                    startedMs = pending.startedMs,
                    spokenText = "Verification cancelled. Command not executed.",
                    voiceLockDecision = pending.preGate
                )
                return@launch
            }
            commandPipelineMutex.withLock {
                dispatchResolvedCommand(
                    rawText = pending.rawText,
                    command = pending.command,
                    confidence = pending.confidence,
                    requiresConfirmation = false,
                    spokenOverride = pending.spokenOverride,
                    sourceLabel = "${pending.sourceLabel} • Device Verified",
                    startedMs = pending.startedMs,
                    fromVoice = pending.fromVoice,
                    asrConfidence = pending.asrConfidence,
                    preGate = pending.preGate,
                    stepUpVerified = true
                )
            }
        }
    }

    private suspend fun dispatchResolvedCommand(
        rawText: String,
        command: NexusCommand,
        confidence: Float,
        requiresConfirmation: Boolean,
        spokenOverride: String?,
        sourceLabel: String,
        startedMs: Long,
        fromVoice: Boolean = false,
        asrConfidence: Float = 1.0f,
        preGate: VoiceLockGateDecision? = null,
        stepUpVerified: Boolean = false
    ) {
        // Layers 4 & 5: Intent validation + Sensitive permission/Biometric step-up check
        val postGate = VoiceLockSecurityEngine.evaluatePostParseSecurity(
            command = command,
            asrConfidence = asrConfidence,
            fromVoice = fromVoice,
            preLayers = preGate?.layers.orEmpty(),
            speakerSimilarity = preGate?.speakerSimilarity,
            antiSpoof = preGate?.antiSpoof,
            stepUpVerified = stepUpVerified,
            deviceScreenLockAvailable = isDeviceScreenLockSet()
        )

        if (!postGate.authorized) {
            if (postGate.requiresDeviceStepUp) {
                val pendingReq = PendingStepUpCommand(
                    rawText = rawText,
                    command = command,
                    confidence = confidence,
                    spokenOverride = spokenOverride,
                    sourceLabel = sourceLabel,
                    startedMs = startedMs,
                    fromVoice = fromVoice,
                    asrConfidence = asrConfidence,
                    preGate = postGate
                )
                pendingStepUpCommand = pendingReq
                speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION, postGate.userMessage)
                _speakerAuth.value = _speakerAuth.value.copy(
                    lastGateDecision = postGate,
                    message = postGate.userMessage
                )
                speakShortFeedback(postGate.spokenMessage, command.language)
                _deviceStepUpEvents.tryEmit(pendingReq)
                return
            }

            finishExecution(
                rawText = rawText,
                command = command,
                result = ExecutionResult(
                    success = false,
                    title = "Blocked (${postGate.failedLayer?.label ?: "Security"})",
                    detail = postGate.userMessage
                ),
                confidence = confidence,
                sourceLabel = "Layer ${postGate.failedLayer?.layerNumber ?: 4} Guard",
                startedMs = startedMs,
                spokenText = postGate.spokenMessage.ifBlank { postGate.userMessage },
                voiceLockDecision = postGate
            )
            return
        }

        _speakerAuth.value = _speakerAuth.value.copy(lastGateDecision = postGate)
        speechEngine.updatePhase(VoicePipelinePhase.EXECUTING)

        // Pre-resolve contact ambiguity & safety confirmation for calls
        if (command is NexusCommand.CallContact) {
            val candidates = deviceController.findContactCandidates(command.contactQuery, contactAliases.value)
            if (candidates.isEmpty()) {
                val noContactRes = deviceController.executeCommand(command, contactAliases.value, permittedApps.value)
                finishExecution(rawText, command, noContactRes, confidence, sourceLabel, startedMs, noContactRes.title, postGate)
                return
            }
            if (candidates.size > 1) {
                val prompt = if (command.language == DetectedLanguage.ENGLISH) {
                    "Multiple contacts match ${command.contactQuery}. Tap who to call."
                } else {
                    "${command.contactQuery} नाम से एक से ज़्यादा कॉन्टैक्ट हैं। चुनें किसे कॉल करना है।"
                }
                _pendingConfirmation.value = PendingConfirmationUi(
                    command = command,
                    summary = "Choose exact contact for \"${command.contactQuery}\":",
                    language = command.language,
                    candidates = candidates.take(4)
                )
                speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION)
                _lastPipelineLatencyMs.value = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
                speakShortFeedback(prompt, command.language)
                return
            }
            if (requiresConfirmation) {
                val target = candidates.first()
                val summary = if (command.language == DetectedLanguage.ENGLISH) {
                    "Call ${target.first} (${target.second})? Say yes or tap Confirm."
                } else {
                    "${target.first} को कॉल करें? हाँ बोलें या Confirm दबाएँ।"
                }
                _pendingConfirmation.value = PendingConfirmationUi(
                    command = command,
                    summary = summary,
                    language = command.language,
                    candidates = listOf(target)
                )
                speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION)
                _lastPipelineLatencyMs.value = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
                speakShortFeedback(summary, command.language)
                return
            }
        }

        if (command is NexusCommand.MessageDraftNeeded) {
            prepareSocialMessageDraft(
                command = command,
                platform = SocialPlatform.fromId(command.platform),
                recipientQuery = command.recipientQuery,
                rawMessage = "",
                targetStyle = command.targetStyle,
                explicitStyleRequested = command.explicitStyleRequested,
                awaitingBody = true,
                confidence = confidence,
                sourceLabel = sourceLabel,
                startedMs = startedMs
            )
            return
        }

        if (command is NexusCommand.WhatsAppMessage) {
            if (fromVoice && settings.value.autoSendMessagesEnabled && asrConfidence < 0.62f) {
                val msg = if (command.language == DetectedLanguage.ENGLISH) {
                    "Speech wasn't clear enough to send automatically. Please repeat your command."
                } else {
                    "आवाज़ साफ नहीं आई। कृपया कमांड दोबारा बोलें।"
                }
                finishExecution(
                    rawText = rawText,
                    command = command,
                    result = ExecutionResult(false, "Please repeat clearly", msg),
                    confidence = asrConfidence,
                    sourceLabel = "Safety Guard",
                    startedMs = startedMs,
                    spokenText = msg,
                    voiceLockDecision = postGate
                )
                return
            }
            prepareSocialMessageDraft(
                command = command,
                platform = SocialPlatform.fromId(command.platform),
                recipientQuery = command.recipientQuery,
                rawMessage = command.messageBody,
                targetStyle = command.targetStyle,
                explicitStyleRequested = command.explicitStyleRequested,
                awaitingBody = false,
                confidence = confidence,
                sourceLabel = sourceLabel,
                startedMs = startedMs
            )
            return
        }

        if (command is NexusCommand.WhatsAppMediaCommand) {
            handleWhatsAppMediaCommand(
                rawText = rawText,
                command = command,
                confidence = confidence,
                sourceLabel = sourceLabel,
                startedMs = startedMs
            )
            return
        }

        if (command is NexusCommand.InstagramControl) {
            val isDestructive = command.action == InstagramAction.UNFOLLOW_ACCOUNT ||
                command.action == InstagramAction.RESTORE_ARCHIVED_POST
            if (requiresConfirmation || (isDestructive && !isDeviceScreenLockSet() && !stepUpVerified)) {
                val targetSuffix = command.targetQuery?.let { " ($it)" }.orEmpty()
                val confirmText = if (command.language == DetectedLanguage.ENGLISH) {
                    "Confirm ${command.action.label}$targetSuffix? Say yes or tap Confirm."
                } else {
                    "${command.action.label}$targetSuffix कन्फर्म करें? हाँ बोलें या Confirm दबाएँ।"
                }
                _pendingConfirmation.value = PendingConfirmationUi(
                    command = command,
                    summary = confirmText,
                    language = command.language
                )
                speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION)
                _lastPipelineLatencyMs.value = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
                speakShortFeedback(confirmText, command.language)
                return
            }
            val (igResult, igCtx) = deviceController.executeInstagramControl(
                command = command,
                encryptedAliases = contactAliases.value,
                permittedPackages = permittedApps.value
            )
            command.targetQuery?.takeIf { it.isNotBlank() }?.let {
                contextManager.updateContactFocus(it, "Instagram")
            }
            finishExecution(
                rawText = rawText,
                command = command,
                result = igResult,
                confidence = confidence,
                sourceLabel = sourceLabel,
                startedMs = startedMs,
                spokenText = spokenOverride ?: buildConciseFeedback(command, igResult),
                voiceLockDecision = postGate,
                instagramContextOverride = igCtx?.name
            )
            return
        }

        val result = deviceController.executeCommand(
            command = command,
            encryptedAliases = contactAliases.value,
            permittedPackages = permittedApps.value
        )
        finishExecution(
            rawText = rawText,
            command = command,
            result = result,
            confidence = confidence,
            sourceLabel = sourceLabel,
            startedMs = startedMs,
            spokenText = spokenOverride ?: buildConciseFeedback(command, result),
            voiceLockDecision = postGate
        )
    }

    private suspend fun resolveMessageBodyForDispatch(
        rawMessage: String,
        targetStyle: MessageOutputStyle,
        explicitStyleRequested: Boolean,
        platform: SocialPlatform,
        recipientName: String
    ): String {
        val trimmed = rawMessage.trim()
        if (trimmed.isEmpty()) return ""
        if (!explicitStyleRequested) return trimmed

        val localConverted = LocalMessageStyleConverter.convertOffline(trimmed, targetStyle)
        val shouldUseAi = LocalMessageStyleConverter.needsConversion(trimmed, targetStyle) ||
            targetStyle != MessageOutputStyle.HINGLISH
        if (!shouldUseAi) return localConverted

        val aiOutcome = withContext(Dispatchers.IO) {
            aiRepository.convertSocialMessage(
                rawMessage = trimmed,
                targetStyle = targetStyle,
                platformName = platform.displayName,
                recipientName = recipientName,
                makeShorter = false
            )
        }
        return when (aiOutcome) {
            is AiMessageConversionOutcome.Success -> aiOutcome.convertedMessage
            is AiMessageConversionOutcome.Error -> localConverted
        }
    }

    private fun isExplicitRecipientHandleOrPhone(
        recipientQuery: String,
        platform: SocialPlatform
    ): Boolean {
        val clean = recipientQuery.trim()
        val phoneDigits = clean.replace(Regex("[^0-9+]"), "")
        if (phoneDigits.length >= 7) return true
        return clean.startsWith("@") && clean.length >= 2 &&
            (platform == SocialPlatform.TELEGRAM || platform == SocialPlatform.INSTAGRAM)
    }

    private fun dispatchAutoSocialMessage(
        command: NexusCommand,
        platform: SocialPlatform,
        recipientName: String,
        phoneOrHandle: String?,
        finalMessage: String,
        style: MessageOutputStyle,
        confidence: Float,
        sourceLabel: String,
        startedMs: Long
    ) {
        val dedupKey = "${platform.id}|${phoneOrHandle ?: recipientName.lowercase()}|${finalMessage.lowercase()}"
        val nowMs = System.currentTimeMillis()
        if (isDispatchingPending || (lastAutoDispatchKey == dedupKey && (nowMs - lastAutoDispatchTimeMs) < 6_000L)) {
            return
        }
        isDispatchingPending = true
        lastAutoDispatchKey = dedupKey
        lastAutoDispatchTimeMs = nowMs

        val result = try {
            deviceController.executeSocialMessageDirect(
                request = SocialMessageDispatchRequest(
                    platform = platform,
                    recipientName = recipientName,
                    phoneOrHandle = phoneOrHandle,
                    messageBody = finalMessage,
                    style = style
                ),
                permittedPackages = permittedApps.value
            )
        } finally {
            isDispatchingPending = false
        }

        if (!result.success) {
            lastAutoDispatchKey = null
        }

        val spoken = buildSocialDispatchSpokenFeedback(platform, recipientName, result, command.language)
        finishExecution(
            rawText = "${platform.displayName} ${style.label} -> $recipientName",
            command = command,
            result = result,
            confidence = confidence,
            sourceLabel = sourceLabel,
            startedMs = startedMs,
            spokenText = spoken
        )
    }

    private fun buildSocialDispatchSpokenFeedback(
        platform: SocialPlatform,
        recipientName: String,
        result: ExecutionResult,
        language: DetectedLanguage
    ): String {
        if (!result.success) return result.title
        return when (result.deliveryCapability) {
            DeliveryCapability.PREFILLED_CONVERSATION -> if (language == DetectedLanguage.ENGLISH) {
                "${platform.displayName} opened for $recipientName. Tap Send to complete."
            } else {
                "$recipientName के लिए ${platform.displayName} खुल गया। भेजने के लिए Send दबाएँ।"
            }
            DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD -> if (language == DetectedLanguage.ENGLISH) {
                "${platform.displayName} does not support automatic sending. Pick $recipientName and tap Send manually."
            } else {
                "${platform.displayName} ऑटो-सेंड सपोर्ट नहीं करता। $recipientName चुनकर Send करें।"
            }
            else -> result.title
        }
    }

    private suspend fun prepareSocialMessageDraft(
        command: NexusCommand,
        platform: SocialPlatform,
        recipientQuery: String,
        rawMessage: String,
        targetStyle: MessageOutputStyle,
        explicitStyleRequested: Boolean,
        awaitingBody: Boolean,
        confidence: Float,
        sourceLabel: String,
        startedMs: Long
    ) {
        var candidates = deviceController.findContactCandidates(recipientQuery, contactAliases.value)
        if (candidates.isEmpty() && platform == SocialPlatform.INSTAGRAM) {
            candidates = InstagramTargetResolver.resolveAccountCandidates(
                query = recipientQuery,
                encryptedAliases = contactAliases.value,
                phoneContacts = deviceController.getCachedContactPairs()
            )
        }
        val isInstalled = withContext(Dispatchers.IO) {
            deviceController.socialRouter.isPlatformAvailable(platform)
        }
        val singleTarget = if (candidates.size == 1) candidates.first() else null
        val selectedName = singleTarget?.first ?: recipientQuery
        val explicitTarget = isExplicitRecipientHandleOrPhone(recipientQuery, platform)
        val selectedHandle = singleTarget?.second ?: if (explicitTarget) recipientQuery.trim() else null
        val isAmbiguous = candidates.size > 1
        val capabilityNote = if (isInstalled) {
            platform.capabilitySummary
        } else {
            "${platform.displayName} is not installed on this device. Install it or tap Cancel."
        }

        if (awaitingBody) {
            val summary = if (isAmbiguous) {
                "Multiple contacts match \"$recipientQuery\" for ${platform.displayName}. Choose one below, then speak your message."
            } else {
                "Ready for ${targetStyle.label} message to $selectedName on ${platform.displayName}."
            }
            _pendingConfirmation.value = PendingConfirmationUi(
                command = command,
                summary = summary,
                language = command.language,
                candidates = candidates.take(4),
                messageDraft = PendingMessageDraftMeta(
                    platform = platform,
                    recipientQuery = recipientQuery,
                    selectedContactName = selectedName,
                    phoneOrHandle = selectedHandle,
                    rawMessage = "",
                    preparedMessage = "",
                    style = targetStyle,
                    isConverting = false,
                    awaitingDictationForBody = true,
                    isPlatformInstalled = isInstalled,
                    capabilityNote = capabilityNote,
                    explicitStyleRequested = explicitStyleRequested
                ),
                autoSendUponSelection = settings.value.autoSendMessagesEnabled
            )
            speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION)
            _lastPipelineLatencyMs.value = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
            val prompt = if (isAmbiguous) {
                "Multiple contacts match $recipientQuery. Pick who to message on ${platform.displayName}."
            } else if (command.language == DetectedLanguage.ENGLISH) {
                "What message should I send to $selectedName on ${platform.displayName}?"
            } else {
                "${platform.displayName} par $selectedName ko kya message bhejna hai?"
            }
            speakShortFeedback(prompt, command.language)
            return
        }

        // Automatic one-shot path: verify app & recipient, skip draft preview/confirm, preserve raw text unless conversion requested
        if (settings.value.autoSendMessagesEnabled) {
            if (!isInstalled) {
                finishExecution(
                    rawText = "${platform.displayName} -> $recipientQuery",
                    command = command,
                    result = ExecutionResult(
                        success = false,
                        title = "${platform.displayName} is not installed",
                        detail = "Install ${platform.displayName} before sending messages there."
                    ),
                    confidence = confidence,
                    sourceLabel = sourceLabel,
                    startedMs = startedMs,
                    spokenText = "${platform.displayName} is not installed on this device."
                )
                return
            }

            if (candidates.isEmpty() && !explicitTarget) {
                val needsContactsPerm = !permissions.value.contactsGranted
                val missingResult = ExecutionResult(
                    success = false,
                    title = "Recipient \"$recipientQuery\" not found",
                    detail = if (needsContactsPerm) {
                        "Grant Contacts permission or save \"$recipientQuery\" as a quick alias in Privacy so Nexus can verify the recipient."
                    } else {
                        "No saved contact or alias matched \"$recipientQuery\". Add the contact first so Nexus never sends to an unverified account."
                    },
                    needsPermission = if (needsContactsPerm) Manifest.permission.READ_CONTACTS else null
                )
                finishExecution(
                    rawText = "${platform.displayName} -> $recipientQuery",
                    command = command,
                    result = missingResult,
                    confidence = confidence,
                    sourceLabel = "Recipient Guard",
                    startedMs = startedMs,
                    spokenText = if (command.language == DetectedLanguage.ENGLISH) {
                        "Could not find contact $recipientQuery. Message was not opened."
                    } else {
                        "$recipientQuery कॉन्टैक्ट नहीं मिला। कोई मैसेज नहीं खोला गया।"
                    }
                )
                return
            }

            if (explicitStyleRequested) {
                speechEngine.updatePhase(VoicePipelinePhase.UNDERSTANDING)
            }
            val finalMessage = resolveMessageBodyForDispatch(
                rawMessage = rawMessage,
                targetStyle = targetStyle,
                explicitStyleRequested = explicitStyleRequested,
                platform = platform,
                recipientName = selectedName
            )

            if (isAmbiguous) {
                _pendingConfirmation.value = PendingConfirmationUi(
                    command = command,
                    summary = "Multiple contacts match \"$recipientQuery\" for ${platform.displayName}. Choose the exact recipient:",
                    language = command.language,
                    candidates = candidates.take(4),
                    messageDraft = PendingMessageDraftMeta(
                        platform = platform,
                        recipientQuery = recipientQuery,
                        selectedContactName = selectedName,
                        phoneOrHandle = selectedHandle,
                        rawMessage = rawMessage,
                        preparedMessage = finalMessage,
                        style = targetStyle,
                        isConverting = false,
                        awaitingDictationForBody = false,
                        isPlatformInstalled = isInstalled,
                        capabilityNote = capabilityNote,
                        explicitStyleRequested = explicitStyleRequested
                    ),
                    autoSendUponSelection = true
                )
                speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION)
                _lastPipelineLatencyMs.value = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
                val disambigPrompt = if (command.language == DetectedLanguage.ENGLISH) {
                    "Multiple contacts match $recipientQuery. Which one should I message?"
                } else {
                    "$recipientQuery नाम से एक से ज़्यादा कॉन्टैक्ट हैं। किसे मैसेज करना है?"
                }
                speakShortFeedback(disambigPrompt, command.language)
                return
            }

            dispatchAutoSocialMessage(
                command = command,
                platform = platform,
                recipientName = selectedName,
                phoneOrHandle = selectedHandle,
                finalMessage = finalMessage,
                style = targetStyle,
                confidence = confidence,
                sourceLabel = "${platform.displayName} Auto-Bridge",
                startedMs = startedMs
            )
            return
        }

        // Manual Draft Preview Mode (when user disables Auto-Send setting)
        val initialLocal = if (explicitStyleRequested) {
            LocalMessageStyleConverter.convertOffline(rawMessage, targetStyle)
        } else {
            rawMessage.trim()
        }
        val shouldUseAi = explicitStyleRequested &&
            (LocalMessageStyleConverter.needsConversion(rawMessage, targetStyle) || targetStyle != MessageOutputStyle.HINGLISH)

        _pendingConfirmation.value = PendingConfirmationUi(
            command = command,
            summary = if (isAmbiguous) {
                "Multiple contacts match \"$recipientQuery\". Choose the recipient before opening ${platform.displayName}."
            } else {
                "Confirm ${platform.displayName} ${targetStyle.label} message for $selectedName:"
            },
            language = command.language,
            candidates = candidates.take(4),
            messageDraft = PendingMessageDraftMeta(
                platform = platform,
                recipientQuery = recipientQuery,
                selectedContactName = selectedName,
                phoneOrHandle = selectedHandle,
                rawMessage = rawMessage,
                preparedMessage = initialLocal,
                style = targetStyle,
                isConverting = shouldUseAi,
                awaitingDictationForBody = false,
                isPlatformInstalled = isInstalled,
                capabilityNote = capabilityNote,
                explicitStyleRequested = explicitStyleRequested
            )
        )
        speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION)

        val finalMessage = if (shouldUseAi) {
            val aiOutcome = withContext(Dispatchers.IO) {
                aiRepository.convertSocialMessage(
                    rawMessage = rawMessage,
                    targetStyle = targetStyle,
                    platformName = platform.displayName,
                    recipientName = selectedName,
                    makeShorter = false
                )
            }
            when (aiOutcome) {
                is AiMessageConversionOutcome.Success -> aiOutcome.convertedMessage
                is AiMessageConversionOutcome.Error -> initialLocal
            }
        } else {
            initialLocal
        }

        val activePending = _pendingConfirmation.value
        val activeDraft = activePending?.messageDraft
        if (activeDraft != null && activeDraft.rawMessage == rawMessage && activeDraft.platform == platform) {
            _pendingConfirmation.value = activePending.copy(
                messageDraft = activeDraft.copy(
                    preparedMessage = finalMessage,
                    isConverting = false
                )
            )
        }
        _lastPipelineLatencyMs.value = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)

        val spokenPrompt = when {
            isAmbiguous -> "Multiple contacts match $recipientQuery. Select who to message on ${platform.displayName}."
            !isInstalled -> "${platform.displayName} is not installed on this device."
            else -> "Prepared ${targetStyle.label} message for $selectedName on ${platform.displayName}. Say Send it or Cancel."
        }
        speakShortFeedback(spokenPrompt, command.language)
    }

    private suspend fun applyDictatedBodyToPendingDraft(rawBody: String, startedMs: Long) {
        val pending = _pendingConfirmation.value ?: return
        val draft = pending.messageDraft ?: return

        if (settings.value.autoSendMessagesEnabled &&
            pending.candidates.size <= 1 &&
            draft.isPlatformInstalled &&
            (draft.phoneOrHandle != null || isExplicitRecipientHandleOrPhone(draft.recipientQuery, draft.platform))
        ) {
            _pendingConfirmation.value = null
            val finalBody = resolveMessageBodyForDispatch(
                rawMessage = rawBody,
                targetStyle = draft.style,
                explicitStyleRequested = draft.explicitStyleRequested,
                platform = draft.platform,
                recipientName = draft.selectedContactName
            )
            dispatchAutoSocialMessage(
                command = pending.command,
                platform = draft.platform,
                recipientName = draft.selectedContactName,
                phoneOrHandle = draft.phoneOrHandle,
                finalMessage = finalBody,
                style = draft.style,
                confidence = 1.0f,
                sourceLabel = "${draft.platform.displayName} Auto-Bridge",
                startedMs = startedMs
            )
            return
        }

        val applyConversion = draft.explicitStyleRequested
        val localConverted = if (applyConversion) {
            LocalMessageStyleConverter.convertOffline(rawBody, draft.style)
        } else {
            rawBody.trim()
        }
        val shouldUseAi = applyConversion &&
            (LocalMessageStyleConverter.needsConversion(rawBody, draft.style) || draft.style != MessageOutputStyle.HINGLISH)

        _pendingConfirmation.value = pending.copy(
            summary = if (pending.candidates.size > 1) {
                "Choose recipient for ${draft.platform.displayName} message:"
            } else {
                "Confirm ${draft.platform.displayName} ${draft.style.label} message for ${draft.selectedContactName}:"
            },
            messageDraft = draft.copy(
                rawMessage = rawBody,
                preparedMessage = localConverted,
                isConverting = shouldUseAi,
                awaitingDictationForBody = false
            )
        )

        val finalBody = if (shouldUseAi) {
            val aiOutcome = withContext(Dispatchers.IO) {
                aiRepository.convertSocialMessage(
                    rawMessage = rawBody,
                    targetStyle = draft.style,
                    platformName = draft.platform.displayName,
                    recipientName = draft.selectedContactName,
                    makeShorter = false
                )
            }
            when (aiOutcome) {
                is AiMessageConversionOutcome.Success -> aiOutcome.convertedMessage
                is AiMessageConversionOutcome.Error -> localConverted
            }
        } else {
            localConverted
        }

        val current = _pendingConfirmation.value
        val currentDraft = current?.messageDraft
        if (currentDraft != null && currentDraft.rawMessage == rawBody) {
            _pendingConfirmation.value = current.copy(
                messageDraft = currentDraft.copy(
                    preparedMessage = finalBody,
                    isConverting = false
                )
            )
        }
        _lastPipelineLatencyMs.value = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
        speakShortFeedback(
            "Prepared for ${draft.selectedContactName}. Say Send it, Make it English, or Cancel.",
            pending.language
        )
    }

    fun changeDraftStyle(newStyle: MessageOutputStyle) {
        val pending = _pendingConfirmation.value ?: return
        val draft = pending.messageDraft ?: return
        if (draft.rawMessage.isBlank()) {
            _pendingConfirmation.value = pending.copy(
                summary = "Switched style to ${newStyle.label}. Say your message for ${draft.selectedContactName}.",
                messageDraft = draft.copy(style = newStyle)
            )
            speakShortFeedback("Style set to ${newStyle.label}. Say your message.", pending.language)
            return
        }
        viewModelScope.launch {
            val localFallback = LocalMessageStyleConverter.convertOffline(draft.rawMessage, newStyle)
            _pendingConfirmation.value = pending.copy(
                summary = "Converting message to ${newStyle.label}...",
                messageDraft = draft.copy(
                    style = newStyle,
                    preparedMessage = localFallback,
                    isConverting = true
                )
            )
            val aiOutcome = withContext(Dispatchers.IO) {
                aiRepository.convertSocialMessage(
                    rawMessage = draft.rawMessage,
                    targetStyle = newStyle,
                    platformName = draft.platform.displayName,
                    recipientName = draft.selectedContactName,
                    makeShorter = false
                )
            }
            val finalMessage = when (aiOutcome) {
                is AiMessageConversionOutcome.Success -> aiOutcome.convertedMessage
                is AiMessageConversionOutcome.Error -> localFallback
            }
            val latest = _pendingConfirmation.value ?: return@launch
            val latestDraft = latest.messageDraft ?: return@launch
            _pendingConfirmation.value = latest.copy(
                summary = "Confirm ${latestDraft.platform.displayName} ${newStyle.label} message for ${latestDraft.selectedContactName}:",
                messageDraft = latestDraft.copy(
                    style = newStyle,
                    preparedMessage = finalMessage,
                    isConverting = false
                )
            )
            speakShortFeedback("Updated in ${newStyle.label}: \"$finalMessage\". Say Send it or Cancel.", latest.language)
        }
    }

    fun shortenDraftMessage() {
        val pending = _pendingConfirmation.value ?: return
        val draft = pending.messageDraft ?: return
        if (draft.preparedMessage.isBlank()) return
        viewModelScope.launch {
            val localShorter = LocalMessageStyleConverter.convertOffline(
                rawMessage = draft.preparedMessage,
                targetStyle = draft.style,
                makeShorter = true
            )
            _pendingConfirmation.value = pending.copy(
                messageDraft = draft.copy(preparedMessage = localShorter, isConverting = true)
            )
            val aiOutcome = withContext(Dispatchers.IO) {
                aiRepository.convertSocialMessage(
                    rawMessage = draft.preparedMessage,
                    targetStyle = draft.style,
                    platformName = draft.platform.displayName,
                    recipientName = draft.selectedContactName,
                    makeShorter = true
                )
            }
            val finalMessage = when (aiOutcome) {
                is AiMessageConversionOutcome.Success -> aiOutcome.convertedMessage
                is AiMessageConversionOutcome.Error -> localShorter
            }
            val latest = _pendingConfirmation.value ?: return@launch
            val latestDraft = latest.messageDraft ?: return@launch
            _pendingConfirmation.value = latest.copy(
                messageDraft = latestDraft.copy(preparedMessage = finalMessage, isConverting = false)
            )
            speakShortFeedback("Shortened: \"$finalMessage\". Say Send it or Cancel.", latest.language)
        }
    }

    fun requestDraftRedictate() {
        val pending = _pendingConfirmation.value ?: return
        val draft = pending.messageDraft ?: return
        _pendingConfirmation.value = pending.copy(
            summary = "Speak or type the new message for ${draft.selectedContactName} on ${draft.platform.displayName}:",
            messageDraft = draft.copy(
                rawMessage = "",
                preparedMessage = "",
                awaitingDictationForBody = true,
                isConverting = false
            )
        )
        speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION)
        speakShortFeedback("Okay, say your new message.", pending.language)
    }

    fun confirmPendingAction() {
        if (isDispatchingPending) return
        val pending = _pendingConfirmation.value ?: return
        val draft = pending.messageDraft
        if (draft != null) {
            if (draft.awaitingDictationForBody || draft.preparedMessage.isBlank()) {
                speakShortFeedback(
                    "Please say your message before opening ${draft.platform.displayName}.",
                    pending.language
                )
                return
            }
            if (pending.candidates.size > 1) {
                speakShortFeedback(
                    "Choose the exact recipient first so Nexus never sends to the wrong contact.",
                    pending.language
                )
                return
            }
        }
        isDispatchingPending = true
        _pendingConfirmation.value = null
        viewModelScope.launch {
            try {
                val started = System.currentTimeMillis()
                val result = when {
                    draft != null -> {
                        val req = SocialMessageDispatchRequest(
                            platform = draft.platform,
                            recipientName = draft.selectedContactName,
                            phoneOrHandle = draft.phoneOrHandle,
                            messageBody = draft.preparedMessage,
                            style = draft.style
                        )
                        deviceController.executeSocialMessageDirect(req, permittedApps.value)
                    }
                    pending.command is NexusCommand.CallContact && pending.candidates.size == 1 -> {
                        val target = pending.candidates.first()
                        deviceController.executeDirectCall(target.first, target.second)
                    }
                    else -> {
                        deviceController.executeCommand(
                            command = pending.command,
                            encryptedAliases = contactAliases.value,
                            permittedPackages = permittedApps.value
                        )
                    }
                }
                val safeDisplayText = if (draft != null) {
                    "${draft.platform.displayName} ${draft.style.label} -> ${draft.selectedContactName}"
                } else {
                    pending.command.rawText
                }
                val spoken = if (draft != null) {
                    buildSocialDispatchSpokenFeedback(draft.platform, draft.selectedContactName, result, pending.language)
                } else {
                    result.title
                }
                finishExecution(
                    rawText = safeDisplayText,
                    command = pending.command,
                    result = result,
                    confidence = 1.0f,
                    sourceLabel = if (draft != null) "${draft.platform.displayName} Bridge" else "Confirmed",
                    startedMs = started,
                    spokenText = spoken
                )
            } finally {
                isDispatchingPending = false
            }
        }
    }

    fun selectAmbiguousContact(name: String, phoneNumber: String) {
        val pending = _pendingConfirmation.value ?: return
        val draft = pending.messageDraft
        if (draft != null) {
            if (pending.autoSendUponSelection &&
                !draft.awaitingDictationForBody &&
                draft.preparedMessage.isNotBlank() &&
                draft.isPlatformInstalled
            ) {
                _pendingConfirmation.value = null
                contextManager.updateContactFocus(name, draft.platform.displayName)
                val started = System.currentTimeMillis()
                viewModelScope.launch {
                    dispatchAutoSocialMessage(
                        command = pending.command,
                        platform = draft.platform,
                        recipientName = name,
                        phoneOrHandle = phoneNumber,
                        finalMessage = draft.preparedMessage,
                        style = draft.style,
                        confidence = 1.0f,
                        sourceLabel = "${draft.platform.displayName} Auto-Bridge",
                        startedMs = started
                    )
                }
                return
            }

            val updatedDraft = draft.copy(
                selectedContactName = name,
                phoneOrHandle = phoneNumber
            )
            _pendingConfirmation.value = pending.copy(
                summary = if (draft.awaitingDictationForBody) {
                    "Recipient set to $name. Say your ${draft.style.label} message for ${draft.platform.displayName}."
                } else {
                    "Recipient set to $name. Confirm to open ${draft.platform.displayName}:"
                },
                candidates = listOf(name to phoneNumber),
                messageDraft = updatedDraft
            )
            contextManager.updateContactFocus(name, draft.platform.displayName)
            refreshContextDashboard()
            val prompt = if (draft.awaitingDictationForBody) {
                "Selected $name. Now say your message."
            } else {
                "Selected $name. Say Send it or Cancel."
            }
            speakShortFeedback(prompt, pending.language)
            return
        }

        _pendingConfirmation.value = null
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            contextManager.updateContactFocus(name)
            when (val pendingCmd = pending.command) {
                is NexusCommand.WhatsAppStatusControl -> {
                    val result = deviceController.whatsappMediaManager.executeStatusAction(
                        action = pendingCmd.action,
                        resolvedContactName = name,
                        emoji = pendingCmd.emoji,
                        permittedPackages = permittedApps.value
                    )
                    finishExecution(
                        rawText = pendingCmd.rawText,
                        command = pendingCmd,
                        result = result,
                        confidence = 1.0f,
                        sourceLabel = "WhatsApp Status",
                        startedMs = started,
                        spokenText = result.title
                    )
                }
                is NexusCommand.WhatsAppMediaCommand -> {
                    val resolvedCmd = pendingCmd.copy(contactQuery = name)
                    handleWhatsAppMediaCommandWithResolvedContact(
                        rawText = resolvedCmd.rawText,
                        command = resolvedCmd,
                        resolvedContact = name to phoneNumber,
                        confidence = 1.0f,
                        sourceLabel = "WhatsApp Media",
                        startedMs = started
                    )
                }
                is NexusCommand.InstagramControl -> {
                    val resolvedTarget = if (phoneNumber.trim().startsWith("@")) phoneNumber.trim() else name
                    val resolvedCmd = pendingCmd.copy(targetQuery = resolvedTarget)
                    val (igResult, igCtx) = deviceController.executeInstagramControl(
                        command = resolvedCmd,
                        encryptedAliases = contactAliases.value,
                        permittedPackages = permittedApps.value
                    )
                    contextManager.updateContactFocus(resolvedTarget, "Instagram")
                    finishExecution(
                        rawText = resolvedCmd.rawText,
                        command = resolvedCmd,
                        result = igResult,
                        confidence = 1.0f,
                        sourceLabel = "Instagram Control",
                        startedMs = started,
                        spokenText = igResult.title,
                        instagramContextOverride = igCtx?.name
                    )
                }
                is NexusCommand.ContextualAction -> {
                    val chatResult = if (pendingCmd.action == ContextualActionType.OPEN_CHAT) {
                        deviceController.openWhatsAppChatDirect(name, phoneNumber)
                    } else {
                        deviceController.executeContextualAction(
                            command = pendingCmd.copy(targetEntity = name),
                            encryptedAliases = contactAliases.value,
                            permittedPackages = permittedApps.value
                        )
                    }
                    contextManager.updateContactFocus(name, pendingCmd.targetApp ?: "WhatsApp")
                    finishExecution(
                        rawText = pendingCmd.rawText,
                        command = pendingCmd.copy(targetEntity = name),
                        result = chatResult,
                        confidence = 1.0f,
                        sourceLabel = "Contextual Chat",
                        startedMs = started,
                        spokenText = chatResult.title
                    )
                }
                else -> {
                    val result = deviceController.executeDirectCall(name, phoneNumber)
                    finishExecution(
                        rawText = "Call $name",
                        command = NexusCommand.CallContact(
                            rawText = pending.command.rawText,
                            strippedText = name.lowercase(),
                            language = pending.language,
                            wakeWordMatched = pending.command.wakeWordMatched,
                            contactQuery = name
                        ),
                        result = result,
                        confidence = 1.0f,
                        sourceLabel = "Selected Contact",
                        startedMs = started,
                        spokenText = result.title
                    )
                }
            }
        }
    }

    fun cancelPendingAction() {
        val pending = _pendingConfirmation.value
        _pendingConfirmation.value = null
        val lang = pending?.language ?: DetectedLanguage.ENGLISH
        val msg = if (lang == DetectedLanguage.ENGLISH) "Cancelled." else "रद्द कर दिया।"
        speechEngine.updatePhase(VoicePipelinePhase.IDLE)
        _lastExecution.value = LastExecutionCard(
            commandText = pending?.command?.rawText ?: "Cancel",
            intentLabel = "Cancelled",
            language = lang,
            wakeWordMatched = false,
            result = ExecutionResult(true, "Action cancelled", "No external call or message was sent."),
            sourceLabel = "Safety Guard"
        )
        speakShortFeedback(msg, lang)
    }

    private fun finishExecution(
        rawText: String,
        command: NexusCommand,
        result: ExecutionResult,
        confidence: Float,
        sourceLabel: String,
        startedMs: Long,
        spokenText: String,
        voiceLockDecision: VoiceLockGateDecision? = _speakerAuth.value.lastGateDecision,
        instagramContextOverride: String? = null
    ) {
        val totalLatency = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
        _lastPipelineLatencyMs.value = totalLatency
        _torchOn.value = deviceController.isTorchOn()

        updateConversationContext(rawText, command, result, confidence, instagramContextOverride)
        processingStatusLabel = if (result.success) "Completed" else result.title
        refreshContextDashboard()

        if (result.ambiguousContacts.isNotEmpty()) {
            _pendingConfirmation.value = PendingConfirmationUi(
                command = command,
                summary = result.detail,
                language = command.language,
                candidates = result.ambiguousContacts
            )
            speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION)
        } else {
            speechEngine.updatePhase(
                if (result.success) VoicePipelinePhase.COMPLETED else VoicePipelinePhase.REJECTED,
                errorMessage = if (result.success) null else result.title
            )
        }

        val redactedAuditCommand = when (command) {
            is NexusCommand.WhatsAppMessage ->
                "${SocialPlatform.fromId(command.platform).displayName} message to ${command.recipientQuery} [${command.targetStyle.label}]"
            is NexusCommand.MessageDraftNeeded ->
                "${SocialPlatform.fromId(command.platform).displayName} draft for ${command.recipientQuery}"
            else -> rawText
        }

        _lastExecution.value = LastExecutionCard(
            commandText = redactedAuditCommand,
            intentLabel = describeCommand(command),
            language = command.language,
            wakeWordMatched = command.wakeWordMatched,
            result = result,
            confidencePercent = (confidence * 100).toInt().coerceIn(0, 100),
            latencyMs = totalLatency,
            sourceLabel = sourceLabel,
            voiceLockDecision = voiceLockDecision
        )

        speakShortFeedback(spokenText, command.language)

        viewModelScope.launch(Dispatchers.IO) {
            repository.logEncryptedAudit(
                commandText = redactedAuditCommand,
                intentSummary = describeCommand(command),
                outcome = result.title,
                ownerVerified = voiceLockDecision?.authorized ?: _speakerAuth.value.isSessionUnlocked
            )
        }
    }

    private fun updateConversationContext(
        rawText: String,
        command: NexusCommand,
        result: ExecutionResult,
        confidence: Float,
        instagramContextOverride: String? = null
    ) {
        val redactedCommandText = when (command) {
            is NexusCommand.WhatsAppMessage -> "${command.platform} message to ${command.recipientQuery}"
            else -> rawText
        }
        when (command) {
            is NexusCommand.CallContact -> contextManager.recordExecution(
                sanitizedCommandText = redactedCommandText,
                intentName = "CALL_CONTACT",
                targetApp = "Phone",
                targetEntity = command.contactQuery,
                screenSection = "Dialer",
                contactName = command.contactQuery,
                activeTaskLabel = "Call ${command.contactQuery}",
                resultTitle = result.title,
                success = result.success,
                confidence = confidence
            )
            is NexusCommand.WhatsAppMessage -> {
                val appLabel = SocialPlatform.fromId(command.platform).displayName
                contextManager.recordExecution(
                    sanitizedCommandText = redactedCommandText,
                    intentName = "SEND_MESSAGE",
                    targetApp = appLabel,
                    targetEntity = command.recipientQuery,
                    screenSection = "Active Chat",
                    contactName = command.recipientQuery,
                    activeTaskLabel = "Messaging ${command.recipientQuery}",
                    resultTitle = result.title,
                    success = result.success,
                    confidence = confidence
                )
            }
            is NexusCommand.MessageDraftNeeded -> {
                val appLabel = SocialPlatform.fromId(command.platform).displayName
                contextManager.recordExecution(
                    sanitizedCommandText = redactedCommandText,
                    intentName = "DRAFT_MESSAGE",
                    targetApp = appLabel,
                    targetEntity = command.recipientQuery,
                    screenSection = "Drafting Message",
                    contactName = command.recipientQuery,
                    activeTaskLabel = "Draft for ${command.recipientQuery}",
                    resultTitle = result.title,
                    success = result.success,
                    confidence = confidence
                )
            }
            is NexusCommand.OpenApp -> {
                val normalizedApp = when (command.appQuery.lowercase().trim()) {
                    "instagram", "insta", "ig" -> "Instagram"
                    "whatsapp", "wa" -> "WhatsApp"
                    "chrome", "google" -> "Browser"
                    "youtube", "yt" -> "YouTube"
                    "telegram", "tg" -> "Telegram"
                    "snapchat", "snap" -> "Snapchat"
                    else -> command.appQuery.replaceFirstChar { it.uppercase() }
                }
                contextManager.recordExecution(
                    sanitizedCommandText = redactedCommandText,
                    intentName = "OPEN_APP",
                    targetApp = normalizedApp,
                    targetEntity = normalizedApp,
                    screenSection = "Home",
                    activeTaskLabel = "$normalizedApp Active",
                    resultTitle = result.title,
                    success = result.success,
                    confidence = confidence
                )
            }
            is NexusCommand.InstagramControl -> {
                val inferredIgCtx = instagramContextOverride ?: when (command.action) {
                    InstagramAction.OPEN_REELS, InstagramAction.NEXT_REEL, InstagramAction.PREVIOUS_REEL,
                    InstagramAction.LIKE_REEL, InstagramAction.UNLIKE_REEL, InstagramAction.SAVE_REEL,
                    InstagramAction.UNSAVE_REEL, InstagramAction.PAUSE_REEL, InstagramAction.RESUME_REEL,
                    InstagramAction.MUTE_AUDIO, InstagramAction.UNMUTE_AUDIO, InstagramAction.READ_REEL_INFO -> "REEL"
                    InstagramAction.NEXT_POST, InstagramAction.PREVIOUS_POST, InstagramAction.LIKE_POST,
                    InstagramAction.UNLIKE_POST, InstagramAction.SAVE_POST, InstagramAction.UNSAVE_POST -> "POST"
                    InstagramAction.OPEN_PROFILE_BY_USERNAME, InstagramAction.OPEN_CREATOR_PROFILE,
                    InstagramAction.OPEN_OWN_PROFILE, InstagramAction.FOLLOW_ACCOUNT,
                    InstagramAction.UNFOLLOW_ACCOUNT, InstagramAction.CHECK_FOLLOW_STATUS -> "PROFILE"
                    InstagramAction.OPEN_SEARCH, InstagramAction.OPEN_EXPLORE,
                    InstagramAction.SEARCH_QUERY, InstagramAction.OPEN_SEARCH_RESULT -> "SEARCH"
                    InstagramAction.OPEN_MESSAGES, InstagramAction.OPEN_DM_CHAT,
                    InstagramAction.SEARCH_DM_CONVERSATIONS, InstagramAction.READ_VISIBLE_DM,
                    InstagramAction.OPEN_CHAT_MEDIA -> "CHAT"
                    InstagramAction.OPEN_SAVED_COLLECTION, InstagramAction.OPEN_SAVED_REELS,
                    InstagramAction.OPEN_SAVED_POSTS, InstagramAction.SEARCH_SAVED_COLLECTION -> "SAVED"
                    InstagramAction.OPEN_ARCHIVE, InstagramAction.OPEN_ARCHIVED_STORIES,
                    InstagramAction.OPEN_ARCHIVED_POSTS, InstagramAction.RESTORE_ARCHIVED_POST -> "ARCHIVE"
                    else -> null
                }
                contextManager.recordExecution(
                    sanitizedCommandText = redactedCommandText,
                    intentName = "INSTAGRAM_CONTROL",
                    targetApp = "Instagram",
                    targetEntity = command.targetQuery ?: inferredIgCtx,
                    screenSection = inferredIgCtx?.lowercase()?.replaceFirstChar { it.uppercase() } ?: "Instagram",
                    instagramContext = inferredIgCtx,
                    contactName = command.targetQuery?.takeIf { it.isNotBlank() },
                    activeTaskLabel = "Instagram • ${command.action.label}",
                    resultTitle = result.title,
                    success = result.success,
                    confidence = confidence,
                    actionType = command.action.name
                )
            }
            is NexusCommand.WhatsAppStatusControl -> contextManager.recordExecution(
                sanitizedCommandText = redactedCommandText,
                intentName = "WHATSAPP_STATUS",
                targetApp = "WhatsApp",
                targetEntity = command.contactQuery ?: "Status",
                screenSection = "Status / Updates",
                contactName = command.contactQuery,
                activeTaskLabel = "WhatsApp Status",
                resultTitle = result.title,
                success = result.success,
                confidence = confidence,
                actionType = command.action.name
            )
            is NexusCommand.WhatsAppMediaCommand -> contextManager.recordExecution(
                sanitizedCommandText = redactedCommandText,
                intentName = "WHATSAPP_MEDIA",
                targetApp = "WhatsApp",
                targetEntity = command.contactQuery ?: "Media",
                screenSection = "Media",
                contactName = command.contactQuery,
                activeTaskLabel = "WhatsApp Media",
                resultTitle = result.title,
                success = result.success,
                confidence = confidence,
                actionType = command.action.name
            )
            is NexusCommand.GoogleSearch -> contextManager.recordExecution(
                sanitizedCommandText = redactedCommandText,
                intentName = "GOOGLE_SEARCH",
                targetApp = "Browser",
                targetEntity = command.query,
                screenSection = "Web Search",
                searchQuery = command.query,
                activeTaskLabel = "Search: ${command.query.take(28)}",
                resultTitle = result.title,
                success = result.success,
                confidence = confidence
            )
            is NexusCommand.YouTubeSearch -> contextManager.recordExecution(
                sanitizedCommandText = redactedCommandText,
                intentName = "YOUTUBE_SEARCH",
                targetApp = "YouTube",
                targetEntity = command.query,
                screenSection = "YouTube Search",
                searchQuery = command.query,
                activeTaskLabel = "YouTube: ${command.query.take(28)}",
                resultTitle = result.title,
                success = result.success,
                confidence = confidence
            )
            is NexusCommand.SystemControl -> {
                val isSettingsSection = command.target in setOf(
                    SystemControlTarget.BLUETOOTH,
                    SystemControlTarget.WIFI,
                    SystemControlTarget.MOBILE_DATA,
                    SystemControlTarget.BRIGHTNESS,
                    SystemControlTarget.SETTINGS
                )
                contextManager.recordExecution(
                    sanitizedCommandText = redactedCommandText,
                    intentName = "SYSTEM_CONTROL",
                    targetApp = if (isSettingsSection) "Settings" else "System",
                    targetEntity = command.target.displayName,
                    screenSection = command.target.displayName,
                    activeTaskLabel = command.target.displayName,
                    resultTitle = result.title,
                    success = result.success,
                    confidence = confidence,
                    actionType = command.target.name
                )
            }
            is NexusCommand.ContextualAction -> contextManager.recordExecution(
                sanitizedCommandText = redactedCommandText,
                intentName = "CONTEXTUAL_ACTION",
                targetApp = command.targetApp,
                targetEntity = command.targetEntity,
                contactName = if (command.action == ContextualActionType.OPEN_CHAT) command.targetEntity else null,
                searchQuery = if (command.targetApp.equals("Browser", ignoreCase = true)) command.inputText else null,
                activeTaskLabel = command.action.label,
                resultTitle = result.title,
                success = result.success,
                confidence = confidence,
                actionType = command.action.name
            )
            else -> contextManager.recordExecution(
                sanitizedCommandText = redactedCommandText,
                intentName = describeCommand(command),
                targetApp = null,
                targetEntity = null,
                activeTaskLabel = result.title,
                resultTitle = result.title,
                success = result.success,
                confidence = confidence
            )
        }
    }

    private fun buildConciseFeedback(command: NexusCommand, result: ExecutionResult): String {
        if (!result.success) return result.title
        return when (command) {
            is NexusCommand.ConversationalReply -> command.message
            is NexusCommand.ClarificationNeeded -> command.prompt
            is NexusCommand.AgentWake -> "${command.agentName} ready."
            else -> result.title
        }
    }

    private fun speakShortFeedback(text: String, language: DetectedLanguage) {
        if (text.isBlank()) return
        voiceOutput.speakConcise(text, language)
    }

    private fun mapAiInterpretationToCommand(
        raw: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean,
        ai: com.example.ai.AiIntentInterpretation
    ): NexusCommand {
        val target = ai.target.orEmpty().trim()
        return when (ai.intent) {
            "CALL_CONTACT" -> if (target.isNotEmpty()) {
                NexusCommand.CallContact(raw, target, lang, wakeMatched, target)
            } else {
                NexusCommand.ClarificationNeeded(raw, raw, lang, wakeMatched, ai.spokenReply)
            }
            "SEND_MESSAGE" -> when {
                target.isNotEmpty() && !ai.messageBody.isNullOrBlank() -> NexusCommand.WhatsAppMessage(
                    rawText = raw,
                    strippedText = raw,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    recipientQuery = target,
                    messageBody = ai.messageBody,
                    platform = ai.platform?.lowercase() ?: "whatsapp"
                )
                target.isNotEmpty() -> NexusCommand.MessageDraftNeeded(
                    rawText = raw,
                    strippedText = raw,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    recipientQuery = target,
                    platform = ai.platform?.lowercase() ?: "whatsapp"
                )
                else -> NexusCommand.ClarificationNeeded(raw, raw, lang, wakeMatched, ai.spokenReply)
            }
            "GOOGLE_SEARCH" -> NexusCommand.GoogleSearch(raw, target, lang, wakeMatched, target.ifEmpty { raw })
            "YOUTUBE_SEARCH" -> NexusCommand.YouTubeSearch(raw, target, lang, wakeMatched, target.ifEmpty { raw })
            "OPEN_APP" -> NexusCommand.OpenApp(raw, target, lang, wakeMatched, target.ifEmpty { raw })
            "NAVIGATE_MAPS" -> NexusCommand.NavigateMaps(raw, target, lang, wakeMatched, target.ifEmpty { raw })
            "OPEN_CAMERA" -> NexusCommand.OpenCamera(raw, raw, lang, wakeMatched, frontFacing = ai.platform == "selfie")
            "MEDIA_ACTION" -> NexusCommand.MediaAction(
                raw, raw, lang, wakeMatched,
                action = ai.platform?.uppercase() ?: "PLAY_PAUSE"
            )
            "SYSTEM_CONTROL" -> {
                val p = ai.platform?.lowercase().orEmpty()
                val sysTarget = when {
                    p == "flashlight" -> SystemControlTarget.FLASHLIGHT
                    p == "wifi" -> SystemControlTarget.WIFI
                    p == "mobile_data" -> SystemControlTarget.MOBILE_DATA
                    p == "bluetooth" -> SystemControlTarget.BLUETOOTH
                    p == "volume_up" -> SystemControlTarget.VOLUME_UP
                    p == "volume_down" -> SystemControlTarget.VOLUME_DOWN
                    p.startsWith("brightness") -> SystemControlTarget.BRIGHTNESS
                    p == "mute" -> SystemControlTarget.MUTE
                    p == "unmute" -> SystemControlTarget.UNMUTE
                    else -> SystemControlTarget.SETTINGS
                }
                val state = when {
                    p.endsWith("_up") || ai.action.equals("ON", ignoreCase = true) -> DesiredToggleState.ON
                    p.endsWith("_down") || ai.action.equals("OFF", ignoreCase = true) -> DesiredToggleState.OFF
                    else -> DesiredToggleState.TOGGLE
                }
                NexusCommand.SystemControl(raw, raw, lang, wakeMatched, sysTarget, state)
            }
            "CONTEXTUAL_ACTION" -> {
                val ctxAct = ContextualActionType.entries.firstOrNull {
                    it.name.equals(ai.action?.trim(), ignoreCase = true)
                } ?: ContextualActionType.REPEAT_LAST_TASK
                NexusCommand.ContextualAction(
                    rawText = raw,
                    strippedText = raw,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    action = ctxAct,
                    targetApp = ai.platform?.takeIf { it.isNotBlank() },
                    targetEntity = target.takeIf { it.isNotBlank() },
                    inputText = ai.messageBody?.takeIf { it.isNotBlank() }
                )
            }
            "SET_ALARM_TIMER" -> {
                val spec = ai.messageBody.orEmpty()
                if (ai.platform == "timer" || spec.endsWith("s")) {
                    val secs = spec.filter { it.isDigit() }.toIntOrNull() ?: 60
                    NexusCommand.SetAlarmOrTimer(raw, raw, lang, wakeMatched, true, null, null, secs, "Nexus Timer")
                } else {
                    val parts = spec.split(":")
                    val hr = parts.getOrNull(0)?.toIntOrNull() ?: 7
                    val mn = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    NexusCommand.SetAlarmOrTimer(raw, raw, lang, wakeMatched, false, hr, mn, null, "Nexus Alarm")
                }
            }
            "WHATSAPP_STATUS" -> {
                val statusAction = when (ai.platform?.lowercase()) {
                    "status_contact" -> WhatsAppStatusAction.OPEN_CONTACT_STATUS
                    "status_like" -> WhatsAppStatusAction.LIKE_STATUS
                    "status_react" -> WhatsAppStatusAction.REACT_STATUS
                    "status_next" -> WhatsAppStatusAction.NEXT_STATUS
                    "status_previous" -> WhatsAppStatusAction.PREVIOUS_STATUS
                    else -> WhatsAppStatusAction.OPEN_UPDATES
                }
                NexusCommand.WhatsAppStatusControl(
                    rawText = raw,
                    strippedText = raw,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    action = statusAction,
                    contactQuery = target.ifBlank { null },
                    emoji = ai.messageBody?.takeIf { it.isNotBlank() }
                )
            }
            "WHATSAPP_MEDIA" -> {
                val p = ai.platform?.lowercase().orEmpty()
                val mediaAction = when (p) {
                    "media_save_gallery" -> WhatsAppMediaAction.DOWNLOAD_TO_GALLERY
                    "media_open_gallery" -> WhatsAppMediaAction.OPEN_IN_GALLERY
                    "media_chat" -> WhatsAppMediaAction.OPEN_CHAT_MEDIA
                    "media_share_whatsapp" -> WhatsAppMediaAction.SHARE_VIA_WHATSAPP
                    else -> WhatsAppMediaAction.FIND_AND_OPEN
                }
                val mediaType = if (p.contains("video")) WhatsAppMediaType.VIDEO else WhatsAppMediaType.PHOTO
                NexusCommand.WhatsAppMediaCommand(
                    rawText = raw,
                    strippedText = raw,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    action = mediaAction,
                    mediaType = mediaType,
                    contactQuery = target.ifBlank { null },
                    dateHint = ai.messageBody?.takeIf { it.isNotBlank() }
                )
            }
            "INSTAGRAM_CONTROL" -> {
                val actionKey = ai.platform?.trim().orEmpty()
                val igAction = InstagramAction.entries.firstOrNull {
                    it.name.equals(actionKey, ignoreCase = true)
                } ?: InstagramAction.OPEN_HOME
                NexusCommand.InstagramControl(
                    rawText = raw,
                    strippedText = raw,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    action = igAction,
                    targetQuery = target.ifBlank { null },
                    useCurrentContext = target.isBlank()
                )
            }
            "BLOCKED" -> NexusCommand.LegalBlocked(raw, raw, lang, wakeMatched, ai.spokenReply)
            "CONVERSATIONAL_REPLY" -> NexusCommand.ConversationalReply(raw, raw, lang, wakeMatched, ai.spokenReply)
            else -> NexusCommand.ClarificationNeeded(raw, raw, lang, wakeMatched, ai.spokenReply)
        }
    }

    private suspend fun handleWhatsAppMediaCommand(
        rawText: String,
        command: NexusCommand.WhatsAppMediaCommand,
        confidence: Float,
        sourceLabel: String,
        startedMs: Long
    ) {
        val contactQuery = command.contactQuery?.takeIf { it.isNotBlank() }
        var resolvedContact: Pair<String, String>? = null

        if (contactQuery != null) {
            val candidates = deviceController.findContactCandidates(contactQuery, contactAliases.value)
            if (candidates.isEmpty()) {
                val hasContactsPerm = deviceController.hasPermission(Manifest.permission.READ_CONTACTS)
                val res = ExecutionResult(
                    success = false,
                    title = "Contact \"$contactQuery\" not found",
                    detail = if (hasContactsPerm) {
                        "No saved contact matched \"$contactQuery\". Add the contact first so Nexus does not select an unrelated file."
                    } else {
                        "Grant Contacts permission so Nexus can look up \"$contactQuery\" safely."
                    },
                    needsPermission = if (hasContactsPerm) null else Manifest.permission.READ_CONTACTS
                )
                finishExecution(rawText, command, res, confidence, "Contact Guard", startedMs, res.title)
                return
            }
            if (candidates.size > 1) {
                _pendingConfirmation.value = PendingConfirmationUi(
                    command = command,
                    summary = "Multiple contacts match \"$contactQuery\". Choose who you meant:",
                    language = command.language,
                    candidates = candidates.take(4)
                )
                speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION)
                val prompt = if (command.language == DetectedLanguage.ENGLISH) {
                    "Multiple contacts match $contactQuery. Select which contact."
                } else {
                    "$contactQuery नाम से एक से ज़्यादा कॉन्टैक्ट हैं। सही कॉन्टैक्ट चुनें।"
                }
                speakShortFeedback(prompt, command.language)
                return
            }
            resolvedContact = candidates.first()
        }

        handleWhatsAppMediaCommandWithResolvedContact(
            rawText = rawText,
            command = command,
            resolvedContact = resolvedContact,
            confidence = confidence,
            sourceLabel = sourceLabel,
            startedMs = startedMs
        )
    }

    private suspend fun handleWhatsAppMediaCommandWithResolvedContact(
        rawText: String,
        command: NexusCommand.WhatsAppMediaCommand,
        resolvedContact: Pair<String, String>?,
        confidence: Float,
        sourceLabel: String,
        startedMs: Long
    ) {
        val manager = deviceController.whatsappMediaManager
        val folderLinked = manager.hasValidLinkedMediaFolder(settings.value.whatsappMediaFolderUri)
        val currentMedia = _whatsappMediaState.value.activeItem

        when (command.action) {
            WhatsAppMediaAction.OPEN_CHAT_MEDIA -> {
                if (resolvedContact != null) {
                    val res = manager.openWhatsAppChatMedia(resolvedContact.first, resolvedContact.second, permittedApps.value)
                    _whatsappMediaState.value = _whatsappMediaState.value.copy(
                        suggestedChatContact = resolvedContact,
                        folderLinked = folderLinked
                    )
                    finishExecution(rawText, command, res, confidence, sourceLabel, startedMs, res.title)
                } else {
                    val permErr = manager.checkWhatsAppPermission(permittedApps.value)
                    val res = permErr ?: ExecutionResult(
                        success = false,
                        title = "Contact name needed for chat media",
                        detail = "Specify which contact's WhatsApp chat media to open (e.g. \"Papa ki WhatsApp chat media kholo\")."
                    )
                    finishExecution(rawText, command, res, confidence, sourceLabel, startedMs, res.title)
                }
            }

            WhatsAppMediaAction.OPEN_IN_GALLERY -> {
                if (currentMedia != null && currentMedia.sourceLabel == "Saved Gallery" &&
                    (command.mediaType == WhatsAppMediaType.ANY || currentMedia.mediaType == command.mediaType)
                ) {
                    val res = manager.openMediaInGallery(currentMedia)
                    finishExecution(rawText, command, res, confidence, "Gallery Viewer", startedMs, res.title)
                    return
                }
                _whatsappMediaState.value = _whatsappMediaState.value.copy(isWorking = true, folderLinked = folderLinked)
                val savedItems = manager.queryNexusSavedGalleryItems(command.mediaType)
                when {
                    savedItems.size == 1 -> {
                        val only = savedItems.first()
                        val thumb = manager.loadThumbnail(only.uriString)
                        _whatsappMediaState.value = ActiveWhatsAppMediaUi(
                            activeItem = only,
                            activeThumbnail = thumb,
                            folderLinked = folderLinked,
                            title = "Saved Gallery ${only.mediaType.label}",
                            subtitle = only.displayName
                        )
                        val res = manager.openMediaInGallery(only)
                        finishExecution(rawText, command, res, confidence, "Gallery Viewer", startedMs, res.title)
                    }
                    savedItems.size > 1 -> {
                        _whatsappMediaState.value = ActiveWhatsAppMediaUi(
                            candidateMatches = savedItems,
                            folderLinked = folderLinked,
                            title = "Saved WhatsApp ${command.mediaType.label}s (${savedItems.size})",
                            subtitle = "Multiple saved files match — tap which one to open in Gallery.",
                            isWorking = false
                        )
                        loadThumbnailsForCandidatesAsync(savedItems)
                        val res = ExecutionResult(
                            success = true,
                            title = "Found ${savedItems.size} saved ${command.mediaType.label.lowercase()}s",
                            detail = "Choose the exact file below to open in your Gallery viewer."
                        )
                        finishExecution(rawText, command, res, confidence, "Gallery Search", startedMs, res.title)
                    }
                    else -> {
                        _whatsappMediaState.value = _whatsappMediaState.value.copy(isWorking = false)
                        val res = manager.openSystemGalleryApp()
                        finishExecution(
                            rawText,
                            command,
                            res.copy(detail = "No WhatsApp media saved by Nexus yet — opened your Gallery app."),
                            confidence,
                            "Gallery App",
                            startedMs,
                            res.title
                        )
                    }
                }
            }

            WhatsAppMediaAction.DOWNLOAD_TO_GALLERY -> {
                if (command.useCurrentContext || (resolvedContact == null && currentMedia != null && command.dateHint == null)) {
                    if (currentMedia != null) {
                        saveMediaCandidateToGalleryInternal(rawText, command, currentMedia, confidence, startedMs)
                        return
                    }
                    _whatsappMediaState.value = _whatsappMediaState.value.copy(
                        pendingPostPickAction = WhatsAppMediaAction.DOWNLOAD_TO_GALLERY,
                        folderLinked = folderLinked,
                        title = "Select ${command.mediaType.label} to save",
                        subtitle = "Pick a photo or video to verify & save into Gallery."
                    )
                    _photoPickerEvents.tryEmit(command.mediaType)
                    val res = ExecutionResult(
                        success = true,
                        title = "Select photo/video to save",
                        detail = "Choose the media in Photo Picker and Nexus will verify & save it to Gallery."
                    )
                    finishExecution(rawText, command, res, confidence, "Photo Picker", startedMs, res.title)
                    return
                }

                // Contact or date search requested for Download
                searchAndPresentWhatsAppMedia(
                    rawText = rawText,
                    command = command,
                    resolvedContact = resolvedContact,
                    postPickAction = WhatsAppMediaAction.DOWNLOAD_TO_GALLERY,
                    confidence = confidence,
                    sourceLabel = sourceLabel,
                    startedMs = startedMs
                )
            }

            WhatsAppMediaAction.SHARE_VIA_WHATSAPP -> {
                manager.checkWhatsAppPermission(permittedApps.value)?.let { blocked ->
                    finishExecution(rawText, command, blocked, confidence, "App Gate", startedMs, blocked.title)
                    return
                }
                if (currentMedia != null) {
                    val res = manager.shareMediaViaWhatsApp(currentMedia, resolvedContact?.first, permittedApps.value)
                    finishExecution(rawText, command, res, confidence, "WhatsApp Share", startedMs, res.title)
                } else {
                    _whatsappMediaState.value = _whatsappMediaState.value.copy(
                        pendingPostPickAction = WhatsAppMediaAction.SHARE_VIA_WHATSAPP,
                        pendingShareTargetName = resolvedContact?.first,
                        folderLinked = folderLinked,
                        title = "Select ${command.mediaType.label} to share on WhatsApp",
                        subtitle = resolvedContact?.first?.let { "Recipient: $it" } ?: "Pick a photo or video to share."
                    )
                    _photoPickerEvents.tryEmit(command.mediaType)
                    val res = ExecutionResult(
                        success = true,
                        title = "Select photo/video to share",
                        detail = "Pick a photo or video and Nexus will open WhatsApp share for you."
                    )
                    finishExecution(rawText, command, res, confidence, "Photo Picker", startedMs, res.title)
                }
            }

            WhatsAppMediaAction.FIND_AND_OPEN -> {
                searchAndPresentWhatsAppMedia(
                    rawText = rawText,
                    command = command,
                    resolvedContact = resolvedContact,
                    postPickAction = WhatsAppMediaAction.FIND_AND_OPEN,
                    confidence = confidence,
                    sourceLabel = sourceLabel,
                    startedMs = startedMs
                )
            }
        }
    }

    private suspend fun searchAndPresentWhatsAppMedia(
        rawText: String,
        command: NexusCommand.WhatsAppMediaCommand,
        resolvedContact: Pair<String, String>?,
        postPickAction: WhatsAppMediaAction,
        confidence: Float,
        sourceLabel: String,
        startedMs: Long
    ) {
        val manager = deviceController.whatsappMediaManager
        val folderUri = settings.value.whatsappMediaFolderUri
        val folderLinked = manager.hasValidLinkedMediaFolder(folderUri)

        if (!folderLinked) {
            _whatsappMediaState.value = ActiveWhatsAppMediaUi(
                activeItem = _whatsappMediaState.value.activeItem,
                activeThumbnail = _whatsappMediaState.value.activeThumbnail,
                folderLinked = false,
                suggestedChatContact = resolvedContact,
                pendingPostPickAction = postPickAction,
                title = resolvedContact?.let { "${it.first}'s ${command.mediaType.label}" } ?: "WhatsApp ${command.mediaType.label}",
                subtitle = if (resolvedContact != null) {
                    "Android blocks apps from reading WhatsApp's encrypted chat database directly. Open ${resolvedContact.first}'s WhatsApp chat media, or link your WhatsApp Media folder / pick via Photo Picker."
                } else {
                    "Link your WhatsApp Media folder once or use the zero-permission Photo Picker."
                }
            )
            val res = ExecutionResult(
                success = true,
                title = if (resolvedContact != null) {
                    "Ready to view ${resolvedContact.first}'s WhatsApp media"
                } else {
                    "Pick photo/video or link WhatsApp folder"
                },
                detail = if (resolvedContact != null) {
                    "WhatsApp encrypts chat sender metadata. Tap \"Open ${resolvedContact.first}'s Chat Media\" below or pick from your WhatsApp Media folder."
                } else {
                    "Tap Pick Photo/Video or Link WhatsApp Media Folder below without broad storage permissions."
                }
            )
            finishExecution(rawText, command, res, confidence, sourceLabel, startedMs, res.title)
            return
        }

        _whatsappMediaState.value = _whatsappMediaState.value.copy(isWorking = true, folderLinked = true)
        val searchOutcome = manager.searchLinkedFolderMedia(
            folderUriString = folderUri,
            mediaType = command.mediaType,
            dateHint = command.dateHint,
            relativeDateDays = command.relativeDateDays
        )

        if (searchOutcome.items.isEmpty()) {
            _whatsappMediaState.value = ActiveWhatsAppMediaUi(
                candidateMatches = emptyList(),
                folderLinked = true,
                suggestedChatContact = resolvedContact,
                pendingPostPickAction = postPickAction,
                title = "No matching ${command.mediaType.label.lowercase()} found",
                subtitle = "No files matched ${searchOutcome.filterSummary} in the linked folder.",
                isWorking = false
            )
            val res = ExecutionResult(
                success = false,
                title = "No matching ${command.mediaType.label.lowercase()} found",
                detail = if (resolvedContact != null) {
                    "No files matched ${searchOutcome.filterSummary}. Try opening ${resolvedContact.first}'s WhatsApp Chat Media instead."
                } else {
                    "No files matched ${searchOutcome.filterSummary} in your linked folder."
                }
            )
            finishExecution(rawText, command, res, confidence, "WhatsApp Media", startedMs, res.title)
            return
        }

        // Strict truthfulness rule: never auto-claim a folder image belongs to a specific sender (WhatsApp encrypts sender map),
        // and if >1 match exists for any query, ask user to pick instead of guessing.
        if (resolvedContact == null && searchOutcome.items.size == 1) {
            val match = searchOutcome.items.first()
            if (postPickAction == WhatsAppMediaAction.DOWNLOAD_TO_GALLERY) {
                saveMediaCandidateToGalleryInternal(rawText, command, match, confidence, startedMs)
            } else {
                val thumb = manager.loadThumbnail(match.uriString)
                _whatsappMediaState.value = ActiveWhatsAppMediaUi(
                    activeItem = match,
                    activeThumbnail = thumb,
                    folderLinked = true,
                    title = "Found ${match.mediaType.label}",
                    subtitle = match.displayName,
                    isWorking = false
                )
                val openRes = manager.openMediaInGallery(match)
                finishExecution(rawText, command, openRes, confidence, "WhatsApp Media", startedMs, openRes.title)
            }
            return
        }

        val contactBanner = resolvedContact?.let { (name, _) ->
            "WhatsApp does not tag local filenames with sender names. Pick from recent files (${searchOutcome.filterSummary}) OR open $name's WhatsApp Chat Media directly:"
        } ?: "Multiple ${command.mediaType.label.lowercase()}s matched (${searchOutcome.filterSummary}) — select which one:"

        _whatsappMediaState.value = ActiveWhatsAppMediaUi(
            activeItem = _whatsappMediaState.value.activeItem,
            activeThumbnail = _whatsappMediaState.value.activeThumbnail,
            candidateMatches = searchOutcome.items,
            folderLinked = true,
            suggestedChatContact = resolvedContact,
            pendingPostPickAction = postPickAction,
            title = if (resolvedContact != null) {
                "Verify ${resolvedContact.first}'s ${command.mediaType.label}"
            } else {
                "Multiple ${command.mediaType.label}s Matched (${searchOutcome.items.size})"
            },
            subtitle = contactBanner,
            isWorking = false
        )
        loadThumbnailsForCandidatesAsync(searchOutcome.items)

        val res = ExecutionResult(
            success = true,
            title = if (resolvedContact != null) {
                "Choose ${resolvedContact.first}'s ${command.mediaType.label.lowercase()} or open chat"
            } else {
                "Found ${searchOutcome.items.size} matching ${command.mediaType.label.lowercase()}s"
            },
            detail = contactBanner
        )
        val spoken = if (resolvedContact != null) {
            if (command.language == DetectedLanguage.ENGLISH) {
                "Found recent WhatsApp files. Confirm which photo is ${resolvedContact.first}'s or open ${resolvedContact.first}'s chat."
            } else {
                "WhatsApp media mili hai. Confirm karein kaunsi file ${resolvedContact.first} ki hai, ya chat kholein."
            }
        } else {
            "Found ${searchOutcome.items.size} matches. Select which one."
        }
        finishExecution(rawText, command, res, confidence, "WhatsApp Media", startedMs, spoken)
    }

    private suspend fun saveMediaCandidateToGalleryInternal(
        rawText: String,
        command: NexusCommand,
        candidate: WhatsAppMediaCandidate,
        confidence: Float,
        startedMs: Long
    ) {
        val dedupKey = "save|${candidate.uriString}"
        val now = System.currentTimeMillis()
        if (isHandlingMediaAction || (lastMediaActionKey == dedupKey && (now - lastMediaActionTimeMs) < 3_000L)) {
            return
        }
        isHandlingMediaAction = true
        lastMediaActionKey = dedupKey
        lastMediaActionTimeMs = now
        try {
            _whatsappMediaState.value = _whatsappMediaState.value.copy(isWorking = true)
            val outcome = deviceController.whatsappMediaManager.saveMediaToGallery(candidate)
            val updatedCandidate = outcome.savedCandidate ?: candidate
            val thumb = deviceController.whatsappMediaManager.loadThumbnail(updatedCandidate.uriString)
            _whatsappMediaState.value = _whatsappMediaState.value.copy(
                activeItem = updatedCandidate,
                activeThumbnail = thumb,
                isWorking = false,
                title = outcome.title,
                subtitle = outcome.detail,
                pendingPostPickAction = null
            )
            val res = ExecutionResult(outcome.success, outcome.title, outcome.detail)
            finishExecution(rawText, command, res, confidence, "MediaStore Gallery", startedMs, outcome.title)
        } finally {
            isHandlingMediaAction = false
        }
    }

    private fun loadThumbnailsForCandidatesAsync(items: List<WhatsAppMediaCandidate>) {
        viewModelScope.launch {
            val thumbs = mutableMapOf<String, ImageBitmap>()
            items.take(10).forEach { item ->
                deviceController.whatsappMediaManager.loadThumbnail(item.uriString, maxSizePx = 180)?.let { bmp ->
                    thumbs[item.uriString] = bmp
                }
            }
            if (thumbs.isNotEmpty()) {
                _whatsappMediaState.value = _whatsappMediaState.value.copy(
                    matchThumbnails = _whatsappMediaState.value.matchThumbnails + thumbs
                )
            }
        }
    }

    fun requestMediaPicker(mediaType: WhatsAppMediaType = WhatsAppMediaType.ANY) {
        _whatsappMediaState.value = _whatsappMediaState.value.copy(
            pendingPostPickAction = null,
            pendingShareTargetName = null
        )
        _photoPickerEvents.tryEmit(mediaType)
    }

    fun requestWhatsAppFolderLink() {
        _folderPickerEvents.tryEmit(Unit)
    }

    fun onWhatsAppFolderLinked(uri: Uri?) {
        if (uri == null) return
        viewModelScope.launch {
            repository.updateWhatsappMediaFolderUri(uri.toString())
            val items = deviceController.whatsappMediaManager.searchLinkedFolderMedia(
                folderUriString = uri.toString(),
                mediaType = WhatsAppMediaType.ANY,
                dateHint = null,
                relativeDateDays = null
            )
            _whatsappMediaState.value = _whatsappMediaState.value.copy(
                folderLinked = true,
                candidateMatches = items.items,
                title = "WhatsApp Media Folder Linked",
                subtitle = "Indexed ${items.items.size} recent photos/videos."
            )
            if (items.items.isNotEmpty()) {
                loadThumbnailsForCandidatesAsync(items.items)
            }
            speakShortFeedback("WhatsApp media folder linked.", DetectedLanguage.ENGLISH)
        }
    }

    fun onMediaPickedFromPicker(uri: Uri?) {
        if (uri == null) {
            _whatsappMediaState.value = _whatsappMediaState.value.copy(
                pendingPostPickAction = null,
                pendingShareTargetName = null
            )
            return
        }
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            val candidate = deviceController.whatsappMediaManager.inspectPickedUri(uri) ?: return@launch
            val thumb = deviceController.whatsappMediaManager.loadThumbnail(candidate.uriString)
            val postAction = _whatsappMediaState.value.pendingPostPickAction
            val targetName = _whatsappMediaState.value.pendingShareTargetName

            _whatsappMediaState.value = _whatsappMediaState.value.copy(
                activeItem = candidate,
                activeThumbnail = thumb,
                candidateMatches = emptyList(),
                pendingPostPickAction = null,
                pendingShareTargetName = null,
                title = "Selected ${candidate.mediaType.label}",
                subtitle = candidate.displayName
            )

            when (postAction) {
                WhatsAppMediaAction.DOWNLOAD_TO_GALLERY -> {
                    val dummyCmd = NexusCommand.WhatsAppMediaCommand(
                        rawText = "Save selected media to gallery",
                        strippedText = "save media",
                        language = DetectedLanguage.ENGLISH,
                        wakeWordMatched = false,
                        action = WhatsAppMediaAction.DOWNLOAD_TO_GALLERY,
                        mediaType = candidate.mediaType
                    )
                    saveMediaCandidateToGalleryInternal("Save to Gallery", dummyCmd, candidate, 1.0f, started)
                }
                WhatsAppMediaAction.SHARE_VIA_WHATSAPP -> {
                    val res = deviceController.whatsappMediaManager.shareMediaViaWhatsApp(
                        candidate = candidate,
                        targetContactName = targetName,
                        permittedPackages = permittedApps.value
                    )
                    _lastExecution.value = LastExecutionCard(
                        commandText = "Share ${candidate.displayName} on WhatsApp",
                        intentLabel = "WhatsApp • Share Media",
                        language = DetectedLanguage.ENGLISH,
                        wakeWordMatched = false,
                        result = res,
                        sourceLabel = "WhatsApp Share"
                    )
                    speakShortFeedback(res.title, DetectedLanguage.ENGLISH)
                }
                else -> {}
            }
        }
    }

    fun selectMediaCandidate(candidate: WhatsAppMediaCandidate) {
        val now = System.currentTimeMillis()
        if (isHandlingMediaAction || (lastMediaActionKey == "select|${candidate.uriString}" && (now - lastMediaActionTimeMs) < 500L)) {
            return
        }
        lastMediaActionKey = "select|${candidate.uriString}"
        lastMediaActionTimeMs = now

        viewModelScope.launch {
            val started = System.currentTimeMillis()
            val thumb = _whatsappMediaState.value.matchThumbnails[candidate.uriString]
                ?: deviceController.whatsappMediaManager.loadThumbnail(candidate.uriString)
            val postAction = _whatsappMediaState.value.pendingPostPickAction

            _whatsappMediaState.value = _whatsappMediaState.value.copy(
                activeItem = candidate,
                activeThumbnail = thumb,
                pendingPostPickAction = null,
                title = candidate.displayName,
                subtitle = candidate.sourceLabel
            )

            if (postAction == WhatsAppMediaAction.DOWNLOAD_TO_GALLERY) {
                val cmd = NexusCommand.WhatsAppMediaCommand(
                    rawText = "Download ${candidate.displayName}",
                    strippedText = "download media",
                    language = DetectedLanguage.ENGLISH,
                    wakeWordMatched = false,
                    action = WhatsAppMediaAction.DOWNLOAD_TO_GALLERY,
                    mediaType = candidate.mediaType
                )
                saveMediaCandidateToGalleryInternal("Save ${candidate.displayName}", cmd, candidate, 1.0f, started)
            } else {
                val res = deviceController.whatsappMediaManager.openMediaInGallery(candidate)
                _lastExecution.value = LastExecutionCard(
                    commandText = "Open ${candidate.displayName}",
                    intentLabel = "WhatsApp • Open ${candidate.mediaType.label}",
                    language = DetectedLanguage.ENGLISH,
                    wakeWordMatched = false,
                    result = res,
                    sourceLabel = "Media Selector"
                )
            }
        }
    }

    fun saveActiveMediaToGallery() {
        val active = _whatsappMediaState.value.activeItem ?: return
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            val cmd = NexusCommand.WhatsAppMediaCommand(
                rawText = "Save ${active.displayName} to gallery",
                strippedText = "save to gallery",
                language = DetectedLanguage.ENGLISH,
                wakeWordMatched = false,
                action = WhatsAppMediaAction.DOWNLOAD_TO_GALLERY,
                mediaType = active.mediaType
            )
            saveMediaCandidateToGalleryInternal("Save ${active.displayName}", cmd, active, 1.0f, started)
        }
    }

    fun openActiveMediaInGallery() {
        val active = _whatsappMediaState.value.activeItem ?: return
        val res = deviceController.whatsappMediaManager.openMediaInGallery(active)
        _lastExecution.value = LastExecutionCard(
            commandText = "Open ${active.displayName} in Gallery",
            intentLabel = "Gallery • View",
            language = DetectedLanguage.ENGLISH,
            wakeWordMatched = false,
            result = res,
            sourceLabel = "Gallery Viewer"
        )
    }

    fun shareActiveMediaOnWhatsApp(targetContactName: String? = null) {
        val active = _whatsappMediaState.value.activeItem ?: return
        val res = deviceController.whatsappMediaManager.shareMediaViaWhatsApp(
            candidate = active,
            targetContactName = targetContactName,
            permittedPackages = permittedApps.value
        )
        _lastExecution.value = LastExecutionCard(
            commandText = "Share ${active.displayName} on WhatsApp",
            intentLabel = "WhatsApp • Share Media",
            language = DetectedLanguage.ENGLISH,
            wakeWordMatched = false,
            result = res,
            sourceLabel = "WhatsApp Share"
        )
    }

    fun openSuggestedChatMedia(contactName: String, phoneNumber: String) {
        val res = deviceController.whatsappMediaManager.openWhatsAppChatMedia(
            contactName = contactName,
            phoneNumber = phoneNumber,
            permittedPackages = permittedApps.value
        )
        _lastExecution.value = LastExecutionCard(
            commandText = "Open $contactName WhatsApp Chat Media",
            intentLabel = "WhatsApp • Chat Media",
            language = DetectedLanguage.ENGLISH,
            wakeWordMatched = false,
            result = res,
            sourceLabel = "WhatsApp Chat"
        )
    }

    fun clearActiveWhatsAppMedia() {
        _whatsappMediaState.value = ActiveWhatsAppMediaUi(
            folderLinked = deviceController.whatsappMediaManager.hasValidLinkedMediaFolder(
                settings.value.whatsappMediaFolderUri
            )
        )
    }

    fun executeQuickSystemControl(target: SystemControlTarget) {
        val result = deviceController.executeSystemControl(target, DesiredToggleState.TOGGLE)
        _torchOn.value = deviceController.isTorchOn()
        _lastExecution.value = LastExecutionCard(
            commandText = target.displayName,
            intentLabel = "System • ${target.displayName}",
            language = DetectedLanguage.ENGLISH,
            wakeWordMatched = false,
            result = result,
            sourceLabel = "Quick Hardware"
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
        if (!settings.value.voiceLockConsentAccepted) {
            _enrollmentState.value = _enrollmentState.value.copy(
                statusMessage = "Please accept the local biometric VoiceLock consent toggle first."
            )
            return
        }
        viewModelScope.launch {
            val step = _enrollmentState.value.stepIndex
            val total = VOICELOCK_ENROLLMENT_PHRASES.size
            val phrase = VOICELOCK_ENROLLMENT_PHRASES.getOrElse(step) { VOICELOCK_ENROLLMENT_PHRASES.first() }
            _enrollmentState.value = _enrollmentState.value.copy(
                isCapturing = true,
                currentPrompt = phrase,
                statusMessage = "Say (${step + 1}/$total): \"$phrase\""
            )
            val result = VoicePrintEngine.captureVoiceSample(durationMillis = 1900L) { rms ->
                _enrollmentState.value = _enrollmentState.value.copy(liveRms = rms)
            }
            val vec = result.featureVector
            val antiSpoof = result.antiSpoof
            if (vec == null || antiSpoof == null) {
                _enrollmentState.value = _enrollmentState.value.copy(
                    isCapturing = false,
                    liveRms = 0f,
                    lastSampleQuality = "Too quiet / unclear",
                    statusMessage = result.errorMessage ?: "Sample too quiet. Speak clearly and try again."
                )
                return@launch
            }
            if (!antiSpoof.passed) {
                _enrollmentState.value = _enrollmentState.value.copy(
                    isCapturing = false,
                    liveRms = 0f,
                    lastSampleQuality = "Liveness ${(antiSpoof.livenessScore * 100).toInt()}% (Rejected)",
                    statusMessage = "Enrollment sample rejected by anti-spoofing: ${antiSpoof.summary}. Speak live into mic."
                )
                return@launch
            }

            val (consistent, intraSim) = VoiceLockSecurityEngine.validateEnrollmentConsistency(
                existingSamples = enrollmentSamples,
                candidateSample = vec
            )
            if (!consistent) {
                _enrollmentState.value = _enrollmentState.value.copy(
                    isCapturing = false,
                    liveRms = 0f,
                    lastSampleQuality = "Mismatch (${(intraSim * 100).toInt()}%)",
                    statusMessage = "Sample differed from previous samples (${(intraSim * 100).toInt()}%). Re-record step ${step + 1} cleanly."
                )
                return@launch
            }

            enrollmentSamples.add(vec)
            val livenessPct = (antiSpoof.livenessScore * 100).toInt().coerceIn(0, 100)
            if (enrollmentSamples.size >= total) {
                val preset = if (settings.value.voiceLockStrictMode) VoiceLockPreset.STRICT else VoiceLockPreset.BALANCED
                val merged = VoicePrintEngine.averageVectors(enrollmentSamples)
                val stdDevs = VoicePrintEngine.computeFeatureStdDevs(enrollmentSamples, merged)
                val calibratedThresh = VoiceLockSecurityEngine.calibrateEnrollmentThreshold(enrollmentSamples, preset)
                val savedCount = enrollmentSamples.size
                repository.saveOwnerVoiceProfile(
                    vector = merged,
                    sampleCount = savedCount,
                    stdDevs = stdDevs,
                    calibratedThreshold = calibratedThresh
                )
                repository.updateOwnerVoiceLock(true)
                enrollmentSamples.clear()
                hasExplicitLiveScanUnlock = true
                _speakerAuth.value = SpeakerAuthStatus(
                    isVerifying = false,
                    isSessionUnlocked = true,
                    lastSimilarityPercent = 100,
                    lastLivenessPercent = livenessPct,
                    message = "VoiceLock profile encrypted • Calibrated ${(calibratedThresh * 100).toInt()}%"
                )
                _enrollmentState.value = VoiceEnrollmentState(
                    isCapturing = false,
                    stepIndex = 0,
                    totalSteps = total,
                    currentPrompt = VOICELOCK_ENROLLMENT_PHRASES.first(),
                    liveRms = 0f,
                    lastSampleQuality = "Verified $savedCount/$total • $livenessPct% liveness",
                    statusMessage = "Enrolled $savedCount/$total phrases! AES-256-GCM encrypted & VoiceLock armed."
                )
            } else {
                val nextStep = enrollmentSamples.size
                val nextPhrase = VOICELOCK_ENROLLMENT_PHRASES.getOrElse(nextStep) { phrase }
                _enrollmentState.value = VoiceEnrollmentState(
                    isCapturing = false,
                    stepIndex = nextStep,
                    totalSteps = total,
                    currentPrompt = nextPhrase,
                    liveRms = 0f,
                    lastSampleQuality = "Match ${(intraSim * 100).toInt()}% • Liveness $livenessPct%",
                    statusMessage = "Captured $nextStep/$total! Next phrase: \"$nextPhrase\""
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
                message = "Speak naturally to verify VoiceLock..."
            )
            val capture = VoicePrintEngine.captureVoiceSample(durationMillis = 1700L) { rms ->
                _speakerAuth.value = _speakerAuth.value.copy(liveRms = rms)
            }
            val cfg = settings.value
            val preset = if (cfg.voiceLockStrictMode) VoiceLockPreset.STRICT else VoiceLockPreset.BALANCED
            val decision = withContext(Dispatchers.Default) {
                VoiceLockSecurityEngine.evaluatePreParseSecurity(
                    voiceLockEnabled = true,
                    enrolledProfile = profile,
                    liveCapture = capture,
                    asrConfidence = 1.0f,
                    preset = preset,
                    configuredThreshold = cfg.voiceMatchThreshold,
                    sessionAlreadyVerified = false,
                    fromVoice = true,
                    language = DetectedLanguage.ENGLISH
                )
            }
            val simPct = decision.speakerSimilarity?.let { (it * 100f).toInt().coerceIn(0, 100) } ?: 0
            val livenessPct = decision.antiSpoof?.livenessScore?.let { (it * 100f).toInt().coerceIn(0, 100) } ?: 0
            hasExplicitLiveScanUnlock = decision.authorized
            _speakerAuth.value = SpeakerAuthStatus(
                isVerifying = false,
                isSessionUnlocked = decision.authorized,
                lastSimilarityPercent = simPct,
                lastLivenessPercent = livenessPct,
                lastGateDecision = decision,
                liveRms = 0f,
                message = decision.userMessage
            )
        }
    }

    fun lockVoiceSession() {
        hasExplicitLiveScanUnlock = false
        contextManager.resetOnSecurityBoundary("VoiceLock session locked")
        processingStatusLabel = "Locked"
        if (settings.value.ownerVoiceLockEnabled && ownerProfile.value != null) {
            _speakerAuth.value = _speakerAuth.value.copy(
                isSessionUnlocked = false,
                lastGateDecision = null,
                message = "VoiceLock locked on screen lock — verify speaker to unlock."
            )
        }
        refreshContextDashboard()
    }

    fun deleteOwnerVoiceprint() {
        viewModelScope.launch {
            enrollmentSamples.clear()
            hasExplicitLiveScanUnlock = false
            contextManager.resetOnSecurityBoundary("VoiceLock profile removed")
            repository.deleteOwnerVoiceProfile()
            _enrollmentState.value = VoiceEnrollmentState()
            _speakerAuth.value = SpeakerAuthStatus(isSessionUnlocked = true, message = "VoiceLock profile removed.")
            refreshContextDashboard()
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
        commandCache.clear()
        viewModelScope.launch { repository.updateWakeWord(clean) }
    }

    fun setOwnerVoiceLock(enabled: Boolean) {
        viewModelScope.launch {
            if (!enabled) hasExplicitLiveScanUnlock = false
            repository.updateOwnerVoiceLock(enabled)
        }
    }

    fun setVoiceLockStrictMode(strict: Boolean) {
        viewModelScope.launch { repository.updateVoiceLockStrictMode(strict) }
    }

    fun setVoiceLockConsent(accepted: Boolean) {
        viewModelScope.launch { repository.updateVoiceLockConsent(accepted) }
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

    fun setAutoSendMessages(enabled: Boolean) {
        viewModelScope.launch { repository.updateAutoSendMessages(enabled) }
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
            commandCache.clear()
            enrollmentSamples.clear()
            hasExplicitLiveScanUnlock = false
            pendingStepUpCommand = null
            _pendingConfirmation.value = null
            contextManager.resetOnSecurityBoundary("Vault wiped")
            currentCommandLabel = "None"
            processingStatusLabel = "Ready"
            repository.wipeAllVaultData()
            repository.setPermittedApps(emptySet())
            _lastExecution.value = null
            _isEditSessionUnlocked.value = true
            _speakerAuth.value = SpeakerAuthStatus(
                isSessionUnlocked = true,
                message = "Vault wiped cleanly."
            )
            refreshContextDashboard()
        }
    }

    fun clearConversationContext() {
        contextManager.clear()
        currentCommandLabel = "None"
        processingStatusLabel = "Context cleared"
        refreshContextDashboard()
    }

    private fun refreshContextDashboard() {
        val sp = speechState.value
        val listenLabel = when {
            sp.isListening || sp.isMicHardwareActive -> "Listening"
            sp.phase == VoicePipelinePhase.VERIFYING_SPEAKER -> "Verifying"
            sp.phase == VoicePipelinePhase.UNDERSTANDING -> "Understanding"
            sp.phase == VoicePipelinePhase.EXECUTING -> "Executing"
            sp.phase == VoicePipelinePhase.SPEAKING -> "Speaking"
            else -> "Standby"
        }
        val cfg = settings.value
        val hasProfile = ownerProfile.value != null
        val vlLabel = when {
            !cfg.ownerVoiceLockEnabled -> "Open Mode"
            !hasProfile -> "Not Enrolled"
            _speakerAuth.value.isSessionUnlocked -> "Verified"
            else -> "Locked"
        }
        _contextDashboard.value = contextManager.buildDashboardState(
            listeningStatus = listenLabel,
            voiceLockStatus = vlLabel,
            processingStatus = processingStatusLabel,
            isInternetAvailable = _isInternetAvailable.value,
            accessibilityActive = NexusAccessibilityService.isConnected(),
            currentCommandOverride = currentCommandLabel.takeIf { it != "None" }
        )
    }

    private fun checkInternetOnline(): Boolean {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun registerConnectivityMonitor() {
        val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                _isInternetAvailable.value = true
                refreshContextDashboard()
            }

            override fun onLost(network: Network) {
                _isInternetAvailable.value = checkInternetOnline()
                refreshContextDashboard()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                _isInternetAvailable.value =
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                refreshContextDashboard()
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }
    }

    private fun describeCommand(cmd: NexusCommand): String = when (cmd) {
        is NexusCommand.GoogleSearch -> "Google Search • ${cmd.query}"
        is NexusCommand.CallContact -> "Call • ${cmd.contactQuery}"
        is NexusCommand.WhatsAppMessage -> "${SocialPlatform.fromId(cmd.platform).displayName} • ${cmd.recipientQuery}"
        is NexusCommand.MessageDraftNeeded -> "${SocialPlatform.fromId(cmd.platform).displayName} Draft • ${cmd.recipientQuery}"
        is NexusCommand.MessageFollowUp -> "Message Follow-up • ${cmd.action.name}"
        is NexusCommand.WhatsAppStatusControl -> "WhatsApp Status • ${cmd.action.label}"
        is NexusCommand.WhatsAppMediaCommand -> "WhatsApp Media • ${cmd.action.label}"
        is NexusCommand.InstagramControl -> "Instagram • ${cmd.action.label}"
        is NexusCommand.ContextualAction -> "Context • ${cmd.action.label}"
        is NexusCommand.SnapchatSelfieFilter -> "Snapchat • ${cmd.filterStyle}"
        is NexusCommand.SystemControl -> "System • ${cmd.target.displayName}"
        is NexusCommand.OpenApp -> "Launch • ${cmd.appQuery}"
        is NexusCommand.AgentWake -> "Wake • ${cmd.agentName}"
        is NexusCommand.SetAlarmOrTimer -> if (cmd.isTimer) "Timer" else "Alarm"
        is NexusCommand.NavigateMaps -> "Navigate • ${cmd.destination}"
        is NexusCommand.YouTubeSearch -> "YouTube • ${cmd.query}"
        is NexusCommand.OpenCamera -> if (cmd.frontFacing) "Selfie Camera" else "Camera"
        is NexusCommand.MediaAction -> "Media • ${cmd.action}"
        is NexusCommand.ConfirmAction -> "Confirm"
        is NexusCommand.CancelAction -> "Cancel"
        is NexusCommand.ClarificationNeeded -> "Clarification"
        is NexusCommand.ConversationalReply -> "Assistant Reply"
        is NexusCommand.SensitiveActionRequest -> "Sensitive Auth • ${cmd.actionType}"
        is NexusCommand.LegalBlocked -> "Blocked • Safety Guard"
        is NexusCommand.Unknown -> "Unparsed Input"
    }

    override fun onCleared() {
        networkCallback?.let { cb ->
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
        speechEngine.destroy()
        voiceOutput.release()
        gestureController.release()
        super.onCleared()
    }
}
