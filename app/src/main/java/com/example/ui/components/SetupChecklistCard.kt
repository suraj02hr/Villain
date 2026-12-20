package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.DiagnosticCheckState
import com.example.ui.PermissionSnapshot
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.EmeraldVerified

@Composable
fun SetupChecklistCard(
    permissions: PermissionSnapshot,
    diagnostics: DiagnosticCheckState,
    onRequestMic: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestContactsAndCall: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onTestMic: () -> Unit,
    onTestAccessibility: () -> Unit,
    notificationListenerGranted: Boolean = false,
    onOpenNotificationListenerSettings: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val allCriticalReady = permissions.micGranted &&
        permissions.overlayGranted &&
        permissions.accessibilityConnected

    val totalReadyCount = listOf(
        permissions.micGranted,
        permissions.overlayGranted,
        permissions.accessibilityConnected,
        permissions.contactsGranted,
        permissions.callGranted,
        permissions.notificationsGranted,
        permissions.batteryUnrestricted
    ).count { it }

    var expanded by remember(allCriticalReady) { mutableStateOf(!allCriticalReady) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("setup_checklist_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (allCriticalReady) {
                EmeraldVerified.copy(alpha = 0.35f)
            } else {
                ChampagneGold.copy(alpha = 0.40f)
            }
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("setup_checklist_header"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (allCriticalReady) {
                        EmeraldVerified.copy(alpha = 0.16f)
                    } else {
                        ChampagneGold.copy(alpha = 0.16f)
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (allCriticalReady) Icons.Rounded.CheckCircle else Icons.Rounded.AccessibilityNew,
                        contentDescription = null,
                        tint = if (allCriticalReady) EmeraldVerified else ChampagneGold,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (allCriticalReady) "Setup Ready" else "Setup & Diagnostics",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "$totalReadyCount / 7 checks ready • Mic & Accessibility test",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse setup checklist" else "Expand setup checklist",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                    ChecklistItemRow(
                        icon = Icons.Rounded.Mic,
                        title = "Microphone",
                        subtitle = if (permissions.micGranted) "Voice input allowed" else "Required for voice commands",
                        granted = permissions.micGranted,
                        actionLabel = "Allow",
                        testTag = "checklist_mic_action",
                        onAction = onRequestMic
                    )
                    ChecklistItemRow(
                        icon = Icons.Rounded.Layers,
                        title = "Floating Overlay",
                        subtitle = if (permissions.overlayGranted) "Mic bubble works over any app" else "Required for floating mic",
                        granted = permissions.overlayGranted,
                        actionLabel = "Enable",
                        testTag = "checklist_overlay_action",
                        onAction = onOpenOverlaySettings
                    )
                    ChecklistItemRow(
                        icon = Icons.Rounded.AccessibilityNew,
                        title = "Accessibility Control",
                        subtitle = if (permissions.accessibilityConnected) {
                            "Auto-tap, scroll, screen read active"
                        } else {
                            "Needed for in-app control & auto-send"
                        },
                        granted = permissions.accessibilityConnected,
                        actionLabel = "Enable",
                        testTag = "checklist_accessibility_action",
                        onAction = onOpenAccessibilitySettings
                    )
                    ChecklistItemRow(
                        icon = Icons.Rounded.Contacts,
                        title = "Contacts",
                        subtitle = if (permissions.contactsGranted) "Ready for name lookup" else "Needed for call & message names",
                        granted = permissions.contactsGranted,
                        actionLabel = "Allow",
                        testTag = "checklist_contacts_action",
                        onAction = onRequestContactsAndCall
                    )
                    ChecklistItemRow(
                        icon = Icons.Rounded.Call,
                        title = "Phone Call",
                        subtitle = if (permissions.callGranted) "Direct dialing allowed" else "Optional for instant calls",
                        granted = permissions.callGranted,
                        actionLabel = "Allow",
                        testTag = "checklist_call_action",
                        onAction = onRequestContactsAndCall
                    )
                    ChecklistItemRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = "Notifications",
                        subtitle = if (permissions.notificationsGranted) "Foreground indicator enabled" else "Recommended for background service",
                        granted = permissions.notificationsGranted,
                        actionLabel = "Allow",
                        testTag = "checklist_notifications_action",
                        onAction = onRequestNotifications
                    )
                    ChecklistItemRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = "Battery Unrestricted",
                        subtitle = if (permissions.batteryUnrestricted) {
                            "Exempt from background sleep"
                        } else {
                            "Stops Android from killing the floating mic"
                        },
                        granted = permissions.batteryUnrestricted,
                        actionLabel = "Fix",
                        testTag = "checklist_battery_action",
                        onAction = onOpenBatterySettings
                    )

                    ChecklistItemRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = "Message Reader (Optional)",
                        subtitle = if (notificationListenerGranted) {
                            "On-demand reading & quick voice replies ready"
                        } else {
                            "Read WhatsApp/SMS aloud only when you ask"
                        },
                        granted = notificationListenerGranted,
                        actionLabel = "Enable",
                        testTag = "checklist_notification_listener_action",
                        onAction = onOpenNotificationListenerSettings
                    )

                    Spacer(Modifier.height(2.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onTestMic,
                            enabled = !diagnostics.isTestingMic,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("test_mic_button"),
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = ChampagneGold.copy(alpha = 0.18f),
                                contentColor = MaterialTheme.colorScheme.onSurface
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = "Test microphone",
                                modifier = Modifier.size(18.dp),
                                tint = ChampagneGold
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (diagnostics.isTestingMic) "Listening…" else "Test Mic",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = onTestAccessibility,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("test_accessibility_button"),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AccessibilityNew,
                                contentDescription = "Test accessibility service",
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Test Control",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (diagnostics.isTestingMic || diagnostics.micTestLiveRms > 0f) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(
                                progress = { diagnostics.micTestLiveRms.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = ChampagneGold,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        }
                    }

                    diagnostics.micTestStatus?.takeIf { it.isNotBlank() }?.let { status ->
                        DiagnosticStatusNote(
                            label = "Mic",
                            status = status,
                            isPositive = diagnostics.micTestPassed == true
                        )
                    }

                    diagnostics.accessibilityTestStatus?.takeIf { it.isNotBlank() }?.let { status ->
                        DiagnosticStatusNote(
                            label = "Control",
                            status = status,
                            isPositive = diagnostics.accessibilityTestPassed == true
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChecklistItemRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    testTag: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (granted) Icons.Rounded.CheckCircle else icon,
            contentDescription = if (granted) "$title enabled" else "$title missing",
            tint = if (granted) EmeraldVerified else ChampagneGold,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (granted) {
            Text(
                text = "OK",
                style = MaterialTheme.typography.labelMedium,
                color = EmeraldVerified,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        } else {
            OutlinedButton(
                onClick = onAction,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(testTag),
                border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.65f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ChampagneGold)
            ) {
                Text(text = actionLabel, maxLines = 1)
            }
        }
    }
}

@Composable
private fun DiagnosticStatusNote(
    label: String,
    status: String,
    isPositive: Boolean
) {
    val accent: Color = if (isPositive) EmeraldVerified else ChampagneGold
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isPositive) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "$label: $status",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
