package com.example.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.DecryptedContactAlias
import com.example.data.NexusSettings
import com.example.data.OwnerVoiceProfile
import com.example.security.SecuritySelfTestResult
import com.example.ui.PermissionSnapshot
import com.example.ui.SpeakerAuthStatus
import com.example.ui.VoiceEnrollmentState
import com.example.ui.components.AgentRenameDialog
import com.example.ui.components.CyberHackerDeveloperPlaque
import com.example.ui.components.EncryptedBackupCard
import com.example.ui.components.PlayProtectExplainerCard
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CinzelFamily
import com.example.ui.theme.GoldContainer

/**
 * Clean, easy-to-read Privacy & Security section explaining Nexus protections,
 * Keystore AES-256 verification, 5-Layer VoiceLock / AudioLock, and Hardware Security.
 */
@Composable
fun PrivacySecurityScreen(
    settings: NexusSettings,
    ownerProfile: OwnerVoiceProfile?,
    enrollmentState: VoiceEnrollmentState,
    speakerAuth: SpeakerAuthStatus,
    selfTestResult: SecuritySelfTestResult?,
    permissions: PermissionSnapshot,
    batteryPercent: Int,
    isEditSessionUnlocked: Boolean,
    deviceScreenLockAvailable: Boolean,
    onRunSelfTest: () -> Unit,
    onRecordEnrollmentSample: () -> Unit,
    onVerifyOwnerNow: () -> Unit,
    onDeleteVoiceprint: () -> Unit,
    onSetOwnerLock: (Boolean) -> Unit,
    onSetVoiceLockStrictMode: (Boolean) -> Unit,
    onSetVoiceLockConsent: (Boolean) -> Unit,
    onSetOwnerEditLock: (Boolean) -> Unit,
    onUnlockEditSession: () -> Unit,
    onLockEditSession: () -> Unit,
    onUpdateWakeWord: (String) -> Unit,
    onWipeAllVault: () -> Unit,
    onRequestMicPermission: () -> Unit,
    contactAliases: List<DecryptedContactAlias> = emptyList(),
    onSaveContactAlias: (alias: String, targetName: String, phoneOrHandle: String) -> Unit = { _, _, _ -> },
    onDeleteContactAlias: (Long) -> Unit = {},
    onOpenAccessibilitySettings: () -> Unit = {},
    onSetStrictOnDeviceOnly: (Boolean) -> Unit = {},
    onSetFloatingMicSizeDp: (Int) -> Unit = {},
    onSetFloatingMicIdleOpacity: (Float) -> Unit = {},
    onSetFloatingMicAutoEdgeSnap: (Boolean) -> Unit = {},
    onExportBackup: suspend (String) -> Result<String> = { Result.failure(IllegalStateException("Backup unavailable")) },
    onImportBackup: suspend (String, String) -> Result<String> = { _, _ -> Result.failure(IllegalStateException("Restore unavailable")) },
    modifier: Modifier = Modifier
) {
    var showRenameDialog by remember { mutableStateOf(false) }
    var showAddAliasDialog by remember { mutableStateOf(false) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val sheenTransition = rememberInfiniteTransition(label = "privacy_sheen")
            val sheenPhase by sheenTransition.animateFloat(
                initialValue = -0.35f,
                targetValue = 1.35f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 4600, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "privacy_sheen_phase"
            )

            Column {
                Text(
                    text = "Privacy & Security",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "HARDWARE KEYSTORE • ZERO CLOUD RETENTION",
                    fontFamily = CinzelFamily,
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 1.4.sp,
                    color = ChampagneGold
                )
            }

            // Hero Security Card with precision HUD reticle & sweeping glass sheen
            val primaryColor = MaterialTheme.colorScheme.primary
            val secondaryColor = MaterialTheme.colorScheme.secondary
            Card(
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        painter = painterResource(id = R.drawable.img_vault_banner_1797237197707),
                        contentDescription = stringResource(R.string.cd_security_banner),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(142.dp)
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.30f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.94f)
                                    )
                                )
                            )
                    )
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val w = size.width
                        val h = size.height
                        val inset = 10.dp.toPx()
                        val bracket = 14.dp.toPx()

                        // Sweeping precision sheen across banner
                        val sweepX = w * sheenPhase
                        val band = w * 0.42f
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    ChampagneGold.copy(alpha = 0.08f),
                                    primaryColor.copy(alpha = 0.06f),
                                    Color.Transparent
                                ),
                                start = Offset(sweepX - band, 0f),
                                end = Offset(sweepX + band, h)
                            )
                        )

                        // Precision corner L-reticles
                        val cornerStroke = 1.4.dp.toPx()
                        val cornerColor = ChampagneGold.copy(alpha = 0.6f)
                        // Top-left
                        drawLine(cornerColor, Offset(inset, inset), Offset(inset + bracket, inset), cornerStroke, StrokeCap.Round)
                        drawLine(cornerColor, Offset(inset, inset), Offset(inset, inset + bracket), cornerStroke, StrokeCap.Round)
                        // Top-right
                        drawLine(cornerColor, Offset(w - inset, inset), Offset(w - inset - bracket, inset), cornerStroke, StrokeCap.Round)
                        drawLine(cornerColor, Offset(w - inset, inset), Offset(w - inset, inset + bracket), cornerStroke, StrokeCap.Round)
                        // Bottom-right
                        drawLine(cornerColor, Offset(w - inset, h - inset), Offset(w - inset - bracket, h - inset), cornerStroke, StrokeCap.Round)
                        drawLine(cornerColor, Offset(w - inset, h - inset), Offset(w - inset, h - inset - bracket), cornerStroke, StrokeCap.Round)
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f),
                        border = BorderStroke(1.dp, secondaryColor.copy(alpha = 0.45f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(secondaryColor)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "VAULT SEALED",
                                style = MaterialTheme.typography.labelSmall,
                                color = secondaryColor
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = null,
                                tint = secondaryColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "AES-256-GCM • ZERO CLOUD RETENTION",
                                style = MaterialTheme.typography.labelMedium,
                                color = secondaryColor
                            )
                        }
                        Text(
                            text = "On-Device Privacy Shield",
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                }
            }

            // Custom Agent Name Card (editable anytime)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Custom Agent Name", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Active Name: \"${settings.wakeWord}\" — call \"Hey ${settings.wakeWord} ...\" anytime.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    FilledTonalButton(
                        onClick = { showRenameDialog = true },
                        modifier = Modifier.testTag("privacy_rename_agent_btn")
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Rename")
                    }
                }
            }

            // Owner Edit Lock Card (gates edits behind phone Fingerprint / PIN / Pattern)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(
                    1.dp,
                    if (settings.ownerEditLockEnabled) ChampagneGold.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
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
                                imageVector = Icons.Rounded.Fingerprint,
                                contentDescription = null,
                                tint = ChampagneGold,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("Owner Edit Lock", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = when {
                                        !deviceScreenLockAvailable -> "Set a phone PIN/biometric in Android Settings to enable"
                                        settings.ownerEditLockEnabled && isEditSessionUnlocked -> "Unlocked for this session • Owner verified"
                                        settings.ownerEditLockEnabled -> "Armed • Phone lock required for any edit"
                                        else -> "Require phone PIN or fingerprint before editing app settings"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Switch(
                            checked = settings.ownerEditLockEnabled && deviceScreenLockAvailable,
                            enabled = deviceScreenLockAvailable,
                            onCheckedChange = onSetOwnerEditLock,
                            modifier = Modifier.testTag("owner_edit_lock_switch")
                        )
                    }

                    if (settings.ownerEditLockEnabled && deviceScreenLockAvailable) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (isEditSessionUnlocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                                    contentDescription = null,
                                    tint = if (isEditSessionUnlocked) MaterialTheme.colorScheme.secondary else ChampagneGold,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isEditSessionUnlocked) "Edits currently open" else "Edits locked to owner",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isEditSessionUnlocked) MaterialTheme.colorScheme.secondary else ChampagneGold
                                )
                            }
                            FilledTonalButton(
                                onClick = {
                                    if (isEditSessionUnlocked) onLockEditSession() else onUnlockEditSession()
                                },
                                modifier = Modifier.testTag("owner_edit_session_btn")
                            ) {
                                Text(if (isEditSessionUnlocked) "Lock Edits" else "Verify Owner")
                            }
                        }
                    }
                }
            }

            // Live Encryption Self-Test
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Hardware Keystore Check", style = MaterialTheme.typography.titleMedium)
                        FilledTonalButton(
                            onClick = onRunSelfTest,
                            modifier = Modifier.testTag("run_crypto_selftest_btn")
                        ) {
                            Text("Verify")
                        }
                    }
                    selfTestResult?.let { res ->
                        Surface(
                            color = if (res.passed) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = if (res.passed) MaterialTheme.colorScheme.secondary
                                    else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (res.passed) "AES-256-GCM Verified • Tamper Protection Active"
                                    else res.details,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }
            }

            // Nexus VoiceLock / AudioLock (5-Layer Speaker Verification + Anti-Spoofing)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(
                    1.dp,
                    if (settings.ownerVoiceLockEnabled && ownerProfile != null) ChampagneGold.copy(alpha = 0.65f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voicelock_security_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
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
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = ChampagneGold,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("Nexus VoiceLock / AudioLock", style = MaterialTheme.typography.titleMedium)
                                val threshPct = (settings.voiceMatchThreshold * 100).toInt()
                                Text(
                                    text = when {
                                        ownerProfile == null -> "Unenrolled • 4 phrases required to arm"
                                        settings.ownerVoiceLockEnabled && settings.voiceLockStrictMode ->
                                            "Armed • Strict Mode ($threshPct%)"
                                        settings.ownerVoiceLockEnabled ->
                                            "Armed • Balanced Mode ($threshPct%)"
                                        else -> "Profile saved • Protection paused"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (settings.ownerVoiceLockEnabled && ownerProfile != null) {
                                        ChampagneGold
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                        Switch(
                            checked = settings.ownerVoiceLockEnabled && ownerProfile != null,
                            enabled = ownerProfile != null,
                            onCheckedChange = onSetOwnerLock,
                            modifier = Modifier.testTag("owner_voice_lock_switch")
                        )
                    }

                    // Local-only biometric consent disclosure
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = settings.voiceLockConsentAccepted,
                                onCheckedChange = onSetVoiceLockConsent,
                                modifier = Modifier.testTag("voicelock_consent_checkbox")
                            )
                            Text(
                                text = "Store only AES-256 encrypted mathematical speaker embeddings locally (never raw audio recordings).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    if (enrollmentState.isCapturing || speakerAuth.isVerifying) {
                        LinearProgressIndicator(
                            progress = {
                                (if (enrollmentState.isCapturing) enrollmentState.liveRms else speakerAuth.liveRms)
                                    .coerceIn(0.05f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // Current Enrollment Prompt Highlight
                    Surface(
                        color = GoldContainer.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = enrollmentState.statusMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            enrollmentState.lastSampleQuality?.let { quality ->
                                Text(
                                    text = "Last sample: $quality",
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
                        val enrollLabel = if (ownerProfile != null && enrollmentState.stepIndex == 0) {
                            "Re-enroll (1/${enrollmentState.totalSteps})"
                        } else {
                            "Enroll (${enrollmentState.stepIndex + 1}/${enrollmentState.totalSteps})"
                        }
                        Button(
                            onClick = {
                                if (!permissions.micGranted) onRequestMicPermission()
                                else onRecordEnrollmentSample()
                            },
                            enabled = settings.voiceLockConsentAccepted && !enrollmentState.isCapturing && !speakerAuth.isVerifying,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("enroll_voiceprint_btn")
                        ) {
                            Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(enrollLabel)
                        }
                        if (ownerProfile != null) {
                            FilledTonalButton(
                                onClick = {
                                    if (!permissions.micGranted) onRequestMicPermission()
                                    else onVerifyOwnerNow()
                                },
                                enabled = !enrollmentState.isCapturing && !speakerAuth.isVerifying,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("test_voicelock_btn")
                            ) {
                                Text("Test Match")
                            }
                        }
                    }

                    if (ownerProfile != null) {
                        // Security Strictness Selector
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = !settings.voiceLockStrictMode,
                                onClick = { if (settings.voiceLockStrictMode) onSetVoiceLockStrictMode(false) },
                                label = { Text("Balanced (74%)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = GoldContainer,
                                    selectedLabelColor = ChampagneGold
                                ),
                                modifier = Modifier.testTag("voicelock_mode_balanced")
                            )
                            FilterChip(
                                selected = settings.voiceLockStrictMode,
                                onClick = { if (!settings.voiceLockStrictMode) onSetVoiceLockStrictMode(true) },
                                label = { Text("Strict (82%)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = GoldContainer,
                                    selectedLabelColor = ChampagneGold
                                ),
                                modifier = Modifier.testTag("voicelock_mode_strict")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = speakerAuth.message,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (speakerAuth.isSessionUnlocked) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        ChampagneGold
                                    }
                                )
                                val metrics = listOfNotNull(
                                    speakerAuth.lastSimilarityPercent?.let { "Speaker $it%" },
                                    speakerAuth.lastLivenessPercent?.let { "Liveness $it%" }
                                )
                                if (metrics.isNotEmpty()) {
                                    Text(
                                        text = metrics.joinToString(" • "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            TextButton(
                                onClick = onDeleteVoiceprint,
                                modifier = Modifier.testTag("remove_voicelock_btn")
                            ) {
                                Text("Remove", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    // Honest probabilistic security notice (5-Layer Defense)
                    Text(
                        text = "5-Layer Guard: 1) Speaker Embedding • 2) Replay & Synthetic Liveness • 3) ASR Confidence • 4) Intent Validation • 5) Biometric/PIN Step-Up.\nNote: Voice biometrics are probabilistic; anti-spoofing reduces replay/cloned risks but cannot guarantee 100% immunity. Sensitive actions still require phone Biometric/PIN.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Scoped Instagram Accessibility Control Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(
                    1.dp,
                    if (permissions.accessibilityConnected) MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("instagram_accessibility_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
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
                                imageVector = Icons.Rounded.AccessibilityNew,
                                contentDescription = null,
                                tint = if (permissions.accessibilityConnected) MaterialTheme.colorScheme.secondary else ChampagneGold,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("Context & Voice Accessibility Control", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = if (permissions.accessibilityConnected) {
                                        "Connected • Active for permitted apps, Browser & Settings"
                                    } else {
                                        "Optional • Enables screen context, Reels, Back & result taps"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (permissions.accessibilityConnected) MaterialTheme.colorScheme.secondary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = onOpenAccessibilitySettings,
                            modifier = Modifier.testTag("open_accessibility_settings_btn")
                        ) {
                            Text(if (permissions.accessibilityConnected) "Manage" else "Enable")
                        }
                    }
                    Text(
                        text = "Runs only when explicitly enabled and after VoiceLock authorization. Observes only permitted app UI sections; never captures passwords or retains private DM text.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Strict On-Device Mode (zero cloud AI calls)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(
                    1.dp,
                    if (settings.strictOnDeviceOnly) ChampagneGold.copy(alpha = 0.6f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("strict_on_device_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudOff,
                            contentDescription = "Strict on-device mode",
                            tint = if (settings.strictOnDeviceOnly) ChampagneGold else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Strict On-Device Mode",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Block all cloud AI calls. Commands, screen summaries, and message styles stay 100% local.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Switch(
                        checked = settings.strictOnDeviceOnly,
                        onCheckedChange = onSetStrictOnDeviceOnly,
                        modifier = Modifier.testTag("strict_on_device_switch")
                    )
                }
            }

            // Floating Mic Appearance (size, opacity, edge snap)
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("floating_mic_customization_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "Floating mic appearance",
                            tint = ChampagneGold,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "Floating Mic Appearance",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = "Customize bubble size, idle opacity, and screen-edge snapping over other apps.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Bubble size", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${settings.floatingMicSizeDp} dp",
                                style = MaterialTheme.typography.labelLarge,
                                color = ChampagneGold
                            )
                        }
                        Slider(
                            value = settings.floatingMicSizeDp.toFloat(),
                            onValueChange = { onSetFloatingMicSizeDp(it.toInt().coerceIn(44, 72)) },
                            valueRange = 44f..72f,
                            steps = 6,
                            modifier = Modifier.testTag("floating_mic_size_slider")
                        )
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Idle opacity", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${(settings.floatingMicIdleOpacity * 100).toInt()}%",
                                style = MaterialTheme.typography.labelLarge,
                                color = ChampagneGold
                            )
                        }
                        Slider(
                            value = settings.floatingMicIdleOpacity,
                            onValueChange = { onSetFloatingMicIdleOpacity(it.coerceIn(0.25f, 1.0f)) },
                            valueRange = 0.25f..1.0f,
                            modifier = Modifier.testTag("floating_mic_opacity_slider")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Snap to screen edge", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "Automatically glide to the nearest left or right edge after dragging.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = settings.floatingMicAutoEdgeSnap,
                            onCheckedChange = onSetFloatingMicAutoEdgeSnap,
                            modifier = Modifier.testTag("floating_mic_edge_snap_switch")
                        )
                    }
                }
            }

            // Encrypted Saved Nicknames & Instagram @Handles
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("contact_aliases_card")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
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
                                imageVector = Icons.Rounded.AlternateEmail,
                                contentDescription = null,
                                tint = ChampagneGold,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("Saved Nicknames & @Handles", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "Map voice nicknames (e.g. \"anshika\" -> @username or phone) in AES-256 vault.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = { showAddAliasDialog = true },
                            modifier = Modifier.testTag("add_alias_btn")
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Add")
                        }
                    }

                    if (contactAliases.isEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No saved nicknames yet. Tap Add to link a nickname to an Instagram @username or phone number.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            contactAliases.forEachIndexed { idx, alias ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("contact_alias_item_$idx")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "\"${alias.alias}\" -> ${alias.targetName}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = alias.phoneNumber,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ChampagneGold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = { onDeleteContactAlias(alias.id) },
                                            modifier = Modifier.testTag("delete_alias_btn_$idx")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Delete,
                                                contentDescription = "Delete nickname ${alias.alias}",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            EncryptedBackupCard(
                onExportBackup = onExportBackup,
                onImportBackup = onImportBackup
            )

            PlayProtectExplainerCard()

            // Clear Privacy & Security Guarantees
            Text("How Nexus Protects You", style = MaterialTheme.typography.titleLarge)

            PrivacyBulletCard(
                icon = Icons.Rounded.Key,
                title = "Hardware AES-256 Encryption",
                body = "Your voiceprint, permitted app list, and contact shortcuts are encrypted inside Android Keystore hardware so keys never leave your device."
            )
            PrivacyBulletCard(
                icon = Icons.Rounded.CheckCircle,
                title = "Green-Tick App Control",
                body = "Nexus only opens or interacts with apps you explicitly approve with a green tick in the Apps tab. Revoke any app in one tap."
            )
            PrivacyBulletCard(
                icon = Icons.Rounded.CloudOff,
                title = "Zero Cloud Data Retention",
                body = "Voice commands, searches, and contacts stay 100% on-device. Cloud backups are disabled (allowBackup=false) and there are no remote servers."
            )
            PrivacyBulletCard(
                icon = Icons.Rounded.BatterySaver,
                title = "Zero-Lag Battery Guard ($batteryPercent%)",
                body = "Uses zero CPU wake-locks and automatically pauses sensors when your screen turns off so background operation never drains battery."
            )

            OutlinedButton(
                onClick = onWipeAllVault,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wipe_vault_btn")
            ) {
                Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Reset All App Permissions & Encrypted Vault")
            }

            Spacer(modifier = Modifier.height(6.dp))

            CyberHackerDeveloperPlaque(
                modifier = Modifier.testTag("privacy_developer_mark")
            )

            Spacer(modifier = Modifier.height(22.dp))
        }
    }

    if (showRenameDialog) {
        AgentRenameDialog(
            currentName = settings.wakeWord,
            onDismiss = { showRenameDialog = false },
            onSave = { updated ->
                onUpdateWakeWord(updated)
                showRenameDialog = false
            }
        )
    }

    if (showAddAliasDialog) {
        AddContactAliasDialog(
            onDismiss = { showAddAliasDialog = false },
            onSave = { alias, targetName, phoneOrHandle ->
                onSaveContactAlias(alias, targetName, phoneOrHandle)
                showAddAliasDialog = false
            }
        )
    }
}

@Composable
private fun AddContactAliasDialog(
    onDismiss: () -> Unit,
    onSave: (alias: String, targetName: String, phoneOrHandle: String) -> Unit
) {
    var aliasInput by remember { mutableStateOf("") }
    var targetNameInput by remember { mutableStateOf("") }
    var handleOrPhoneInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Nickname / @Handle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Saved locally inside your encrypted vault for voice resolution.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = aliasInput,
                    onValueChange = { aliasInput = it },
                    label = { Text("Voice Nickname (e.g. anshika)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("alias_nickname_input")
                )
                OutlinedTextField(
                    value = targetNameInput,
                    onValueChange = { targetNameInput = it },
                    label = { Text("Display Name (optional)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("alias_target_name_input")
                )
                OutlinedTextField(
                    value = handleOrPhoneInput,
                    onValueChange = { handleOrPhoneInput = it },
                    label = { Text("Instagram @username or Phone") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("alias_handle_or_phone_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        aliasInput.trim(),
                        targetNameInput.trim().ifEmpty { aliasInput.trim() },
                        handleOrPhoneInput.trim()
                    )
                },
                enabled = aliasInput.isNotBlank() && handleOrPhoneInput.isNotBlank(),
                modifier = Modifier.testTag("save_alias_confirm_btn")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun PrivacyBulletCard(
    icon: ImageVector,
    title: String,
    body: String
) {
    val secondaryColor = MaterialTheme.colorScheme.secondary
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.horizontalGradient(
                listOf(
                    secondaryColor.copy(alpha = 0.28f),
                    MaterialTheme.colorScheme.outlineVariant
                )
            )
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                secondaryColor.copy(alpha = 0.06f),
                                Color.Transparent
                            )
                        ),
                        size = Size(size.width * 0.45f, size.height)
                    )
                }
                .padding(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                border = BorderStroke(1.dp, secondaryColor.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = secondaryColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
