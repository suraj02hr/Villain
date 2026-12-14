package com.example.voice

enum class DetectedLanguage(val label: String) {
    ENGLISH("English"),
    HINGLISH("Hinglish"),
    HINDI("Hindi")
}

enum class SystemControlTarget(val displayName: String) {
    WIFI("Wi-Fi"),
    MOBILE_DATA("Mobile Data"),
    BLUETOOTH("Bluetooth"),
    FLASHLIGHT("Flashlight"),
    VOLUME_UP("Volume Up"),
    VOLUME_DOWN("Volume Down"),
    MUTE("Silent / Mute"),
    UNMUTE("Unmute / Ring"),
    BRIGHTNESS("Brightness"),
    SETTINGS("System Settings"),
    NAV_BACK("Back"),
    NAV_HOME("Home"),
    NAV_RECENTS("Recent Apps"),
    NOTIFICATIONS("Notifications"),
    QUICK_SETTINGS("Quick Settings")
}

enum class DesiredToggleState {
    ON, OFF, TOGGLE
}

sealed interface NexusCommand {
    val rawText: String
    val strippedText: String
    val language: DetectedLanguage
    val wakeWordMatched: Boolean

    data class CallContact(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val contactQuery: String
    ) : NexusCommand

    data class WhatsAppMessage(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val recipientQuery: String,
        val messageBody: String,
        val platform: String = "whatsapp"
    ) : NexusCommand

    data class GoogleSearch(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val query: String
    ) : NexusCommand

    data class SnapchatSelfieFilter(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val filterStyle: String
    ) : NexusCommand

    data class SystemControl(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val target: SystemControlTarget,
        val state: DesiredToggleState
    ) : NexusCommand

    data class OpenApp(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val appQuery: String
    ) : NexusCommand

    data class AgentWake(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val agentName: String
    ) : NexusCommand

    data class SetAlarmOrTimer(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val isTimer: Boolean,
        val hour: Int?,
        val minute: Int?,
        val durationSeconds: Int?,
        val label: String
    ) : NexusCommand

    data class NavigateMaps(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val destination: String
    ) : NexusCommand

    data class YouTubeSearch(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val query: String
    ) : NexusCommand

    data class OpenCamera(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val frontFacing: Boolean
    ) : NexusCommand

    data class MediaAction(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val action: String
    ) : NexusCommand

    data class LegalBlocked(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val reason: String
    ) : NexusCommand

    data class Unknown(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean
    ) : NexusCommand
}

/**
 * Zero-cloud, deterministic multilingual intent parser supporting English, Hinglish, and Hindi.
 * Strips custom user wake phrases (e.g. "Hey Anshika", "Nexus") before resolving commands.
 */
object NexusIntentParser {

    private val devanagariRegex = Regex("[\\u0900-\\u097F]")

    private val hinglishMarkers = setOf(
        "karo", "kar", "kholo", "khol", "lagao", "laga", "bhejo", "bhej",
        "chalao", "chalu", "band", "ko", "pe", "aur", "mein", "se", "likho",
        "mila", "milao", "badhao", "kam", "jalao", "bujhao", "suno", "meri",
        "mera", "bhai", "didi"
    )

    private val hindiTranslitMap = mapOf(
        "कॉल" to "call",
        "फोन" to "phone",
        "लगाओ" to "lagao",
        "करो" to "karo",
        "कर" to "kar",
        "खोलो" to "kholo",
        "खोल" to "khol",
        "चालू" to "chalu",
        "बंद" to "band",
        "वाईफाई" to "wifi",
        "वाई-फाई" to "wifi",
        "डेटा" to "data",
        "मोबाइल" to "mobile",
        "ब्लूटूथ" to "bluetooth",
        "फ्लैशलाइट" to "flashlight",
        "टॉर्च" to "torch",
        "जलाओ" to "jalao",
        "बुझाओ" to "band",
        "व्हाट्सएप" to "whatsapp",
        "स्नैपचैट" to "snapchat",
        "इंस्टाग्राम" to "instagram",
        "यूट्यूब" to "youtube",
        "टेलीग्राम" to "telegram",
        "फेसबुक" to "facebook",
        "गूगल" to "google",
        "सर्च" to "search",
        "खोजो" to "search",
        "सेल्फी" to "selfie",
        "फिल्टर" to "filter",
        "भेजो" to "bhejo",
        "मैसेज" to "message",
        "को" to "ko",
        "पर" to "pe",
        "और" to "aur",
        "पापा" to "papa",
        "जी" to "ji",
        "मम्मी" to "mummy",
        "माँ" to "maa",
        "आवाज" to "volume",
        "बढ़ाओ" to "up",
        "कम" to "down",
        "साइलेंट" to "silent",
        "सेटिंग्स" to "settings",
        "हे" to "hey",
        "ओके" to "ok"
    )

