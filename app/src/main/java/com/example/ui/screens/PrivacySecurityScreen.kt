package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.NexusSettings
import com.example.data.OwnerVoiceProfile
import com.example.security.SecuritySelfTestResult
import com.example.ui.PermissionSnapshot
import com.example.ui.SpeakerAuthStatus
import com.example.ui.VoiceEnrollmentState
import com.example.ui.components.AgentRenameDialog
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.CinzelFamily

/**
 * Clean, easy-to-read Privacy & Security section explaining Nexus protections,
 * Keystore AES-256 verification, Owner Voiceprint Lock, and Accessibility Bridge.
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
    onSetOwnerEditLock: (Boolean) -> Unit,
    onUnlockEditSession: () -> Unit,
    onLockEditSession: () -> Unit,
    onUpdateWakeWord: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onWipeAllVault: () -> Unit,
    onRequestMicPermission: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showRenameDialog by remember { mutableStateOf(false) }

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
            Column {
                Text(
                    text = "Privacy & Security",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "${stringResource(R.string.creator_mark)} • ${stringResource(R.string.crafted_by_mark)}",
                    fontFamily = CinzelFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = ChampagneGold
                )
            }

            // Hero Security Card
            Card(
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        painter = painterResource(id = R.drawable.img_vault_banner_1797237197707),
                        contentDescription = stringResource(R.string.cd_security_banner),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(130.dp)
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.35f),
                                        MaterialTheme.colorScheme.background.copy(alpha = 0.94f)
                                    )
                                )
                            )
                    )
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
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "AES-256-GCM • ZERO CLOUD RETENTION",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary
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

            // Simple Owner Voiceprint Lock
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = ChampagneGold,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Owner Voice Lock", style = MaterialTheme.typography.titleMedium)
                        }
                        Switch(
                            checked = settings.ownerVoiceLockEnabled && ownerProfile != null,
                            enabled = ownerProfile != null,
                            onCheckedChange = onSetOwnerLock
                        )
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

                    Text(
                        text = enrollmentState.statusMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (!permissions.micGranted) onRequestMicPermission()
                                else onRecordEnrollmentSample()
                            },
                            enabled = !enrollmentState.isCapturing && !speakerAuth.isVerifying,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Enroll (${enrollmentState.stepIndex + 1}/3)")
                        }
                        if (ownerProfile != null) {
                            FilledTonalButton(
                                onClick = {
                                    if (!permissions.micGranted) onRequestMicPermission()
                                    else onVerifyOwnerNow()
                                },
                                enabled = !enrollmentState.isCapturing && !speakerAuth.isVerifying,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Test Match")
                            }
                        }
                    }

                    if (ownerProfile != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = speakerAuth.message,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            TextButton(onClick = onDeleteVoiceprint) {
                                Text("Remove", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }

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

            // Accessibility Bridge + Wipe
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
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccessibilityNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text("Accessibility Bridge", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (permissions.accessibilityActive) "Active for cross-app actions"
                                else "Optional: enables global Back/Home & auto-send",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    FilledTonalButton(onClick = onOpenAccessibilitySettings) {
                        Text(if (permissions.accessibilityActive) "Manage" else "Enable")
                    }
                }
            }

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

            Spacer(modifier = Modifier.height(24.dp))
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
}

@Composable
private fun PrivacyBulletCard(
    icon: ImageVector,
    title: String,
    body: String
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(20.dp)
            )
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
