package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import com.example.agent.NexusAgentRuntime
import com.example.automation.ExecutionResult
import com.example.automation.InstalledAppInfo
import com.example.automation.NexusDeviceController
import com.example.context.ContextDashboardUiState
import com.example.context.NexusContextManager
import com.example.data.DecryptedAuditEntry
import com.example.data.DecryptedContactAlias
import com.example.data.NexusSettings
import com.example.data.OwnerVoiceProfile
import com.example.gesture.DetectedGesture
import com.example.gesture.HandGestureController
import com.example.messaging.MessageOutputStyle
import com.example.messaging.SocialPlatform
import com.example.messaging.WhatsAppMediaCandidate
import com.example.messaging.WhatsAppMediaType
import com.example.routines.NexusRoutine
import com.example.security.SecuritySelfTestResult
import com.example.security.VoiceLockGateDecision
import com.example.voice.DetectedLanguage
import com.example.voice.NexusCommand
import com.example.voice.SpeechEngineState
import com.example.voice.SystemControlTarget
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

val VOICELOCK_ENROLLMENT_PHRASES = listOf(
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
    val accessibilityConnected: Boolean = false,
    val notificationsGranted: Boolean = false,
    val batteryUnrestricted: Boolean = false
)

data class DiagnosticCheckState(
    val isTestingMic: Boolean = false,
    val micTestLiveRms: Float = 0f,
    val micTestStatus: String? = null,
    val micTestPassed: Boolean? = null,
    val accessibilityTestStatus: String? = null,
    val accessibilityTestPassed: Boolean? = null
)

data class FailedCommandEntry(
    val commandText: String,
    val reason: String,
    val timestampMillis: Long = System.currentTimeMillis()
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
    val pendingPostPickAction: WhatsAppMediaActionPlaceholder? = null,
    val pendingShareTargetName: String? = null,
    val isWorking: Boolean = false
)

typealias WhatsAppMediaActionPlaceholder = com.example.messaging.WhatsAppMediaAction

/**
 * Thin lifecycle wrapper over the Application-scoped [NexusAgentRuntime].
 *
 * Closing or minimizing the dashboard never destroys the running speech engine, TTS engine,
 * VoiceLock state, or floating overlay service.
 */
class NexusViewModel(application: Application) : AndroidViewModel(application) {

    private val runtime = NexusAgentRuntime.getInstance(application)

    val deviceController: NexusDeviceController get() = runtime.deviceController
    val gestureController: HandGestureController get() = runtime.gestureController
    val contextManager: NexusContextManager get() = runtime.contextManager

    val speechFallbackEvents: SharedFlow<Intent> = runtime.speechFallbackEvents
    val photoPickerEvents: SharedFlow<WhatsAppMediaType> = runtime.photoPickerEvents
    val folderPickerEvents: SharedFlow<Unit> = runtime.folderPickerEvents
    val deviceStepUpEvents: SharedFlow<PendingStepUpCommand> = runtime.deviceStepUpEvents

    val settings: StateFlow<NexusSettings> = runtime.settings
    val permittedApps: StateFlow<Set<String>> = runtime.permittedApps
    val ownerProfile: StateFlow<OwnerVoiceProfile?> = runtime.ownerProfile
    val contactAliases: StateFlow<List<DecryptedContactAlias>> = runtime.contactAliases
    val auditLogs: StateFlow<List<DecryptedAuditEntry>> = runtime.auditLogs
    val speechState: StateFlow<SpeechEngineState> = runtime.speechState
    val isSpeaking: StateFlow<Boolean> = runtime.isSpeaking
    val isAgentSessionActive: StateFlow<Boolean> = runtime.isAgentSessionActive

