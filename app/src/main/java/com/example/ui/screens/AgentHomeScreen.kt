package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.context.ContextDashboardUiState
import com.example.data.NexusSettings
import com.example.LocalCrashSnapshot
import com.example.gesture.DetectedGesture
import com.example.messaging.MessageOutputStyle
import com.example.messaging.WhatsAppMediaCandidate
import com.example.messaging.WhatsAppMediaType
import com.example.routines.NexusRoutine
import com.example.security.VoiceLockSecurityLayer
import com.example.ui.ActiveWhatsAppMediaUi
import com.example.ui.DiagnosticCheckState
import com.example.data.DecryptedAuditEntry
import com.example.ui.FailedCommandEntry
import com.example.ui.LastExecutionCard
import com.example.ui.PendingConfirmationUi
import com.example.ui.PermissionSnapshot
import com.example.ui.SpeakerAuthStatus
import com.example.ui.components.AgentRenameDialog
import com.example.ui.components.CommandHistoryCard
import com.example.ui.components.CrashRecoveryBanner
import com.example.ui.components.FavoritesAndRetryCard
import com.example.ui.components.RoutinesCard
import com.example.ui.components.SetupChecklistCard
import com.example.ui.components.VoiceTriggerOrb
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CinzelFamily
import com.example.ui.theme.GoldContainer
import com.example.voice.SpeechEngineState
import com.example.voice.SystemControlTarget
import com.example.voice.VoicePipelinePhase

