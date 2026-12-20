package com.example.routines

/**
 * Multi-step voice routine supporting both built-in presets and user-editable custom macros.
 */
data class NexusRoutine(
    val id: String,
    val name: String,
    val triggerPhrases: List<String>,
    val steps: List<String>,
    val isBuiltIn: Boolean = false
) {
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
                listOf(
                    cleanId,
                    cleanName,
                    cleanTriggers.joinToString(ITEM_SEP),
                    cleanSteps.joinToString(ITEM_SEP)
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
                NexusRoutine(
                    id = id,
                    name = name,
                    triggerPhrases = triggers,
                    steps = steps,
                    isBuiltIn = false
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