    val installedApps: StateFlow<List<InstalledAppInfo>> = runtime.installedApps
    val appIcons: StateFlow<Map<String, ImageBitmap>> = runtime.appIcons
    val permissions: StateFlow<PermissionSnapshot> = runtime.permissions
    val lastExecution: StateFlow<LastExecutionCard?> = runtime.lastExecution
    val pendingConfirmation: StateFlow<PendingConfirmationUi?> = runtime.pendingConfirmation
    val lastPipelineLatencyMs: StateFlow<Long?> = runtime.lastPipelineLatencyMs
    val lastGesture: StateFlow<DetectedGesture?> = runtime.lastGesture
    val enrollmentState: StateFlow<VoiceEnrollmentState> = runtime.enrollmentState
    val speakerAuth: StateFlow<SpeakerAuthStatus> = runtime.speakerAuth
    val selfTestResult: StateFlow<SecuritySelfTestResult?> = runtime.selfTestResult
    val batteryPercent: StateFlow<Int> = runtime.batteryPercent
    val torchOn: StateFlow<Boolean> = runtime.torchOn
    val isEditSessionUnlocked: StateFlow<Boolean> = runtime.isEditSessionUnlocked
    val installedMessagingPlatforms: StateFlow<Map<SocialPlatform, String?>> = runtime.installedMessagingPlatforms
    val whatsappMediaState: StateFlow<ActiveWhatsAppMediaUi> = runtime.whatsappMediaState
    val isInternetAvailable: StateFlow<Boolean> = runtime.isInternetAvailable
    val contextDashboard: StateFlow<ContextDashboardUiState> = runtime.contextDashboard
    val diagnostics: StateFlow<DiagnosticCheckState> = runtime.diagnostics
    val pinnedFavorites: StateFlow<List<String>> = runtime.pinnedFavorites
    val failedCommands: StateFlow<List<FailedCommandEntry>> = runtime.failedCommands
    val lastCrashSnapshot: StateFlow<com.example.LocalCrashSnapshot?> = runtime.lastCrashSnapshot
    val routines: StateFlow<List<NexusRoutine>> = runtime.routines
    val historyRetentionHours: StateFlow<Int> = runtime.historyRetentionHours

    fun refreshSystemSnapshot() = runtime.refreshSystemSnapshot()
    fun runMicDiagnosticTest() = runtime.runMicDiagnosticTest()
    fun runAccessibilityDiagnosticTest() = runtime.runAccessibilityDiagnosticTest()
    fun togglePinnedFavorite(commandText: String) = runtime.togglePinnedFavorite(commandText)
    fun removePinnedFavorite(commandText: String) = runtime.removePinnedFavorite(commandText)
    fun dismissFailedCommand(commandText: String) = runtime.dismissFailedCommand(commandText)
    fun clearAllFailedCommands() = runtime.clearAllFailedCommands()
    fun dismissCrashReport() = runtime.dismissCrashReport()
    fun setStrictOnDeviceOnly(enabled: Boolean) = runtime.setStrictOnDeviceOnly(enabled)
    fun setFloatingMicSizeDp(sizeDp: Int) = runtime.setFloatingMicSizeDp(sizeDp)
    fun setFloatingMicIdleOpacity(opacity: Float) = runtime.setFloatingMicIdleOpacity(opacity)
    fun setFloatingMicAutoEdgeSnap(enabled: Boolean) = runtime.setFloatingMicAutoEdgeSnap(enabled)
    fun saveCustomRoutine(routine: NexusRoutine) = runtime.saveCustomRoutine(routine)
    fun deleteCustomRoutine(routineId: String) = runtime.deleteCustomRoutine(routineId)
    fun runRoutine(routine: NexusRoutine) = runtime.runRoutine(routine)
    fun setHistoryRetentionHours(hours: Int) = runtime.setHistoryRetentionHours(hours)
    fun clearCommandHistory() = runtime.clearCommandHistory()
    suspend fun exportEncryptedBackup(password: String): Result<String> = runtime.exportEncryptedBackup(password)
    suspend fun importEncryptedBackup(blob: String, password: String): Result<String> = runtime.importEncryptedBackup(blob, password)
    fun loadInstalledApps() = runtime.loadInstalledApps()
    fun toggleAppPermission(packageName: String) = runtime.toggleAppPermission(packageName)
    fun grantAllInstalledApps() = runtime.grantAllInstalledApps()
    fun revokeAllInstalledApps() = runtime.revokeAllInstalledApps()
    fun grantAndLaunchApp(packageName: String, label: String) = runtime.grantAndLaunchApp(packageName, label)