    fun parse(rawInput: String, customWakeWord: String = "Nexus"): NexusCommand {
        val trimmed = rawInput.trim()
        val hasDevanagari = devanagariRegex.containsMatchIn(trimmed)
        val normalized = normalizeText(trimmed)
        val (stripped, wakeMatched) = stripWakeWord(normalized, customWakeWord)
        val language = detectLanguage(trimmed, normalized, hasDevanagari)

        if (stripped.isBlank()) {
            return if (wakeMatched) {
                val activeName = customWakeWord.trim().ifEmpty { "Nexus" }
                NexusCommand.AgentWake(trimmed, stripped, language, true, activeName)
            } else {
                NexusCommand.Unknown(trimmed, stripped, language, false)
            }
        }

        // 0. Legal & Safety Guard (blocks clearly illegal/harmful commands)
        checkLegalSafety(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 1. Google Search commands
        parseGoogleSearch(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 2. YouTube search / play commands
        parseYouTubeSearch(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 3. WhatsApp / Text Messaging commands
        parseMessaging(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 4. Snapchat Selfie & Aesthetic Filter commands
        parseSnapchatSelfie(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 5. Alarm / Timer commands
        parseAlarmOrTimer(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 6. Maps / Navigation commands
        parseNavigation(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 7. Camera / Selfie commands
        parseCamera(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 8. Media playback controls
        parseMediaControl(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 9. System Settings & Hardware Toggles
        parseSystemControl(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 10. Phone Call commands
        parseCall(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 11. Open App commands (Instagram, YouTube, Snapchat, WhatsApp, Telegram, Facebook, etc.)
        parseOpenApp(trimmed, stripped, language, wakeMatched)?.let { return it }

        // 12. Any other legal natural query/task -> search Google cleanly instead of failing
        if (stripped.length >= 2) {
            return NexusCommand.GoogleSearch(trimmed, stripped, language, wakeMatched, stripped)
        }

        return NexusCommand.Unknown(trimmed, stripped, language, wakeMatched)
    }

    private fun normalizeText(input: String): String {
        var text = input.lowercase().trim()
        hindiTranslitMap.forEach { (hi, en) ->
            text = text.replace(hi, " $en ")
        }
        return text
            .replace(Regex("[,!?.।]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun stripWakeWord(normalized: String, customWakeWord: String): Pair<String, Boolean> {
        val wakeTokens = listOf(customWakeWord.lowercase().trim(), "nexus")
            .filter { it.isNotBlank() }
            .distinct()

        for (wake in wakeTokens) {
            val prefixes = listOf(
                "hey $wake ",
                "ok $wake ",
                "okay $wake ",
                "hi $wake ",
                "hello $wake ",
                "suno $wake ",
                "sun $wake ",
                "oye $wake ",
                "yo $wake ",
                "$wake "
            )
            for (prefix in prefixes) {
                if (normalized.startsWith(prefix)) {
                    return normalized.removePrefix(prefix).trim() to true
                }
            }
            val standalone = setOf(
                wake,
                "hey $wake",
                "ok $wake",
                "okay $wake",
                "hi $wake",
                "hello $wake",
                "suno $wake",
                "oye $wake",
                "yo $wake"
            )
            if (normalized in standalone) {
                return "" to true
            }
        }
        return normalized to false
    }

    private fun detectLanguage(
        raw: String,
        normalized: String,
        hasDevanagari: Boolean
    ): DetectedLanguage {
        if (hasDevanagari) return DetectedLanguage.HINDI
        val tokens = normalized.split(" ").toSet()
        val hasHinglish = tokens.any { it in hinglishMarkers }
        return if (hasHinglish || devanagariRegex.containsMatchIn(raw)) {
            DetectedLanguage.HINGLISH
        } else {
            DetectedLanguage.ENGLISH
        }
    }

    private fun parseGoogleSearch(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.GoogleSearch? {
        if (!stripped.contains("google") && !stripped.startsWith("search ")) {
            return null
        }
        if (stripped == "open google" || stripped == "google kholo") return null

        val patterns = listOf(
            Regex("^(?:search\\s+)?(?:on\\s+)?google\\s+(?:for|about|pe|par)?\\s*(.+)$"),
            Regex("^search\\s+(.+?)\\s+(?:on|in)\\s+google$"),
            Regex("^google\\s+(?:pe|par)?\\s*(.+?)\\s+(?:search|dhundo|batao)(?:\\s+karo)?$"),
            Regex("^search\\s+(?:for\\s+)?(.+)$")
        )
        for (regex in patterns) {
            regex.find(stripped)?.let { match ->
                val q = match.groupValues[1]
                    .replace(Regex("\\b(search|karo|kar|on google|in google)\\b"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (q.isNotBlank()) {
                    return NexusCommand.GoogleSearch(raw, stripped, lang, wakeMatched, q)
                }
            }
        }
        return null
    }

    private fun parseMessaging(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.WhatsAppMessage? {
        val mentionsPlatform = stripped.contains("whatsapp") || stripped.contains("telegram") ||
            stripped.contains("sms") || stripped.contains("text") || stripped.contains("message")
        if (!mentionsPlatform) return null

        if (!stripped.contains("text ") && !stripped.contains("message ") &&
            !stripped.contains("bhejo") && !stripped.contains("likho") &&
            !stripped.contains("send ") && (stripped.startsWith("open ") || stripped.endsWith("kholo"))
        ) {
            return null
        }

        val platform = when {
            stripped.contains("telegram") -> "telegram"
            stripped.contains("sms") && !stripped.contains("whatsapp") -> "sms"
            else -> "whatsapp"
        }

        val textToRegex = Regex("(?:text|send|say|likho|bhejo|message)\\s+(.+?)\\s+(?:to|ko)\\s+([a-z0-9_ ]+?)(?:\\s+on\\s+(?:whatsapp|telegram|sms))?$")
        textToRegex.find(stripped)?.let { match ->
            val msg = match.groupValues[1].trim()
            val person = cleanContactTokens(match.groupValues[2])
            if (person.isNotBlank() && msg.isNotBlank()) {
                return NexusCommand.WhatsAppMessage(raw, stripped, lang, wakeMatched, person, msg, platform)
            }
        }

        val hinglishRegex = Regex("([a-z0-9_ ]+?)\\s+ko\\s+(?:(?:whatsapp|telegram|sms)(?:\\s+pe|\\s+par|\\s+message)?\\s+)?(.+?)\\s*(?:bhejo|bhej|likho|karo|kar|send)$")
        hinglishRegex.find(stripped)?.let { match ->
            val person = cleanContactTokens(
                match.groupValues[1]
                    .replace("open whatsapp and", "")
                    .replace("whatsapp kholo aur", "")
                    .replace("whatsapp", "")
                    .replace("telegram", "")
            )
            val msg = match.groupValues[2]
                .replace(Regex("^(message|text|pe|par)\\s+"), "")
                .trim()
            if (person.isNotBlank() && msg.isNotBlank() && !msg.contains("call")) {
                return NexusCommand.WhatsAppMessage(raw, stripped, lang, wakeMatched, person, msg, platform)
            }
        }

        val directRegex = Regex("(?:whatsapp|telegram|text|message)\\s+(?:to\\s+)?([a-z0-9_]+)\\s+(?:saying|that|:)?\\s*(.+)$")
        directRegex.find(stripped)?.let { match ->
            val person = cleanContactTokens(match.groupValues[1])
            val msg = match.groupValues[2].trim()
            if (person.isNotBlank() && msg.isNotBlank() && person != "and" && person != "kholo") {
                return NexusCommand.WhatsAppMessage(raw, stripped, lang, wakeMatched, person, msg, platform)
            }
        }

        return null
    }

    private fun parseSnapchatSelfie(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.SnapchatSelfieFilter? {
        val mentionsSnap = stripped.contains("snapchat") || stripped.contains("snap ")
        val mentionsSelfieOrFilter = stripped.contains("selfie") ||
            stripped.contains("filter") ||
            stripped.contains("aesthetic") ||
            stripped.contains("lens")

        if (mentionsSnap && mentionsSelfieOrFilter) {
            val style = when {
                stripped.contains("aesthetic") -> "Aesthetic"
                stripped.contains("vintage") -> "Vintage"
                stripped.contains("glow") -> "Soft Glow"
                else -> "Aesthetic Selfie"
            }
            return NexusCommand.SnapchatSelfieFilter(raw, stripped, lang, wakeMatched, style)
        }
        return null
    }

    private fun parseSystemControl(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.SystemControl? {
        val desiredState = when {
            Regex("\\b(on|enable|start|turn on|chalu|kholo|jalao|unmute|ring)\\b").containsMatchIn(stripped) ->
                DesiredToggleState.ON
            Regex("\\b(off|disable|stop|turn off|band|bujhao|silent|mute)\\b").containsMatchIn(stripped) ->
                DesiredToggleState.OFF
            else -> DesiredToggleState.TOGGLE
        }

        val target = when {
            stripped.contains("wifi") || stripped.contains("wi-fi") || stripped.contains("wi fi") ->
                SystemControlTarget.WIFI
            stripped.contains("mobile data") || stripped.contains("cellular") ||
                stripped.contains("internet") || Regex("\\bdata\\b").containsMatchIn(stripped) ->
                SystemControlTarget.MOBILE_DATA
            stripped.contains("bluetooth") -> SystemControlTarget.BLUETOOTH
            stripped.contains("flashlight") || stripped.contains("torch") || stripped.contains("flash") ->
                SystemControlTarget.FLASHLIGHT
            stripped.contains("silent") || (stripped.contains("mute") && !stripped.contains("unmute")) ->
                SystemControlTarget.MUTE
            stripped.contains("unmute") || stripped.contains("ring mode") ->
                SystemControlTarget.UNMUTE
            stripped.contains("volume") && (stripped.contains("up") || stripped.contains("increase") ||
                stripped.contains("high") || stripped.contains("badhao") || stripped.contains("zyada")) ->
                SystemControlTarget.VOLUME_UP
            stripped.contains("volume") && (stripped.contains("down") || stripped.contains("decrease") ||
                stripped.contains("low") || stripped.contains("kam")) ->
                SystemControlTarget.VOLUME_DOWN
            stripped.contains("brightness") -> SystemControlTarget.BRIGHTNESS
            stripped.contains("quick settings") -> SystemControlTarget.QUICK_SETTINGS
            stripped.contains("notification") -> SystemControlTarget.NOTIFICATIONS
            stripped.contains("go back") || stripped == "back" || stripped.contains("peeche") ->
                SystemControlTarget.NAV_BACK
            stripped.contains("go home") || stripped == "home screen" ->
                SystemControlTarget.NAV_HOME
            stripped.contains("recent apps") || stripped.contains("recents") ->
                SystemControlTarget.NAV_RECENTS
            stripped.contains("system settings") || stripped == "settings" || stripped == "open settings" ->
                SystemControlTarget.SETTINGS
            else -> null
        } ?: return null

        return NexusCommand.SystemControl(raw, stripped, lang, wakeMatched, target, desiredState)
    }

    private fun parseCall(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.CallContact? {
        val hinglishCall = Regex("^(.+?)\\s+ko\\s+(?:call|phone|ring)\\s*(?:karo|kar|lagao|laga|mila|milao)?$").find(stripped)
        if (hinglishCall != null) {
            val target = cleanContactTokens(hinglishCall.groupValues[1])
            if (target.isNotBlank()) {
                return NexusCommand.CallContact(raw, stripped, lang, wakeMatched, target)
            }
        }

        val englishCall = Regex("^(?:please\\s+)?(?:make a\\s+)?(?:call|dial|ring|phone)\\s+(?:to\\s+)?(.+?)(?:\\s+now|\\s+karo|\\s+kar)?$").find(stripped)
        if (englishCall != null) {
            val target = cleanContactTokens(englishCall.groupValues[1])
            if (target.isNotBlank()) {
                return NexusCommand.CallContact(raw, stripped, lang, wakeMatched, target)
            }
        }
        return null
    }

    private fun parseOpenApp(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.OpenApp? {
        val suffixMatch = Regex("^(.+?)\\s+(?:kholo|khol|chalu karo|chalu kar|chalao|open karo|open kar|launch karo)$").find(stripped)
        if (suffixMatch != null) {
            val app = cleanAppTokens(suffixMatch.groupValues[1])
            if (app.isNotBlank()) {
                return NexusCommand.OpenApp(raw, stripped, lang, wakeMatched, app)
            }
        }

        val prefixMatch = Regex("^(?:please\\s+)?(?:open|launch|start|run)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?$").find(stripped)
        if (prefixMatch != null) {
            val app = cleanAppTokens(prefixMatch.groupValues[1])
            if (app.isNotBlank()) {
                return NexusCommand.OpenApp(raw, stripped, lang, wakeMatched, app)
            }
        }
        return null
    }

    private fun cleanContactTokens(raw: String): String {
        return raw
            .replace(Regex("\\b(the|my|to|ko|please|number)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun cleanAppTokens(raw: String): String {
        return raw
            .replace(Regex("\\b(the|app|application|mera|meri)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun checkLegalSafety(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.LegalBlocked? {
        val blockedRegex = Regex(
            "\\b(hack|phish|malware|ransomware|keylogger|steal\\s+otp|steal\\s+password|" +
                "crack\\s+password|ddos|carding|fraud\\s+bank|bomb\\s+making|illegal\\s+weapon)\\b"
        )
        return if (blockedRegex.containsMatchIn(stripped)) {
            NexusCommand.LegalBlocked(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                reason = "Nexus only executes legal and safe user tasks."
            )
        } else null
    }

    private fun parseYouTubeSearch(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.YouTubeSearch? {
        if (!stripped.contains("youtube")) return null
        if (stripped == "open youtube" || stripped == "youtube kholo" || stripped == "youtube") return null

        val patterns = listOf(
            Regex("^(?:search|play|watch|find)\\s+(.+?)\\s+(?:on|in)\\s+youtube$"),
            Regex("^youtube\\s+(?:pe|par|me|mein)?\\s*(.+?)\\s+(?:chalao|search|lagao|batao|play)(?:\\s+karo)?$"),
            Regex("^(?:open\\s+)?youtube\\s+(?:and\\s+)?(?:search|play|watch)\\s+(?:for\\s+)?(.+)$")
        )
        for (regex in patterns) {
            regex.find(stripped)?.let { match ->
                val q = match.groupValues[1].trim()
                if (q.isNotBlank()) {
                    return NexusCommand.YouTubeSearch(raw, stripped, lang, wakeMatched, q)
                }
            }
        }
        return null
    }

    private fun parseAlarmOrTimer(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.SetAlarmOrTimer? {
        if (stripped.contains("timer")) {
            val minMatch = Regex("(\\d+)\\s*(?:min|minute|minutes)").find(stripped)
            val secMatch = Regex("(\\d+)\\s*(?:sec|second|seconds)").find(stripped)
            val hrsMatch = Regex("(\\d+)\\s*(?:hr|hour|hours)").find(stripped)
            val totalSeconds = ((hrsMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0) * 3600) +
                ((minMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0) * 60) +
                (secMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0)
            if (totalSeconds > 0) {
                return NexusCommand.SetAlarmOrTimer(
                    rawText = raw,
                    strippedText = stripped,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    isTimer = true,
                    hour = null,
                    minute = null,
                    durationSeconds = totalSeconds,
                    label = "Nexus Timer"
                )
            }
        }

        if (stripped.contains("alarm")) {
            val timeMatch = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|baje)?").find(stripped)
            if (timeMatch != null) {
                var hour = timeMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: 7
                val minute = timeMatch.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
                val meridiem = timeMatch.groupValues[3]
                if (meridiem == "pm" && hour in 1..11) hour += 12
                if (meridiem == "am" && hour == 12) hour = 0
                return NexusCommand.SetAlarmOrTimer(
                    rawText = raw,
                    strippedText = stripped,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    isTimer = false,
                    hour = hour,
                    minute = minute,
                    durationSeconds = null,
                    label = "Nexus Alarm"
                )
            }
        }
        return null
    }

    private fun parseNavigation(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.NavigateMaps? {
        val patterns = listOf(
            Regex("^(?:navigate|directions|route|take me)\\s+(?:to\\s+)?(.+)$"),
            Regex("^(?:maps|google maps)\\s+(?:pe|par|on)?\\s*(.+?)\\s*(?:dikhao|search|navigate)?$")
        )
        for (regex in patterns) {
            regex.find(stripped)?.let { match ->
                val dest = match.groupValues[1].trim()
                if (dest.isNotBlank() && dest != "open") {
                    return NexusCommand.NavigateMaps(raw, stripped, lang, wakeMatched, dest)
                }
            }
        }
        return null
    }

    private fun parseCamera(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.OpenCamera? {
        val wantsSelfie = stripped == "take a selfie" || stripped == "take selfie" || stripped == "selfie lo"
        val wantsPhoto = stripped == "take a photo" || stripped == "take a picture" ||
            stripped == "photo khicho" || stripped == "open camera" || stripped == "camera kholo"
        if (wantsSelfie || wantsPhoto) {
            return NexusCommand.OpenCamera(raw, stripped, lang, wakeMatched, frontFacing = wantsSelfie)
        }
        return null
    }

    private fun parseMediaControl(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.MediaAction? {
        return when {
            stripped in setOf("play music", "pause music", "resume music", "stop music", "gaana chalao", "gaana band karo") ->
                NexusCommand.MediaAction(raw, stripped, lang, wakeMatched, "PLAY_PAUSE")
            stripped in setOf("next song", "next track", "skip song", "agla gaana") ->
                NexusCommand.MediaAction(raw, stripped, lang, wakeMatched, "NEXT")
            stripped in setOf("previous song", "previous track", "pichla gaana") ->
                NexusCommand.MediaAction(raw, stripped, lang, wakeMatched, "PREVIOUS")
            else -> null
        }
    }
}
