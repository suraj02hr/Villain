package com.example.voice

import com.example.ai.ConversationContextSnapshot
import com.example.messaging.MessageFollowUpAction
import com.example.messaging.MessageOutputStyle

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
        val platform: String = "whatsapp",
        val targetStyle: MessageOutputStyle = MessageOutputStyle.HINGLISH,
        val explicitStyleRequested: Boolean = false
    ) : NexusCommand

    data class MessageDraftNeeded(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val recipientQuery: String,
        val platform: String = "whatsapp",
        val targetStyle: MessageOutputStyle = MessageOutputStyle.HINGLISH,
        val explicitStyleRequested: Boolean = false
    ) : NexusCommand

    data class MessageFollowUp(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val action: MessageFollowUpAction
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

    data class ConfirmAction(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean
    ) : NexusCommand

    data class CancelAction(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean
    ) : NexusCommand

    data class ClarificationNeeded(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val prompt: String
    ) : NexusCommand

    data class ConversationalReply(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val message: String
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

data class IntentAnalysis(
    val command: NexusCommand,
    val confidence: Float,
    val requiresConfirmation: Boolean,
    val shouldConsultAi: Boolean,
    val isContextDependent: Boolean = false
)

/**
 * High-speed multilingual NLU engine supporting English, Hinglish, and Hindi (Devanagari).
 * Resolves clear deterministic commands locally in <0.5ms, handles synonyms, Hindi/English
 * number words, contextual pronoun follow-ups, safety confirmations, and signals complex/ambiguous
 * queries for Gemini interpretation.
 */
object NexusIntentParser {

    private val devanagariRegex = Regex("[\\u0900-\\u097F]")

    private val hinglishMarkers = setOf(
        "karo", "kar", "kholo", "khol", "lagao", "laga", "bhejo", "bhej",
        "chalao", "chalu", "band", "ko", "pe", "aur", "mein", "se", "likho",
        "mila", "milao", "badhao", "kam", "jalao", "bujhao", "suno", "meri",
        "mera", "bhai", "didi", "zara", "thoda", "abhi", "dobara", "unhe",
        "bol", "batao", "dikhao", "rasta", "baje", "subah", "shaam", "raat",
        "haan", "nahi", "mat", "karni", "baat", "andhera", "batti"
    )

    private val hindiTranslitMap = linkedMapOf(
        "कॉल" to "call",
        "फोन" to "phone",
        "मिलाओ" to "milao",
        "लगाओ" to "lagao",
        "बात" to "baat",
        "करनी" to "karni",
        "करो" to "karo",
        "कर" to "kar",
        "खोलो" to "kholo",
        "खोल" to "khol",
        "चलाओ" to "chalao",
        "चालू" to "chalu",
        "बंद" to "band",
        "वाईफाई" to "wifi",
        "वाई-फाई" to "wifi",
        "डेटा" to "data",
        "इंटरनेट" to "internet",
        "मोबाइल" to "mobile",
        "ब्लूटूथ" to "bluetooth",
        "फ्लैशलाइट" to "flashlight",
        "टॉर्च" to "torch",
        "बत्ती" to "torch",
        "अंधेरा" to "andhera",
        "जलाओ" to "jalao",
        "बुझाओ" to "band",
        "व्हाट्सएप" to "whatsapp",
        "स्नैपचैट" to "snapchat",
        "इंस्टाग्राम" to "instagram",
        "यूट्यूब" to "youtube",
        "टेलीग्राम" to "telegram",
        "फेसबुक" to "facebook",
        "मैसेंजर" to "messenger",
        "डीएम" to "dm",
        "गूगल" to "google",
        "कैमरा" to "camera",
        "सर्च" to "search",
        "खोजो" to "search",
        "ढूंढो" to "search",
        "बताओ" to "batao",
        "दिखाओ" to "dikhao",
        "रास्ता" to "rasta",
        "सेल्फी" to "selfie",
        "फोटो" to "photo",
        "फिल्टर" to "filter",
        "भेजो" to "bhejo",
        "मैसेज" to "message",
        "बोल" to "bol",
        "अलार्म" to "alarm",
        "टाइमर" to "timer",
        "मिनट" to "minute",
        "घंटा" to "hour",
        "घंटे" to "hour",
        "सेकंड" to "second",
        "बजे" to "baje",
        "सुबह" to "subah",
        "शाम" to "shaam",
        "गाना" to "gaana",
        "संगीत" to "music",
        "अगला" to "next",
        "पिछला" to "previous",
        "को" to "ko",
        "पर" to "pe",
        "से" to "se",
        "में" to "mein",
        "और" to "aur",
        "कि" to "ki",
        "का" to "ka",
        "पापा" to "papa",
        "जी" to "ji",
        "मम्मी" to "mummy",
        "माँ" to "maa",
        "आवाज" to "volume",
        "आवाज़" to "volume",
        "बढ़ाओ" to "up",
        "कम" to "down",
        "साइलेंट" to "silent",
        "म्यूट" to "mute",
        "सेटिंग्स" to "settings",
        "अंग्रेजी" to "english",
        "इंग्लिश" to "english",
        "हिंग्लिश" to "hinglish",
        "हिन्दी" to "hindi",
        "हिंदी" to "hindi",
        "छोटा" to "shorter",
        "बदलो" to "change",
        "है" to "hai",
        "हूँ" to "hoon",
        "हूं" to "hoon",
        "मुझे" to "mujhe",
        "मेरा" to "mera",
        "मेरी" to "meri",
        "कृपया" to "please",
        "हाँ" to "haan",
        "हां" to "haan",
        "नहीं" to "nahi",
        "मत" to "mat",
        "रद्द" to "cancel",
        "दोबारा" to "dobara",
        "उन्हें" to "unhe",
        "हे" to "hey",
        "ओके" to "ok",
        "पंद्रह" to "15",
        "तीस" to "30",
        "बीस" to "20",
        "दस" to "10",
        "आधा" to "half",
        "एक" to "1",
        "दो" to "2",
        "तीन" to "3",
        "चार" to "4",
        "पांच" to "5",
        "पाँच" to "5",
        "छह" to "6",
        "सात" to "7",
        "आठ" to "8",
        "नौ" to "9"
    )

    private val numberWordMap = mapOf(
        "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5",
        "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9", "ten" to "10",
        "eleven" to "11", "twelve" to "12", "fifteen" to "15", "twenty" to "20",
        "thirty" to "30", "forty" to "40", "forty five" to "45", "sixty" to "60",
        "ek" to "1", "teen" to "3", "char" to "4", "paanch" to "5", "panch" to "5",
        "chhe" to "6", "saat" to "7", "aath" to "8", "nau" to "9", "das" to "10",
        "pandrah" to "15", "bees" to "20", "tees" to "30", "saath" to "60"
    )

    fun parse(rawInput: String, customWakeWord: String = "Nexus"): NexusCommand {
        return analyze(rawInput, customWakeWord).command
    }

    fun analyze(
        rawInput: String,
        customWakeWord: String = "Nexus",
        context: ConversationContextSnapshot = ConversationContextSnapshot(),
        asrConfidence: Float = 1.0f
    ): IntentAnalysis {
        val trimmed = rawInput.trim()
        val hasDevanagari = devanagariRegex.containsMatchIn(trimmed)
        val normalized = normalizeText(trimmed)
        val (stripped, wakeMatched) = stripWakeWord(normalized, customWakeWord)
        val language = detectLanguage(trimmed, normalized, hasDevanagari)

        if (stripped.isBlank()) {
            return if (wakeMatched) {
                val activeName = customWakeWord.trim().ifEmpty { "Nexus" }
                IntentAnalysis(
                    command = NexusCommand.AgentWake(trimmed, stripped, language, true, activeName),
                    confidence = 0.98f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false
                )
            } else {
                IntentAnalysis(
                    command = NexusCommand.Unknown(trimmed, stripped, language, false),
                    confidence = 0.0f,
                    requiresConfirmation = false,
                    shouldConsultAi = false
                )
            }
        }

        // 0. Legal & Safety Guard (highest priority)
        checkLegalSafety(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.99f, requiresConfirmation = false, shouldConsultAi = false)
        }

        // 0b. Pending Confirmation / Cancel / Message Draft follow-ups
        parseConfirmOrCancel(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.95f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false, isContextDependent = true)
        }

        parseMessageFollowUp(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.94f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false, isContextDependent = true)
        }

        // 0c. Contextual Pronoun Follow-ups ("text him...", "call him again", "unhe whatsapp karo...")
        parseContextualFollowUp(trimmed, stripped, language, wakeMatched, context)?.let { cmd ->
            val sensitive = cmd is NexusCommand.CallContact || cmd is NexusCommand.WhatsAppMessage
            return IntentAnalysis(
                command = cmd,
                confidence = 0.88f * asrConfidence,
                requiresConfirmation = sensitive,
                shouldConsultAi = false,
                isContextDependent = true
            )
        }

        // 1. Google Search commands
        parseGoogleSearch(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.94f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false)
        }

        // 2. YouTube search / play commands
        parseYouTubeSearch(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.94f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false)
        }

        // 3. Universal Social Messaging (WhatsApp, Instagram, Snapchat, Telegram, Messenger, SMS)
        parseMessaging(trimmed, stripped, language, wakeMatched)?.let { cmd ->
            val isDraftOrClarify = cmd is NexusCommand.ClarificationNeeded || cmd is NexusCommand.MessageDraftNeeded
            return IntentAnalysis(
                command = cmd,
                confidence = if (cmd is NexusCommand.ClarificationNeeded) 0.55f else 0.92f * asrConfidence,
                requiresConfirmation = !isDraftOrClarify,
                shouldConsultAi = false
            )
        }

        // 4. Snapchat Selfie & Aesthetic Filter commands
        parseSnapchatSelfie(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.93f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false)
        }

        // 5. Alarm / Timer commands (supports Hindi/English word numbers & natural wakeup phrases)
        parseAlarmOrTimer(trimmed, stripped, language, wakeMatched)?.let { cmd ->
            val isClarify = cmd is NexusCommand.ClarificationNeeded
            return IntentAnalysis(
                command = cmd,
                confidence = if (isClarify) 0.52f else 0.91f * asrConfidence,
                requiresConfirmation = false,
                shouldConsultAi = false
            )
        }

        // 6. Maps / Navigation commands
        parseNavigation(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.91f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false)
        }

        // 7. Camera / Selfie commands
        parseCamera(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.94f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false)
        }

        // 8. Media playback controls
        parseMediaControl(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.93f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false)
        }

        // 9. System Settings & Hardware Toggles (includes "too dark", "too loud" synonyms)
        parseSystemControl(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.92f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false)
        }

        // 10. Phone Call commands (natural phrasing + synonyms)
        parseCall(trimmed, stripped, language, wakeMatched)?.let { cmd ->
            val isClarify = cmd is NexusCommand.ClarificationNeeded
            return IntentAnalysis(
                command = cmd,
                confidence = if (isClarify) 0.50f else 0.92f * asrConfidence,
                requiresConfirmation = !isClarify,
                shouldConsultAi = false
            )
        }

        // 11. Open App commands
        parseOpenApp(trimmed, stripped, language, wakeMatched)?.let {
            return IntentAnalysis(it, confidence = 0.93f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false)
        }

        // 12. Conversational / Complex / Ambiguous query -> route to Gemini AI (with fast local fallback)
        if (stripped.length >= 2) {
            val isComplex = isConversationalOrComplexQuery(stripped)
            val fallbackSearch = NexusCommand.GoogleSearch(trimmed, stripped, language, wakeMatched, stripped)
            return IntentAnalysis(
                command = fallbackSearch,
                confidence = if (isComplex) 0.52f else 0.74f * asrConfidence,
                requiresConfirmation = false,
                shouldConsultAi = isComplex || asrConfidence < 0.72f
            )
        }

        return IntentAnalysis(
            command = NexusCommand.Unknown(trimmed, stripped, language, wakeMatched),
            confidence = 0.1f,
            requiresConfirmation = false,
            shouldConsultAi = false
        )
    }

    private fun isConversationalOrComplexQuery(stripped: String): Boolean {
        val tokens = stripped.split(" ")
        if (tokens.size >= 6) return true
        val questionPrefixes = listOf(
            "what ", "why ", "how ", "who ", "when ", "where ", "which ", "can you ",
            "could you ", "please ", "suggest ", "write ", "explain ", "translate ",
            "tell me ", "help me ", "kya ", "kaise ", "kyon ", "kab ", "kahan ", "batao "
        )
        return questionPrefixes.any { stripped.startsWith(it) } ||
            tokens.any { it in setOf("him", "her", "them", "that", "it", "unhe", "uska") }
    }

    private fun normalizeText(input: String): String {
        var text = input.lowercase().trim()
        hindiTranslitMap.forEach { (hi, en) ->
            text = text.replace(hi, " $en ")
        }
        return text
            .replace(Regex("[,!?.।;]+"), " ")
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

    private fun parseConfirmOrCancel(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand? {
        val confirmSet = setOf(
            "yes", "yeah", "yep", "confirm", "do it", "go ahead", "proceed",
            "haan", "haa", "ha", "kar do", "kardo", "bhej do", "laga do", "ok do it"
        )
        val cancelSet = setOf(
            "no", "nope", "cancel", "abort", "stop", "nevermind", "never mind",
            "nahi", "nahin", "mat karo", "rehne do", "cancel karo"
        )
        return when (stripped) {
            in confirmSet -> NexusCommand.ConfirmAction(raw, stripped, lang, wakeMatched)
            in cancelSet -> NexusCommand.CancelAction(raw, stripped, lang, wakeMatched)
            else -> null
        }
    }

    private fun parseMessageFollowUp(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.MessageFollowUp? {
        val action = when (stripped) {
            "change the message", "change message", "edit message", "edit the message",
            "message badlo", "dubara likho", "rewrite message" -> MessageFollowUpAction.CHANGE_MESSAGE
            "make it english", "convert to english", "translate to english",
            "english mein", "english mein karo", "in english" -> MessageFollowUpAction.MAKE_ENGLISH
            "make it hinglish", "convert to hinglish", "hinglish mein",
            "hinglish mein karo", "normal hinglish", "in hinglish" -> MessageFollowUpAction.MAKE_HINGLISH
            "make it hindi", "convert to hindi", "translate to hindi",
            "hindi mein", "hindi mein karo", "in hindi" -> MessageFollowUpAction.MAKE_HINDI
            "make it shorter", "shorter", "short karo", "chhota karo",
            "thoda chhota karo", "make it short" -> MessageFollowUpAction.MAKE_SHORTER
            "send it", "send", "send message", "send now", "bhejo" -> MessageFollowUpAction.SEND_IT
            else -> null
        } ?: return null
        return NexusCommand.MessageFollowUp(raw, stripped, lang, wakeMatched, action)
    }

    private fun parseContextualFollowUp(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean,
        context: ConversationContextSnapshot
    ): NexusCommand? {
        val recentContact = context.lastContactName?.takeIf { it.isNotBlank() } ?: return null
        val mentionsPronoun = Regex("\\b(him|her|them|unhe|use|usko)\\b").containsMatchIn(stripped)

        if (stripped in setOf("call again", "dobara call karo", "redial", "call him again", "call her again") ||
            (mentionsPronoun && (stripped.contains("call") || stripped.contains("phone")))
        ) {
            return NexusCommand.CallContact(raw, stripped, lang, wakeMatched, recentContact)
        }

        if (mentionsPronoun && (stripped.contains("text") || stripped.contains("message") ||
                stripped.contains("whatsapp") || stripped.contains("bol") || stripped.contains("bhejo"))
        ) {
            val platform = when {
                stripped.contains("telegram") -> "telegram"
                stripped.contains("sms") -> "sms"
                else -> "whatsapp"
            }
            val body = stripped
                .replace(Regex("^(text|message|whatsapp|telegram|sms|tell|bol do|bhejo)\\s+"), "")
                .replace(Regex("\\b(him|her|them|unhe|use|usko|saying|that|ki|ko|pe|par)\\b"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (body.isNotBlank()) {
                return NexusCommand.WhatsAppMessage(raw, stripped, lang, wakeMatched, recentContact, body, platform)
            }
        }
        return null
    }

    private fun parseGoogleSearch(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.GoogleSearch? {
        if (!stripped.contains("google") && !stripped.startsWith("search ") && !stripped.startsWith("find ")) {
            return null
        }
        if (stripped == "open google" || stripped == "google kholo") return null
        if (stripped.contains("youtube") || stripped.contains("maps")) return null

        val patterns = listOf(
            Regex("^(?:search|find|look up)?\\s*(?:on\\s+)?google\\s+(?:for|about|pe|par)?\\s*(.+)$"),
            Regex("^(?:search|find)\\s+(.+?)\\s+(?:on|in)\\s+google$"),
            Regex("^google\\s+(?:pe|par)?\\s*(.+?)\\s+(?:search|dhundo|batao)(?:\\s+karo)?$"),
            Regex("^(?:search|look up)\\s+(?:for\\s+)?(.+)$")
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
    ): NexusCommand? {
        val hasSnapFilter = (stripped.contains("snapchat") || stripped.contains("snap ")) &&
            (stripped.contains("selfie") || stripped.contains("filter") || stripped.contains("aesthetic") || stripped.contains("lens"))
        if (hasSnapFilter) return null

        val mentionsPlatform = stripped.contains("whatsapp") ||
            stripped.contains("telegram") ||
            stripped.contains("instagram") ||
            Regex("\\binsta\\b").containsMatchIn(stripped) ||
            stripped.contains("snapchat") ||
            Regex("\\bsnap\\b").containsMatchIn(stripped) ||
            stripped.contains("messenger") ||
            Regex("\\bdm\\b").containsMatchIn(stripped) ||
            stripped.contains("sms") ||
            stripped.contains("text") ||
            stripped.contains("message") ||
            (stripped.contains("bol do") && stripped.contains(" ko ")) ||
            (stripped.contains("bhejo") && stripped.contains(" ko "))
        if (!mentionsPlatform) return null

        val looksLikeAppLaunchOnly = Regex("^(?:open|launch|start|run)\\s+(?:the\\s+)?(?:whatsapp|telegram|instagram|insta|snapchat|snap|messenger|facebook messenger)$").matches(stripped) ||
            Regex("^(?:whatsapp|telegram|instagram|insta|snapchat|snap|messenger)\\s+(?:kholo|khol|chalu karo|chalu kar|chalao|open karo|launch karo|chala do)$").matches(stripped)
        if (looksLikeAppLaunchOnly) {
            return null
        }

        val platform = when {
            stripped.contains("instagram") || Regex("\\binsta\\b").containsMatchIn(stripped) -> "instagram"
            stripped.contains("snapchat") || Regex("\\bsnap\\b").containsMatchIn(stripped) -> "snapchat"
            stripped.contains("telegram") || Regex("\\btg\\b").containsMatchIn(stripped) -> "telegram"
            stripped.contains("messenger") -> "messenger"
            stripped.contains("sms") && !stripped.contains("whatsapp") -> "sms"
            Regex("\\bdm\\b").containsMatchIn(stripped) -> "instagram"
            else -> "whatsapp"
        }

        // Extract requested output language style from instruction header before colon/saying/ki
        val (targetStyle, explicitStyleRequested, working) = extractMessageStyleAndStrip(stripped)

        // Normalize leading "<platform> par/pe/on/mein" or "open <app> and" so patterns share one clean pipeline
        val normalizedWorking = working
            .replace(Regex("^(?:open|launch)\\s+(?:the\\s+)?(?:whatsapp|instagram|insta|snapchat|snap|telegram|tg|messenger|facebook messenger)\\s+(?:and|&|aur)\\s+"), "")
            .replace(Regex("^(?:whatsapp|instagram|insta|snapchat|snap|telegram|tg|messenger|facebook messenger)\\s+(?:kholo|khol)\\s+(?:aur|and)\\s+"), "")
            .replace(Regex("^(?:on\\s+)?(?:whatsapp|instagram|insta|snapchat|snap|telegram|tg|messenger|facebook messenger|sms)\\s+(?:par|pe|per|mein|me|on)\\s+"), "")
            .trim()

        val personChars = "[\\p{L}\\p{M}0-9_ @.]+"

        // 1. Explicit colon delimiter:
        //    "Home ko English mein WhatsApp message bhejo: kal raat ko m bahar jayunga"
        //    "Instagram par Neha ko English mein message bhejo: kal main nahi aa paunga"
        val colonSplit = normalizedWorking.split(Regex("\\s*:\\s*"), limit = 2)
        if (colonSplit.size == 2 && colonSplit[1].isNotBlank()) {
            val header = colonSplit[0].trim()
            val body = extractPreservedRawBody(raw, colonSplit[1].trim(), byColon = true)
            val person = extractPersonFromMessageHeader(header)
            if (person.isNotBlank()) {
                return NexusCommand.WhatsAppMessage(
                    rawText = raw,
                    strippedText = stripped,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    recipientQuery = person,
                    messageBody = body,
                    platform = platform,
                    targetStyle = targetStyle,
                    explicitStyleRequested = explicitStyleRequested
                )
            }
        }

        // 2. Hinglish forward: "Papa ko message bhejo ki main ghar aa raha hoon" / "Priya ko bol do ki main late aaunga"
        val hinglishForwardRegex = Regex(
            "^($personChars?)\\s+ko\\s+(?:(?:whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms)\\s+)?(?:message|dm|text)?\\s*(?:bhejo|bhej do|bol do|bata do|karo)\\s+(?:ki\\s+)?(.+)$"
        )
        hinglishForwardRegex.find(normalizedWorking)?.let { match ->
            val person = cleanContactTokens(
                match.groupValues[1].replace(Regex("\\b(whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms|on|pe|par|in|via)\\b"), " ")
            )
            val msg = extractPreservedRawBody(raw, match.groupValues[2].trim(), byColon = false)
            if (person.isNotBlank() && msg.isNotBlank()) {
                return NexusCommand.WhatsAppMessage(
                    raw, stripped, lang, wakeMatched, person, msg, platform, targetStyle, explicitStyleRequested
                )
            }
        }

        // 3. "send a message to Home on WhatsApp saying I will be late"
        val sendMessageToRegex = Regex(
            "^(?:send\\s+(?:a\\s+)?)?(?:message|dm|text)\\s+to\\s+($personChars?)\\s+(?:on|via)\\s+(?:whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms)\\s+(?:saying|that|ki)\\s+(.+)$"
        )
        sendMessageToRegex.find(normalizedWorking)?.let { match ->
            val person = cleanContactTokens(match.groupValues[1])
            val msg = extractPreservedRawBody(raw, match.groupValues[2].trim(), byColon = false)
            if (person.isNotBlank() && msg.isNotBlank()) {
                return NexusCommand.WhatsAppMessage(
                    raw, stripped, lang, wakeMatched, person, msg, platform, targetStyle, explicitStyleRequested
                )
            }
        }

        // 4. "send whatsapp to Priya saying I reached safely" / "send a telegram message to Aman saying join meeting"
        val naturalSendRegex = Regex(
            "^(?:send\\s+(?:a\\s+)?)?(?:whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms|message|text|dm)(?:\\s+(?:message|dm))?\\s+(?:to\\s+)?($personChars?)(?:\\s+(?:on|via)\\s+(?:whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms))?\\s+(?:saying|that|ki)\\s+(.+)$"
        )
        naturalSendRegex.find(normalizedWorking)?.let { match ->
            val person = cleanContactTokens(match.groupValues[1])
            val msg = extractPreservedRawBody(raw, match.groupValues[2].trim(), byColon = false)
            val badPersons = setOf("message", "a message", "dm", "text", "bhejo", "karo", "send")
            if (person.isNotBlank() && msg.isNotBlank() && person !in badPersons) {
                return NexusCommand.WhatsAppMessage(
                    raw, stripped, lang, wakeMatched, person, msg, platform, targetStyle, explicitStyleRequested
                )
            }
        }

        // 5. "text hi to John" / "send good morning to Mom on whatsapp"
        val textToRegex = Regex("^(?:text|send|say|likho|bhejo|message|tell|dm)\\s+(.+?)\\s+(?:to|ko)\\s+($personChars?)(?:\\s+(?:on|via|pe|par)\\s+(?:whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms))?$")
        textToRegex.find(normalizedWorking)?.let { match ->
            val msg = match.groupValues[1].trim()
            val person = cleanContactTokens(match.groupValues[2])
            if (person.isNotBlank() && msg.isNotBlank() && person !in setOf("a message", "message", "someone") &&
                msg !in setOf(
                    "a message", "message", "a dm", "dm",
                    "a snapchat message", "a whatsapp message", "a telegram message",
                    "a instagram message", "an instagram message", "a messenger message"
                )
            ) {
                return NexusCommand.WhatsAppMessage(
                    raw, stripped, lang, wakeMatched, person, msg, platform, targetStyle, explicitStyleRequested
                )
            }
        }

        // 6. Hinglish suffix: "John ko whatsapp pe hello bhejo" / "रोहित को व्हाट्सएप पर हैलो भेजो"
        val hinglishRegex = Regex(
            "^($personChars?)\\s+ko\\s+(?:(?:whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms)(?:\\s+pe|\\s+par|\\s+message|\\s+dm)?\\s+)?(?:bol do\\s+|bata do\\s+)?(?:ki\\s+)?(.+?)\\s*(?:bhejo|bhej|likho|bol do|karo|kar|send)(?:\\s+do)?$"
        )
        hinglishRegex.find(normalizedWorking)?.let { match ->
            val person = cleanContactTokens(
                match.groupValues[1]
                    .replace("open whatsapp and", "")
                    .replace("whatsapp kholo aur", "")
                    .replace(Regex("\\b(whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms|on|pe|par|in|via)\\b"), " ")
            )
            val msg = match.groupValues[2]
                .replace(Regex("^(message|text|dm|pe|par|ki)\\s+"), "")
                .trim()
            if (person.isNotBlank() && msg.isNotBlank() && !msg.contains("call") &&
                msg !in setOf("message", "dm", "text")
            ) {
                return NexusCommand.WhatsAppMessage(
                    raw, stripped, lang, wakeMatched, person, msg, platform, targetStyle, explicitStyleRequested
                )
            }
        }

        // 7. Direct: "Whatsapp John I am outside" / "Message Rohan hi on whatsapp"
        val directRegex = Regex("^(?:whatsapp|instagram|insta|snapchat|snap|telegram|messenger|text|message|dm)\\s+(?:to\\s+)?([\\p{L}\\p{M}0-9_@.]+)\\s+(?:saying|that|ki)?\\s*(.+)$")
        directRegex.find(normalizedWorking)?.let { match ->
            val person = cleanContactTokens(match.groupValues[1])
            val msg = match.groupValues[2].trim()
            val blockedTokens = setOf(
                "and", "kholo", "khol", "chalu", "chalao", "open", "launch", "someone", "app",
                "par", "pe", "message", "dm", "text", "bhejo", "karo",
                "whatsapp", "instagram", "insta", "snapchat", "snap", "telegram", "messenger", "sms"
            )
            if (person.isNotBlank() && msg.isNotBlank() && person !in blockedTokens &&
                msg !in setOf("karo", "kar", "do", "message", "dm") && !msg.startsWith("to ")
            ) {
                return NexusCommand.WhatsAppMessage(
                    raw, stripped, lang, wakeMatched, person, msg, platform, targetStyle, explicitStyleRequested
                )
            }
        }

        // 8. Recipient + Platform recognized, message body omitted -> MessageDraftNeeded (voice-only multi-turn!)
        //    e.g. "WhatsApp par Papa ko message bhejo", "Instagram par Rahul ko DM karo",
        //         "Send a Snapchat message to Amit", "Telegram par Mom ko message bhejo"
        val headerRecipient = extractPersonFromMessageHeader(normalizedWorking)
        if (headerRecipient.isNotBlank() && headerRecipient !in setOf("someone", "anyone")) {
            return NexusCommand.MessageDraftNeeded(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                recipientQuery = headerRecipient,
                platform = platform,
                targetStyle = targetStyle,
                explicitStyleRequested = explicitStyleRequested
            )
        }

        if (stripped in setOf("send message", "send a message", "send whatsapp", "text someone", "message bhejo", "dm karo")) {
            return NexusCommand.ClarificationNeeded(
                raw, stripped, lang, wakeMatched,
                prompt = if (lang == DetectedLanguage.ENGLISH) {
                    "Who should I message and what should I say?"
                } else {
                    "Kisko message bhejna hai aur kya likhna hai?"
                }
            )
        }

        return null
    }

    private fun extractPreservedRawBody(
        raw: String,
        fallbackNormalized: String,
        byColon: Boolean
    ): String {
        val rawTrimmed = raw.trim()
        if (byColon) {
            val parts = rawTrimmed.split(Regex("\\s*:\\s*"), limit = 2)
            if (parts.size == 2 && parts[1].isNotBlank()) {
                return parts[1].trim()
            }
        } else {
            val delimMatch = Regex("(?i)^.+?(?:\\b(?:saying|that|ki)\\b|(?:^|\\s)कि)\\s+(.+)$").find(rawTrimmed)
            val captured = delimMatch?.groupValues?.getOrNull(1)?.trim()
            if (!captured.isNullOrBlank()) {
                return captured
            }
        }
        return fallbackNormalized
    }

    private fun extractMessageStyleAndStrip(stripped: String): Triple<MessageOutputStyle, Boolean, String> {
        val styleRegex = Regex("\\b(?:in\\s+)?(?:normal\\s+)?(english|hinglish|hindi)(?:\\s+(?:mein|me|main))?\\b")
        val headerCutoff = stripped.indexOf(':').takeIf { it >= 0 }
            ?: Regex("\\b(?:saying|that|ki)\\b").find(stripped)?.range?.first
            ?: stripped.length
        val header = stripped.substring(0, headerCutoff)
        val tail = stripped.substring(headerCutoff)

        val match = styleRegex.find(header)
        if (match != null) {
            val style = when (match.groupValues[1]) {
                "english" -> MessageOutputStyle.ENGLISH
                "hindi" -> MessageOutputStyle.HINDI
                else -> MessageOutputStyle.HINGLISH
            }
            val cleanedHeader = header.removeRange(match.range).replace(Regex("\\s+"), " ").trim()
            return Triple(style, true, (cleanedHeader + " " + tail).trim())
        }
        return Triple(MessageOutputStyle.HINGLISH, false, stripped)
    }

    private fun extractPersonFromMessageHeader(header: String): String {
        val cleanHeader = header.trim()
        val personChars = "[\\p{L}\\p{M}0-9_ @.]+"
        // "Papa ko message bhejo" / "Rahul ko DM karo" / "Home ko WhatsApp message bhejo"
        Regex("^($personChars?)\\s+ko\\s+(?:(?:whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms)\\s+)?(?:message|dm|text)?\\s*(?:bhejo|bhej|likho|karo|kar|send|do)(?:\\s+do)?$")
            .find(cleanHeader)?.let { m ->
                return cleanContactTokens(
                    m.groupValues[1].replace(Regex("\\b(whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms|pe|par|on|via)\\b"), " ")
                )
            }

        // "Send a Snapchat message to Amit" / "Send DM to Rahul" / "Message Mom on Telegram"
        Regex("^(?:send\\s+(?:a\\s+)?)?(?:whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms)?\\s*(?:message|dm|text)\\s+(?:to\\s+)?($personChars?)(?:\\s+(?:on|via)\\s+(?:whatsapp|instagram|insta|snapchat|snap|telegram|messenger|sms))?$")
            .find(cleanHeader)?.let { m ->
                return cleanContactTokens(m.groupValues[1])
            }

        // "DM Rahul" / "Message Amit"
        Regex("^(?:dm|message)\\s+(?:to\\s+)?($personChars?)$")
            .find(cleanHeader)?.let { m ->
                val candidate = cleanContactTokens(m.groupValues[1])
                if (candidate !in setOf("bhejo", "karo", "send")) return candidate
            }

        return ""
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
            Regex("\\b(on|enable|start|turn on|switch on|chalu|kholo|jalao|unmute|ring|andhera)\\b").containsMatchIn(stripped) ->
                DesiredToggleState.ON
            Regex("\\b(off|disable|stop|turn off|switch off|band|bujhao|silent|mute)\\b").containsMatchIn(stripped) ->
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
            stripped.contains("flashlight") || stripped.contains("torch") ||
                stripped.contains("flash") || stripped.contains("andhera") ->
                SystemControlTarget.FLASHLIGHT
            stripped.contains("silent") || (stripped.contains("mute") && !stripped.contains("unmute")) ->
                SystemControlTarget.MUTE
            stripped.contains("unmute") || stripped.contains("ring mode") ->
                SystemControlTarget.UNMUTE
            stripped.contains("volume") && (stripped.contains("up") || stripped.contains("increase") ||
                stripped.contains("high") || stripped.contains("badhao") || stripped.contains("zyada") ||
                stripped.contains("louder") || stripped.contains("full") || stripped.contains("max")) ->
                SystemControlTarget.VOLUME_UP
            stripped.contains("volume") && (stripped.contains("down") || stripped.contains("decrease") ||
                stripped.contains("low") || stripped.contains("kam") || stripped.contains("quieter")) ->
                SystemControlTarget.VOLUME_DOWN
            stripped.contains("too loud") -> SystemControlTarget.VOLUME_DOWN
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
    ): NexusCommand? {
        if (stripped in setOf("call", "make a call", "call someone", "phone karo", "call karo")) {
            return NexusCommand.ClarificationNeeded(
                raw, stripped, lang, wakeMatched,
                prompt = if (lang == DetectedLanguage.ENGLISH) {
                    "Whom should I call? Please say the contact name."
                } else {
                    "Kisko call karna hai? Naam bataiye."
                }
            )
        }

        // Conversational Hinglish / Hindi: "papa jii ko phone laga do", "mujhe john se baat karni hai"
        val hinglishCall = Regex("^(?:mujhe\\s+)?(.+?)\\s+(?:ko|se)\\s+(?:call|phone|ring|baat)(?:\\s+(?:karo|kar|karni hai|lagao|laga|mila|milao|karao|do|kar do))?$").find(stripped)
        if (hinglishCall != null) {
            val target = cleanContactTokens(hinglishCall.groupValues[1])
            if (target.isNotBlank() && !target.contains("whatsapp")) {
                return NexusCommand.CallContact(raw, stripped, lang, wakeMatched, target)
            }
        }

        // Conversational English: "I want to talk to Papa Jii", "connect me with John", "call Papa Jii"
        val englishCall = Regex("^(?:please\\s+)?(?:i want to\\s+)?(?:make a\\s+)?(?:call|dial|ring|phone|talk to|speak to|speak with|connect me with|connect to)\\s+(?:to\\s+)?(.+?)(?:\\s+now|\\s+please|\\s+karo|\\s+kar|\\s+kar do|\\s+on phone)?$").find(stripped)
        if (englishCall != null) {
            val target = cleanContactTokens(englishCall.groupValues[1])
            if (target.isNotBlank() && target !in setOf("someone", "anyone")) {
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
        val suffixMatch = Regex("^(?:zara\\s+)?(.+?)\\s+(?:kholo|khol|chalu karo|chalu kar|chalao|open karo|open kar|launch karo|khol do|chala do)(?:\\s+bhai|\\s+please)?$").find(stripped)
        if (suffixMatch != null) {
            val app = cleanAppTokens(suffixMatch.groupValues[1])
            if (app.isNotBlank()) {
                return NexusCommand.OpenApp(raw, stripped, lang, wakeMatched, app)
            }
        }

        val prefixMatch = Regex("^(?:please\\s+|zara\\s+)?(?:open|launch|start|run)\\s+(?:the\\s+)?(.+?)(?:\\s+app|\\s+please)?$").find(stripped)
        if (prefixMatch != null) {
            val app = cleanAppTokens(prefixMatch.groupValues[1])
            if (app.isNotBlank()) {
                return NexusCommand.OpenApp(raw, stripped, lang, wakeMatched, app)
            }
        }
        return null
    }

    private fun cleanContactTokens(raw: String): String {
        val cleaned = raw
            .replace(Regex("\\b(the|my|mera|meri|to|ko|se|please|number|zara)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        // Only strip trailing 'bhai'/'yaar' filler if there's already an actual contact token before it
        return cleaned.replace(Regex("^(.+?)\\s+(bhai|yaar)$"), "$1").trim()
    }

    private fun cleanAppTokens(raw: String): String {
        return raw
            .replace(Regex("\\b(the|app|application|mera|meri|zara)\\b"), " ")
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
        if (!stripped.contains("youtube") && !Regex("\\byt\\b").containsMatchIn(stripped)) return null
        if (stripped in setOf("open youtube", "youtube kholo", "youtube", "launch youtube", "youtube chala do")) {
            return null
        }

        val patterns = listOf(
            Regex("^(?:search|play|watch|find|listen)\\s+(.+?)\\s+(?:on|in)\\s+(?:youtube|yt)$"),
            Regex("^(?:youtube|yt)\\s+(?:pe|par|me|mein)?\\s*(.+?)\\s+(?:chalao|search|lagao|batao|play|dikhao)(?:\\s+karo)?$"),
            Regex("^(?:youtube|yt)\\s+(?:pe|par|me|mein)\\s+(?:search|play|chalao)\\s+(?:for\\s+|karo\\s+)?(.+)$"),
            Regex("^(?:open\\s+)?(?:youtube|yt)\\s+(?:and\\s+)?(?:search|play|watch)\\s+(?:for\\s+)?(.+)$")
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

    private fun replaceNumberWords(text: String): String {
        var out = text
            .replace("half an hour", "30 minutes")
            .replace("half hour", "30 minutes")
            .replace("half hour", "30 minutes")
        numberWordMap.forEach { (word, digits) ->
            out = out.replace(Regex("\\b$word\\b"), digits)
        }
        return out
    }

    private fun parseAlarmOrTimer(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand? {
        val withDigits = replaceNumberWords(stripped)

        if (withDigits.contains("timer") || withDigits.contains("countdown")) {
            val minMatch = Regex("(\\d+)\\s*(?:min|mins|minute|minutes)").find(withDigits)
            val secMatch = Regex("(\\d+)\\s*(?:sec|secs|second|seconds)").find(withDigits)
            val hrsMatch = Regex("(\\d+)\\s*(?:hr|hrs|hour|hours)").find(withDigits)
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
            return NexusCommand.ClarificationNeeded(
                raw, stripped, lang, wakeMatched,
                prompt = if (lang == DetectedLanguage.ENGLISH) {
                    "For how many minutes or seconds should I set the timer?"
                } else {
                    "Kitne minute ya second ka timer lagana hai?"
                }
            )
        }

        if (withDigits.contains("alarm") || withDigits.contains("wake me up") || withDigits.contains("jaga dena")) {
            val timeMatch = Regex("(\\d{1,2})(?:[:\\s](\\d{2}))?\\s*(am|pm|baje)?").find(withDigits)
            if (timeMatch != null) {
                var hour = timeMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 23) ?: 7
                val minute = timeMatch.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
                val meridiem = timeMatch.groupValues[3]
                val isEvening = withDigits.contains("shaam") || withDigits.contains("raat") ||
                    withDigits.contains("evening") || withDigits.contains("night")
                if ((meridiem == "pm" || (meridiem != "am" && isEvening)) && hour in 1..11) hour += 12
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
            return NexusCommand.ClarificationNeeded(
                raw, stripped, lang, wakeMatched,
                prompt = if (lang == DetectedLanguage.ENGLISH) {
                    "For what time should I set the alarm?"
                } else {
                    "Kitne baje ka alarm set karna hai?"
                }
            )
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
            Regex("^(?:navigate|directions|route|take me|how to reach|how do i go)\\s+(?:to\\s+)?(.+)$"),
            Regex("^(?:maps|google maps)\\s+(?:pe|par|on)?\\s*(.+?)\\s*(?:dikhao|search|navigate)?$"),
            Regex("^(.+?)\\s+(?:ka|jane ka)\\s+rasta\\s+(?:dikhao|batao)(?:\\s+karo)?$")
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
        val wantsSelfie = stripped in setOf(
            "take a selfie", "take selfie", "selfie lo", "selfie khicho", "open selfie camera"
        )
        val wantsPhoto = stripped in setOf(
            "take a photo", "take a picture", "photo khicho", "open camera", "camera kholo", "click a photo"
        )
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
            stripped in setOf(
                "play music", "pause music", "resume music", "stop music",
                "gaana chalao", "gaana band karo", "music chalao", "music band karo", "pause"
            ) -> NexusCommand.MediaAction(raw, stripped, lang, wakeMatched, "PLAY_PAUSE")
            stripped in setOf("next song", "next track", "skip song", "agla gaana", "next gaana") ->
                NexusCommand.MediaAction(raw, stripped, lang, wakeMatched, "NEXT")
            stripped in setOf("previous song", "previous track", "pichla gaana", "previous gaana") ->
                NexusCommand.MediaAction(raw, stripped, lang, wakeMatched, "PREVIOUS")
            else -> null
        }
    }
}
