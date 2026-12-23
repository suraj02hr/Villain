package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.DecryptedAuditEntry
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.EmeraldVerified
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class HistoryStatusFilter {
    ALL, SUCCESS, FAILED
}

/**
 * Pure-Kotlin filter and retention helper for encrypted local command history.
 */
object CommandHistoryHelper {
    const val RETENTION_MANUAL_ONLY = 0
    const val RETENTION_24_HOURS = 24
    const val RETENTION_7_DAYS = 168

    fun isFailureOutcome(outcome: String): Boolean {
        val low = outcome.lowercase()
        return low.contains("fail") ||
            low.contains("error") ||
            low.contains("unsuccess") ||
            low.contains("block") ||
            low.contains("deny") ||
            low.contains("denied")
    }

    fun filterEntries(
        entries: List<DecryptedAuditEntry>,
        query: String,
        statusFilter: HistoryStatusFilter
    ): List<DecryptedAuditEntry> {
        val q = query.trim().lowercase()
        return entries.filter { entry ->
            val failed = isFailureOutcome(entry.outcome)
            val statusOk = when (statusFilter) {
                HistoryStatusFilter.ALL -> true
                HistoryStatusFilter.SUCCESS -> !failed
                HistoryStatusFilter.FAILED -> failed
            }
            if (!statusOk) return@filter false
            if (q.isEmpty()) return@filter true
            entry.commandText.lowercase().contains(q) ||
                entry.intentSummary.lowercase().contains(q) ||
                entry.outcome.lowercase().contains(q)
        }
    }

    fun cutoffMillisForRetention(retentionHours: Int, nowMillis: Long): Long? {
        if (retentionHours <= 0) return null
        return nowMillis - (retentionHours.toLong() * 3_600_000L)
    }

    fun pruneExpired(
        entries: List<DecryptedAuditEntry>,
        retentionHours: Int,
        nowMillis: Long
    ): List<DecryptedAuditEntry> {
        val cutoff = cutoffMillisForRetention(retentionHours, nowMillis) ?: return entries
        return entries.filter { it.timestampMillis >= cutoff }
    }

    fun retentionLabel(hours: Int): String = when (hours) {
        RETENTION_24_HOURS -> "24h"
        RETENTION_7_DAYS -> "7d"
        else -> "Off"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CommandHistoryCard(
    entries: List<DecryptedAuditEntry>,
    retentionHours: Int,
    onSetRetentionHours: (Int) -> Unit,
    onClearHistory: () -> Unit,
    onRunCommand: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf(HistoryStatusFilter.ALL) }

    val filtered = remember(entries, searchQuery, statusFilter) {
        CommandHistoryHelper.filterEntries(entries, searchQuery, statusFilter)
    }
    val timeFormatter = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("command_history_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("command_history_header"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = ChampagneGold,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Command History (${entries.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Encrypted on-device • Auto-clear: ${CommandHistoryHelper.retentionLabel(retentionHours)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse command history" else "Expand command history",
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
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search past commands...") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "Search history",
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("history_search_input")
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        HistoryStatusFilter.entries.forEach { filter ->
                            FilterChip(
                                selected = statusFilter == filter,
                                onClick = { statusFilter = filter },
                                label = {
                                    Text(
                                        when (filter) {
                                            HistoryStatusFilter.ALL -> "All"
                                            HistoryStatusFilter.SUCCESS -> "Success"
                                            HistoryStatusFilter.FAILED -> "Failed"
                                        }
                                    )
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("history_filter_${filter.name.lowercase()}")
                            )
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Auto-clear:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        listOf(
                            CommandHistoryHelper.RETENTION_24_HOURS,
                            CommandHistoryHelper.RETENTION_7_DAYS,
                            CommandHistoryHelper.RETENTION_MANUAL_ONLY
                        ).forEach { hours ->
                            FilterChip(
                                selected = retentionHours == hours,
                                onClick = { onSetRetentionHours(hours) },
                                label = { Text(CommandHistoryHelper.retentionLabel(hours)) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("history_retention_$hours")
                            )
                        }
                        if (entries.isNotEmpty()) {
                            TextButton(
                                onClick = onClearHistory,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("history_clear_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = "Clear command history",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Clear", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }

                    if (filtered.isEmpty()) {
                        Text(
                            text = if (entries.isEmpty()) {
                                "No commands logged yet."
                            } else {
                                "No commands match your filter."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            filtered.take(15).forEachIndexed { idx, entry ->
                                val failed = CommandHistoryHelper.isFailureOutcome(entry.outcome)
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (failed) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                                            contentDescription = if (failed) "Failed" else "Succeeded",
                                            tint = if (failed) MaterialTheme.colorScheme.error else EmeraldVerified,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = entry.commandText.ifBlank { entry.intentSummary },
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${entry.outcome} • ${timeFormatter.format(Date(entry.timestampMillis))}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (entry.commandText.isNotBlank()) {
                                            IconButton(
                                                onClick = { onRunCommand(entry.commandText) },
                                                modifier = Modifier.testTag("history_rerun_$idx")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PlayArrow,
                                                    contentDescription = "Run again: ${entry.commandText}",
                                                    tint = ChampagneGold,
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
            }
        }
    }
}
