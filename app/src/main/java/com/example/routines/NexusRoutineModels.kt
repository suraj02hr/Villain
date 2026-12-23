package com.example.routines

import java.util.Locale

/**
 * Multi-step voice routine supporting both built-in presets, user-editable custom macros,
 * and optional automatic triggers (daily schedule and Bluetooth/car audio connection).
 */
data class NexusRoutine(
    val id: String,
    val name: String,
    val triggerPhrases: List<String>,
    val steps: List<String>,
    val isBuiltIn: Boolean = false,
    val scheduleEnabled: Boolean = false,
    val scheduleHour: Int? = null,
    val scheduleMinute: Int? = null,
    val triggerOnBluetooth: Boolean = false,
    val bluetoothDeviceFilter: String? = null
) {
    fun hasSmartTrigger(): Boolean {
        val hasSchedule = scheduleEnabled && scheduleHour != null && scheduleMinute != null
        return hasSchedule || triggerOnBluetooth
    }

    fun triggerBadgeSummary(): String? {
        val parts = mutableListOf<String>()
        if (scheduleEnabled && scheduleHour != null && scheduleMinute != null) {
            val hh = scheduleHour.coerceIn(0, 23)
            val mm = scheduleMinute.coerceIn(0, 59)
            parts.add(String.format(Locale.US, "%02d:%02d daily", hh, mm))
        }
        if (triggerOnBluetooth) {
            val filter = bluetoothDeviceFilter?.trim().orEmpty()
            parts.add(if (filter.isNotEmpty()) "BT: $filter" else "BT: Any")
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" • ")
    }

    fun matchesUtterance(rawInput: String, wakeWord: String = "Nexus"): Boolean {
        val cleaned = normalizePhrase(rawInput, wakeWord)
        if (cleaned.isEmpty()) return false

        val candidates = buildList {
            add(normalizePhrase(name, ""))
            triggerPhrases.forEach { add(normalizePhrase(it, "")) }
        }.filter { it.isNotEmpty() }.distinct()

        return candidates.any { trigger ->
            cleaned == trigger ||
                cleaned == "run $trigger" ||
                cleaned == "start $trigger" ||
                cleaned == "activate $trigger" ||
                cleaned == "$trigger chalao" ||
                cleaned == "$trigger chalu karo" ||
                cleaned == "$trigger on karo" ||
                cleaned == "$trigger shuru karo"
        }
    }

    companion object {
        private const val RECORD_SEP = "\n<<<R>>>\n"
        private const val FIELD_SEP = "\t<<<F>>>\t"
        private const val ITEM_SEP = "\u001F"

        fun builtInPresets(): List<NexusRoutine> = listOf(
            NexusRoutine(
                id = "builtin_morning",
                name = "Morning Mode",
                triggerPhrases = listOf("morning mode", "good morning", "subah mode", "morning routine"),
                steps = listOf("Turn on Wi-Fi", "Turn up volume", "Open WhatsApp"),
                isBuiltIn = true
            ),
            NexusRoutine(
                id = "builtin_driving",
                name = "Driving Mode",
                triggerPhrases = listOf("driving mode", "drive mode", "car mode", "gaadi mode", "driving routine"),
                steps = listOf("Turn on Bluetooth", "Turn up volume", "Open Google Maps"),
                isBuiltIn = true
            ),
            NexusRoutine(
                id = "builtin_sleep",
                name = "Sleep Mode",
                triggerPhrases = listOf("sleep mode", "night mode", "good night", "so jao", "bedtime routine"),
                steps = listOf("Turn off Wi-Fi", "Turn off flashlight", "Pause video"),
                isBuiltIn = true
            )
        )

        fun normalizePhrase(input: String, wakeWord: String): String {
            var text = input.lowercase()
                .replace(Regex("[,!?.।;]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            val wakes = listOf(wakeWord.lowercase().trim(), "nexus").filter { it.isNotBlank() }.distinct()
            for (wake in wakes) {
                for (prefix in listOf("hey $wake ", "ok $wake ", "okay $wake ", "suno $wake ", "oye $wake ", "$wake ")) {
                    if (text.startsWith(prefix)) {
                        text = text.removePrefix(prefix).trim()
                    }
                }
            }
            return text
        }

        private fun sanitizeToken(raw: String): String = raw
            .replace(RECORD_SEP, " ")
            .replace(FIELD_SEP, " ")
            .replace(ITEM_SEP, " ")
            .replace("\r", " ")
            .replace("\n", " ")
            .trim()

        fun serializeCustomList(routines: List<NexusRoutine>): String {
            return routines.filterNot { it.isBuiltIn }.mapNotNull { r ->
                val cleanName = sanitizeToken(r.name)
                val cleanSteps = r.steps.map(::sanitizeToken).filter { it.isNotEmpty() }
                if (cleanName.isEmpty() || cleanSteps.isEmpty()) return@mapNotNull null
                val cleanId = sanitizeToken(r.id).ifEmpty { "custom_$cleanName" }
                val cleanTriggers = r.triggerPhrases.map(::sanitizeToken)
                    .filter { it.isNotEmpty() }
                    .ifEmpty { listOf(cleanName.lowercase()) }
                val cleanBtFilter = r.bluetoothDeviceFilter?.let(::sanitizeToken).orEmpty()
                listOf(
                    cleanId,
                    cleanName,
                    cleanTriggers.joinToString(ITEM_SEP),
                    cleanSteps.joinToString(ITEM_SEP),
                    if (r.scheduleEnabled) "1" else "0",
                    r.scheduleHour?.coerceIn(0, 23)?.toString().orEmpty(),
                    r.scheduleMinute?.coerceIn(0, 59)?.toString().orEmpty(),
                    if (r.triggerOnBluetooth) "1" else "0",
                    cleanBtFilter
                ).joinToString(FIELD_SEP)
            }.joinToString(RECORD_SEP)
        }

        fun deserializeCustomList(raw: String): List<NexusRoutine> {
            if (raw.isBlank()) return emptyList()
            return raw.split(RECORD_SEP).mapIndexedNotNull { i, record ->
                val fields = record.split(FIELD_SEP)
                if (fields.size < 4) return@mapIndexedNotNull null
                val name = fields[1].trim()
                if (name.isEmpty()) return@mapIndexedNotNull null
                val id = fields[0].trim().ifEmpty { "custom_${i}_$name" }
                val triggers = fields[2].split(ITEM_SEP).map { it.trim() }.filter { it.isNotEmpty() }
                    .ifEmpty { listOf(name.lowercase()) }
                val steps = fields[3].split(ITEM_SEP).map { it.trim() }.filter { it.isNotEmpty() }
                if (steps.isEmpty()) return@mapIndexedNotNull null

                val scheduleEnabled = fields.getOrNull(4) == "1"
                val scheduleHour = fields.getOrNull(5)?.toIntOrNull()?.takeIf { it in 0..23 }
                val scheduleMinute = fields.getOrNull(6)?.toIntOrNull()?.takeIf { it in 0..59 }
                val triggerOnBt = fields.getOrNull(7) == "1"
                val btFilter = fields.getOrNull(8)?.trim()?.takeIf { it.isNotEmpty() }

                NexusRoutine(
                    id = id,
                    name = name,
                    triggerPhrases = triggers,
                    steps = steps,
                    isBuiltIn = false,
                    scheduleEnabled = scheduleEnabled && scheduleHour != null && scheduleMinute != null,
                    scheduleHour = scheduleHour,
                    scheduleMinute = scheduleMinute,
                    triggerOnBluetooth = triggerOnBt,
                    bluetoothDeviceFilter = btFilter
                )
            }
        }

        /**
         * Merges built-in presets with custom routines (if a custom routine shares a built-in ID,
         * the customized version replaces that preset so presets remain editable).
         */
        fun mergeWithBuiltIns(customRoutines: List<NexusRoutine>): List<NexusRoutine> {
            val byId = LinkedHashMap<String, NexusRoutine>()
            builtInPresets().forEach { byId[it.id] = it }
            customRoutines.forEach { byId[it.id] = it }
            return byId.values.toList()
        }

        fun findMatchingRoutine(
            routines: List<NexusRoutine>,
            rawInput: String,
            wakeWord: String
        ): NexusRoutine? {
            return routines.firstOrNull { it.matchesUtterance(rawInput, wakeWord) }
        }
    }
}

/**
 * Pure-Kotlin evaluator for smart routine triggers (daily schedule and Bluetooth/car audio).
 */
object RoutineTriggerMatcher {

    fun parseTimeText(input: String): Pair<Int, Int>? {
        val cleaned = input.trim()
        if (cleaned.isEmpty()) return null
        val match = Regex("""^(\d{1,2}):(\d{2})$""").matchEntire(cleaned) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    fun formatTimeText(hour: Int?, minute: Int?): String {
        if (hour == null || minute == null) return ""
        return String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    }

    fun matchesSchedule(
        routine: NexusRoutine,
        hour: Int,
        minute: Int,
        dayKey: Int,
        lastTriggeredDayKey: Int?
    ): Boolean {
        if (!routine.scheduleEnabled) return false
        val targetH = routine.scheduleHour ?: return false
        val targetM = routine.scheduleMinute ?: return false
        if (lastTriggeredDayKey == dayKey) return false
        return targetH == hour && targetM == minute
    }

    fun matchesBluetooth(
        routine: NexusRoutine,
        connectedDeviceName: String?
    ): Boolean {
        if (!routine.triggerOnBluetooth) return false
        val filter = routine.bluetoothDeviceFilter?.trim().orEmpty()
        if (filter.isEmpty()) return true
        val actual = connectedDeviceName?.trim().orEmpty()
        if (actual.isEmpty()) return false
        return actual.contains(filter, ignoreCase = true)
    }

    fun findBluetoothMatch(
        routines: List<NexusRoutine>,
        connectedDeviceName: String?
    ): NexusRoutine? {
        val deviceSpecific = routines.firstOrNull { r ->
            r.triggerOnBluetooth &&
                !r.bluetoothDeviceFilter.isNullOrBlank() &&
                matchesBluetooth(r, connectedDeviceName)
        }
        if (deviceSpecific != null) return deviceSpecific
        return routines.firstOrNull { r ->
            r.triggerOnBluetooth && r.bluetoothDeviceFilter.isNullOrBlank()
        }
    }
}
