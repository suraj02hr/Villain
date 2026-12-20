package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.security.NexusBackupCrypto
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.EmeraldVerified
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun EncryptedBackupCard(
    onExportBackup: suspend (String) -> Result<String>,
    onImportBackup: suspend (String, String) -> Result<String>,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }

    var showExportDialog by remember { mutableStateOf(false) }
    var pendingExportBlob by remember { mutableStateOf<String?>(null) }

    var showImportPasswordDialog by remember { mutableStateOf(false) }
    var pendingImportBlob by remember { mutableStateOf<String?>(null) }

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val blob = pendingExportBlob
        pendingExportBlob = null
        if (uri == null || blob == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(blob.toByteArray(Charsets.UTF_8))
                    } ?: error("Unable to open destination file.")
                }
            }
            if (saved.isSuccess) {
                statusIsError = false
                statusMessage = "Encrypted backup saved safely."
            } else {
                statusIsError = true
                statusMessage = saved.exceptionOrNull()?.message ?: "Backup export failed."
            }
        }
    }

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        input.bufferedReader(Charsets.UTF_8).readText()
                    } ?: error("Unable to read backup file.")
                }
            }
            loaded.onSuccess { text ->
                pendingImportBlob = text
                showImportPasswordDialog = true
            }.onFailure { err ->
                statusIsError = true
                statusMessage = err.message ?: "Could not open backup file."
            }
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.35f)),
        shape = MaterialTheme.shapes.large,
        modifier = modifier
            .fillMaxWidth()
            .testTag("encrypted_backup_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = "Password-protected backup",
                    tint = ChampagneGold,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Encrypted Local Backup",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "AES-256 password-protected file for routines, favorites, aliases, and settings. Biometric voiceprints are never exported.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = { showExportDialog = true },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("export_backup_btn")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = "Export backup",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Export", maxLines = 1)
                }
                OutlinedButton(
                    onClick = { openDocLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("import_backup_btn")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Upload,
                        contentDescription = "Restore backup",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Restore", maxLines = 1)
                }
            }

            statusMessage?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (statusIsError) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                    } else {
                        EmeraldVerified.copy(alpha = 0.14f)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (statusIsError) MaterialTheme.colorScheme.onErrorContainer else EmeraldVerified,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }

    if (showExportDialog) {
        BackupPasswordDialog(
            title = "Encrypt Backup File",
            subtitle = "Choose a strong password (min ${NexusBackupCrypto.MIN_PASSWORD_LENGTH} characters). You will need it to restore this file.",
            confirmLabel = "Save File",
            onDismiss = { showExportDialog = false },
            onConfirm = { password ->
                showExportDialog = false
                scope.launch {
                    val res = onExportBackup(password)
                    res.onSuccess { blob ->
                        pendingExportBlob = blob
                        createDocLauncher.launch("nexus-backup.nxbkp")
                    }.onFailure { err ->
                        statusIsError = true
                        statusMessage = err.message ?: "Encryption failed."
                    }
                }
            }
        )
    }

    if (showImportPasswordDialog) {
        BackupPasswordDialog(
            title = "Restore Encrypted Backup",
            subtitle = "Enter the password used when this backup file was created.",
            confirmLabel = "Restore",
            onDismiss = {
                showImportPasswordDialog = false
                pendingImportBlob = null
            },
            onConfirm = { password ->
                val blob = pendingImportBlob
                showImportPasswordDialog = false
                pendingImportBlob = null
                if (blob.isNullOrBlank()) return@BackupPasswordDialog
                scope.launch {
                    val res = onImportBackup(blob, password)
                    res.onSuccess { summary ->
                        statusIsError = false
                        statusMessage = summary
                    }.onFailure {
                        statusIsError = true
                        statusMessage = "Wrong password or invalid backup file."
                    }
                }
            }
        )
    }
}

@Composable
private fun BackupPasswordDialog(
    title: String,
    subtitle: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    val valid = password.length >= NexusBackupCrypto.MIN_PASSWORD_LENGTH

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Backup password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("backup_password_input")
                )
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel")
            }
        },
        confirmButton = {
            Button(
                enabled = valid,
                onClick = { onConfirm(password) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("backup_password_confirm_btn")
            ) {
                Text(confirmLabel)
            }
        }
    )
}

@Composable
fun PlayProtectExplainerCard(modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = MaterialTheme.shapes.large,
        modifier = modifier
            .fillMaxWidth()
            .testTag("play_protect_explainer_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("play_protect_header"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = "Play Protect and safety guide",
                        tint = ChampagneGold,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Why Play Protect May Warn You",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "How sideloaded APKs and permissions are checked",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse Play Protect info" else "Expand Play Protect info",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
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
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Android flags apps installed outside Google Play when they declare Accessibility, Overlay, or Notification Access — even legitimate voice assistants.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Only install APKs built from your own trusted source repository. Inside Nexus, all three special permissions are strictly optional, OTP and bank alerts are filtered out, and Strict On-Device Mode blocks every cloud AI call.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "If you ever want to double-check permissions, review or revoke Accessibility, Overlay, or Message Reader access directly in Android Settings at any time.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ChampagneGold.copy(alpha = 0.9f)
                    )
                }
            }
        }
    }
}
