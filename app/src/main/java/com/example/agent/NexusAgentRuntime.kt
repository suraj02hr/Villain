package com.example.agent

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
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.speech.SpeechRecognizer
import androidx.compose.ui.graphics.ImageBitmap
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
import com.example.routines.NexusRoutine
import com.example.security.AndroidKeystoreCryptoEngine
import com.example.security.NexusBackupCrypto
import com.example.security.NexusBackupPayload
import com.example.security.SecuritySelfTestResult
import com.example.security.VoiceLockGateDecision
import com.example.security.VoiceLockPreset
import com.example.security.VoiceLockSecurityEngine
import com.example.security.VoiceLockSecurityLayer
import com.example.service.FloatingMicVisualState
import com.example.service.NexusAppWidgetProvider
import com.example.service.NexusAssistantService
import com.example.service.NexusNotificationListenerService
import com.example.service.NotificationVoiceHelper
import com.example.LocalCrashSnapshot
import com.example.NexusApplication
import com.example.ui.ActiveWhatsAppMediaUi
import com.example.ui.DiagnosticCheckState
import com.example.ui.FailedCommandEntry
import com.example.ui.LastExecutionCard
import com.example.ui.PendingConfirmationUi
import com.example.ui.PendingMessageDraftMeta
import com.example.ui.PendingStepUpCommand
import com.example.ui.PermissionSnapshot
import com.example.ui.SpeakerAuthStatus
import com.example.ui.VOICELOCK_ENROLLMENT_PHRASES
import com.example.ui.VoiceEnrollmentState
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
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Application-scoped Nexus voice agent runtime shared by both [NexusAssistantService]
 * (floating overlay / background mic / Quick Settings) and [com.example.ui.NexusViewModel]
 * (dashboard UI when open).
 *
 * Keeping the pipeline at Application scope lets the floating microphone activate listening,
 * detect the manually opened foreground app, verify VoiceLock, parse & execute commands, and
 * stay active for consecutive follow-ups WITHOUT launching MainActivity or the dashboard.
 */
class NexusAgentRuntime private constructor(private val app: Application) {

    private val _lastCrashSnapshot = MutableStateFlow<LocalCrashSnapshot?>(
        runCatching { NexusApplication.readLastCrash(app) }.getOrNull()
    )
    val lastCrashSnapshot: StateFlow<LocalCrashSnapshot?> = _lastCrashSnapshot.asStateFlow()

    private val runtimeErrorHandler = CoroutineExceptionHandler { _, err ->
        android.util.Log.e("NexusRuntime", "Recovered coroutine error: ${err.javaClass.simpleName}")
        runCatching {
            NexusApplication.recordLocalCrash(app, err)
            _lastCrashSnapshot.value = NexusApplication.readLastCrash(app)
        }
    }