    fun toggleListening() = runtime.toggleListening()
    fun startListening() = runtime.startListening()
    fun stopSpeaking() = runtime.stopSpeaking()
    fun activateAgentAndListen() = runtime.activateAgentAndListen()
    fun onSpeechFallbackResult(matches: List<String>?) = runtime.onSpeechFallbackResult(matches)
    fun processTextCommand(rawInput: String) = runtime.processTextCommand(rawInput)
    fun completeStepUpAuth(approved: Boolean) = runtime.completeStepUpAuth(approved)

    fun changeDraftStyle(newStyle: MessageOutputStyle) = runtime.changeDraftStyle(newStyle)
    fun shortenDraftMessage() = runtime.shortenDraftMessage()
    fun requestDraftRedictate() = runtime.requestDraftRedictate()
    fun confirmPendingAction() = runtime.confirmPendingAction()
    fun selectAmbiguousContact(name: String, phoneNumber: String) = runtime.selectAmbiguousContact(name, phoneNumber)
    fun cancelPendingAction() = runtime.cancelPendingAction()

    fun requestMediaPicker(mediaType: WhatsAppMediaType = WhatsAppMediaType.ANY) = runtime.requestMediaPicker(mediaType)
    fun requestWhatsAppFolderLink() = runtime.requestWhatsAppFolderLink()
    fun onWhatsAppFolderLinked(uri: Uri?) = runtime.onWhatsAppFolderLinked(uri)
    fun onMediaPickedFromPicker(uri: Uri?) = runtime.onMediaPickedFromPicker(uri)
    fun selectMediaCandidate(candidate: WhatsAppMediaCandidate) = runtime.selectMediaCandidate(candidate)
    fun saveActiveMediaToGallery() = runtime.saveActiveMediaToGallery()
    fun openActiveMediaInGallery() = runtime.openActiveMediaInGallery()
    fun shareActiveMediaOnWhatsApp(targetContactName: String? = null) = runtime.shareActiveMediaOnWhatsApp(targetContactName)
    fun openSuggestedChatMedia(contactName: String, phoneNumber: String) = runtime.openSuggestedChatMedia(contactName, phoneNumber)
    fun clearActiveWhatsAppMedia() = runtime.clearActiveWhatsAppMedia()

    fun executeQuickSystemControl(target: SystemControlTarget) = runtime.executeQuickSystemControl(target)
    fun handleDetectedGesture(gesture: DetectedGesture) = runtime.handleDetectedGesture(gesture)

    fun recordEnrollmentSample() = runtime.recordEnrollmentSample()
    fun verifyOwnerVoiceNow() = runtime.verifyOwnerVoiceNow()
    fun lockVoiceSession() = runtime.lockVoiceSession()
    fun deleteOwnerVoiceprint() = runtime.deleteOwnerVoiceprint()

    fun saveContactAlias(alias: String, targetName: String, phone: String) = runtime.saveContactAlias(alias, targetName, phone)
    fun deleteContactAlias(id: Long) = runtime.deleteContactAlias(id)
    fun updateWakeWord(word: String) = runtime.updateWakeWord(word)
    fun setOwnerVoiceLock(enabled: Boolean) = runtime.setOwnerVoiceLock(enabled)
    fun setVoiceLockStrictMode(strict: Boolean) = runtime.setVoiceLockStrictMode(strict)
    fun setVoiceLockConsent(accepted: Boolean) = runtime.setVoiceLockConsent(accepted)
    fun isDeviceScreenLockSet(): Boolean = runtime.isDeviceScreenLockSet()
    fun setOwnerEditLock(enabled: Boolean) = runtime.setOwnerEditLock(enabled)
    fun unlockEditSession() = runtime.unlockEditSession()
    fun lockEditSession() = runtime.lockEditSession()
    fun setProximityWave(enabled: Boolean) = runtime.setProximityWave(enabled)
    fun setWristFlick(enabled: Boolean) = runtime.setWristFlick(enabled)
    fun setSpeechLanguage(code: String) = runtime.setSpeechLanguage(code)
    fun setAutoSendMessages(enabled: Boolean) = runtime.setAutoSendMessages(enabled)
    fun toggleBackgroundService(enable: Boolean) = runtime.toggleBackgroundService(enable)
    fun runSecuritySelfTest() = runtime.runSecuritySelfTest()
    fun wipeAllVaultData() = runtime.wipeAllVaultData()
    fun clearConversationContext() = runtime.clearConversationContext()
}
