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
import com.example.ai.AiInterpretationOutcome
import com.example.ai.AiMessageConversionOutcome
import com.example.ai.AiRepository
import com.example.ai.ConversationContextSnapshot
import com.example.ai.FirebaseAiIntentRepository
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
import com.example.messaging.DeliveryCapability
import com.example.messaging.LocalMessageStyleConverter
import com.example.messaging.MessageFollowUpAction
import com.example.messaging.MessageOutputStyle
import com.example.messaging.SocialMessageDispatchRequest
import com.example.messaging.SocialPlatform
import com.example.security.AndroidKeystoreCryptoEngine
import com.example.security.SecuritySelfTestResult
import com.example.service.NexusAssistantService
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
import kotlinx.coroutines.withContext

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
    private val voiceOutput = NexusVoiceOutputEngine(application)
    private val aiRepository: AiRepository = FirebaseAiIntentRepository()
    private val commandCache = NexusCommandCache(maxEntries = 96)

    private val _speechFallbackEvents = MutableSharedFlow<Intent>(extraBufferCapacity = 1)
    val speechFallbackEvents: SharedFlow<Intent> = _speechFallbackEvents.asSharedFlow()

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

    private var hasInitializedEditLock = false
    private val enrollmentSamples = mutableListOf<FloatArray>()
    private var conversationContext = ConversationContextSnapshot()
    @Volatile
    private var isDispatchingPending = false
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
        speechEngine.startListening(settings.value.speechLanguageCode)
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
            fromVoice = false
        )
    }

    private fun processVoiceOutcome(outcome: SpeechRecognitionOutcome) {
        processAnalyzedInput(
            bestText = outcome.bestText,
            alternatives = outcome.alternatives,
            asrConfidence = outcome.confidence,
            fromVoice = true
        )
    }

    private fun processAnalyzedInput(
        bestText: String,
        alternatives: List<String>,
        asrConfidence: Float,
        fromVoice: Boolean
    ) {
        val trimmed = bestText.trim()
        if (trimmed.isEmpty()) return

        viewModelScope.launch {
            val startedMs = System.currentTimeMillis()
            val cfg = settings.value

            // Check owner voice lock first
            if (cfg.ownerVoiceLockEnabled && ownerProfile.value != null && !_speakerAuth.value.isSessionUnlocked) {
                val blockedResult = ExecutionResult(
                    success = false,
                    title = "Blocked by Owner Voice Lock",
                    detail = "Verify your voiceprint before executing commands."
                )
                _lastExecution.value = LastExecutionCard(
                    commandText = trimmed,
                    intentLabel = "Owner Lock",
                    language = DetectedLanguage.ENGLISH,
                    wakeWordMatched = false,
                    result = blockedResult,
                    sourceLabel = "Security Guard"
                )
                speechEngine.updatePhase(VoicePipelinePhase.ERROR, blockedResult.title)
                speakShortFeedback("Voice lock active. Verify your voiceprint first.", DetectedLanguage.ENGLISH)
                return@launch
            }

            // Step 1: Fast local NLU + LRU cache lookup on background worker so UI stays 100% non-blocking
            var sourceLabel = "Local NLU"
            val hadPendingConfirmation = _pendingConfirmation.value != null
            val analysis: IntentAnalysis = withContext(Dispatchers.Default) {
                val cached = if (!hadPendingConfirmation) commandCache.get(trimmed, cfg.wakeWord) else null
                if (cached != null) {
                    sourceLabel = "Instant Cache"
                    cached
                } else {
                    var bestAnalysis = NexusIntentParser.analyze(
                        rawInput = trimmed,
                        customWakeWord = cfg.wakeWord,
                        context = conversationContext,
                        asrConfidence = asrConfidence
                    )
                    // N-best ASR alternative fallback: check secondary ASR hypotheses if primary was uncertain
                    if (alternatives.size > 1 && (bestAnalysis.shouldConsultAi || bestAnalysis.command is NexusCommand.Unknown)) {
                        for (alt in alternatives.drop(1)) {
                            val altAnalysis = NexusIntentParser.analyze(
                                rawInput = alt,
                                customWakeWord = cfg.wakeWord,
                                context = conversationContext,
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

            // Step 2: Handle Confirmation, Cancellation, Contact Disambiguation, & Messaging Follow-ups
            val pending = _pendingConfirmation.value
            if (pending != null) {
                val draft = pending.messageDraft
                if (draft != null) {
                    when (val cmd = analysis.command) {
                        is NexusCommand.CancelAction -> {
                            cancelPendingAction()
                            return@launch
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
                            return@launch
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
                            return@launch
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
                                    return@launch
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
                                cmd is NexusCommand.MessageDraftNeeded
                            if (draft.awaitingDictationForBody && !isUnrelatedExplicitIntent) {
                                applyDictatedBodyToPendingDraft(trimmed, startedMs)
                                return@launch
                            }
                            _pendingConfirmation.value = null
                        }
                    }
                } else {
                    when (val cmd = analysis.command) {
                        is NexusCommand.ConfirmAction -> {
                            confirmPendingAction()
                            return@launch
                        }
                        is NexusCommand.CancelAction -> {
                            cancelPendingAction()
                            return@launch
                        }
                        is NexusCommand.MessageFollowUp -> {
                            if (cmd.action == MessageFollowUpAction.CANCEL) {
                                cancelPendingAction()
                                return@launch
                            } else if (cmd.action == MessageFollowUpAction.SEND_IT) {
                                confirmPendingAction()
                                return@launch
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
                                    return@launch
                                }
                            }
                            _pendingConfirmation.value = null
                        }
                    }
                }
            }

            // Step 3: Low-confidence safety gate for voice calls & messages
            val isSensitive = analysis.command is NexusCommand.CallContact ||
                analysis.command is NexusCommand.WhatsAppMessage
            val requiredVoiceConfidence = if (cfg.autoSendMessagesEnabled && analysis.command is NexusCommand.WhatsAppMessage) {
                0.62f
            } else {
                0.48f
            }
            if (fromVoice && asrConfidence < requiredVoiceConfidence && isSensitive) {
                val msg = if (analysis.command.language == DetectedLanguage.ENGLISH) {
                    if (cfg.autoSendMessagesEnabled && analysis.command is NexusCommand.WhatsAppMessage) {
                        "Speech wasn't clear enough to send automatically. Please repeat your command."
                    } else {
                        "Didn't hear that clearly enough for a call or message. Please repeat."
                    }
                } else {
                    "आवाज़ साफ नहीं आई। कृपया कमांड दोबारा बोलें।"
                }
                speechEngine.updatePhase(VoicePipelinePhase.ERROR, msg)
                _lastExecution.value = LastExecutionCard(
                    commandText = trimmed,
                    intentLabel = "Low Confidence Guard",
                    language = analysis.command.language,
                    wakeWordMatched = analysis.command.wakeWordMatched,
                    result = ExecutionResult(false, "Please repeat clearly", msg),
                    confidencePercent = (asrConfidence * 100).toInt(),
                    latencyMs = System.currentTimeMillis() - startedMs,
                    sourceLabel = "Safety Guard"
                )
                speakShortFeedback(msg, analysis.command.language)
                return@launch
            }

            // Step 4: Consult Gemini via Firebase AI Logic ONLY for complex / ambiguous / conversational queries
            if (analysis.shouldConsultAi) {
                speechEngine.updatePhase(VoicePipelinePhase.PROCESSING)
                val aiOutcome = withContext(Dispatchers.IO) {
                    aiRepository.interpretComplexCommand(
                        utterance = trimmed,
                        alternatives = alternatives,
                        contextSnapshot = conversationContext,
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
                            asrConfidence = asrConfidence
                        )
                        return@launch
                    }
                    is AiInterpretationOutcome.Error -> {
                        // Graceful local fallback with transparent non-crashing note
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
                            asrConfidence = asrConfidence
                        )
                        return@launch
                    }
                }
            }

            // Step 5: Execute deterministic local command immediately (<2ms)
            dispatchResolvedCommand(
                rawText = trimmed,
                command = analysis.command,
                confidence = analysis.confidence,
                requiresConfirmation = analysis.requiresConfirmation,
                spokenOverride = null,
                sourceLabel = sourceLabel,
                startedMs = startedMs,
                fromVoice = fromVoice,
                asrConfidence = asrConfidence
            )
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
        asrConfidence: Float = 1.0f
    ) {
        // Pre-resolve contact ambiguity & safety confirmation for calls
        if (command is NexusCommand.CallContact) {
            val candidates = deviceController.findContactCandidates(command.contactQuery, contactAliases.value)
            if (candidates.isEmpty()) {
                val noContactRes = deviceController.executeCommand(command, contactAliases.value, permittedApps.value)
                finishExecution(rawText, command, noContactRes, confidence, sourceLabel, startedMs, noContactRes.title)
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
                    spokenText = msg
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
            spokenText = spokenOverride ?: buildConciseFeedback(command, result)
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
        val candidates = deviceController.findContactCandidates(recipientQuery, contactAliases.value)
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
                speechEngine.updatePhase(VoicePipelinePhase.PROCESSING)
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
                conversationContext = conversationContext.copy(lastContactName = name)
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
            conversationContext = conversationContext.copy(lastContactName = name)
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
            val result = deviceController.executeDirectCall(name, phoneNumber)
            conversationContext = conversationContext.copy(lastContactName = name)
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
        spokenText: String
    ) {
        val totalLatency = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
        _lastPipelineLatencyMs.value = totalLatency
        _torchOn.value = deviceController.isTorchOn()

        updateConversationContext(command, result)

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
                if (result.success) VoicePipelinePhase.SUCCESS else VoicePipelinePhase.ERROR,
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
            sourceLabel = sourceLabel
        )

        speakShortFeedback(spokenText, command.language)

        viewModelScope.launch(Dispatchers.IO) {
            repository.logEncryptedAudit(
                commandText = redactedAuditCommand,
                intentSummary = describeCommand(command),
                outcome = result.title,
                ownerVerified = true
            )
        }
    }

    private fun updateConversationContext(command: NexusCommand, result: ExecutionResult) {
        conversationContext = when (command) {
            is NexusCommand.CallContact -> conversationContext.copy(lastContactName = command.contactQuery)
            is NexusCommand.WhatsAppMessage -> conversationContext.copy(lastContactName = command.recipientQuery)
            is NexusCommand.MessageDraftNeeded -> conversationContext.copy(lastContactName = command.recipientQuery)
            is NexusCommand.OpenApp -> conversationContext.copy(lastAppName = command.appQuery)
            is NexusCommand.GoogleSearch -> conversationContext.copy(lastQuery = command.query)
            is NexusCommand.YouTubeSearch -> conversationContext.copy(lastQuery = command.query)
            is NexusCommand.ConversationalReply -> conversationContext.copy(lastReply = command.message)
            else -> conversationContext.copy(lastReply = result.title)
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
                val sysTarget = when (ai.platform?.lowercase()) {
                    "flashlight" -> SystemControlTarget.FLASHLIGHT
                    "wifi" -> SystemControlTarget.WIFI
                    "mobile_data" -> SystemControlTarget.MOBILE_DATA
                    "bluetooth" -> SystemControlTarget.BLUETOOTH
                    "volume_up" -> SystemControlTarget.VOLUME_UP
                    "volume_down" -> SystemControlTarget.VOLUME_DOWN
                    "mute" -> SystemControlTarget.MUTE
                    "unmute" -> SystemControlTarget.UNMUTE
                    else -> SystemControlTarget.SETTINGS
                }
                NexusCommand.SystemControl(raw, raw, lang, wakeMatched, sysTarget, DesiredToggleState.TOGGLE)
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
            "BLOCKED" -> NexusCommand.LegalBlocked(raw, raw, lang, wakeMatched, ai.spokenReply)
            "CONVERSATIONAL_REPLY" -> NexusCommand.ConversationalReply(raw, raw, lang, wakeMatched, ai.spokenReply)
            else -> NexusCommand.ClarificationNeeded(raw, raw, lang, wakeMatched, ai.spokenReply)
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
        commandCache.clear()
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
            _pendingConfirmation.value = null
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
        is NexusCommand.WhatsAppMessage -> "${SocialPlatform.fromId(cmd.platform).displayName} • ${cmd.recipientQuery}"
        is NexusCommand.MessageDraftNeeded -> "${SocialPlatform.fromId(cmd.platform).displayName} Draft • ${cmd.recipientQuery}"
        is NexusCommand.MessageFollowUp -> "Message Follow-up • ${cmd.action.name}"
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
        is NexusCommand.LegalBlocked -> "Blocked • Safety Guard"
        is NexusCommand.Unknown -> "Unparsed Input"
    }

    override fun onCleared() {
        speechEngine.destroy()
        voiceOutput.release()
        gestureController.release()
        super.onCleared()
    }
}
