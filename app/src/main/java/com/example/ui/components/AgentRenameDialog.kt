package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ChampagneGold

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentRenameDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var draft by remember(currentName) { mutableStateOf(currentName) }
    val previewName = draft.trim().ifEmpty { "Nexus" }
    val presets = remember { listOf("Nexus", "Anshika", "Jarvis", "Nova", "Veer", "Shadow") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text("Name Your Agent", style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Give your agent any name you want. Edit it anytime and call it directly by name.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    label = { Text("Agent Name") },
                    placeholder = { Text("e.g. Anshika, Jarvis, Nexus") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("agent_name_input")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = draft.equals(preset, ignoreCase = true),
                            onClick = { draft = preset },
                            label = { Text(preset) }
                        )
                    }
                }

                Text(
                    text = "Try saying: \"Hey $previewName open Instagram\" or \"$previewName Papa ko call karo\"",
                    style = MaterialTheme.typography.labelMedium,
                    color = ChampagneGold
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(previewName) },
                modifier = Modifier.testTag("save_agent_name_btn")
            ) {
                Text("Save Name")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