@Composable
fun AgentHomeScreen(
    settings: NexusSettings,
    speechState: SpeechEngineState,
    isSpeaking: Boolean,
    pendingConfirmation: PendingConfirmationUi?,
    lastPipelineLatencyMs: Long?,
    speakerAuth: SpeakerAuthStatus,
    hasEnrolledVoice: Boolean,
    lastExecution: LastExecutionCard?,
    lastGesture: DetectedGesture?,
    permissions: PermissionSnapshot,
    permittedAppsCount: Int,
    torchOn: Boolean,
    hasProximitySensor: Boolean,
    hasAccelSensor: Boolean,
    onOrbClick: () -> Unit,
    onStopSpeaking: () -> Unit,
    onConfirmPending: () -> Unit,
    onCancelPending: () -> Unit,
    onSelectDisambiguatedContact: (String, String) -> Unit,
    onChangeDraftStyle: (MessageOutputStyle) -> Unit,
    onShortenDraft: () -> Unit,
    onChangeDraftMessage: () -> Unit,
    onSelectSpeechLanguage: (String) -> Unit,
    onSetAutoSendMessages: (Boolean) -> Unit,
    onRunCommand: (String) -> Unit,
    onVerifyOwnerNow: () -> Unit,
    onLockSession: () -> Unit,
    onUpdateWakeWord: (String) -> Unit,
    onToggleBackgroundService: (Boolean) -> Unit,
    onSetProximityWave: (Boolean) -> Unit,
    onSetWristFlick: (Boolean) -> Unit,
    onSystemControl: (SystemControlTarget) -> Unit,
    onGrantAndLaunchBlockedApp: (String, String) -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestContactsAndCall: () -> Unit,
    onToggleFloatingHomeMic: (Boolean) -> Unit,
    whatsappMediaState: ActiveWhatsAppMediaUi = ActiveWhatsAppMediaUi(),
    onPickMedia: () -> Unit = {},
    onLinkWhatsAppFolder: () -> Unit = {},
    onSelectMediaCandidate: (WhatsAppMediaCandidate) -> Unit = {},
    onSaveActiveMediaToGallery: () -> Unit = {},
    onOpenActiveMediaInGallery: () -> Unit = {},
    onShareActiveMediaOnWhatsApp: () -> Unit = {},
    onOpenSuggestedChatMedia: (String, String) -> Unit = { _, _ -> },
    onClearActiveMedia: () -> Unit = {},
    onOpenAccessibilitySettings: () -> Unit = {},
    diagnostics: DiagnosticCheckState = DiagnosticCheckState(),
    onOpenOverlaySettings: () -> Unit = {},
    onOpenBatterySettings: () -> Unit = {},
    onTestMic: () -> Unit = {},
    onTestAccessibility: () -> Unit = {},
    contextDashboard: ContextDashboardUiState = ContextDashboardUiState(),
    onClearContext: () -> Unit = {},
    pinnedFavorites: List<String> = emptyList(),
    failedCommands: List<FailedCommandEntry> = emptyList(),
    lastCrashSnapshot: LocalCrashSnapshot? = null,
    onTogglePinFavorite: (String) -> Unit = {},
    onRemoveFavorite: (String) -> Unit = {},
    onDismissFailedCommand: (String) -> Unit = {},
    onClearAllFailedCommands: () -> Unit = {},
    onDismissCrashReport: () -> Unit = {},
    routines: List<NexusRoutine> = emptyList(),
    onRunRoutine: (NexusRoutine) -> Unit = {},
    onSaveRoutine: (NexusRoutine) -> Unit = {},
    onDeleteRoutine: (String) -> Unit = {},
    notificationListenerGranted: Boolean = false,
    onOpenNotificationListenerSettings: () -> Unit = {},
    auditLogs: List<DecryptedAuditEntry> = emptyList(),
    historyRetentionHours: Int = 168,
    onSetHistoryRetentionHours: (Int) -> Unit = {},
    onClearHistory: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var commandDraft by remember { mutableStateOf("") }
    var showWakeWordDialog by remember { mutableStateOf(false) }

    val isLocked = settings.ownerVoiceLockEnabled && hasEnrolledVoice && !speakerAuth.isSessionUnlocked

    // Shared 60fps sweeping gradient phase driving smooth background animations on buttons
    val shimmerTransition = rememberInfiniteTransition(label = "btn_bg_shimmer")
    val shimmerPhase by shimmerTransition.animateFloat(
        initialValue = -0.4f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "btn_shimmer_phase"
    )

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Minimalist Old-Money Header + Animated Background Agent Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showWakeWordDialog = true }
                        .padding(end = 8.dp, top = 2.dp, bottom = 2.dp)
                        .testTag("header_agent_name")
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = settings.wakeWord.uppercase(),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Rename agent",
                            tint = ChampagneGold,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.creator_mark).uppercase(),
                        fontFamily = CinzelFamily,
                        style = MaterialTheme.typography.labelSmall,
                        color = ChampagneGold
                    )
                }

                AnimatedButtonSurface(
                    shimmerPhase = shimmerPhase,
                    baseColor = if (permissions.backgroundServiceActive) GoldContainer
                    else MaterialTheme.colorScheme.surfaceContainer,
                    accentColor = if (permissions.backgroundServiceActive) ChampagneGold
                    else MaterialTheme.colorScheme.primary,
                    borderColor = if (permissions.backgroundServiceActive) ChampagneGold.copy(alpha = 0.75f)
                    else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(20.dp),
                    onClick = {
                        val next = !permissions.backgroundServiceActive
                        if (next) onRequestNotificationPermission()
                        onToggleBackgroundService(next)
                    },
                    modifier = Modifier.testTag("background_agent_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = "Background agent",
                            tint = if (permissions.backgroundServiceActive) ChampagneGold
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = if (permissions.backgroundServiceActive) "AGENT ON" else "AGENT OFF",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (permissions.backgroundServiceActive) ChampagneGold
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Wake Word + Permitted Apps Badge
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AnimatedButtonSurface(
                    shimmerPhase = shimmerPhase,
                    baseColor = MaterialTheme.colorScheme.surfaceContainer,
                    accentColor = MaterialTheme.colorScheme.primary,
                    borderColor = MaterialTheme.colorScheme.outline,
                    shape = RoundedCornerShape(20.dp),
                    onClick = { showWakeWordDialog = true },
                    modifier = Modifier.testTag("wake_word_chip")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Agent: \"${settings.wakeWord}\" • Rename",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit wake word",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Text(
                        text = "$permittedAppsCount APPS TICKED",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }

                if (hasEnrolledVoice && settings.ownerVoiceLockEnabled) {
                    Surface(
                        color = if (isLocked) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { if (isLocked) onVerifyOwnerNow() else onLockSession() }
                            .testTag("home_voicelock_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isLocked) Icons.Rounded.Lock else Icons.Rounded.VerifiedUser,
                                contentDescription = "VoiceLock status",
                                tint = if (isLocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            val simSuffix = speakerAuth.lastSimilarityPercent?.let { " $it%" }.orEmpty()
                            Text(
                                text = if (isLocked) "VOICELOCK" else "OWNER$simSuffix",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isLocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Letter-Free Animated Voice Core (tapping listens & runs parallel VoiceLock per command)
            VoiceTriggerOrb(
                isListening = speechState.isListening || speakerAuth.isVerifying,
                isLocked = isLocked,
                rmsLevel = if (speakerAuth.isVerifying) speakerAuth.liveRms else speechState.rmsNormalized,
                onClick = {
                    if (!permissions.micGranted) {
                        onRequestMicPermission()
                    } else {
                        onOrbClick()
                    }
                }
            )

            // Observable VoiceLock Pipeline Stage Pill
            val inPipeline = speechState.isListening ||
                speechState.isMicHardwareActive ||
                speakerAuth.isVerifying ||
                speechState.phase == VoicePipelinePhase.VERIFYING_SPEAKER ||
                speechState.phase == VoicePipelinePhase.UNDERSTANDING ||
                speechState.phase == VoicePipelinePhase.EXECUTING
            if (inPipeline || speechState.phase == VoicePipelinePhase.REJECTED) {
                Surface(
                    color = when {
                        speechState.isMicHardwareActive || speechState.isListening -> MaterialTheme.colorScheme.errorContainer
                        speechState.phase == VoicePipelinePhase.REJECTED -> MaterialTheme.colorScheme.errorContainer
                        else -> GoldContainer
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.padding(bottom = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (speechState.isListening || speechState.isMicHardwareActive) Icons.Rounded.Mic else Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = if (speechState.isListening || speechState.isMicHardwareActive || speechState.phase == VoicePipelinePhase.REJECTED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                ChampagneGold
                            },
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = when {
                                speakerAuth.isVerifying -> "VERIFYING VOICEPRINT"
                                speechState.isListening || speechState.isMicHardwareActive -> "MIC ACTIVE • ${speechState.activeLocaleTag.uppercase()}"
                                else -> speechState.phase.badgeLabel
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (speechState.isListening || speechState.isMicHardwareActive || speechState.phase == VoicePipelinePhase.REJECTED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                ChampagneGold
                            }
                        )
                    }
                }
            }

            Text(
                text = when {
                    !permissions.micGranted -> "Tap orb to enable voice agent"
                    speakerAuth.isVerifying -> speakerAuth.message
                    speechState.isListening && speechState.partialText.isNotBlank() ->
                        "\"${speechState.partialText}\""
                    speechState.isListening -> "Listening (${speechState.activeLocaleTag})..."
                    speechState.phase == VoicePipelinePhase.VERIFYING_SPEAKER -> "Verifying speaker & anti-spoofing..."
                    speechState.phase == VoicePipelinePhase.UNDERSTANDING -> "Understanding command..."
                    speechState.phase == VoicePipelinePhase.EXECUTING -> "Executing securely..."
                    speechState.phase == VoicePipelinePhase.AWAITING_CONFIRMATION -> "Awaiting confirmation..."
                    isSpeaking -> "Speaking... (Tap Stop or Orb to interrupt)"
                    speechState.errorMessage != null -> speechState.errorMessage
                    isLocked -> "VoiceLock Armed • Tap orb to speak & auto-verify"
                    else -> "Tap orb & speak in Hindi, Hinglish, or English"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = when {
                    speechState.phase == VoicePipelinePhase.REJECTED || speechState.errorMessage != null -> MaterialTheme.colorScheme.error
                    speechState.isListening ||
                        speechState.phase == VoicePipelinePhase.VERIFYING_SPEAKER ||
                        speechState.phase == VoicePipelinePhase.UNDERSTANDING ||
                        speechState.phase == VoicePipelinePhase.EXECUTING -> MaterialTheme.colorScheme.primary
                    speechState.phase == VoicePipelinePhase.AWAITING_CONFIRMATION || isSpeaking || isLocked -> ChampagneGold
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Speech Language Mode Selector + Interrupt TTS chip
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val langLabel = when (settings.speechLanguageCode) {
                    "hi-IN" -> "HI-IN • हिन्दी"
                    "en-IN" -> "EN-IN • India"
                    else -> "AUTO • HI/EN"
                }
                val nextLang = when (settings.speechLanguageCode) {
                    "AUTO" -> "hi-IN"
                    "hi-IN" -> "en-IN"
                    else -> "AUTO"
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelectSpeechLanguage(nextLang) }
                        .testTag("speech_language_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Translate,
                            contentDescription = "Switch voice language",
                            tint = ChampagneGold,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = langLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (lastPipelineLatencyMs != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            text = "${lastPipelineLatencyMs}ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }

                if (isSpeaking) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(onClick = onStopSpeaking)
                            .testTag("stop_speaking_btn")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "Stop speaking",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Stop Voice",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            if (lastGesture != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Gesture: ${lastGesture.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = ChampagneGold
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Single Clean Command Input Bar
            OutlinedTextField(
                value = commandDraft,
                onValueChange = { commandDraft = it },
                placeholder = {
                    Text(
                        text = "Call Papa Jii • Search Google • Open Instagram",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedBorderColor = ChampagneGold,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                ),
                leadingIcon = {
                    IconButton(
                        onClick = {
                            if (!permissions.micGranted) onRequestMicPermission() else onOrbClick()
                        },
                        modifier = Modifier.testTag("input_mic_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "Voice listen",
                            tint = if (speechState.isListening) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                trailingIcon = {
                    IconButton(
                        onClick = {
                            if (commandDraft.isNotBlank()) {
                                onRunCommand(commandDraft)
                                commandDraft = ""
                            }
                        },
                        modifier = Modifier.testTag("send_command_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Run command",
                            tint = ChampagneGold
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (commandDraft.isNotBlank()) {
                            onRunCommand(commandDraft)
                            commandDraft = ""
                        }
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("command_input_field")
            )

            Spacer(modifier = Modifier.height(12.dp))

            CrashRecoveryBanner(
                crashSnapshot = lastCrashSnapshot,
                onDismiss = onDismissCrashReport
            )

            if (lastCrashSnapshot != null) {
                Spacer(modifier = Modifier.height(10.dp))
            }

            SetupChecklistCard(
                permissions = permissions,
                diagnostics = diagnostics,
                onRequestMic = onRequestMicPermission,
                onOpenOverlaySettings = onOpenOverlaySettings,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onRequestContactsAndCall = onRequestContactsAndCall,
                onRequestNotifications = onRequestNotificationPermission,
                onOpenBatterySettings = onOpenBatterySettings,
                onTestMic = onTestMic,
                onTestAccessibility = onTestAccessibility,
                notificationListenerGranted = notificationListenerGranted,
                onOpenNotificationListenerSettings = onOpenNotificationListenerSettings
            )

            if (pinnedFavorites.isNotEmpty() || failedCommands.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                FavoritesAndRetryCard(
                    favorites = pinnedFavorites,
                    failedCommands = failedCommands,
                    onRunCommand = onRunCommand,
                    onRemoveFavorite = onRemoveFavorite,
                    onDismissFailed = onDismissFailedCommand,
                    onClearAllFailed = onClearAllFailedCommands
                )
            }

            if (routines.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                RoutinesCard(
                    routines = routines,
                    onRunRoutine = onRunRoutine,
                    onSaveRoutine = onSaveRoutine,
                    onDeleteRoutine = onDeleteRoutine
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            CommandHistoryCard(
                entries = auditLogs,
                retentionHours = historyRetentionHours,
                onSetRetentionHours = onSetHistoryRetentionHours,
                onClearHistory = onClearHistory,
                onRunCommand = onRunCommand
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Instant 1-Tap Agent Task Chips with Animated Shimmer Backgrounds
            val quickTasks = remember(settings.wakeWord) {
                listOf(
                    "Next reel",
                    "Explore page kholo",
                    "Instagram ke saved reels kholo",
                    "Instagram archive kholo",
                    "WhatsApp status kholo",
                    "Papa ka status kholo",
                    "Papa ne jo latest photo bheji hai, use kholo",
                    "Gallery mein meri saved WhatsApp photo dikhao",
                    "WhatsApp par Papa ko Hinglish mein message bhejo: Main ghar aa raha hoon",
                    "Call Papa Jii",
                    "Hey ${settings.wakeWord} open Instagram",
                    "Search Google for latest tech"
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickTasks.forEachIndexed { idx, sample ->
                    val phaseOffset = (shimmerPhase + idx * 0.14f) % 1.8f - 0.4f
                    AnimatedButtonSurface(
                        shimmerPhase = phaseOffset,
                        baseColor = MaterialTheme.colorScheme.surfaceContainer,
                        accentColor = if (idx % 2 == 0) ChampagneGold else MaterialTheme.colorScheme.primary,
                        borderColor = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(14.dp),
                        onClick = { onRunCommand(sample) }
                    ) {
                        Text(
                            text = sample,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Live Context & Session HUD Card
            ContextSessionHudCard(
                dashboard = contextDashboard,
                onClearContext = onClearContext
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Safety Confirmation / Social Messaging Draft / Contact Disambiguation Card
            AnimatedVisibility(visible = pendingConfirmation != null, enter = fadeIn(), exit = fadeOut()) {
                pendingConfirmation?.let { pending ->
                    val draft = pending.messageDraft
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                        border = BorderStroke(1.2.dp, ChampagneGold.copy(alpha = 0.75f)),
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            .testTag("pending_confirmation_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (draft != null && pending.autoSendUponSelection && pending.candidates.size > 1) {
                                Text(
                                    text = "RECIPIENT CHECK • ${draft.platform.displayName.uppercase()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChampagneGold
                                )
                                Text(
                                    text = "Multiple contacts match \"${draft.recipientQuery}\" — choose exact recipient to open ${draft.platform.displayName}:",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                pending.candidates.forEachIndexed { idx, (name, phone) ->
                                    FilledTonalButton(
                                        onClick = { onSelectDisambiguatedContact(name, phone) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("disambiguate_contact_$idx")
                                    ) {
                                        Text("$name • $phone")
                                    }
                                }
                                OutlinedButton(
                                    onClick = onCancelPending,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("cancel_action_btn")
                                ) {
                                    Text("Cancel")
                                }
                            } else if (draft != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = GoldContainer,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.45f))
                                    ) {
                                        Text(
                                            text = "${draft.platform.displayName.uppercase()} DRAFT",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ChampagneGold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                    Surface(
                                        color = if (draft.isPlatformInstalled) MaterialTheme.colorScheme.secondaryContainer
                                        else MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text(
                                            text = if (draft.isPlatformInstalled) "App Ready" else "Not Installed",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (draft.isPlatformInstalled) MaterialTheme.colorScheme.secondary
                                            else MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                val handleDisplay = draft.phoneOrHandle?.let { " ($it)" }.orEmpty()
                                Text(
                                    text = "To: ${draft.selectedContactName}$handleDisplay",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                if (pending.candidates.size > 1) {
                                    Text(
                                        text = "Multiple contacts match \"${draft.recipientQuery}\" — pick exact contact:",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    pending.candidates.forEachIndexed { idx, (name, phone) ->
                                        FilledTonalButton(
                                            onClick = { onSelectDisambiguatedContact(name, phone) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("disambiguate_contact_$idx")
                                        ) {
                                            Text("$name • $phone")
                                        }
                                    }
                                }

                                // Language / Style Switcher Chips (Hinglish default, English, Hindi)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    MessageOutputStyle.entries.forEach { styleOption ->
                                        val selected = draft.style == styleOption
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onChangeDraftStyle(styleOption) },
                                            label = {
                                                Text(
                                                    text = styleOption.label,
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = GoldContainer,
                                                selectedLabelColor = ChampagneGold
                                            ),
                                            modifier = Modifier.testTag("draft_style_${styleOption.name.lowercase()}")
                                        )
                                    }
                                }

                                // Draft Message Preview Box
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (draft.isConverting) {
                                            LinearProgressIndicator(
                                                modifier = Modifier.fillMaxWidth(),
                                                color = ChampagneGold
                                            )
                                        }
                                        Text(
                                            text = when {
                                                draft.awaitingDictationForBody ->
                                                    "Tap the mic (or type above) and say your message for ${draft.selectedContactName}."
                                                draft.preparedMessage.isBlank() -> "Preparing message..."
                                                else -> draft.preparedMessage
                                            },
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = if (draft.awaitingDictationForBody)
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.testTag("draft_preview_text")
                                        )
                                    }
                                }

                                Text(
                                    text = draft.capabilityNote,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = onShortenDraft,
                                        enabled = !draft.awaitingDictationForBody && draft.preparedMessage.isNotBlank() && !draft.isConverting,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("draft_shorter_btn")
                                    ) {
                                        Text("Shorter", maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = onChangeDraftMessage,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("draft_change_btn")
                                    ) {
                                        Text("Change", maxLines = 1)
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = onCancelPending,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("cancel_action_btn")
                                    ) {
                                        Text("Cancel")
                                    }
                                    Button(
                                        onClick = onConfirmPending,
                                        enabled = !draft.awaitingDictationForBody &&
                                            draft.preparedMessage.isNotBlank() &&
                                            pending.candidates.size <= 1 &&
                                            !draft.isConverting &&
                                            draft.isPlatformInstalled,
                                        modifier = Modifier
                                            .weight(1.4f)
                                            .testTag("confirm_action_btn")
                                    ) {
                                        Text(
                                            text = "Open ${draft.platform.displayName}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = "Safety Check",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChampagneGold
                                )
                                Text(
                                    text = pending.summary,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (pending.candidates.size > 1) {
                                    pending.candidates.forEachIndexed { idx, (name, phone) ->
                                        FilledTonalButton(
                                            onClick = { onSelectDisambiguatedContact(name, phone) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("disambiguate_contact_$idx")
                                        ) {
                                            Text("$name • $phone")
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = onCancelPending,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("cancel_action_btn")
                                    ) {
                                        Text("Cancel")
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = onCancelPending,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("cancel_action_btn")
                                        ) {
                                            Text("Cancel")
                                        }
                                        Button(
                                            onClick = onConfirmPending,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("confirm_action_btn")
                                        ) {
                                            Text("Confirm")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Execution Result Card
            AnimatedVisibility(visible = lastExecution != null, enter = fadeIn(), exit = fadeOut()) {
                lastExecution?.let { exec ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        border = BorderStroke(
                            1.dp,
                            if (exec.result.success) MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                        ),
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("execution_result_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    color = if (exec.result.success) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (exec.result.success) MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                                        else MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                                    ),
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (exec.result.success) Icons.Rounded.CheckCircle
                                            else Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = if (exec.result.success) MaterialTheme.colorScheme.secondary
                                            else MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = exec.result.title,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    val metaParts = buildList {
                                        add(exec.sourceLabel)
                                        exec.latencyMs?.let { add("${it}ms") }
                                        exec.confidencePercent?.let { add("${it}%") }
                                    }
                                    Text(
                                        text = metaParts.joinToString(" • "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ChampagneGold
                                    )
                                }
                                if (exec.commandText.isNotBlank()) {
                                    val isPinned = pinnedFavorites.any {
                                        it.equals(exec.commandText.trim(), ignoreCase = true)
                                    }
                                    IconButton(
                                        onClick = { onTogglePinFavorite(exec.commandText) },
                                        modifier = Modifier.testTag("pin_last_command_btn")
                                    ) {
                                        Icon(
                                            imageVector = if (isPinned) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                            contentDescription = if (isPinned) "Unpin favorite command" else "Pin favorite command",
                                            tint = if (isPinned) ChampagneGold else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                text = exec.result.detail,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            exec.voiceLockDecision?.let { gate ->
                                if (gate.speakerSimilarity != null || gate.antiSpoof != null || gate.failedLayer != null) {
                                    Surface(
                                        color = if (gate.authorized) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                                        else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Shield,
                                                contentDescription = "VoiceLock layers",
                                                tint = if (gate.authorized) MaterialTheme.colorScheme.secondary
                                                else MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            val simTxt = gate.speakerSimilarity?.let { "Match ${(it * 100).toInt()}%" }
                                            val livTxt = gate.antiSpoof?.let { "Liveness ${(it.livenessScore * 100).toInt()}%" }
                                            val layerSummary = listOfNotNull(simTxt, livTxt, gate.failedLayer?.let { "Failed L${it.layerNumber}" })
                                                .ifEmpty { listOf(gate.userMessage) }
                                                .joinToString(" • ")
                                            Text(
                                                text = "VoiceLock: $layerSummary",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (gate.authorized) MaterialTheme.colorScheme.secondary
                                                else MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                            }

                            if (!exec.result.success &&
                                exec.voiceLockDecision?.failedLayer == VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY &&
                                hasEnrolledVoice &&
                                settings.ownerVoiceLockEnabled
                            ) {
                                FilledTonalButton(
                                    onClick = onVerifyOwnerNow,
                                    modifier = Modifier.testTag("verify_voicelock_inline_btn")
                                ) {
                                    Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Verify Owner Voiceprint Now")
                                }
                            }

                            if (exec.result.ambiguousContacts.isNotEmpty()) {
                                val isSocialSelect = exec.intentLabel.startsWith("Instagram") ||
                                    exec.intentLabel.startsWith("WhatsApp")
                                exec.result.ambiguousContacts.forEachIndexed { idx, (name, phone) ->
                                    val choiceLabel = if (isSocialSelect) {
                                        if (name == phone || phone.isBlank()) "Select $name" else "Select $name ($phone)"
                                    } else {
                                        "Call $name ($phone)"
                                    }
                                    FilledTonalButton(
                                        onClick = { onSelectDisambiguatedContact(name, phone) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("result_contact_choice_$idx")
                                    ) {
                                        Text(choiceLabel)
                                    }
                                }
                            } else if (exec.result.blockedPackageName != null && exec.result.blockedAppLabel != null) {
                                FilledTonalButton(
                                    onClick = {
                                        onGrantAndLaunchBlockedApp(
                                            exec.result.blockedPackageName,
                                            exec.result.blockedAppLabel
                                        )
                                    },
                                    modifier = Modifier.testTag("grant_and_open_btn")
                                ) {
                                    Text("Grant Green-Tick & Open ${exec.result.blockedAppLabel}")
                                }
                            } else if (exec.result.needsAccessibilitySetup) {
                                FilledTonalButton(
                                    onClick = onOpenAccessibilitySettings,
                                    modifier = Modifier.testTag("enable_instagram_accessibility_btn")
                                ) {
                                    Text("Enable Context Accessibility Control")
                                }
                            } else if (exec.result.needsPermission != null) {
                                FilledTonalButton(onClick = onRequestContactsAndCall) {
                                    Text("Grant Contacts & Call Access")
                                }
                            }
                            if (!exec.result.success && exec.commandText.isNotBlank()) {
                                FilledTonalButton(
                                    onClick = { onRunCommand(exec.commandText) },
                                    modifier = Modifier.testTag("retry_last_command_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "Retry command",
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Retry Command")
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // WhatsApp Status & Media Hub Card (shows active photo/video, multi-match picker, & folder/picker tools)
            val showExpandedMediaHub = whatsappMediaState.activeItem != null ||
                whatsappMediaState.candidateMatches.isNotEmpty() ||
                whatsappMediaState.suggestedChatContact != null ||
                whatsappMediaState.title.isNotBlank()

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(
                    1.dp,
                    if (showExpandedMediaHub) ChampagneGold.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("whatsapp_media_hub_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Collections,
                                contentDescription = null,
                                tint = ChampagneGold,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "WhatsApp Media & Gallery",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (showExpandedMediaHub) {
                            IconButton(
                                onClick = onClearActiveMedia,
                                modifier = Modifier.testTag("clear_media_hub_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear selected media",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    if (whatsappMediaState.isWorking) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = ChampagneGold
                        )
                    }

                    if (whatsappMediaState.title.isNotBlank()) {
                        Text(
                            text = whatsappMediaState.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = ChampagneGold
                        )
                    }
                    if (whatsappMediaState.subtitle.isNotBlank()) {
                        Text(
                            text = whatsappMediaState.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    whatsappMediaState.suggestedChatContact?.let { (contactName, phone) ->
                        FilledTonalButton(
                            onClick = { onOpenSuggestedChatMedia(contactName, phone) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_chat_media_btn")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Open $contactName's WhatsApp Chat Media", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    whatsappMediaState.activeItem?.let { active ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    color = GoldContainer,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.size(56.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        val thumb = whatsappMediaState.activeThumbnail
                                        if (thumb != null) {
                                            Image(
                                                bitmap = thumb,
                                                contentDescription = active.displayName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(
                                                imageVector = if (active.mediaType == WhatsAppMediaType.VIDEO) Icons.Rounded.VideoLibrary
                                                else Icons.Rounded.PhotoLibrary,
                                                contentDescription = active.mediaType.label,
                                                tint = ChampagneGold,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = active.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${active.mediaType.label} • ${active.sourceLabel}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ChampagneGold
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onSaveActiveMediaToGallery,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("save_media_gallery_btn")
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Save", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onOpenActiveMediaInGallery,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("open_media_gallery_btn")
                            ) {
                                Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("View", maxLines = 1)
                            }
                            Button(
                                onClick = onShareActiveMediaOnWhatsApp,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("share_media_whatsapp_btn")
                            ) {
                                Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Share", maxLines = 1)
                            }
                        }
                    }

                    if (whatsappMediaState.candidateMatches.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            whatsappMediaState.candidateMatches.take(5).forEachIndexed { idx, candidate ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onSelectMediaCandidate(candidate) }
                                        .testTag("media_match_item_$idx")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Surface(
                                            color = GoldContainer,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.size(40.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                val itemThumb = whatsappMediaState.matchThumbnails[candidate.uriString]
                                                if (itemThumb != null) {
                                                    Image(
                                                        bitmap = itemThumb,
                                                        contentDescription = candidate.displayName,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = if (candidate.mediaType == WhatsAppMediaType.VIDEO) Icons.Rounded.VideoLibrary
                                                        else Icons.Rounded.PhotoLibrary,
                                                        contentDescription = null,
                                                        tint = ChampagneGold,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = candidate.displayName,
                                                style = MaterialTheme.typography.bodySmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${candidate.mediaType.label} • ${candidate.sourceLabel}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onPickMedia,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("pick_photo_video_btn")
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pick Photo/Video", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = onLinkWhatsAppFolder,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("link_whatsapp_folder_btn")
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (whatsappMediaState.folderLinked) "Folder Linked ✓" else "Link WA Folder",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Quick Controls & Gestures Card with Animated Button Backdrops
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuickToggleChip(
                            label = if (torchOn) "Torch ON" else "Torch",
                            icon = if (torchOn) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                            active = torchOn,
                            shimmerPhase = shimmerPhase,
                            onClick = { onSystemControl(SystemControlTarget.FLASHLIGHT) },
                            modifier = Modifier.weight(1f)
                        )
                        QuickToggleChip(
                            label = "Wi-Fi",
                            icon = Icons.Rounded.Wifi,
                            active = false,
                            shimmerPhase = (shimmerPhase + 0.3f) % 1.8f - 0.4f,
                            onClick = { onSystemControl(SystemControlTarget.WIFI) },
                            modifier = Modifier.weight(1f)
                        )
                        QuickToggleChip(
                            label = "Data",
                            icon = Icons.Rounded.CellTower,
                            active = false,
                            shimmerPhase = (shimmerPhase + 0.6f) % 1.8f - 0.4f,
                            onClick = { onSystemControl(SystemControlTarget.MOBILE_DATA) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = GoldContainer,
                                border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Mic,
                                        contentDescription = null,
                                        tint = ChampagneGold,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text("Floating Home Mic", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = if (permissions.overlayGranted && permissions.backgroundServiceActive)
                                        "Drag to move • Drag to edge or hold to hide"
                                    else "Compact quick-access mic always on screen",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = permissions.overlayGranted && permissions.backgroundServiceActive,
                            onCheckedChange = onToggleFloatingHomeMic,
                            modifier = Modifier.testTag("floating_home_mic_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = GoldContainer,
                                border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = null,
                                        tint = ChampagneGold,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text("Auto-Send Voice Messages", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    text = if (settings.autoSendMessagesEnabled)
                                        "One command opens chat directly when recipient is verified"
                                    else "Always preview & confirm message drafts first",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = settings.autoSendMessagesEnabled,
                            onCheckedChange = onSetAutoSendMessages,
                            modifier = Modifier.testTag("auto_send_messages_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = GoldContainer,
                                border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Sensors,
                                        contentDescription = null,
                                        tint = ChampagneGold,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Wave to Listen", style = MaterialTheme.typography.bodyMedium)
                        }
                        Switch(
                            checked = settings.proximityWaveEnabled && hasProximitySensor,
                            enabled = hasProximitySensor,
                            onCheckedChange = onSetProximityWave
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.FlashlightOn,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Wrist Flick -> Torch", style = MaterialTheme.typography.bodyMedium)
                        }
                        Switch(
                            checked = settings.wristFlickEnabled && hasAccelSensor,
                            enabled = hasAccelSensor,
                            onCheckedChange = onSetWristFlick
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))
        }
    }

    if (showWakeWordDialog) {
        AgentRenameDialog(
            currentName = settings.wakeWord,
            onDismiss = { showWakeWordDialog = false },
            onSave = { updatedName ->
                onUpdateWakeWord(updatedName)
                showWakeWordDialog = false
            }
        )
    }
}

/**
 * Smooth 60fps animated gradient-sweep backdrop for interactive buttons & action pills.
 */
@Composable
private fun AnimatedButtonSurface(
    shimmerPhase: Float,
    baseColor: Color,
    accentColor: Color,
    borderColor: Color,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        color = Color.Transparent,
        shape = shape,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .clip(shape)
            .background(baseColor)
            .drawBehind {
                val width = size.width
                val height = size.height
                val sweepCenterX = width * shimmerPhase
                val band = width * 0.55f
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.Transparent,
                            accentColor.copy(alpha = 0.16f),
                            accentColor.copy(alpha = 0.06f),
                            Color.Transparent
                        ),
                        start = Offset(sweepCenterX - band, 0f),
                        end = Offset(sweepCenterX + band, height)
                    )
                )
            }
            .clickable(onClick = onClick)
    ) {
        content()
    }
}

@Composable
private fun QuickToggleChip(
    label: String,
    icon: ImageVector,
    active: Boolean,
    shimmerPhase: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedButtonSurface(
        shimmerPhase = shimmerPhase,
        baseColor = if (active) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        accentColor = if (active) MaterialTheme.colorScheme.primary else ChampagneGold,
        borderColor = if (active) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.outlineVariant,
        shape = RoundedCornerShape(12.dp),
        onClick = onClick,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ContextSessionHudCard(
    dashboard: ContextDashboardUiState,
    onClearContext: () -> Unit
) {
    val hasActiveContext = dashboard.turnCount > 0 ||
        dashboard.currentApp != "None" ||
        !dashboard.selectedEntity.isNullOrBlank()

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            1.dp,
            if (hasActiveContext) ChampagneGold.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("context_status_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        color = GoldContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(30.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Sensors,
                                contentDescription = "Live context monitor",
                                tint = ChampagneGold,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = if (dashboard.turnCount > 0) {
                                "Context & Session HUD (${dashboard.turnCount} turns)"
                            } else {
                                "Context & Session HUD"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (dashboard.accessibilityActive) {
                                "Accessibility: Active • Screen + Conversation"
                            } else {
                                "Accessibility: Off • Conversation Fallback"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        color = if (dashboard.isInternetAvailable) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text(
                            text = if (dashboard.isInternetAvailable) "Online" else "Offline Mode",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (dashboard.isInternetAvailable) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                ChampagneGold
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    TextButton(
                        onClick = onClearContext,
                        enabled = hasActiveContext,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("clear_context_btn")
                    ) {
                        Text("Clear")
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HudMetricTile(
                    label = "App",
                    value = dashboard.currentApp,
                    modifier = Modifier.weight(1f)
                )
                HudMetricTile(
                    label = "Screen",
                    value = dashboard.currentSection,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HudMetricTile(
                    label = "Task",
                    value = dashboard.currentTask,
                    modifier = Modifier.weight(1f)
                )
                HudMetricTile(
                    label = "Command",
                    value = dashboard.currentCommand,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HudMetricTile(
                    label = "Listening",
                    value = dashboard.listeningStatus,
                    modifier = Modifier.weight(1f)
                )
                HudMetricTile(
                    label = "VoiceLock",
                    value = dashboard.voiceLockStatus,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HudMetricTile(
                    label = "Status",
                    value = dashboard.processingStatus,
                    modifier = Modifier.weight(1f)
                )
                HudMetricTile(
                    label = "Confidence",
                    value = "${dashboard.contextConfidencePercent}%",
                    modifier = Modifier.weight(1f)
                )
            }

            dashboard.selectedEntity?.takeIf { it.isNotBlank() }?.let { selected ->
                Surface(
                    color = GoldContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Active Target: $selected",
                        style = MaterialTheme.typography.labelMedium,
                        color = ChampagneGold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun HudMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