    private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + runtimeErrorHandler)

    private val cryptoEngine = AndroidKeystoreCryptoEngine()
    private val database = Room.databaseBuilder(
        app,
        NexusDatabase::class.java,
        "nexus_encrypted_vault.db"
    )
        .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
        .build()

    private val repository = NexusVaultRepository(
        context = app,
        dao = database.vaultDao(),
        crypto = cryptoEngine
    )

    val deviceController = NexusDeviceController(app)
    val gestureController = HandGestureController(app)
    private val voiceOutput = NexusVoiceOutputEngine(app)
    private val aiRepository: AiRepository = FirebaseAiIntentRepository()
    private val commandCache = NexusCommandCache(maxEntries = 192)

    private val _speechFallbackEvents = MutableSharedFlow<Intent>(extraBufferCapacity = 1)
    val speechFallbackEvents: SharedFlow<Intent> = _speechFallbackEvents.asSharedFlow()

    private val _photoPickerEvents = MutableSharedFlow<WhatsAppMediaType>(extraBufferCapacity = 1)
    val photoPickerEvents: SharedFlow<WhatsAppMediaType> = _photoPickerEvents.asSharedFlow()

    private val _folderPickerEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val folderPickerEvents: SharedFlow<Unit> = _folderPickerEvents.asSharedFlow()

    private val _deviceStepUpEvents = MutableSharedFlow<PendingStepUpCommand>(extraBufferCapacity = 1)
    val deviceStepUpEvents: SharedFlow<PendingStepUpCommand> = _deviceStepUpEvents.asSharedFlow()

    private val speechEngine = NexusSpeechEngine(
        context = app,
        onBeforeStartListening = { voiceOutput.stopSpeaking() },
        onFinalRecognition = { outcome -> processVoiceOutcome(outcome) },
        onNeedActivityFallback = { fallbackIntent -> _speechFallbackEvents.tryEmit(fallbackIntent) },
        onBackgroundError = { errorCode, message -> handleBackgroundSpeechError(errorCode, message) }
    )

    val settings: StateFlow<NexusSettings> = repository.settingsFlow.stateIn(
        scope = runtimeScope,
        started = SharingStarted.Eagerly,
        initialValue = NexusSettings()
    )

    val permittedApps: StateFlow<Set<String>> = repository.permittedAppsFlow.stateIn(
        scope = runtimeScope,
        started = SharingStarted.Eagerly,
        initialValue = emptySet()
    )

    val ownerProfile: StateFlow<OwnerVoiceProfile?> = repository.ownerProfileFlow.stateIn(
        scope = runtimeScope,
        started = SharingStarted.Eagerly,
        initialValue = null
    )

    val contactAliases: StateFlow<List<DecryptedContactAlias>> = repository.contactAliasesFlow.stateIn(
        scope = runtimeScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val auditLogs: StateFlow<List<DecryptedAuditEntry>> = repository.auditLogsFlow.stateIn(
        scope = runtimeScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val speechState: StateFlow<SpeechEngineState> = speechEngine.state
    val isSpeaking: StateFlow<Boolean> = voiceOutput.isSpeaking

    private val _isAgentSessionActive = MutableStateFlow(false)
    val isAgentSessionActive: StateFlow<Boolean> = _isAgentSessionActive.asStateFlow()

    val floatingMicVisualState: StateFlow<FloatingMicVisualState> = combine(
        _isAgentSessionActive,
        speechState
    ) { sessionActive, sp ->
        resolveFloatingMicVisualState(sessionActive, sp)
    }.stateIn(
        scope = runtimeScope,
        started = SharingStarted.Eagerly,
        initialValue = FloatingMicVisualState.INACTIVE_GRAYSCALE
    )

    private val _transientOverlayCaption = MutableStateFlow<String?>(null)
    private var overlayCaptionClearJob: Job? = null

    val overlayCaption: StateFlow<String?> = combine(
        _isAgentSessionActive,
        speechState,
        _transientOverlayCaption
    ) { sessionActive, sp, transient ->
        when {
            !sessionActive && transient.isNullOrBlank() -> null
            !transient.isNullOrBlank() -> transient
            !sessionActive -> null
            sp.phase == VoicePipelinePhase.VERIFYING_SPEAKER -> "Verifying voice…"
            sp.phase == VoicePipelinePhase.UNDERSTANDING -> "Understanding…"
            sp.phase == VoicePipelinePhase.EXECUTING -> "Executing…"
            sp.partialText.isNotBlank() -> sp.partialText
            sp.isListening || sp.phase == VoicePipelinePhase.LISTENING -> "Listening…"
            else -> "Ready…"
        }
    }.stateIn(
        scope = runtimeScope,
        started = SharingStarted.Eagerly,
        initialValue = null
    )

    private val _diagnostics = MutableStateFlow(DiagnosticCheckState())
    val diagnostics: StateFlow<DiagnosticCheckState> = _diagnostics.asStateFlow()

    val pinnedFavorites: StateFlow<List<String>> = repository.pinnedFavoritesFlow.stateIn(
        scope = runtimeScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val historyRetentionHours: StateFlow<Int> = repository.historyRetentionHoursFlow.stateIn(
        scope = runtimeScope,
        started = SharingStarted.Eagerly,
        initialValue = 168
    )

    val routines: StateFlow<List<NexusRoutine>> = repository.customRoutinesFlow
        .map { custom -> NexusRoutine.mergeWithBuiltIns(custom) }
        .stateIn(
            scope = runtimeScope,
            started = SharingStarted.Eagerly,
            initialValue = NexusRoutine.builtInPresets()
        )

    private val _failedCommands = MutableStateFlow<List<FailedCommandEntry>>(emptyList())
    val failedCommands: StateFlow<List<FailedCommandEntry>> = _failedCommands.asStateFlow()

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
    private var hasExplicitLiveScanUnlock: Boolean = false
    private var isSessionVoiceVerified: Boolean = false
    private var pendingStepUpCommand: PendingStepUpCommand? = null
    @Volatile
    private var isDispatchingPending = false
    @Volatile
    private var isHandlingMediaAction = false
    private var lastMediaActionKey: String? = null
    private var lastMediaActionTimeMs: Long = 0L
    private var lastAutoDispatchKey: String? = null
    private var lastAutoDispatchTimeMs: Long = 0L

    private var activeFromOverlay: Boolean = false
    private var inactivityDeadlineMs: Long = 0L
    private var inactivityJob: Job? = null
    private var rearmListenJob: Job? = null

    init {
        speechEngine.warmUp()
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.seedDefaultPermittedAppsIfNeeded(DEFAULT_SUPPORTED_PACKAGES) }
        }
        refreshSystemSnapshot()
        runtimeScope.launch(Dispatchers.IO) {
            delay(180L)
            loadInstalledApps()
            runSecuritySelfTest()
        }

        runtimeScope.launch {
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

        runtimeScope.launch {
            settings.collectLatest { cfg ->
                gestureController.updateRegistration(
                    enableProximity = cfg.proximityWaveEnabled && !NexusAssistantService.isServiceRunning.value,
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

        runtimeScope.launch {
            gestureController.gestures.collect { gesture ->
                handleDetectedGesture(gesture)
            }
        }

        runtimeScope.launch {
            NexusAssistantService.isServiceRunning.collect { running ->
                _permissions.value = _permissions.value.copy(backgroundServiceActive = running)
                gestureController.updateRegistration(
                    enableProximity = settings.value.proximityWaveEnabled && !running,
                    enableWristFlick = settings.value.wristFlickEnabled
                )
            }
        }

        runtimeScope.launch {
            NexusAccessibilityService.isConnectedFlow.collect { connected ->
                _permissions.value = _permissions.value.copy(accessibilityConnected = connected)
                refreshContextDashboard()
            }
        }

        runtimeScope.launch {
            NexusAccessibilityService.screenContextFlow.collect { snap ->
                val cfg = settings.value
                val voiceLockUnlocked = !cfg.ownerVoiceLockEnabled || _speakerAuth.value.isSessionUnlocked
                if (NexusAccessibilityService.isConnected() && voiceLockUnlocked) {
                    val pkg = snap.foregroundPackage
                    if (isPermittedForegroundPackage(pkg, permittedApps.value)) {
                        contextManager.updateFromAccessibility(snap)
                        refreshContextDashboard()
                    }
                }
            }
        }

        runtimeScope.launch {
            speechState.collect {
                refreshContextDashboard()
            }
        }

        registerConnectivityMonitor()
        refreshContextDashboard()

        runtimeScope.launch {
            NexusAssistantService.screenLockedTimestamp.collect { ts ->
                if (ts > 0L) {
                    deactivateAgentSession()
                    lockVoiceSession()
                    lockEditSession()
                }
            }
        }
    }

    /**
     * Toggles the background voice agent when the floating microphone bubble is tapped.
     * Never launches [com.example.MainActivity] or the Nexus dashboard.
     */
    fun onFloatingMicTapped(fromOverlay: Boolean = true) {
        if (_isAgentSessionActive.value || speechState.value.isListening) {
            deactivateAgentSession()
        } else {
            activateBackgroundSession(fromOverlay = fromOverlay)
        }
    }

    /**
     * Activates the voice agent directly in the background over whichever app is currently open,
     * samples foreground screen context immediately, transitions the floating mic to colorful active
     * state, and begins listening for consecutive commands until the inactivity timeout expires.
     */
    fun activateBackgroundSession(fromOverlay: Boolean = true) {
        if (voiceOutput.isSpeaking.value) {
            voiceOutput.stopSpeaking()
        }
        if (!deviceController.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            _isAgentSessionActive.value = false
            processingStatusLabel = "Microphone permission needed"
            speechEngine.updatePhase(VoicePipelinePhase.REJECTED, "Grant microphone permission in Nexus.")
            refreshContextDashboard()
            return
        }

        activeFromOverlay = fromOverlay
        _isAgentSessionActive.value = true
        refreshForegroundContextNow()
        resetInactivityWindow()

        val skipParallelTapForVerifiedSession = isSessionVoiceVerified && _speakerAuth.value.isSessionUnlocked
        val armParallelTap = settings.value.ownerVoiceLockEnabled &&
            ownerProfile.value != null &&
            !skipParallelTapForVerifiedSession
        speechEngine.startListening(
            languagePref = settings.value.speechLanguageCode,
            enableParallelVoiceLockTap = armParallelTap,
            fromBackgroundOverlay = fromOverlay,
            preferOffline = settings.value.strictOnDeviceOnly
        )
    }

    /**
     * Stops listening cleanly, cancels any pending consecutive re-arm or timeout timers,
     * and returns the floating mic bubble to faded grayscale.
     */
    fun deactivateAgentSession() {
        rearmListenJob?.cancel()
        rearmListenJob = null
        inactivityJob?.cancel()
        inactivityJob = null
        inactivityDeadlineMs = 0L
        _isAgentSessionActive.value = false
        isSessionVoiceVerified = false
        activeFromOverlay = false
        voiceOutput.stopSpeaking()
        speechEngine.stopListening()
        speechEngine.updatePhase(VoicePipelinePhase.IDLE)
        processingStatusLabel = "Standby"
        refreshContextDashboard()
    }

    private fun refreshForegroundContextNow() {
        if (!NexusAccessibilityService.isConnected()) return
        val allowed = permittedApps.value
        val direct = NexusAccessibilityService.getActiveInstance()?.capturePermittedScreenContext(allowed)
        if (direct != null) {
            contextManager.updateFromAccessibility(direct)
            refreshContextDashboard()
            return
        }
        val cached = NexusAccessibilityService.screenContextFlow.value
        val isFresh = cached.capturedAtMs > 0L && (System.currentTimeMillis() - cached.capturedAtMs) <= 90_000L
        if (isFresh && isPermittedForegroundPackage(cached.foregroundPackage, allowed)) {
            contextManager.updateFromAccessibility(cached)
            refreshContextDashboard()
        }
    }

    private fun resetInactivityWindow() {
        inactivityDeadlineMs = System.currentTimeMillis() + INACTIVITY_TIMEOUT_MS
        inactivityJob?.cancel()
        inactivityJob = runtimeScope.launch {
            while (_isAgentSessionActive.value) {
                val remaining = inactivityDeadlineMs - System.currentTimeMillis()
                if (remaining <= 0L) {
                    if (!speechState.value.isListening &&
                        speechState.value.phase !in setOf(
                            VoicePipelinePhase.VERIFYING_SPEAKER,
                            VoicePipelinePhase.UNDERSTANDING,
                            VoicePipelinePhase.EXECUTING,
                            VoicePipelinePhase.SPEAKING
                        )
                    ) {
                        deactivateAgentSession()
                        break
                    } else {
                        delay(500L)
                    }
                } else {
                    delay(remaining.coerceAtMost(1_000L))
                }
            }
        }
    }

    private fun scheduleConsecutiveListeningIfActive(waitForTts: Boolean) {
        if (!_isAgentSessionActive.value) return
        if (_pendingConfirmation.value != null || pendingStepUpCommand != null) return
        if (!deviceController.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            deactivateAgentSession()
            return
        }
        rearmListenJob?.cancel()
        rearmListenJob = runtimeScope.launch {
            if (waitForTts) {
                // Allow TTS to start speaking `"Command unsuccessful."` briefly, then await completion.
                delay(120L)
                withTimeoutOrNull(2_400L) {
                    voiceOutput.isSpeaking.first { !it }
                }
                delay(110L)
            } else {
                delay(120L)
            }
            if (!_isAgentSessionActive.value) return@launch
            if (System.currentTimeMillis() >= inactivityDeadlineMs) {
                deactivateAgentSession()
                return@launch
            }
            if (!speechState.value.isListening &&
                _pendingConfirmation.value == null &&
                pendingStepUpCommand == null
            ) {
                refreshForegroundContextNow()
                val skipParallelTap = isSessionVoiceVerified && _speakerAuth.value.isSessionUnlocked
                val armParallelTap = settings.value.ownerVoiceLockEnabled &&
                    ownerProfile.value != null &&
                    !skipParallelTap
                speechEngine.startListening(
                    languagePref = settings.value.speechLanguageCode,
                    enableParallelVoiceLockTap = armParallelTap,
                    fromBackgroundOverlay = activeFromOverlay,
                    preferOffline = settings.value.strictOnDeviceOnly
                )
            }
        }
    }

    private fun handleBackgroundSpeechError(errorCode: Int, message: String) {
        if (!_isAgentSessionActive.value) return
        val isSilentTimeout = errorCode == SpeechRecognizer.ERROR_NO_MATCH ||
            errorCode == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        if (isSilentTimeout) {
            if (System.currentTimeMillis() < inactivityDeadlineMs) {
                scheduleConsecutiveListeningIfActive(waitForTts = false)
            } else {
                deactivateAgentSession()
            }
            return
        }
        if (errorCode == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
            processingStatusLabel = "Microphone permission needed"
            deactivateAgentSession()
            return
        }
        processingStatusLabel = message.ifBlank { "Mic error" }
        speakCommandUnsuccessful()
        if (System.currentTimeMillis() < inactivityDeadlineMs &&
            errorCode == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
        ) {
            scheduleConsecutiveListeningIfActive(waitForTts = true)
        } else {
            deactivateAgentSession()
        }
    }

    fun refreshSystemSnapshot() {
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryExempt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm?.isIgnoringBatteryOptimizations(app.packageName) == true
        } else {
            true
        }
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            deviceController.hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        _permissions.value = PermissionSnapshot(
            micGranted = deviceController.hasPermission(Manifest.permission.RECORD_AUDIO),
            contactsGranted = deviceController.hasPermission(Manifest.permission.READ_CONTACTS),
            callGranted = deviceController.hasPermission(Manifest.permission.CALL_PHONE),
            cameraGranted = deviceController.hasPermission(Manifest.permission.CAMERA),
            overlayGranted = Settings.canDrawOverlays(app),
            backgroundServiceActive = NexusAssistantService.isServiceRunning.value,
            accessibilityConnected = NexusAccessibilityService.isConnected(),
            notificationsGranted = notifGranted,
            batteryUnrestricted = batteryExempt
        )
        if (NexusAssistantService.isServiceRunning.value && Settings.canDrawOverlays(app)) {
            runCatching { NexusAssistantService.refreshOverlay(app) }
        }
        val bm = app.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        _batteryPercent.value = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.coerceIn(0, 100) ?: 100
        _torchOn.value = deviceController.isTorchOn()
        if (_permissions.value.contactsGranted) {
            runtimeScope.launch { deviceController.warmContactCache() }
        }
        runtimeScope.launch(Dispatchers.IO) {
            _installedMessagingPlatforms.value = deviceController.detectInstalledMessagingPlatforms()
        }
    }

    fun runMicDiagnosticTest() {
        if (_diagnostics.value.isTestingMic) return
        if (!deviceController.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            _diagnostics.value = _diagnostics.value.copy(
                isTestingMic = false,
                micTestLiveRms = 0f,
                micTestStatus = "Microphone permission not granted yet.",
                micTestPassed = false
            )
            return
        }
        runtimeScope.launch {
            _diagnostics.value = _diagnostics.value.copy(
                isTestingMic = true,
                micTestLiveRms = 0f,
                micTestStatus = "Speak normally for 2 seconds…",
                micTestPassed = null
            )
            var peakRms = 0f
            val capture = VoicePrintEngine.captureVoiceSample(durationMillis = 1_600L) { rms ->
                if (rms > peakRms) peakRms = rms
                _diagnostics.value = _diagnostics.value.copy(micTestLiveRms = rms.coerceIn(0f, 1f))
            }
            val passed = capture.errorMessage == null && peakRms >= 0.04f
            val msg = when {
                capture.errorMessage != null -> capture.errorMessage
                passed -> "Signal clear (peak ${(peakRms * 100).toInt()}%). Mic is ready."
                else -> "Audio was very quiet (peak ${(peakRms * 100).toInt()}%). Check mic or speak closer."
            }
            _diagnostics.value = _diagnostics.value.copy(
                isTestingMic = false,
                micTestLiveRms = 0f,
                micTestStatus = msg,
                micTestPassed = passed
            )
        }
    }

    fun runAccessibilityDiagnosticTest() {
        val connected = NexusAccessibilityService.isConnected()
        val svc = NexusAccessibilityService.getActiveInstance()
        if (!connected || svc == null) {
            _diagnostics.value = _diagnostics.value.copy(
                accessibilityTestStatus = "Not connected. Enable Nexus Accessibility Control in Settings.",
                accessibilityTestPassed = false
            )
            return
        }
        val snapshot = svc.capturePermittedScreenContext(permittedApps.value)
        val detail = if (snapshot != null && !snapshot.appName.isNullOrBlank()) {
            "Connected & reading screen (${snapshot.appName} • ${snapshot.screenSection ?: "Active"})."
        } else {
            "Connected. Open Instagram, WhatsApp, or YouTube to test live screen reading."
        }
        _diagnostics.value = _diagnostics.value.copy(
            accessibilityTestStatus = detail,
            accessibilityTestPassed = true
        )
    }

    private fun showOverlayCaptionBriefly(text: String, durationMs: Long = 3_400L) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        overlayCaptionClearJob?.cancel()
        _transientOverlayCaption.value = clean.take(120)
        overlayCaptionClearJob = runtimeScope.launch {
            delay(durationMs)
            _transientOverlayCaption.value = null
        }
    }

    fun loadInstalledApps() {
        runtimeScope.launch {
            val apps = deviceController.queryInstalledApps()
            _installedApps.value = apps
            _installedMessagingPlatforms.value = withContext(Dispatchers.IO) {
                deviceController.detectInstalledMessagingPlatforms()
            }
            val iconMap = _appIcons.value.toMutableMap()
            apps.forEach { appInfo ->
                if (!iconMap.containsKey(appInfo.packageName)) {
                    deviceController.loadAppIcon(appInfo.packageName)?.let { bmp ->
                        iconMap[appInfo.packageName] = bmp
                    }
                }
            }
            _appIcons.value = iconMap
        }
    }

    fun toggleAppPermission(packageName: String) {
        runtimeScope.launch { repository.togglePermittedApp(packageName) }
    }

    fun grantAllInstalledApps() {
        runtimeScope.launch {
            repository.setPermittedApps(_installedApps.value.map { it.packageName }.toSet())
        }
    }

    fun revokeAllInstalledApps() {
        runtimeScope.launch { repository.setPermittedApps(emptySet()) }
    }

    fun grantAndLaunchApp(packageName: String, label: String) {
        runtimeScope.launch {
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
            if (!result.success) {
                speakCommandUnsuccessful()
            }
        }
    }

    fun toggleListening() {
        if (voiceOutput.isSpeaking.value) {
            voiceOutput.stopSpeaking()
        }
        if (speechState.value.isListening || _isAgentSessionActive.value) {
            deactivateAgentSession()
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
        if (deviceController.hasPermission(Manifest.permission.RECORD_AUDIO) &&
            !_permissions.value.backgroundServiceActive
        ) {
            runCatching {
                NexusAssistantService.start(app)
            }
        }
        activateBackgroundSession(fromOverlay = false)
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

        runtimeScope.launch {
            commandPipelineMutex.withLock {
                val nowMs = System.currentTimeMillis()
                val normalizedLower = trimmed.lowercase()
                val isRapidStepCommand = normalizedLower in setOf(
                    "next", "next one", "previous", "previous one", "agla", "pichla",
                    "volume up", "volume down", "scroll down", "scroll up"
                )
                val dedupWindowMs = if (isRapidStepCommand) 450L else 1200L
                val dedupKey = "${fromVoice}|$normalizedLower"
                if (_pendingConfirmation.value == null &&
                    lastProcessedUtteranceKey == dedupKey &&
                    (nowMs - lastProcessedUtteranceTimeMs) < dedupWindowMs
                ) {
                    if (_isAgentSessionActive.value) {
                        scheduleConsecutiveListeningIfActive(waitForTts = false)
                    }
                    return@withLock
                }
                lastProcessedUtteranceKey = dedupKey
                lastProcessedUtteranceTimeMs = nowMs

                if (_isAgentSessionActive.value) {
                    resetInactivityWindow()
                }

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
                val verifiedThisSession = isSessionVoiceVerified && _speakerAuth.value.isSessionUnlocked
                val preGate = withContext(Dispatchers.Default) {
                    VoiceLockSecurityEngine.evaluatePreParseSecurity(
                        voiceLockEnabled = cfg.ownerVoiceLockEnabled,
                        enrolledProfile = profile,
                        liveCapture = liveCapture,
                        asrConfidence = asrConfidence,
                        preset = activePreset,
                        configuredThreshold = cfg.voiceMatchThreshold,
                        sessionAlreadyVerified = if (fromVoice) {
                            (verifiedThisSession || hasExplicitLiveScanUnlock) && _speakerAuth.value.isSessionUnlocked
                        } else {
                            _speakerAuth.value.isSessionUnlocked || _isEditSessionUnlocked.value
                        },
                        fromVoice = fromVoice,
                        language = detectedLang,
                        allowVerifiedSessionOnHardwareContention = hasExplicitLiveScanUnlock || verifiedThisSession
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
                    if (preGate.authorized && _isAgentSessionActive.value) {
                        isSessionVoiceVerified = true
                    } else if (actualBiometricRejection) {
                        isSessionVoiceVerified = false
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
                        isSessionVoiceVerified = false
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
                    speakCommandUnsuccessful()
                    runtimeScope.launch(Dispatchers.IO) {
                        repository.logEncryptedAudit(
                            commandText = trimmed,
                            intentSummary = "Blocked ($failedLabel)",
                            outcome = preGate.userMessage,
                            ownerVerified = false
                        )
                    }
                    if (_isAgentSessionActive.value) {
                        scheduleConsecutiveListeningIfActive(waitForTts = true)
                    }
                    return@withLock
                }

                // Refresh permitted foreground screen context (including manually opened apps)
                refreshForegroundContextNow()

                val matchedRoutine = NexusRoutine.findMatchingRoutine(
                    routines = routines.value,
                    rawInput = trimmed,
                    wakeWord = cfg.wakeWord
                )
                if (matchedRoutine != null && _pendingConfirmation.value == null) {
                    runtimeScope.launch {
                        runRoutine(matchedRoutine)
                    }
                    return@withLock
                }

                if (_pendingConfirmation.value == null) {
                    val handledNotification = handleNotificationVoiceCommandIfMatched(
                        rawText = trimmed,
                        wakeWord = cfg.wakeWord,
                        startedMs = startedMs
                    )
                    if (handledNotification) return@withLock
                }

                speechEngine.updatePhase(VoicePipelinePhase.UNDERSTANDING)
                processingStatusLabel = "Resolving Context & Intent"
                refreshContextDashboard()

                var sourceLabel = "Local NLU"
                val hadPendingConfirmation = _pendingConfirmation.value != null
                val contextSnap = contextManager.snapshot()
                var analysis: IntentAnalysis = withContext(Dispatchers.Default) {
                    val hasForegroundContext = !contextSnap.lastAppName.isNullOrBlank()
                    val cached = if (!hadPendingConfirmation && !hasForegroundContext) {
                        commandCache.get(trimmed, cfg.wakeWord)
                    } else {
                        null
                    }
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
                        if (!hadPendingConfirmation && !hasForegroundContext) {
                            commandCache.put(trimmed, cfg.wakeWord, bestAnalysis)
                        }
                        bestAnalysis
                    }
                }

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
                                    speakCommandUnsuccessful()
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
                                            speakCommandUnsuccessful()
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

                // Step 3: Consult Gemini via Firebase AI Logic ONLY AFTER VoiceLock pre-parse passed, online, and not in strict on-device mode
                if (analysis.shouldConsultAi) {
                    if (cfg.strictOnDeviceOnly || !_isInternetAvailable.value) {
                        val offlineCmd = if (analysis.confidence < 0.60f || analysis.ambiguityStatus != AmbiguityStatus.CLEAR) {
                            NexusCommand.ClarificationNeeded(
                                rawText = trimmed,
                                strippedText = analysis.command.strippedText,
                                language = analysis.command.language,
                                wakeWordMatched = analysis.command.wakeWordMatched,
                                prompt = if (cfg.strictOnDeviceOnly) {
                                    if (analysis.command.language == DetectedLanguage.ENGLISH) {
                                        "On-device mode is active. Please speak a supported local command."
                                    } else {
                                        "On-device mode chalu hai. Kripya local command bolen."
                                    }
                                } else if (analysis.command.language == DetectedLanguage.ENGLISH) {
                                    "You're offline. Please speak a clear local command."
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
                            sourceLabel = if (cfg.strictOnDeviceOnly) "On-Device Only" else "Offline Mode",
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
        runtimeScope.launch {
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

        if (command is NexusCommand.CallContact) {
            val candidates = deviceController.findContactCandidates(command.contactQuery, contactAliases.value)
            if (candidates.isEmpty()) {
                val noContactRes = deviceController.executeCommand(command, contactAliases.value, permittedApps.value)
                finishExecution(rawText, command, noContactRes, confidence, sourceLabel, startedMs, noContactRes.title, postGate)
                return
            }
            if (candidates.size > 1) {
                _pendingConfirmation.value = PendingConfirmationUi(
                    command = command,
                    summary = "Choose exact contact for \"${command.contactQuery}\":",
                    language = command.language,
                    candidates = candidates.take(4)
                )
                speechEngine.updatePhase(VoicePipelinePhase.AWAITING_CONFIRMATION)
                _lastPipelineLatencyMs.value = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
                return
            }
            val target = candidates.first()
            val callRes = deviceController.executeDirectCall(target.first, target.second)
            finishExecution(rawText, command, callRes, confidence, sourceLabel, startedMs, "", postGate)
            return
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

        if (command is NexusCommand.ContextualAction &&
            command.action == ContextualActionType.READ_AND_SUMMARIZE_SCREEN
        ) {
            val svc = NexusAccessibilityService.getActiveInstance()
            val captured = if (svc != null && NexusAccessibilityService.isConnected()) {
                svc.captureSanitizedScreenTextForSummary(permittedApps.value)
            } else {
                null
            }
            val summaryResult = when {
                svc == null || !NexusAccessibilityService.isConnected() -> ExecutionResult(
                    success = false,
                    title = "Accessibility Control needed",
                    detail = "Enable Nexus Accessibility Control so Nexus can read and summarize this screen.",
                    needsAccessibilitySetup = true
                )
                captured == null || captured.second.isEmpty() -> ExecutionResult(
                    success = false,
                    title = "No readable text visible",
                    detail = "Open a page or chat with visible text and try again."
                )
                else -> {
                    val (appName, lines) = captured
                    val offlineSummary = lines.take(4).joinToString(". ").take(240)
                    val finalSummary = if (!settings.value.strictOnDeviceOnly && _isInternetAvailable.value) {
                        val aiSum = withContext(Dispatchers.IO) {
                            aiRepository.summarizeScreenContent(
                                appName = appName,
                                visibleLines = lines,
                                languageLabel = command.language.label
                            )
                        }
                        when (aiSum) {
                            is AiMessageConversionOutcome.Success -> aiSum.convertedMessage
                            is AiMessageConversionOutcome.Error -> offlineSummary
                        }
                    } else {
                        offlineSummary
                    }
                    ExecutionResult(
                        success = true,
                        title = "Summary • $appName",
                        detail = finalSummary
                    )
                }
            }
            finishExecution(
                rawText = rawText,
                command = command,
                result = summaryResult,
                confidence = confidence,
                sourceLabel = if (summaryResult.success) "Screen Reader" else sourceLabel,
                startedMs = startedMs,
                spokenText = if (summaryResult.success) summaryResult.detail else "Command unsuccessful.",
                voiceLockDecision = postGate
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
        val shouldUseAi = !settings.value.strictOnDeviceOnly &&
            (LocalMessageStyleConverter.needsConversion(trimmed, targetStyle) ||
                targetStyle != MessageOutputStyle.HINGLISH)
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

        runtimeScope.launch {
            val result = try {
                val initial = deviceController.executeSocialMessageDirect(
                    request = SocialMessageDispatchRequest(
                        platform = platform,
                        recipientName = recipientName,
                        phoneOrHandle = phoneOrHandle,
                        messageBody = finalMessage,
                        style = style
                    ),
                    permittedPackages = permittedApps.value
                )
                deviceController.attemptWhatsAppAutoSendIfEnabled(
                    platform = platform,
                    recipientName = recipientName,
                    phoneOrHandle = phoneOrHandle,
                    initialResult = initial,
                    autoSendEnabled = settings.value.autoSendMessagesEnabled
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
            return
        }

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
    }

    private suspend fun applyDictatedBodyToPendingDraft(rawBody: String, startedMs: Long) {
        val pending = _pendingConfirmation.value ?: return
        val draft = pending.messageDraft ?: return

        if (pending.candidates.size <= 1 &&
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

        val finalBody = if (shouldUseAi && !settings.value.strictOnDeviceOnly) {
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
    }

    fun changeDraftStyle(newStyle: MessageOutputStyle) {
        val pending = _pendingConfirmation.value ?: return
        val draft = pending.messageDraft ?: return
        if (draft.rawMessage.isBlank()) {
            _pendingConfirmation.value = pending.copy(
                summary = "Switched style to ${newStyle.label}. Say your message for ${draft.selectedContactName}.",
                messageDraft = draft.copy(style = newStyle)
            )
            return
        }
        runtimeScope.launch {
            val localFallback = LocalMessageStyleConverter.convertOffline(draft.rawMessage, newStyle)
            _pendingConfirmation.value = pending.copy(
                summary = "Converting message to ${newStyle.label}...",
                messageDraft = draft.copy(
                    style = newStyle,
                    preparedMessage = localFallback,
                    isConverting = true
                )
            )
            val finalMessage = if (settings.value.strictOnDeviceOnly) {
                localFallback
            } else {
                val aiOutcome = withContext(Dispatchers.IO) {
                    aiRepository.convertSocialMessage(
                        rawMessage = draft.rawMessage,
                        targetStyle = newStyle,
                        platformName = draft.platform.displayName,
                        recipientName = draft.selectedContactName,
                        makeShorter = false
                    )
                }
                when (aiOutcome) {
                    is AiMessageConversionOutcome.Success -> aiOutcome.convertedMessage
                    is AiMessageConversionOutcome.Error -> localFallback
                }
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
        }
    }

    fun shortenDraftMessage() {
        val pending = _pendingConfirmation.value ?: return
        val draft = pending.messageDraft ?: return
        if (draft.preparedMessage.isBlank()) return
        runtimeScope.launch {
            val localShorter = LocalMessageStyleConverter.convertOffline(
                rawMessage = draft.preparedMessage,
                targetStyle = draft.style,
                makeShorter = true
            )
            _pendingConfirmation.value = pending.copy(
                messageDraft = draft.copy(preparedMessage = localShorter, isConverting = true)
            )
            val finalMessage = if (settings.value.strictOnDeviceOnly) {
                localShorter
            } else {
                val aiOutcome = withContext(Dispatchers.IO) {
                    aiRepository.convertSocialMessage(
                        rawMessage = draft.preparedMessage,
                        targetStyle = draft.style,
                        platformName = draft.platform.displayName,
                        recipientName = draft.selectedContactName,
                        makeShorter = true
                    )
                }
                when (aiOutcome) {
                    is AiMessageConversionOutcome.Success -> aiOutcome.convertedMessage
                    is AiMessageConversionOutcome.Error -> localShorter
                }
            }
            val latest = _pendingConfirmation.value ?: return@launch
            val latestDraft = latest.messageDraft ?: return@launch
            _pendingConfirmation.value = latest.copy(
                messageDraft = latestDraft.copy(preparedMessage = finalMessage, isConverting = false)
            )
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
    }

    fun confirmPendingAction() {
        if (isDispatchingPending) return
        val pending = _pendingConfirmation.value ?: return
        val draft = pending.messageDraft
        if (draft != null) {
            if (draft.awaitingDictationForBody || draft.preparedMessage.isBlank()) {
                speakCommandUnsuccessful()
                return
            }
            if (pending.candidates.size > 1) return
        }
        isDispatchingPending = true
        _pendingConfirmation.value = null
        runtimeScope.launch {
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
                        val initial = deviceController.executeSocialMessageDirect(req, permittedApps.value)
                        deviceController.attemptWhatsAppAutoSendIfEnabled(
                            platform = draft.platform,
                            recipientName = draft.selectedContactName,
                            phoneOrHandle = draft.phoneOrHandle,
                            initialResult = initial,
                            autoSendEnabled = settings.value.autoSendMessagesEnabled
                        )
                    }
                    pending.command is NexusCommand.CallContact && pending.candidates.size == 1 -> {
                        val target = pending.candidates.first()
                        deviceController.executeDirectCall(target.first, target.second)
                    }
                    else -> deviceController.executeCommand(
                        command = pending.command,
                        encryptedAliases = contactAliases.value,
                        permittedPackages = permittedApps.value
                    )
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
                runtimeScope.launch {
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
            return
        }

        _pendingConfirmation.value = null
        runtimeScope.launch {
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
                    finishExecution(pendingCmd.rawText, pendingCmd, result, 1.0f, "WhatsApp Status", started, result.title)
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
        speechEngine.updatePhase(VoicePipelinePhase.IDLE)
        _lastExecution.value = LastExecutionCard(
            commandText = pending?.command?.rawText ?: "Cancel",
            intentLabel = "Cancelled",
            language = lang,
            wakeWordMatched = false,
            result = ExecutionResult(true, "Action cancelled", "No external call or message was sent."),
            sourceLabel = "Safety Guard"
        )
        if (_isAgentSessionActive.value) {
            scheduleConsecutiveListeningIfActive(waitForTts = false)
        }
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

        val isExplicitScreenSummary = command is NexusCommand.ContextualAction &&
            command.action == ContextualActionType.READ_AND_SUMMARIZE_SCREEN &&
            result.success

        if (!result.success) {
            val retryText = redactedAuditCommand.trim()
            if (retryText.isNotEmpty() &&
                command !is NexusCommand.WhatsAppMessage &&
                command !is NexusCommand.MessageDraftNeeded
            ) {
                val retryKey = NotificationVoiceHelper.normalizeCommandKey(retryText, settings.value.wakeWord)
                val updated = listOf(
                    FailedCommandEntry(commandText = retryText, reason = result.title)
                ) + _failedCommands.value.filterNot {
                    NotificationVoiceHelper.normalizeCommandKey(it.commandText, settings.value.wakeWord) == retryKey
                }
                _failedCommands.value = updated.take(6)
            }
            speakCommandUnsuccessful()
            showOverlayCaptionBriefly("Command unsuccessful.", durationMs = 3_000L)
        } else {
            val succeededText = redactedAuditCommand.trim()
            if (succeededText.isNotEmpty()) {
                val successKey = NotificationVoiceHelper.normalizeCommandKey(succeededText, settings.value.wakeWord)
                _failedCommands.value = _failedCommands.value.filterNot {
                    NotificationVoiceHelper.normalizeCommandKey(it.commandText, settings.value.wakeWord) == successKey
                }
            }
            if (isExplicitScreenSummary) {
                voiceOutput.speakConcise(result.detail, command.language)
                showOverlayCaptionBriefly(result.detail, durationMs = 5_500L)
            } else {
                showOverlayCaptionBriefly(result.title, durationMs = 2_800L)
            }
        }

        runtimeScope.launch(Dispatchers.IO) {
            repository.logEncryptedAudit(
                commandText = redactedAuditCommand,
                intentSummary = describeCommand(command),
                outcome = result.title,
                ownerVerified = voiceLockDecision?.authorized ?: _speakerAuth.value.isSessionUnlocked
            )
            repository.pruneExpiredAuditLogs(historyRetentionHours.value)
        }

        if (_isAgentSessionActive.value && result.ambiguousContacts.isEmpty()) {
            resetInactivityWindow()
            scheduleConsecutiveListeningIfActive(waitForTts = !result.success || isExplicitScreenSummary)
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

    private fun speakCommandUnsuccessful() {
        voiceOutput.speakConcise("Command unsuccessful.", DetectedLanguage.ENGLISH)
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
        finishExecution(rawText, command, res, confidence, "WhatsApp Media", startedMs, res.title)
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
        runtimeScope.launch {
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
        runtimeScope.launch {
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
        runtimeScope.launch {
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
                    if (!res.success) {
                        speakCommandUnsuccessful()
                    }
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

        runtimeScope.launch {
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
        runtimeScope.launch {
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
                    activateBackgroundSession(fromOverlay = true)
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
        runtimeScope.launch {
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

        runtimeScope.launch {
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
        isSessionVoiceVerified = false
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
        runtimeScope.launch {
            enrollmentSamples.clear()
            hasExplicitLiveScanUnlock = false
            isSessionVoiceVerified = false
            contextManager.resetOnSecurityBoundary("VoiceLock profile removed")
            repository.deleteOwnerVoiceProfile()
            _enrollmentState.value = VoiceEnrollmentState()
            _speakerAuth.value = SpeakerAuthStatus(isSessionUnlocked = true, message = "VoiceLock profile removed.")
            refreshContextDashboard()
        }
    }

    fun saveContactAlias(alias: String, targetName: String, phone: String) {
        runtimeScope.launch { repository.saveContactAlias(alias, targetName, phone) }
    }

    fun deleteContactAlias(id: Long) {
        runtimeScope.launch { repository.deleteContactAlias(id) }
    }

    fun updateWakeWord(word: String) {
        val clean = word.trim().replaceFirstChar {
            if (it.isLowerCase()) it.titlecase() else it.toString()
        }.ifEmpty { "Nexus" }
        commandCache.clear()
        runtimeScope.launch { repository.updateWakeWord(clean) }
    }

    fun setOwnerVoiceLock(enabled: Boolean) {
        runtimeScope.launch {
            if (!enabled) hasExplicitLiveScanUnlock = false
            repository.updateOwnerVoiceLock(enabled)
        }
    }

    fun setVoiceLockStrictMode(strict: Boolean) {
        runtimeScope.launch { repository.updateVoiceLockStrictMode(strict) }
    }

    fun setVoiceLockConsent(accepted: Boolean) {
        runtimeScope.launch { repository.updateVoiceLockConsent(accepted) }
    }

    fun isDeviceScreenLockSet(): Boolean {
        val km = app.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return km?.isDeviceSecure == true
    }

    fun setOwnerEditLock(enabled: Boolean) {
        runtimeScope.launch {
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
        runtimeScope.launch { repository.updateProximityWave(enabled) }
    }

    fun setWristFlick(enabled: Boolean) {
        runtimeScope.launch { repository.updateWristFlick(enabled) }
    }

    fun setSpeechLanguage(code: String) {
        runtimeScope.launch { repository.updateSpeechLanguage(code) }
    }

    fun setAutoSendMessages(enabled: Boolean) {
        runtimeScope.launch { repository.updateAutoSendMessages(enabled) }
    }

    fun toggleBackgroundService(enable: Boolean) {
        runtimeScope.launch {
            repository.updateBackgroundService(enable)
            if (enable) NexusAssistantService.start(app) else NexusAssistantService.stop(app)
            refreshSystemSnapshot()
        }
    }

    fun runSecuritySelfTest() {
        runtimeScope.launch {
            _selfTestResult.value = cryptoEngine.runSelfTest()
        }
    }

    fun wipeAllVaultData() {
        runtimeScope.launch {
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

    fun togglePinnedFavorite(commandText: String) {
        val cleaned = commandText.trim()
        if (cleaned.isEmpty()) return
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.togglePinnedFavorite(cleaned) }
        }
    }

    fun removePinnedFavorite(commandText: String) {
        val cleaned = commandText.trim()
        if (cleaned.isEmpty()) return
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.removePinnedFavorite(cleaned) }
        }
    }

    fun dismissFailedCommand(commandText: String) {
        val key = commandText.trim().lowercase()
        _failedCommands.value = _failedCommands.value.filterNot {
            it.commandText.trim().lowercase() == key
        }
    }

    fun clearAllFailedCommands() {
        _failedCommands.value = emptyList()
    }

    fun dismissCrashReport() {
        runCatching { NexusApplication.clearLastCrash(app) }
        _lastCrashSnapshot.value = null
    }

    fun setStrictOnDeviceOnly(enabled: Boolean) {
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.updateStrictOnDeviceOnly(enabled) }
        }
    }

    fun setFloatingMicSizeDp(sizeDp: Int) {
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.updateFloatingMicSizeDp(sizeDp) }
        }
    }

    fun setFloatingMicIdleOpacity(opacity: Float) {
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.updateFloatingMicIdleOpacity(opacity) }
        }
    }

    fun setFloatingMicAutoEdgeSnap(enabled: Boolean) {
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.updateFloatingMicAutoEdgeSnap(enabled) }
        }
    }

    fun saveCustomRoutine(routine: NexusRoutine) {
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.saveCustomRoutine(routine) }
            NexusAppWidgetProvider.refreshAllWidgets(app)
            com.example.service.RoutineTriggerScheduler.syncSchedules(
                app,
                NexusRoutine.mergeWithBuiltIns(
                    (routines.value.filterNot { it.isBuiltIn || it.id == routine.id } + routine)
                )
            )
        }
    }

    fun deleteCustomRoutine(routineId: String) {
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.deleteCustomRoutine(routineId) }
            NexusAppWidgetProvider.refreshAllWidgets(app)
            com.example.service.RoutineTriggerScheduler.syncSchedules(
                app,
                routines.value.filterNot { it.id == routineId }
            )
        }
    }

    fun setHistoryRetentionHours(hours: Int) {
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.updateHistoryRetentionHours(hours) }
        }
    }

    fun clearCommandHistory() {
        runtimeScope.launch(Dispatchers.IO) {
            runCatching { repository.clearAuditLogsOnly() }
        }
    }

    suspend fun exportEncryptedBackup(password: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = settings.value
            val customOnly = routines.value.filterNot { it.isBuiltIn }
            val payload = NexusBackupPayload(
                wakeWord = cfg.wakeWord,
                speechLanguageCode = cfg.speechLanguageCode,
                strictOnDeviceOnly = cfg.strictOnDeviceOnly,
                autoSendMessagesEnabled = cfg.autoSendMessagesEnabled,
                floatingMicSizeDp = cfg.floatingMicSizeDp,
                floatingMicIdleOpacity = cfg.floatingMicIdleOpacity,
                floatingMicAutoEdgeSnap = cfg.floatingMicAutoEdgeSnap,
                pinnedFavorites = pinnedFavorites.value,
                customRoutinesRaw = NexusRoutine.serializeCustomList(customOnly),
                aliases = contactAliases.value.map { Triple(it.alias, it.targetName, it.phoneNumber) }
            )
            NexusBackupCrypto.encrypt(payload.encode(), password).getOrThrow()
        }
    }

    suspend fun importEncryptedBackup(blob: String, password: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val plain = NexusBackupCrypto.decrypt(blob, password).getOrThrow()
            val payload = NexusBackupPayload.decode(plain).getOrThrow()

            repository.updateWakeWord(payload.wakeWord)
            repository.updateSpeechLanguage(payload.speechLanguageCode)
            repository.updateStrictOnDeviceOnly(payload.strictOnDeviceOnly)
            repository.updateAutoSendMessages(payload.autoSendMessagesEnabled)
            repository.updateFloatingMicSizeDp(payload.floatingMicSizeDp)
            repository.updateFloatingMicIdleOpacity(payload.floatingMicIdleOpacity)
            repository.updateFloatingMicAutoEdgeSnap(payload.floatingMicAutoEdgeSnap)

            val restoredRoutines = NexusRoutine.deserializeCustomList(payload.customRoutinesRaw)
            restoredRoutines.forEach { repository.saveCustomRoutine(it) }

            val existingFavs = pinnedFavorites.value.map { it.lowercase() }.toSet()
            payload.pinnedFavorites.asReversed().forEach { fav ->
                if (fav.lowercase() !in existingFavs) {
                    repository.togglePinnedFavorite(fav)
                }
            }

            val existingAliases = contactAliases.value.map { it.alias.lowercase() }.toSet()
            var addedAliases = 0
            payload.aliases.forEach { (alias, target, phone) ->
                if (alias.lowercase() !in existingAliases) {
                    repository.saveContactAlias(alias, target, phone)
                    addedAliases++
                }
            }

            NexusAppWidgetProvider.refreshAllWidgets(app)
            "Restored ${restoredRoutines.size} routines, ${payload.pinnedFavorites.size} favorites, and $addedAliases new aliases."
        }
    }

    fun runRoutine(routine: NexusRoutine) {
        if (routine.steps.isEmpty()) return
        runtimeScope.launch {
            _transientOverlayCaption.value = routine.name
            for ((index, step) in routine.steps.withIndex()) {
                val cleanStep = step.trim()
                if (cleanStep.isEmpty()) continue
                _transientOverlayCaption.value = "${routine.name} (${index + 1}/${routine.steps.size}): $cleanStep"
                processTextCommand(cleanStep)
                if (index < routine.steps.lastIndex) {
                    delay(320L)
                }
            }
            if (!_isAgentSessionActive.value) {
                delay(900L)
                if (!_isAgentSessionActive.value) _transientOverlayCaption.value = null
            } else {
                _transientOverlayCaption.value = null
            }
        }
    }

    private fun handleNotificationVoiceCommandIfMatched(
        rawText: String,
        wakeWord: String,
        startedMs: Long
    ): Boolean {
        val isRead = NotificationVoiceHelper.isReadNotificationsCommand(rawText, wakeWord)
        val isClear = !isRead && NotificationVoiceHelper.isClearNotificationsCommand(rawText, wakeWord)
        val replyPair = if (!isRead && !isClear) {
            NotificationVoiceHelper.parseQuickReplyCommand(rawText, wakeWord)
        } else {
            null
        }
        if (!isRead && !isClear && replyPair == null) return false

        val latency = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
        val listenerEnabled = NexusNotificationListenerService.isPermissionGranted(app)

        if (isClear) {
            NexusNotificationListenerService.clearBuffer()
            _lastExecution.value = LastExecutionCard(
                commandText = rawText,
                intentLabel = "Notifications",
                language = DetectedLanguage.ENGLISH,
                wakeWordMatched = true,
                result = ExecutionResult(true, "Notifications cleared", "Unread message buffer cleared."),
                confidencePercent = 100,
                latencyMs = latency,
                sourceLabel = "On-Device Reader"
            )
            showOverlayCaptionBriefly("Notifications cleared", durationMs = 2_400L)
            return true
        }

        if (!listenerEnabled) {
            val failResult = ExecutionResult(
                success = false,
                title = "Notification access needed",
                detail = "Enable Nexus On-Demand Message Reader in Setup & Diagnostics to read or reply to messages."
            )
            _lastExecution.value = LastExecutionCard(
                commandText = rawText,
                intentLabel = "Notifications",
                language = DetectedLanguage.ENGLISH,
                wakeWordMatched = true,
                result = failResult,
                confidencePercent = 100,
                latencyMs = latency,
                sourceLabel = "On-Device Reader"
            )
            speakCommandUnsuccessful()
            showOverlayCaptionBriefly("Command unsuccessful.", durationMs = 3_000L)
            return true
        }

        if (isRead) {
            val items = NexusNotificationListenerService.recentMessages.value
            val summary = NotificationVoiceHelper.formatForSpeech(items)
            _lastExecution.value = LastExecutionCard(
                commandText = rawText,
                intentLabel = "Read Notifications",
                language = DetectedLanguage.ENGLISH,
                wakeWordMatched = true,
                result = ExecutionResult(true, "Messages (${items.size})", summary),
                confidencePercent = 100,
                latencyMs = latency,
                sourceLabel = "On-Device Reader"
            )
            voiceOutput.speakConcise(summary, DetectedLanguage.ENGLISH)
            showOverlayCaptionBriefly(summary, durationMs = 5_500L)
            return true
        }

        val (senderQuery, replyBody) = replyPair!!
        val outcome = NexusNotificationListenerService.sendQuickReply(app, senderQuery, replyBody)
        outcome.onSuccess { target ->
            val cleanKey = NotificationVoiceHelper.normalizeCommandKey(rawText, wakeWord)
            _failedCommands.value = _failedCommands.value.filterNot {
                NotificationVoiceHelper.normalizeCommandKey(it.commandText, wakeWord) == cleanKey
            }
            _lastExecution.value = LastExecutionCard(
                commandText = rawText,
                intentLabel = "Quick Voice Reply",
                language = DetectedLanguage.ENGLISH,
                wakeWordMatched = true,
                result = ExecutionResult(true, "Replied to ${target.sender}", "Sent via ${target.appLabel}."),
                confidencePercent = 100,
                latencyMs = latency,
                sourceLabel = "On-Device Reply"
            )
            showOverlayCaptionBriefly("Replied to ${target.sender}", durationMs = 2_800L)
        }.onFailure {
            _lastExecution.value = LastExecutionCard(
                commandText = rawText,
                intentLabel = "Quick Voice Reply",
                language = DetectedLanguage.ENGLISH,
                wakeWordMatched = true,
                result = ExecutionResult(false, "Reply unavailable", "No matching replyable message found."),
                confidencePercent = 100,
                latencyMs = latency,
                sourceLabel = "On-Device Reply"
            )
            speakCommandUnsuccessful()
            showOverlayCaptionBriefly("Command unsuccessful.", durationMs = 3_000L)
        }
        return true
    }

    private fun refreshContextDashboard() {
        val sp = speechState.value
        val listenLabel = when {
            sp.isListening || sp.isMicHardwareActive -> "Listening"
            sp.phase == VoicePipelinePhase.VERIFYING_SPEAKER -> "Verifying"
            sp.phase == VoicePipelinePhase.UNDERSTANDING -> "Understanding"
            sp.phase == VoicePipelinePhase.EXECUTING -> "Executing"
            sp.phase == VoicePipelinePhase.SPEAKING -> "Speaking"
            _isAgentSessionActive.value -> "Active"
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
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun registerConnectivityMonitor() {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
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

    companion object {
        const val INACTIVITY_TIMEOUT_MS = 15_000L

        val DEFAULT_SUPPORTED_PACKAGES = setOf(
            "com.instagram.android",
            "com.whatsapp",
            "com.whatsapp.w4b",
            "com.google.android.youtube",
            "com.spotify.music",
            "com.android.chrome",
            "com.google.android.googlequicksearchbox",
            "org.telegram.messenger",
            "com.snapchat.android"
        )

        private val UTILITY_CONTEXT_PACKAGES = setOf(
            "com.android.settings",
            "com.android.systemui",
            "com.android.chrome",
            "com.google.android.googlequicksearchbox",
            "com.google.android.youtube",
            "org.mozilla.firefox",
            "com.microsoft.emmx",
            "com.sec.android.app.sbrowser"
        )

        fun isPermittedForegroundPackage(pkg: String?, permittedPackages: Set<String>): Boolean {
            if (pkg.isNullOrBlank()) return false
            return pkg in permittedPackages || pkg in UTILITY_CONTEXT_PACKAGES
        }

        fun resolveFloatingMicVisualState(
            sessionActive: Boolean,
            speechState: SpeechEngineState
        ): FloatingMicVisualState {
            if (!sessionActive) return FloatingMicVisualState.INACTIVE_GRAYSCALE
            return when {
                speechState.phase in setOf(
                    VoicePipelinePhase.VERIFYING_SPEAKER,
                    VoicePipelinePhase.UNDERSTANDING,
                    VoicePipelinePhase.EXECUTING
                ) -> FloatingMicVisualState.PROCESSING
                speechState.isListening ||
                    speechState.isMicHardwareActive ||
                    speechState.phase == VoicePipelinePhase.LISTENING -> FloatingMicVisualState.LISTENING
                else -> FloatingMicVisualState.ACTIVE_READY
            }
        }

        @Volatile
        private var instance: NexusAgentRuntime? = null

        fun getInstance(context: Context): NexusAgentRuntime {
            return instance ?: synchronized(this) {
                instance ?: NexusAgentRuntime(context.applicationContext as Application).also {
                    instance = it
                }
            }
        }
    }
}
