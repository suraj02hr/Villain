package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.routines.NexusRoutine
import com.example.routines.RoutineTriggerMatcher
import com.example.ui.theme.ChampagneGold

@Composable
fun RoutinesCard(
    routines: List<NexusRoutine>,
    onRunRoutine: (NexusRoutine) -> Unit,
    onSaveRoutine: (NexusRoutine) -> Unit,
    onDeleteRoutine: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var editingRoutine by remember { mutableStateOf<NexusRoutine?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("routines_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
        ),
        border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.28f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("routines_header"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = ChampagneGold,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Voice Routines (${routines.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Morning, Driving, Sleep & custom macros",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse voice routines" else "Expand voice routines",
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
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = {
                            editingRoutine = null
                            showEditor = true
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("add_routine_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "New routine",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("New Routine")
                    }

                    Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                routines.forEachIndexed { idx, routine ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, ChampagneGold.copy(alpha = 0.34f)),
                        modifier = Modifier
                            .width(212.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onRunRoutine(routine) }
                            .testTag("routine_item_$idx")
                    ) {
                        Column(
                            modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 6.dp, end = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = routine.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Run ${routine.name}",
                                    tint = ChampagneGold,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Text(
                                text = routine.steps.joinToString(" -> "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            routine.triggerBadgeSummary()?.let { badge ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = ChampagneGold.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ChampagneGold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "\"${routine.triggerPhrases.firstOrNull() ?: routine.name}\"",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ChampagneGold.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            editingRoutine = routine
                                            showEditor = true
                                        },
                                        modifier = Modifier.testTag("edit_routine_btn_$idx")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = "Edit ${routine.name}",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    if (!routine.isBuiltIn) {
                                        IconButton(
                                            onClick = { onDeleteRoutine(routine.id) },
                                            modifier = Modifier.testTag("delete_routine_btn_$idx")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Delete,
                                                contentDescription = "Delete ${routine.name}",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                    }
                }
            }
        }
    }

    if (showEditor) {
        RoutineEditorDialog(
            initial = editingRoutine,
            onDismiss = { showEditor = false },
            onSave = { saved ->
                onSaveRoutine(saved)
                showEditor = false
            }
        )
    }
}

@Composable
private fun RoutineEditorDialog(
    initial: NexusRoutine?,
    onDismiss: () -> Unit,
    onSave: (NexusRoutine) -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var triggersText by remember(initial) {
        mutableStateOf(initial?.triggerPhrases?.joinToString(", ").orEmpty())
    }
    var stepsText by remember(initial) {
        mutableStateOf(initial?.steps?.joinToString("\n").orEmpty())
    }
    var scheduleEnabled by remember(initial) { mutableStateOf(initial?.scheduleEnabled ?: false) }
    var scheduleTimeText by remember(initial) {
        mutableStateOf(
            RoutineTriggerMatcher.formatTimeText(initial?.scheduleHour, initial?.scheduleMinute)
                .ifEmpty { "08:00" }
        )
    }
    var btEnabled by remember(initial) { mutableStateOf(initial?.triggerOnBluetooth ?: false) }
    var btDeviceFilter by remember(initial) { mutableStateOf(initial?.bluetoothDeviceFilter.orEmpty()) }

    val parsedSchedule = RoutineTriggerMatcher.parseTimeText(scheduleTimeText)
    val scheduleValid = !scheduleEnabled || parsedSchedule != null
    val canSave = name.isNotBlank() && stepsText.lines().any { it.isNotBlank() } && scheduleValid

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (initial == null) "New Voice Routine" else "Edit ${initial.name}")
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Routine name") },
                    placeholder = { Text("e.g. Gym Mode") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("routine_name_input")
                )
                OutlinedTextField(
                    value = triggersText,
                    onValueChange = { triggersText = it },
                    label = { Text("Voice triggers (comma separated)") },
                    placeholder = { Text("gym mode, workout time") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("routine_triggers_input")
                )
                OutlinedTextField(
                    value = stepsText,
                    onValueChange = { stepsText = it },
                    label = { Text("Steps (one command per line)") },
                    placeholder = { Text("Turn on Bluetooth\nTurn up volume\nOpen Spotify") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("routine_steps_input")
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Daily Schedule",
                                style = MaterialTheme.typography.labelLarge
                            )
                            Switch(
                                checked = scheduleEnabled,
                                onCheckedChange = { scheduleEnabled = it },
                                modifier = Modifier.testTag("routine_schedule_switch")
                            )
                        }
                        if (scheduleEnabled) {
                            OutlinedTextField(
                                value = scheduleTimeText,
                                onValueChange = { scheduleTimeText = it },
                                label = { Text("Time (24h HH:MM)") },
                                placeholder = { Text("08:00") },
                                isError = parsedSchedule == null,
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("routine_schedule_time_input")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Bluetooth,
                                    contentDescription = "Bluetooth trigger",
                                    tint = ChampagneGold,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "On Bluetooth Connect",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                            Switch(
                                checked = btEnabled,
                                onCheckedChange = { btEnabled = it },
                                modifier = Modifier.testTag("routine_bt_switch")
                            )
                        }
                        if (btEnabled) {
                            OutlinedTextField(
                                value = btDeviceFilter,
                                onValueChange = { btDeviceFilter = it },
                                label = { Text("Device name filter (optional)") },
                                placeholder = { Text("Leave blank for any device") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("routine_bt_filter_input")
                            )
                        }
                    }
                }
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
                enabled = canSave,
                onClick = {
                    val triggers = triggersText.split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .ifEmpty { listOf(name.trim().lowercase()) }
                    val steps = stepsText.lines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                    val (schedH, schedM) = if (scheduleEnabled) {
                        parsedSchedule ?: (null to null)
                    } else {
                        null to null
                    }
                    onSave(
                        NexusRoutine(
                            id = initial?.id ?: "custom_${System.currentTimeMillis()}",
                            name = name.trim(),
                            triggerPhrases = triggers,
                            steps = steps,
                            isBuiltIn = false,
                            scheduleEnabled = scheduleEnabled && schedH != null && schedM != null,
                            scheduleHour = schedH,
                            scheduleMinute = schedM,
                            triggerOnBluetooth = btEnabled,
                            bluetoothDeviceFilter = btDeviceFilter.trim().takeIf { it.isNotEmpty() }
                        )
                    )
                },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("save_routine_btn")
            ) {
                Text("Save")
            }
        }
    )
}
