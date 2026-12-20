package com.example.voice

import com.example.ai.ConversationContextSnapshot
import com.example.context.AmbiguityStatus
import com.example.context.CommandRiskLevel
import com.example.context.ContextualActionType
import com.example.context.StructuredCommandMetadata
import com.example.instagram.InstagramAction
import com.example.messaging.MessageFollowUpAction
import com.example.messaging.MessageOutputStyle
import com.example.messaging.WhatsAppMediaAction
import com.example.messaging.WhatsAppMediaType
import com.example.messaging.WhatsAppStatusAction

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

    data class WhatsAppStatusControl(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val action: WhatsAppStatusAction,
        val contactQuery: String? = null,
        val emoji: String? = null
    ) : NexusCommand

    data class WhatsAppMediaCommand(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val action: WhatsAppMediaAction,
        val mediaType: WhatsAppMediaType = WhatsAppMediaType.PHOTO,
        val contactQuery: String? = null,
        val dateHint: String? = null,
        val relativeDateDays: Int? = null,
        val useCurrentContext: Boolean = false
    ) : NexusCommand

    data class InstagramControl(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val action: InstagramAction,
        val targetQuery: String? = null,
        val useCurrentContext: Boolean = false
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
        val query: String,
        val autoPlay: Boolean = false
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

    data class SensitiveActionRequest(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val actionType: String,
        val summary: String
    ) : NexusCommand

    data class LegalBlocked(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val reason: String
    ) : NexusCommand

    data class ContextualAction(
        override val rawText: String,
        override val strippedText: String,
        override val language: DetectedLanguage,
        override val wakeWordMatched: Boolean,
        val action: ContextualActionType,
        val targetApp: String? = null,
        val targetEntity: String? = null,
        val inputText: String? = null,
        val desiredState: DesiredToggleState? = null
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
    val isContextDependent: Boolean = false,
    val ambiguityStatus: AmbiguityStatus = AmbiguityStatus.CLEAR,
    val riskLevel: CommandRiskLevel = CommandRiskLevel.LOW,
    val structured: StructuredCommandMetadata? = null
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
        "haan", "nahi", "mat", "karni", "baat", "andhera", "batti",
        "bheji", "bheja", "wali", "wala", "pichhla", "pichla", "agla",
        "kal", "aaj", "parso", "wapas", "aakhiri", "purani",
        "iski", "uski", "iska", "uska", "ise", "isko", "ye", "mere",
        "ki", "ka", "ke", "badha", "ghata"
    )

    private val hindiTranslitMap = linkedMapOf(
        "बंद कर दो" to "band kar do",
        "भेज दो" to "bhej do",
        "कर दो" to "kar do",
        "बोल दो" to "bol do",
        "बता दो" to "bata do",
        "लगा दो" to "laga do",
        "खोल दो" to "khol do",
        "चला दो" to "chala do",
        "सेव कर दो" to "save kar do",
        "डाउनलोड कर दो" to "download kar do",
        "लाइक कर दो" to "like kar do",
        "शेयर कर दो" to "share kar do",
        "वापस जाओ" to "wapas jao",
        "भेजी हुई" to "bheji hui",
        "भेजा हुआ" to "bheja hua",
        "रील्स" to "reels",
        "रील" to "reel",
        "पोस्ट्स" to "posts",
        "पोस्ट" to "post",
        "कमेंट्स" to "comments",
        "कमेंट" to "comments",
        "सेव्ड" to "saved",
        "आर्काइव्ड" to "archived",
        "आर्काइव" to "archive",
        "स्टोरीज" to "stories",
        "स्टोरी" to "stories",
        "अनफॉलो" to "unfollow",
        "फॉलो" to "follow",
        "एक्सप्लोर" to "explore",
        "प्रोफाइल" to "profile",
        "मैसेजेस" to "messages",
        "अनम्यूट" to "unmute",
        "पॉज़" to "pause",
        "रिज्यूम" to "resume",
        "रिज़्यूम" to "resume",
        "रीस्टोर" to "restore",
        "नेक्स्ट" to "next",
        "प्रीवियस" to "previous",
        "ओपन" to "open",
        "हैशटैग" to "hashtag",
        "कलेक्शन" to "collection",
        "निकनेम" to "nickname",
        "अकाउंट" to "account",
        "पेज" to "page",
        "पढ़ो" to "read",
        "पढो" to "read",
        "इसकी" to "iski",
        "उसकी" to "uski",
        "इसे" to "ise",
        "इसको" to "isko",
        "ये" to "ye",
        "यह" to "ye",
        "मेरे" to "mere",
        "स्टेटस" to "status",
        "अपडेट्स" to "updates",
        "अपडेट" to "updates",
        "लाइक" to "like",
        "रिएक्ट" to "react",
        "इमोजी" to "emoji",
        "वीडियो" to "video",
        "तस्वीर" to "photo",
        "पिक्चर" to "photo",
        "इमेज" to "photo",
        "गैलरी" to "gallery",
        "डाउनलोड" to "download",
        "सेव" to "save",
        "शेयर" to "share",
        "चैट" to "chat",
        "मीडिया" to "media",
        "लेटेस्ट" to "latest",
        "ताज़ा" to "latest",
        "ताजा" to "latest",
        "आखिरी" to "last",
        "पिछला" to "pichla",
        "पिछले" to "pichla",
        "अगले" to "next",
        "वापस" to "wapas",
        "भेजी" to "bheji",
        "भेजा" to "bheja",
        "आज" to "aaj",
        "कल" to "kal",
        "परसों" to "parso",
        "इस" to "is",
        "उसे" to "use",
        "वाली" to "wali",
        "वाला" to "wala",
        "की" to "ki",
        "के" to "ke",
        "ने" to "ne",
        "जो" to "jo",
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
        "व्हाट्सऐप" to "whatsapp",
        "वाट्सअप" to "whatsapp",
        "व्हाट्सअप" to "whatsapp",
        "वॉट्सऐप" to "whatsapp",
        "स्नैपचैट" to "snapchat",
        "स्नैप" to "snap",
        "इंस्टाग्राम" to "instagram",
        "इंस्टा" to "insta",
        "यूट्यूब" to "youtube",
        "टेलीग्राम" to "telegram",
        "टेलिग्राम" to "telegram",
        "फेसबुक" to "facebook",
        "मैसेंजर" to "messenger",
        "मैसेन्जर" to "messenger",
        "एसएमएस" to "sms",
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
        "भेज" to "bhej",
        "लिखो" to "likho",
        "मैसेज" to "message",
        "बोलो" to "bolo",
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
        "पे" to "pe",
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
        "अंग्रेज़ी" to "english",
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

    private val hindiWordRegexes: List<Pair<Regex, String>> = hindiTranslitMap.map { (hi, en) ->
        Regex("(?<![\\u0900-\\u097F])${Regex.escape(hi)}(?![\\u0900-\\u097F])") to en
    }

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

        fun enrich(analysis: IntentAnalysis): IntentAnalysis =
            ContextResolver.enrichStructuredMetadata(analysis, context, asrConfidence)

        if (stripped.isBlank()) {
            return if (wakeMatched) {
                val activeName = customWakeWord.trim().ifEmpty { "Nexus" }
                enrich(
                    IntentAnalysis(
                        command = NexusCommand.AgentWake(trimmed, stripped, language, true, activeName),
                        confidence = 0.98f * asrConfidence,
                        requiresConfirmation = false,
                        shouldConsultAi = false
                    )
                )
            } else {
                enrich(
                    IntentAnalysis(
                        command = NexusCommand.Unknown(trimmed, stripped, language, false),
                        confidence = 0.0f,
                        requiresConfirmation = false,
                        shouldConsultAi = false
                    )
                )
            }
        }

        // 0. Legal & Safety Guard (highest priority)
        checkLegalSafety(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(
                IntentAnalysis(
                    command = it,
                    confidence = 0.99f,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    riskLevel = CommandRiskLevel.HIGH
                )
            )
        }

        // 0a. Incomplete command fragment guard (prevents executing truncated phrases prematurely)
        parseIncompleteFragment(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(
                IntentAnalysis(
                    command = it,
                    confidence = 0.42f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    ambiguityStatus = AmbiguityStatus.INCOMPLETE_SPEECH
                )
            )
        }

        // 0b. Pending Confirmation / Cancel / Message Draft follow-ups
        parseConfirmOrCancel(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(
                IntentAnalysis(
                    command = it,
                    confidence = 0.95f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true
                )
            )
        }

        parseMessageFollowUp(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(
                IntentAnalysis(
                    command = it,
                    confidence = 0.94f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true
                )
            )
        }

        // 0c. Sensitive Security / Vault / Payment Actions (triggers Layer 5 Device Auth step-up)
        parseSensitiveAction(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(
                IntentAnalysis(
                    command = it,
                    confidence = 0.95f * asrConfidence,
                    requiresConfirmation = true,
                    shouldConsultAi = false,
                    riskLevel = CommandRiskLevel.HIGH
                )
            )
        }

        // 0d. Context-Aware Multi-Turn & Reference Resolution (Instagram, WhatsApp, Browser, Settings)
        ContextResolver.resolveContextualFollowUp(
            raw = trimmed,
            stripped = stripped,
            lang = language,
            wakeMatched = wakeMatched,
            context = context,
            asrConfidence = asrConfidence
        )?.let { return enrich(it) }

        // 2d. Instagram Voice Control (Reels, Posts, Search/Nav, DM Chat, Saved, Archive, Follow/Unfollow)
        parseInstagramControl(trimmed, stripped, language, wakeMatched, context)?.let { cmd ->
            val contextDep = cmd.useCurrentContext || context.lastAppName.equals("instagram", ignoreCase = true)
            return enrich(
                IntentAnalysis(
                    command = cmd,
                    confidence = 0.94f * asrConfidence,
                    requiresConfirmation = cmd.action.isSensitive,
                    shouldConsultAi = false,
                    isContextDependent = contextDep
                )
            )
        }

        // 1. Google Search commands
        parseGoogleSearch(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.94f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 2. YouTube search / play commands
        parseYouTubeSearch(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.94f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 2a. Read & summarize visible screen/chat
        parseScreenSummarize(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.93f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false, isContextDependent = true))
        }

        // 2a2. Spotify / music search & playback
        parseMusicSearch(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.93f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 2a3. Click/tap any visible button by label
        parseClickByLabel(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.91f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false, isContextDependent = true))
        }

        // 2b. WhatsApp Status Control (open updates, open contact status, like, emoji react, next/prev)
        parseWhatsAppStatusControl(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.94f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 2c. WhatsApp Photo & Video Management (find latest, filter by date/contact, download/save, gallery, chat media, share)
        parseWhatsAppMedia(trimmed, stripped, language, wakeMatched, context)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.93f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 3. Universal Social Messaging (WhatsApp, Instagram, Snapchat, Telegram, Messenger, SMS)
        parseMessaging(trimmed, stripped, language, wakeMatched, context)?.let { cmd ->
            val isDraftOrClarify = cmd is NexusCommand.ClarificationNeeded || cmd is NexusCommand.MessageDraftNeeded
            return enrich(
                IntentAnalysis(
                    command = cmd,
                    confidence = if (cmd is NexusCommand.ClarificationNeeded) 0.55f else 0.92f * asrConfidence,
                    requiresConfirmation = !isDraftOrClarify,
                    shouldConsultAi = false
                )
            )
        }

        // 4. Snapchat Selfie & Aesthetic Filter commands
        parseSnapchatSelfie(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.93f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 5. Alarm / Timer commands (supports Hindi/English word numbers & natural wakeup phrases)
        parseAlarmOrTimer(trimmed, stripped, language, wakeMatched)?.let { cmd ->
            val isClarify = cmd is NexusCommand.ClarificationNeeded
            return enrich(
                IntentAnalysis(
                    command = cmd,
                    confidence = if (isClarify) 0.52f else 0.91f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false
                )
            )
        }

        // 6. Maps / Navigation commands
        parseNavigation(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.91f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 7. Camera / Selfie commands
        parseCamera(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.94f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 8. Media playback controls
        parseMediaControl(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.93f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 9. System Settings & Hardware Toggles (includes "too dark", "too loud", brightness/volume tuning)
        parseSystemControl(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.92f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 10. Phone Call commands (natural phrasing + synonyms)
        parseCall(trimmed, stripped, language, wakeMatched)?.let { cmd ->
            val isClarify = cmd is NexusCommand.ClarificationNeeded
            return enrich(
                IntentAnalysis(
                    command = cmd,
                    confidence = if (isClarify) 0.50f else 0.92f * asrConfidence,
                    requiresConfirmation = !isClarify,
                    shouldConsultAi = false
                )
            )
        }

        // 11. Open App commands
        parseOpenApp(trimmed, stripped, language, wakeMatched)?.let {
            return enrich(IntentAnalysis(it, confidence = 0.93f * asrConfidence, requiresConfirmation = false, shouldConsultAi = false))
        }

        // 12. Conversational / Complex / Ambiguous query -> route to Gemini AI (with fast local fallback)
        if (stripped.length >= 2) {
            val isComplex = isConversationalOrComplexQuery(stripped)
            val fallbackSearch = NexusCommand.GoogleSearch(trimmed, stripped, language, wakeMatched, stripped)
            return enrich(
                IntentAnalysis(
                    command = fallbackSearch,
                    confidence = if (isComplex) 0.52f else 0.74f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = isComplex || asrConfidence < 0.72f
                )
            )
        }

        return enrich(
            IntentAnalysis(
                command = NexusCommand.Unknown(trimmed, stripped, language, wakeMatched),
                confidence = 0.1f,
                requiresConfirmation = false,
                shouldConsultAi = false
            )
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

    private fun parseIncompleteFragment(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.ClarificationNeeded? {
        val truncatedSet = setOf(
            "whatsapp par", "whatsapp pe", "whatsapp on", "instagram par", "telegram par",
            "send message to", "message to", "open", "search", "search for", "kholo",
            "bhejo", "download", "share", "call to", "dial"
        )
        if (stripped in truncatedSet) {
            return NexusCommand.ClarificationNeeded(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                prompt = if (lang == DetectedLanguage.ENGLISH) {
                    "Your command sounded incomplete. Please say the full command."
                } else {
                    "कमांड अधूरा था। कृपया पूरा कमांड दोबारा बोलें।"
                }
            )
        }
        return null
    }

    private fun parseSensitiveAction(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.SensitiveActionRequest? {
        val isSecurityMgmt = Regex(
            "\\b(voicelock|voice lock|audiolock|audio lock|voiceprint|voice profile)\\b"
        ).containsMatchIn(stripped) && Regex(
            "\\b(disable|off|turn off|band|reset|delete|remove|wipe|reenroll|re-enroll|enroll|settings)\\b"
        ).containsMatchIn(stripped)

        if (isSecurityMgmt) {
            return NexusCommand.SensitiveActionRequest(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                actionType = "SECURITY_SETTINGS",
                summary = "VoiceLock / AudioLock security change requires device biometric or PIN confirmation."
            )
        }

        val isPayment = Regex(
            "\\b(upi|gpay|google pay|phonepe|paytm|send money|transfer money|paise bhejo|bank transfer)\\b"
        ).containsMatchIn(stripped) ||
            Regex("^(?:pay|transfer)\\s+(?:rs|inr|rupees|\\d+)").containsMatchIn(stripped)

        if (isPayment) {
            return NexusCommand.SensitiveActionRequest(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                actionType = "PAYMENT_REQUEST",
                summary = "Financial or UPI action detected — confirm phone biometric/PIN before continuing manually."
            )
        }

        val isAuditAccess = Regex("\\b(audit logs?|security logs?|encrypted vault|private vault)\\b").containsMatchIn(stripped) &&
            Regex("\\b(show|open|view|read|dikhao|kholo|clear|delete)\\b").containsMatchIn(stripped)

        if (isAuditAccess) {
            return NexusCommand.SensitiveActionRequest(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                actionType = "PRIVATE_VAULT_ACCESS",
                summary = "Private encrypted audit vault access requires device authentication."
            )
        }

        return null
    }

    private fun normalizeText(input: String): String {
        var text = input.lowercase().trim()
        hindiWordRegexes.forEach { (hiRegex, en) ->
            text = text.replace(hiRegex, " $en ")
        }
        return text
            .replace(Regex("[,!?.।;]+"), " ")
            .replace(Regex("\\b(whats\\s+app|watsapp|whatsap|what's\\s+app)\\b"), "whatsapp")
            .replace(Regex("\\btele\\s+gram\\b"), "telegram")
            .replace(Regex("\\bsnap\\s+chat\\b"), "snapchat")
            .replace(Regex("\\binsta\\s+gram\\b"), "instagram")
            .replace(Regex("\\bface\\s+book\\b"), "facebook")
            .replace(Regex("\\bvoice\\s+lock\\b"), "voicelock")
            .replace(Regex("\\baudio\\s+lock\\b"), "audiolock")
            .replace(Regex("\\b(khol\\s+de|kholna|kholiye|khul\\s+ja|khol\\s+do)\\b"), "kholo")
            .replace(Regex("\\b(bhej\\s+de|bhejna|bhejiye|bhej\\s+do)\\b"), "bhejo")
            .replace(Regex("\\b(dikha\\s+do|dikhana|dikhaiye|dikha\\s+de)\\b"), "dikhao")
            .replace(Regex("\\b(chalu\\s+kar\\s+do|chalu\\s+kar|chaalu\\s+karo|on\\s+kar\\s+do)\\b"), "on karo")
            .replace(Regex("\\b(band\\s+kar\\s+do|band\\s+kar|off\\s+kar\\s+do)\\b"), "off karo")
            .replace(Regex("\\b(bata\\s+do|batana|bataiye)\\b"), "batao")
            .replace(Regex("\\b(laga\\s+do|baja\\s+do|bajao|sunao)\\b"), "play")
            .replace(Regex("\\b(dhoondh|dhoondho|dhundh|dhundho|khojo)\\b"), "search")
            .replace(Regex("\\b(waapas|vaapas)\\b"), "wapas")
            .replace(Regex("\\b(niche)\\b"), "neeche")
            .replace(Regex("\\b(pichhla|pichla)\\b"), "previous")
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
                "hello ji $wake ",
                "arey $wake ",
                "bhai $wake ",
                "suno $wake ",
                "sun na $wake ",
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
                "hello ji $wake",
                "arey $wake",
                "bhai $wake",
                "suno $wake",
                "sun na $wake",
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
        wakeMatched: Boolean,
        context: ConversationContextSnapshot = ConversationContextSnapshot()
    ): NexusCommand? {
        val hasSnapFilter = (stripped.contains("snapchat") || stripped.contains("snap ")) &&
            (stripped.contains("selfie") || stripped.contains("filter") || stripped.contains("aesthetic") || stripped.contains("lens"))
        if (hasSnapFilter) return null

        val mentionsPlatform = stripped.contains("whatsapp") ||
            Regex("\\bwa\\b").containsMatchIn(stripped) ||
            stripped.contains("telegram") ||
            Regex("\\btg\\b").containsMatchIn(stripped) ||
            stripped.contains("instagram") ||
            Regex("\\binsta\\b").containsMatchIn(stripped) ||
            Regex("\\big\\b").containsMatchIn(stripped) ||
            stripped.contains("snapchat") ||
            Regex("\\bsnap\\b").containsMatchIn(stripped) ||
            stripped.contains("messenger") ||
            Regex("\\bdm\\b").containsMatchIn(stripped) ||
            stripped.contains("sms") ||
            stripped.contains("text") ||
            stripped.contains("message") ||
            (stripped.contains("bol do") && stripped.contains(" ko ")) ||
            (stripped.contains("bhejo") && stripped.contains(" ko ")) ||
            (stripped.contains("bhej do") && stripped.contains(" ko "))
        if (!mentionsPlatform) return null

        val looksLikeAppLaunchOnly = Regex("^(?:open|launch|start|run)\\s+(?:the\\s+)?(?:whatsapp|wa|telegram|tg|instagram|insta|ig|snapchat|snap|messenger|facebook messenger|fb messenger)$").matches(stripped) ||
            Regex("^(?:whatsapp|wa|telegram|tg|instagram|insta|ig|snapchat|snap|messenger)\\s+(?:kholo|khol|chalu karo|chalu kar|chalao|open karo|launch karo|chala do)$").matches(stripped)
        if (looksLikeAppLaunchOnly) {
            return null
        }

        val hasExplicitHandle = Regex("(?:^|\\s)@[a-z0-9._]{2,30}\\b").containsMatchIn(stripped)
        val platform = when {
            stripped.contains("whatsapp") || Regex("\\bwa\\b").containsMatchIn(stripped) -> "whatsapp"
            stripped.contains("telegram") || Regex("\\btg\\b").containsMatchIn(stripped) -> "telegram"
            stripped.contains("instagram") || Regex("\\b(?:insta|ig)\\b").containsMatchIn(stripped) -> "instagram"
            stripped.contains("snapchat") || Regex("\\bsnap\\b").containsMatchIn(stripped) -> "snapchat"
            stripped.contains("messenger") -> "messenger"
            stripped.contains("sms") -> "sms"
            Regex("\\bdm\\b").containsMatchIn(stripped) -> "instagram"
            hasExplicitHandle -> "instagram"
            context.lastAppName.equals("instagram", ignoreCase = true) -> "instagram"
            else -> "whatsapp"
        }

        // Extract requested output language style from instruction header before colon/saying/ki
        val (targetStyle, explicitStyleRequested, working) = extractMessageStyleAndStrip(stripped)

        // Normalize leading "<platform> par/pe/on/mein" or "open <app> and" so patterns share one clean pipeline
        val normalizedWorking = working
            .replace(Regex("^(?:open|launch)\\s+(?:the\\s+)?(?:whatsapp|wa|instagram|insta|ig|snapchat|snap|telegram|tg|messenger|facebook messenger|fb messenger)\\s+(?:and|&|aur)\\s+"), "")
            .replace(Regex("^(?:whatsapp|wa|instagram|insta|ig|snapchat|snap|telegram|tg|messenger|facebook messenger|fb messenger)\\s+(?:kholo|khol)\\s+(?:aur|and)\\s+"), "")
            .replace(Regex("^(?:on\\s+)?(?:whatsapp|wa|instagram|insta|ig|snapchat|snap|telegram|tg|messenger|facebook messenger|fb messenger|sms)\\s+(?:par|pe|per|mein|me|on)\\s+"), "")
            .trim()

        val personChars = "[\\p{L}\\p{M}0-9_ @.+-]+"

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
            "^($personChars?)\\s+ko\\s+(?:(?:whatsapp|wa|instagram|insta|ig|snapchat|snap|telegram|tg|messenger|sms)(?:\\s+(?:par|pe|per|on|via|mein|me))?\\s+)?(?:message|dm|text)?\\s*(?:bhejo|bhej do|bol do|bata do|karo|likho)\\s+(?:ki\\s+)?(.+)$"
        )
        hinglishForwardRegex.find(normalizedWorking)?.let { match ->
            val person = cleanContactTokens(
                match.groupValues[1].replace(Regex("\\b(whatsapp|wa|instagram|insta|ig|snapchat|snap|telegram|tg|messenger|sms|on|pe|par|in|via)\\b"), " ")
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
        val styleRegex = Regex("\\b(?:in\\s+)?(?:normal\\s+)?(english|hinglish|hindi)(?:\\s+(?:style|language))?(?:\\s+(?:mein|me|main))?\\b")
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
        val personChars = "[\\p{L}\\p{M}0-9_ @.+-]+"
        val platformNames = "(?:whatsapp|wa|instagram|insta|ig|snapchat|snap|telegram|tg|messenger|facebook messenger|fb messenger|sms)"
        val trailingPlatform = "(?:\\s+(?:on|via|par|pe|per|in)\\s+$platformNames)?"

        // "Papa ko message bhejo" / "Rahul ko WhatsApp par DM karo" / "Home ko WhatsApp message bhejo on WhatsApp"
        Regex("^($personChars?)\\s+ko\\s+(?:$platformNames(?:\\s+(?:par|pe|per|on|via|mein|me))?\\s+)?(?:message|dm|text)?\\s*(?:bhejo|bhej|likho|bolo|karo|kar|send|do)(?:\\s+do)?$trailingPlatform$")
            .find(cleanHeader)?.let { m ->
                return cleanContactTokens(
                    m.groupValues[1].replace(Regex("\\b(whatsapp|wa|instagram|insta|ig|snapchat|snap|telegram|tg|messenger|sms|pe|par|per|on|via)\\b"), " ")
                )
            }

        // "Send a Snapchat message to Amit" / "Send DM to Rahul" / "Message Mom on Telegram"
        Regex("^(?:send\\s+(?:a\\s+)?)?(?:$platformNames)?\\s*(?:message|dm|text)\\s+(?:to\\s+)?($personChars?)$trailingPlatform$")
            .find(cleanHeader)?.let { m ->
                return cleanContactTokens(m.groupValues[1])
            }

        // "DM Rahul" / "Message Amit"
        Regex("^(?:dm|message)\\s+(?:to\\s+)?($personChars?)$trailingPlatform$")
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
        val work = ContextResolver.stripLeadingTransitions(stripped)
        val desiredState = when {
            Regex("\\b(on|enable|start|turn on|switch on|chalu|kholo|jalao|unmute|ring|andhera|increase|up|high|badha|badhao|zyada|full|max|bright|brighter|tez)\\b")
                .containsMatchIn(work) -> DesiredToggleState.ON
            Regex("\\b(off|disable|stop|turn off|switch off|band|bujhao|silent|mute|decrease|down|low|kam|dim|dimmer|ghata|quieter)\\b")
                .containsMatchIn(work) -> DesiredToggleState.OFF
            else -> DesiredToggleState.TOGGLE
        }

        val target = when {
            work.contains("wifi") || work.contains("wi-fi") || work.contains("wi fi") ->
                SystemControlTarget.WIFI
            work.contains("mobile data") || work.contains("cellular") ||
                work.contains("internet") || Regex("\\bdata\\b").containsMatchIn(work) ->
                SystemControlTarget.MOBILE_DATA
            work.contains("bluetooth") -> SystemControlTarget.BLUETOOTH
            work.contains("flashlight") || work.contains("torch") ||
                work.contains("flash") || work.contains("andhera") ->
                SystemControlTarget.FLASHLIGHT
            work.contains("silent") || (work.contains("mute") && !work.contains("unmute")) ->
                SystemControlTarget.MUTE
            work.contains("unmute") || work.contains("ring mode") ->
                SystemControlTarget.UNMUTE
            work.contains("volume") && (work.contains("up") || work.contains("increase") ||
                work.contains("high") || work.contains("badha") || work.contains("badhao") ||
                work.contains("zyada") || work.contains("louder") || work.contains("full") || work.contains("max")) ->
                SystemControlTarget.VOLUME_UP
            work.contains("volume") && (work.contains("down") || work.contains("decrease") ||
                work.contains("low") || work.contains("kam") || work.contains("ghata") || work.contains("quieter")) ->
                SystemControlTarget.VOLUME_DOWN
            work.contains("too loud") -> SystemControlTarget.VOLUME_DOWN
            work.contains("brightness") -> SystemControlTarget.BRIGHTNESS
            work.contains("quick settings") -> SystemControlTarget.QUICK_SETTINGS
            work.contains("notification") -> SystemControlTarget.NOTIFICATIONS
            work.contains("go back") || work == "back" || work.contains("peeche") ->
                SystemControlTarget.NAV_BACK
            work.contains("go home") || work == "home screen" ->
                SystemControlTarget.NAV_HOME
            work.contains("recent apps") || work.contains("recents") ->
                SystemControlTarget.NAV_RECENTS
            work.contains("system settings") || work == "settings" || work == "open settings" ->
                SystemControlTarget.SETTINGS
            else -> null
        } ?: return null

        val effectiveState = if (target == SystemControlTarget.BLUETOOTH && work == "open bluetooth") {
            DesiredToggleState.TOGGLE
        } else {
            desiredState
        }
        return NexusCommand.SystemControl(raw, stripped, lang, wakeMatched, target, effectiveState)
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
        val work = ContextResolver.stripLeadingTransitions(stripped)
        val suffixMatch = Regex("^(?:zara\\s+)?(.+?)\\s+(?:kholo|khol|chalu karo|chalu kar|chalao|open karo|open kar|launch karo|khol do|chala do)(?:\\s+bhai|\\s+please)?$").find(work)
        if (suffixMatch != null) {
            val app = cleanAppTokens(suffixMatch.groupValues[1])
            if (app.isNotBlank()) {
                return NexusCommand.OpenApp(raw, stripped, lang, wakeMatched, app)
            }
        }

        val prefixMatch = Regex("^(?:please\\s+|zara\\s+)?(?:open|launch|start|run)\\s+(?:the\\s+)?(.+?)(?:\\s+app|\\s+please)?$").find(work)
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
        val wantsAutoPlay = Regex("\\b(play|watch|listen|chalao|lagao|dikhao)\\b").containsMatchIn(stripped) &&
            !Regex("^search\\b").containsMatchIn(stripped)
        for (regex in patterns) {
            regex.find(stripped)?.let { match ->
                val q = match.groupValues[1].trim()
                if (q.isNotBlank()) {
                    return NexusCommand.YouTubeSearch(raw, stripped, lang, wakeMatched, q, autoPlay = wantsAutoPlay)
                }
            }
        }
        return null
    }

    private fun parseScreenSummarize(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.ContextualAction? {
        val exactOrContains = listOf(
            "read this screen",
            "read the screen",
            "read screen",
            "summarize this screen",
            "summarize screen",
            "summarise this screen",
            "summarise screen",
            "summarize this chat",
            "summarise this chat",
            "summarize chat",
            "read visible messages",
            "read this chat",
            "read chat",
            "read messages on screen",
            "what is on this screen",
            "whats on this screen",
            "what's on this screen",
            "what is on my screen",
            "is screen pe kya hai",
            "is screen par kya hai",
            "screen padho",
            "screen read karo",
            "screen summarize karo",
            "ye chat summarize karo",
            "is chat ko summarize karo",
            "chat summarize karo",
            "chat padho",
            "summary batao"
        )
        val matched = exactOrContains.any { stripped == it || stripped.contains(it) } ||
            Regex("\\b(read|summarize|summarise|padho)\\b.*\\b(screen|chat|messages|page)\\b").containsMatchIn(stripped) ||
            Regex("\\b(screen|chat|page)\\b.*\\b(summarize|summarise|summary|padho|batao)\\b").containsMatchIn(stripped)
        if (!matched) return null
        return NexusCommand.ContextualAction(
            rawText = raw,
            strippedText = stripped,
            language = lang,
            wakeWordMatched = wakeMatched,
            action = ContextualActionType.READ_AND_SUMMARIZE_SCREEN
        )
    }

    private fun parseMusicSearch(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.ContextualAction? {
        // Avoid intercepting YouTube commands
        if (stripped.contains("youtube") || Regex("\\byt\\b").containsMatchIn(stripped)) return null
        if (stripped in setOf("open spotify", "spotify kholo", "spotify", "launch spotify", "play music", "pause music", "stop music", "next song", "previous song", "play", "pause")) {
            return null
        }

        val spotifyPatterns = listOf(
            Regex("^(?:play|search|listen to|find)\\s+(.+?)\\s+(?:on|in)\\s+spotify$"),
            Regex("^spotify\\s+(?:pe|par|me|mein)\\s+(?:play|search|chalao|lagao)\\s+(.+)$"),
            Regex("^spotify\\s+(?:pe|par|me|mein)\\s+(.+?)\\s+(?:chalao|play|lagao|bajao|search)(?:\\s+karo)?$"),
            Regex("^(?:open\\s+)?spotify\\s+(?:and\\s+)?(?:play|search)\\s+(?:for\\s+)?(.+)$")
        )
        for (regex in spotifyPatterns) {
            regex.find(stripped)?.let { match ->
                val song = match.groupValues[1].trim()
                if (song.isNotBlank()) {
                    return NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.PLAY_MUSIC_SEARCH,
                        targetApp = "Spotify",
                        inputText = song
                    )
                }
            }
        }

        val genericMusicPatterns = listOf(
            Regex("^play\\s+(?:the\\s+)?(?:song|music|track)\\s+(.+)$"),
            Regex("^play\\s+(.+?)\\s+(?:song|music|track)$"),
            Regex("^(.+?)\\s+(?:gaana|song|music)\\s+(?:chalao|lagao|bajao|play\\s+karo)$")
        )
        for (regex in genericMusicPatterns) {
            regex.find(stripped)?.let { match ->
                val song = match.groupValues[1].trim()
                if (song.isNotBlank()) {
                    return NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.PLAY_MUSIC_SEARCH,
                        targetApp = "Spotify",
                        inputText = song
                    )
                }
            }
        }
        return null
    }

    private fun parseClickByLabel(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.ContextualAction? {
        val patterns = listOf(
            Regex("^(?:click|tap|press|hit|select)\\s+(?:on\\s+|the\\s+)?(.+?)(?:\\s+button|\\s+option|\\s+tab)?$"),
            Regex("^(.+?)\\s+(?:button\\s+|option\\s+)?(?:pe|par)\\s+(?:click|tap|press)(?:\\s+karo|\\s+kar)?$"),
            Regex("^(.+?)\\s+(?:button\\s+)?(?:dabao|daba\\s+do|click\\s+karo|tap\\s+karo)$")
        )
        val reservedTargets = setOf(
            "this", "that", "it", "here", "back", "home", "next", "previous",
            "like", "save", "comment", "comments", "share", "play", "pause",
            "resume", "first result", "another result", "send", "cancel"
        )
        for (regex in patterns) {
            regex.find(stripped)?.let { match ->
                val label = match.groupValues[1]
                    .trim()
                    .removePrefix("on ")
                    .removePrefix("the ")
                    .trim()
                if (label.length in 2..36 && label !in reservedTargets && !label.contains("whatsapp")) {
                    return NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.CLICK_BY_LABEL,
                        targetEntity = label
                    )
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
                val alarmLabel = if (withDigits.contains("kal") || withDigits.contains("tomorrow")) {
                    "Tomorrow • Nexus Alarm"
                } else {
                    "Nexus Alarm"
                }
                return NexusCommand.SetAlarmOrTimer(
                    rawText = raw,
                    strippedText = stripped,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    isTimer = false,
                    hour = hour,
                    minute = minute,
                    durationSeconds = null,
                    label = alarmLabel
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

    private fun parseWhatsAppStatusControl(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean
    ): NexusCommand.WhatsAppStatusControl? {
        val headerSegment = stripped.substringBefore(":").substringBefore(" saying ")
        val mentionsStatus = Regex("\\bstatus(?:es)?\\b").containsMatchIn(headerSegment)
        val mentionsUpdates = Regex("\\bwhatsapp\\s+updates?\\b").containsMatchIn(headerSegment) ||
            (headerSegment.contains("updates") && (headerSegment.contains("whatsapp") || headerSegment.contains("return") || headerSegment.contains("wapas") || headerSegment.contains("screen") || headerSegment.contains("tab")))
        if (!mentionsStatus && !mentionsUpdates) return null

        // Do not hijack train status or network status queries
        if (stripped.contains("train status") || stripped.contains("flight status") || stripped.contains("pnr") || stripped.contains("delivery status") || stripped.contains("order status")) {
            return null
        }

        val extractedEmoji = extractEmojiOrSpokenEmoji(raw, stripped)

        // 1. Previous / Next status navigation
        if (Regex("\\b(previous|prev|pichla|pichhla|pichle)\\b").containsMatchIn(stripped)) {
            return NexusCommand.WhatsAppStatusControl(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                action = WhatsAppStatusAction.PREVIOUS_STATUS
            )
        }
        if (Regex("\\b(next|agla|agle)\\b").containsMatchIn(stripped)) {
            return NexusCommand.WhatsAppStatusControl(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                action = WhatsAppStatusAction.NEXT_STATUS
            )
        }

        val statusContact = extractStatusContactQuery(stripped)

        // 2. React to status with emoji
        if (stripped.contains("react") || stripped.contains("reaction") ||
            (stripped.contains("emoji") && mentionsStatus) ||
            (extractedEmoji != null && mentionsStatus && (stripped.contains("bhejo") || stripped.contains("send") || stripped.contains("pe") || stripped.contains("par") || stripped.contains("with")))
        ) {
            return NexusCommand.WhatsAppStatusControl(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                action = WhatsAppStatusAction.REACT_STATUS,
                contactQuery = statusContact,
                emoji = extractedEmoji ?: "❤️"
            )
        }

        // 3. Like status
        if (Regex("\\blike\\b").containsMatchIn(stripped)) {
            return NexusCommand.WhatsAppStatusControl(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                action = WhatsAppStatusAction.LIKE_STATUS,
                contactQuery = statusContact
            )
        }

        // 4. Explicit return to Updates tab or generic open WhatsApp Status
        if (mentionsUpdates || statusContact.isNullOrBlank()) {
            return NexusCommand.WhatsAppStatusControl(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                action = WhatsAppStatusAction.OPEN_UPDATES
            )
        }

        // 5. Open a specific contact's status
        return NexusCommand.WhatsAppStatusControl(
            rawText = raw,
            strippedText = stripped,
            language = lang,
            wakeWordMatched = wakeMatched,
            action = WhatsAppStatusAction.OPEN_CONTACT_STATUS,
            contactQuery = statusContact
        )
    }

    private fun extractStatusContactQuery(stripped: String): String? {
        val candidates = listOf(
            Regex("^(.+?)\\s*(?:'s|s)?\\s+(?:ke|ka|ki)\\s+(?:whatsapp\\s+)?status(?:es)?\\b"),
            Regex("^(?:open|show|view|check|find|watch|like|react(?:\\s+to)?)\\s+(.+?)\\s*(?:'s)\\s+(?:whatsapp\\s+)?status(?:es)?\\b"),
            Regex("^(?:open|show|view|check|find|watch|like)\\s+(?:the\\s+)?(?:whatsapp\\s+)?status\\s+(?:of|for)\\s+(.+?)(?:\\s+(?:please|on whatsapp))?$"),
            Regex("^(.+?)\\s+(?:whatsapp\\s+)?status\\s+(?:kholo|khol|dikhao|dekho|open|like)(?:\\s+karo)?$")
        )
        for (regex in candidates) {
            regex.find(stripped)?.let { match ->
                val cleaned = cleanMediaOrStatusContact(match.groupValues[1])
                if (cleaned.isNotBlank()) return cleaned
            }
        }
        return null
    }

    private fun cleanMediaOrStatusContact(raw: String): String {
        val cleaned = raw
            .replace(
                Regex("\\b(open|show|view|check|find|watch|download|save|share|like|react|to|the|this|that|is|us|my|meri|mera|latest|last|recent|whatsapp|updates|update|status|statuses|chat|media|photo|photos|pic|pics|picture|image|video|videos|gallery|please|zara|bhai|aur|and|jo|ne|ki|ka|ke|ko|se|mein|par|pe|hui|hua|bheji|bheja|sent|from|by|of|for|ko|on|with)\\b"),
                " "
            )
            .replace(Regex("'s\\b"), "")
            .replace(Regex("\\b(aaj|today|kal|yesterday|parso)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned
    }

    private fun extractEmojiOrSpokenEmoji(raw: String, stripped: String): String? {
        val literalEmojiRegex = Regex("[\\x{1F300}-\\x{1FAFF}\\u2600-\\u27BF]")
        literalEmojiRegex.find(raw)?.let { return it.value }
        return when {
            Regex("\\b(heart|dil|love|pyar)\\b").containsMatchIn(stripped) -> "❤️"
            Regex("\\b(fire|aag|lit)\\b").containsMatchIn(stripped) -> "🔥"
            Regex("\\b(laugh|haha|hasi|funny|lol)\\b").containsMatchIn(stripped) -> "😂"
            Regex("\\b(clap|taali|applause)\\b").containsMatchIn(stripped) -> "👏"
            Regex("\\b(thumbs\\s+up|good|nice|badiya|mast)\\b").containsMatchIn(stripped) -> "👍"
            Regex("\\b(sad|cry|rona)\\b").containsMatchIn(stripped) -> "😢"
            Regex("\\b(wow|shock|omg|surprised)\\b").containsMatchIn(stripped) -> "😮"
            Regex("\\b(namaste|pray|folded)\\b").containsMatchIn(stripped) -> "🙏"
            Regex("\\b(party|celebrate|congrats)\\b").containsMatchIn(stripped) -> "🎉"
            Regex("\\b100\\b").containsMatchIn(stripped) -> "💯"
            else -> null
        }
    }

    private fun parseWhatsAppMedia(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean,
        context: ConversationContextSnapshot
    ): NexusCommand.WhatsAppMediaCommand? {
        val header = stripped.substringBefore(":").substringBefore(" saying ")
        val isPureCameraCapture = header in setOf(
            "take a photo", "take a picture", "photo khicho", "click a photo",
            "take a selfie", "take selfie", "selfie lo", "selfie khicho"
        )
        if (isPureCameraCapture) return null

        val hasPhotoNoun = Regex("\\b(photo|photos|pic|pics|picture|pictures|image|images)\\b").containsMatchIn(header)
        val hasVideoNoun = Regex("\\b(video|videos|clip|clips)\\b").containsMatchIn(header)
        val hasMediaNoun = Regex("\\bmedia\\b").containsMatchIn(header)
        val hasGalleryNoun = Regex("\\bgallery\\b").containsMatchIn(header)
        if (!hasPhotoNoun && !hasVideoNoun && !hasMediaNoun && !hasGalleryNoun) return null

        val mentionsOtherPlatform = Regex("\\b(instagram|insta|snapchat|snap|youtube|yt|telegram|tg)\\b").containsMatchIn(header)
        val mentionsWhatsApp = header.contains("whatsapp") || Regex("\\bwa\\b").containsMatchIn(header)
        val mentionsGalleryOrSave = hasGalleryNoun || Regex("\\b(download|save)\\b").containsMatchIn(header)
        val mentionsMediaRetrievalVerbs = Regex("\\b(bheji|bheja|sent|latest|last|recent|chat media|share|use kholo|use dikhao|use chalao|kal|aaj|yesterday|today)\\b").containsMatchIn(header) ||
            (Regex("\\b(kholo|dikhao|chalao|find|open|show|view)\\b").containsMatchIn(header) &&
                Regex("\\b(ne|ki|ka|from|by|is|this|that|meri|saved|selected)\\b").containsMatchIn(header))

        if (mentionsOtherPlatform && !mentionsWhatsApp) return null
        if (!mentionsWhatsApp && !mentionsGalleryOrSave && !mentionsMediaRetrievalVerbs) return null

        val mediaType = when {
            hasVideoNoun && !hasPhotoNoun -> WhatsAppMediaType.VIDEO
            hasPhotoNoun && !hasVideoNoun -> WhatsAppMediaType.PHOTO
            else -> WhatsAppMediaType.ANY
        }

        val (dateHint, relativeDays) = extractMediaDateFilter(stripped)
        val referencesCurrentMedia = Regex("\\b(is photo|is video|is image|is media|this photo|this video|this image|selected photo|selected video|ise|isko)\\b").containsMatchIn(stripped)
        val isSavedGalleryLookup = hasGalleryNoun &&
            !Regex("\\b(save|download)\\b").containsMatchIn(stripped) &&
            Regex("\\b(dikhao|show|open|view|kholo|saved|meri|my)\\b").containsMatchIn(stripped)

        val action = when {
            Regex("\\bshare\\b").containsMatchIn(stripped) ||
                (referencesCurrentMedia && Regex("\\b(bhejo|send|forward)\\b").containsMatchIn(stripped)) ->
                WhatsAppMediaAction.SHARE_VIA_WHATSAPP
            Regex("\\bchat\\s+(?:media|photo|photos|video|videos)\\b").containsMatchIn(stripped) ||
                Regex("\\bchat\\s+(?:ki|ke)\\s+(?:photo|photos|video|videos|media)\\b").containsMatchIn(stripped) ->
                WhatsAppMediaAction.OPEN_CHAT_MEDIA
            isSavedGalleryLookup ->
                WhatsAppMediaAction.OPEN_IN_GALLERY
            Regex("\\b(download|save)\\b").containsMatchIn(stripped) ->
                WhatsAppMediaAction.DOWNLOAD_TO_GALLERY
            else -> WhatsAppMediaAction.FIND_AND_OPEN
        }

        var contactQuery = extractMediaContactQuery(stripped)
        if (contactQuery == null && Regex("\\b(his|her|unhone|unki|unka)\\b").containsMatchIn(stripped)) {
            contactQuery = context.lastContactName
        }

        return NexusCommand.WhatsAppMediaCommand(
            rawText = raw,
            strippedText = stripped,
            language = lang,
            wakeWordMatched = wakeMatched,
            action = action,
            mediaType = mediaType,
            contactQuery = contactQuery,
            dateHint = dateHint,
            relativeDateDays = relativeDays,
            useCurrentContext = referencesCurrentMedia
        )
    }

    private fun extractMediaDateFilter(stripped: String): Pair<String?, Int?> {
        if (Regex("\\b(parso|day before yesterday)\\b").containsMatchIn(stripped)) {
            return "2 days ago" to 2
        }
        if (Regex("\\b(kal|yesterday)\\b").containsMatchIn(stripped)) {
            return "Yesterday" to 1
        }
        if (Regex("\\b(aaj|today)\\b").containsMatchIn(stripped)) {
            return "Today" to 0
        }
        Regex("\\b(?:last|pichla|pichle|past)\\s+(\\d+)\\s+(?:day|days|din)\\b").find(stripped)?.let { match ->
            val days = match.groupValues[1].toIntOrNull()?.coerceIn(1, 365) ?: 7
            return "Last $days days" to days
        }
        if (Regex("\\b(this week|is hafte)\\b").containsMatchIn(stripped)) {
            return "Last 7 days" to 7
        }
        if (Regex("\\b(last week|pichla hafte|pichle hafte)\\b").containsMatchIn(stripped)) {
            return "Last 14 days" to 14
        }
        val monthPattern = "(?:jan|january|feb|february|mar|march|apr|april|may|jun|june|jul|july|aug|august|sep|sept|september|oct|october|nov|november|dec|december)"
        Regex("\\b(\\d{1,2}\\s+$monthPattern|$monthPattern\\s+\\d{1,2})\\b").find(stripped)?.let { match ->
            return match.value.replaceFirstChar { it.uppercase() } to null
        }
        return null to null
    }

    private fun extractMediaContactQuery(stripped: String): String? {
        val monthWords = setOf("jan", "january", "feb", "february", "mar", "march", "apr", "april", "may", "jun", "june", "jul", "july", "aug", "august", "sep", "sept", "september", "oct", "october", "nov", "november", "dec", "december")
        val patterns = listOf(
            // "Papa ne jo latest photo bheji hai, use kholo"
            Regex("^(.+?)\\s+ne\\s+(?:jo\\s+)?.*\\b(?:photo|photos|pic|picture|image|video|videos|media)\\b"),
            // "Rahul ki bheji hui photo download karo" / "Mom ki last video kholo" / "Papa ke WhatsApp chat media"
            Regex("^(.+?)(?:'s)?\\s+(?:ki|ka|ke)\\s+(?:whatsapp\\s+)?(?:bheji|bheja|last|latest|recent|old|purani|chat|saved)?.*\\b(?:photo|photos|pic|picture|image|video|videos|media)\\b"),
            // "photo sent by Papa" / "video from Mom" / "chat media for Rahul" / "share photo to Papa"
            Regex("\\b(?:sent\\s+by|from|by|of|for|to)\\s+(.+?)(?:\\s+(?:on whatsapp|whatsapp|on|in|mein|pe|par|ko|ki|ka|ke|today|yesterday|kal|aaj|please|karo|download|save|open|kholo|dikhao|share))*$"),
            // "share to Papa on WhatsApp"
            Regex("\\bwhatsapp\\s+(?:par|pe|on)\\s+(.+?)\\s+ko\\s+share\\b")
        )
        for (regex in patterns) {
            regex.find(stripped)?.let { match ->
                val rawGroup = match.groupValues[1]
                val cleaned = cleanMediaOrStatusContact(rawGroup)
                    .split(" ")
                    .filter { it !in monthWords && !it.all { ch -> ch.isDigit() } }
                    .joinToString(" ")
                    .trim()
                if (cleaned.isNotBlank() && cleaned !in setOf("whatsapp", "gallery", "someone", "anyone", "contact", "friend")) {
                    return cleaned
                }
            }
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

    private fun parseInstagramControl(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean,
        context: ConversationContextSnapshot
    ): NexusCommand.InstagramControl? {
        // 1. Never hijack commands explicitly belonging to other platforms
        val mentionsOtherApp = Regex("\\b(whatsapp|wa|youtube|yt|snapchat|snap|telegram|tg|messenger|google|spotify|maps|chrome|train status|flight status)\\b")
            .containsMatchIn(stripped)
        if (mentionsOtherApp) return null

        // 2. Never hijack standalone app launch ("Open Instagram", "Instagram kholo")
        val isStandaloneAppLaunch = Regex("^(?:open|launch|start|run)\\s+(?:the\\s+)?(?:instagram|insta|ig)(?:\\s+app)?$").matches(stripped) ||
            Regex("^(?:instagram|insta|ig)\\s+(?:kholo|khol|chalu karo|chalu kar|chalao|open karo|launch karo|chala do)$").matches(stripped)
        if (isStandaloneAppLaunch) return null

        val explicitIg = stripped.contains("instagram") || Regex("\\b(?:insta|ig)\\b").containsMatchIn(stripped)
        val inIgContext = context.lastAppName.equals("instagram", ignoreCase = true)
        val lastIgCtx = context.lastInstagramContext

        // 3. Never hijack message drafting/sending ("Instagram par Rahul ko DM karo", "@username ko message bhejo")
        val hasSendBody = stripped.contains(":") || stripped.contains(" saying ")
        val looksLikeSendMessage = Regex("\\b(?:message|dm|text)\\b").containsMatchIn(stripped) &&
            Regex("\\b(?:bhejo|bhej|bhej do|send|likho|dm karo)\\b").containsMatchIn(stripped) &&
            !Regex("\\b(?:read|padho|open|kholo|dikhao|check|search|find|inbox|chat|shared)\\b").containsMatchIn(stripped)
        if (hasSendBody || looksLikeSendMessage) return null

        val mentionsReel = Regex("\\b(?:reel|reels)\\b").containsMatchIn(stripped)
        val mentionsPost = Regex("\\b(?:post|posts)\\b").containsMatchIn(stripped)
        val hasHandle = Regex("@[a-z0-9._]{2,30}\\b").find(stripped)?.value

        fun result(
            action: InstagramAction,
            target: String? = null,
            contextual: Boolean = false
        ) = NexusCommand.InstagramControl(
            rawText = raw,
            strippedText = stripped,
            language = lang,
            wakeWordMatched = wakeMatched,
            action = action,
            targetQuery = target?.takeIf { it.isNotBlank() },
            useCurrentContext = contextual
        )

        // Section 6: Instagram Archive (check before Saved/Posts since "Archived posts" contains "posts")
        if (Regex("\\b(?:archive|archived)\\b").containsMatchIn(stripped) ||
            (Regex("\\brestore\\b").containsMatchIn(stripped) && (mentionsPost || explicitIg || inIgContext || lastIgCtx == "ARCHIVE"))
        ) {
            return when {
                Regex("\\brestore\\b").containsMatchIn(stripped) ->
                    result(InstagramAction.RESTORE_ARCHIVED_POST, extractInstagramTargetName(stripped), contextual = true)
                Regex("\\bstor(?:y|ies)\\b").containsMatchIn(stripped) ->
                    result(InstagramAction.OPEN_ARCHIVED_STORIES)
                mentionsPost ->
                    result(InstagramAction.OPEN_ARCHIVED_POSTS)
                else ->
                    result(InstagramAction.OPEN_ARCHIVE)
            }
        }

        // Section 5: Saved Collection, Saved Reels, Saved Posts
        val mentionsSaved = Regex("\\bsaved\\b").containsMatchIn(stripped) &&
            !Regex("\\bsaved\\s+(?:nickname|nicknames|contact|contacts|alias|aliases|name)\\b").containsMatchIn(stripped)
        val mentionsCollection = Regex("\\bcollection\\b").containsMatchIn(stripped)
        val isSaveVerbOnCurrentItem = Regex("\\b(?:is|ye|this|current)\\s+(?:reel|post)\\b").containsMatchIn(stripped) ||
            Regex("\\b(?:reel|post)\\s+(?:ko\\s+)?(?:collection\\s+mein\\s+)?save\\s+(?:karo|kar)\\b").containsMatchIn(stripped)
        if ((mentionsSaved || (mentionsCollection && !isSaveVerbOnCurrentItem)) &&
            !Regex("\\b(?:whatsapp|gallery|photo|video)\\b").containsMatchIn(stripped)
        ) {
            if (Regex("\\b(search|find|dhundo|khojo)\\b").containsMatchIn(stripped)) {
                val query = stripped
                    .replace(Regex("\\b(instagram|insta|ig|ke|ka|ki|in|on|mein|saved|collection|collections|search|find|dhundo|khojo|karo|for|please)\\b"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                return result(InstagramAction.SEARCH_SAVED_COLLECTION, query)
            }
            return when {
                mentionsReel -> result(InstagramAction.OPEN_SAVED_REELS)
                mentionsPost -> result(InstagramAction.OPEN_SAVED_POSTS)
                else -> result(InstagramAction.OPEN_SAVED_COLLECTION)
            }
        }

        // Section 4: Instagram Direct Messages / Chat Control (open, search, read, shared media)
        val hasChatNoun = Regex("\\b(?:chat|chats|conversation|conversations|messages|dms|dm|inbox|shared\\s+photos?|shared\\s+videos?|chat\\s+media)\\b")
            .containsMatchIn(stripped)
        if (hasChatNoun && (explicitIg || inIgContext || lastIgCtx == "CHAT" || stripped.contains("nickname"))) {
            if (Regex("\\b(?:shared\\s+(?:photo|photos|video|videos|media)|chat\\s+media)\\b").containsMatchIn(stripped)) {
                return result(InstagramAction.OPEN_CHAT_MEDIA, extractInstagramTargetName(stripped), contextual = true)
            }
            if (Regex("\\b(read|padho|batao|sunao)\\b").containsMatchIn(stripped) &&
                Regex("\\b(message|messages|dm|chat|chats)\\b").containsMatchIn(stripped)
            ) {
                return result(InstagramAction.READ_VISIBLE_DM, extractInstagramTargetName(stripped), contextual = true)
            }
            if (Regex("\\b(search|find|dhundo|khojo)\\b").containsMatchIn(stripped) &&
                Regex("\\b(chat|chats|conversation|conversations|dm|messages)\\b").containsMatchIn(stripped)
            ) {
                val q = stripped
                    .replace(Regex("\\b(instagram|insta|ig|par|pe|on|in|search|find|dhundo|khojo|karo|chat|chats|conversation|conversations|dm|dms|messages|for)\\b"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                return result(InstagramAction.SEARCH_DM_CONVERSATIONS, q)
            }
            val chatTarget = extractInstagramChatContact(stripped) ?: hasHandle
            if (chatTarget != null) {
                return result(InstagramAction.OPEN_DM_CHAT, chatTarget)
            }
            if (Regex("\\b(messages|dms|inbox|direct messages|chat)\\b").containsMatchIn(stripped) &&
                Regex("\\b(open|kholo|khol|dikhao|show|check)\\b").containsMatchIn(stripped)
            ) {
                return result(InstagramAction.OPEN_MESSAGES)
            }
        }

        // Section 7: Follow / Unfollow Management
        val mentionsUnfollow = Regex("\\bunfollow\\b").containsMatchIn(stripped)
        val mentionsFollow = Regex("\\b(?:follow|following)\\b").containsMatchIn(stripped) && !stripped.contains("follow up")
        if (mentionsUnfollow) {
            val target = hasHandle ?: extractInstagramTargetName(stripped)
            return result(InstagramAction.UNFOLLOW_ACCOUNT, target, contextual = target == null)
        }
        if (mentionsFollow) {
            val target = hasHandle ?: extractInstagramTargetName(stripped)
            val isStatusCheck = Regex("\\b(check|am i|do i|kya main|following status|follow status|status)\\b").containsMatchIn(stripped)
            return if (isStatusCheck) {
                result(InstagramAction.CHECK_FOLLOW_STATUS, target, contextual = target == null)
            } else {
                result(InstagramAction.FOLLOW_ACCOUNT, target, contextual = target == null)
            }
        }

        // Section 1 & 2: Reels & Posts Control (and context-aware actions inside Instagram)
        val hasMediaItemCue = mentionsReel || mentionsPost ||
            ((explicitIg || inIgContext) && Regex("\\b(isko|ise|is|ye|this|agla|pichla|pichhla|next|previous|prev)\\b").containsMatchIn(stripped))

        // Return to Feed / Home Feed
        if (Regex("\\b(?:back to feed|return to feed|feed par wapas|wapas feed)\\b").containsMatchIn(stripped)) {
            return result(InstagramAction.BACK_TO_FEED, contextual = true)
        }

        // Next / Previous Reel or Post (including "scroll the Reel down", "scroll reel up")
        val isNext = Regex("\\b(next|agla|agle|scroll next)\\b").containsMatchIn(stripped) ||
            Regex("\\bscroll\\s+(?:(?:the|this)\\s+)?(?:(?:reel|reels|post|posts)\\s+)?down\\b").containsMatchIn(stripped) ||
            Regex("\\b(?:reel|reels|post|posts)\\s+(?:ko\\s+)?(?:neeche|niche|down)\\s+(?:scroll|swipe|karo|kar)\\b").containsMatchIn(stripped)
        val isPrev = Regex("\\b(previous|prev|pichla|pichhla|pichle|scroll back)\\b").containsMatchIn(stripped) ||
            Regex("\\bscroll\\s+(?:(?:the|this)\\s+)?(?:(?:reel|reels|post|posts)\\s+)?up\\b").containsMatchIn(stripped) ||
            Regex("\\b(?:reel|reels|post|posts)\\s+(?:ko\\s+)?(?:upar|up)\\s+(?:scroll|swipe|karo|kar)\\b").containsMatchIn(stripped)
        if ((mentionsReel || mentionsPost || (inIgContext && (lastIgCtx == "REEL" || lastIgCtx == "POST"))) && (isNext || isPrev)) {
            val isPost = mentionsPost || (!mentionsReel && lastIgCtx == "POST")
            return when {
                isNext && isPost -> result(InstagramAction.NEXT_POST, contextual = true)
                isNext -> result(InstagramAction.NEXT_REEL, contextual = true)
                isPrev && isPost -> result(InstagramAction.PREVIOUS_POST, contextual = true)
                else -> result(InstagramAction.PREVIOUS_REEL, contextual = true)
            }
        }

        // Unlike / Like Reel or Post
        val isUnlike = Regex("\\b(?:unlike|remove like|like hatao)\\b").containsMatchIn(stripped)
        val isLike = !isUnlike && Regex("\\blike\\b").containsMatchIn(stripped)
        if ((isUnlike || isLike) && (mentionsReel || mentionsPost || explicitIg || inIgContext)) {
            val isPost = mentionsPost || (!mentionsReel && lastIgCtx == "POST")
            return when {
                isUnlike && isPost -> result(InstagramAction.UNLIKE_POST, contextual = true)
                isUnlike -> result(InstagramAction.UNLIKE_REEL, contextual = true)
                isPost -> result(InstagramAction.LIKE_POST, contextual = true)
                else -> result(InstagramAction.LIKE_REEL, contextual = true)
            }
        }

        // Pause / Resume Reel or Video inside Instagram
        val mentionsVideo = Regex("\\bvideo\\b").containsMatchIn(stripped)
        if (Regex("\\bpause\\b").containsMatchIn(stripped) &&
            (mentionsReel || explicitIg || (inIgContext && (lastIgCtx == "REEL" || mentionsVideo) && stripped != "pause"))
        ) {
            return result(InstagramAction.PAUSE_REEL, contextual = true)
        }
        if (Regex("\\b(resume|unpause)\\b").containsMatchIn(stripped) &&
            (mentionsReel || explicitIg || inIgContext)
        ) {
            return result(InstagramAction.RESUME_REEL, contextual = true)
        }
        if ((mentionsReel || (inIgContext && mentionsVideo)) && Regex("\\b(play|chalao)\\b").containsMatchIn(stripped)) {
            return result(InstagramAction.RESUME_REEL, contextual = true)
        }

        // Mute / Unmute Reel Audio
        if (Regex("\\bunmute\\b").containsMatchIn(stripped) && (mentionsReel || explicitIg || inIgContext)) {
            return result(InstagramAction.UNMUTE_AUDIO, contextual = true)
        }
        if (Regex("\\bmute\\b").containsMatchIn(stripped) && (mentionsReel || explicitIg || (inIgContext && lastIgCtx == "REEL"))) {
            return result(InstagramAction.MUTE_AUDIO, contextual = true)
        }

        // Unsave / Save Reel or Post
        val isUnsave = Regex("\\b(?:unsave|remove from saved|save hatao|saved se hatao)\\b").containsMatchIn(stripped)
        val isSave = !isUnsave && Regex("\\bsave\\b").containsMatchIn(stripped)
        if ((isUnsave || isSave) && (mentionsReel || mentionsPost || mentionsCollection || explicitIg || inIgContext)) {
            val isPost = mentionsPost || (!mentionsReel && lastIgCtx == "POST")
            return when {
                isUnsave && isPost -> result(InstagramAction.UNSAVE_POST, contextual = true)
                isUnsave -> result(InstagramAction.UNSAVE_REEL, contextual = true)
                isPost -> result(InstagramAction.SAVE_POST, contextual = true)
                else -> result(InstagramAction.SAVE_REEL, contextual = true)
            }
        }

        // Comments (avoid hijacking YouTube or other active apps)
        val hasOtherActiveApp = !context.lastAppName.isNullOrBlank() && !inIgContext && !explicitIg
        if (Regex("\\bcomments?\\b").containsMatchIn(stripped) && !hasOtherActiveApp &&
            (stripped in setOf(
                "comments", "comments kholo", "open comments", "open the comments",
                "show comments", "show the comments", "comments dikhao"
            ) || mentionsReel || mentionsPost || explicitIg || inIgContext)
        ) {
            return result(InstagramAction.OPEN_COMMENTS, contextual = true)
        }

        // Share menu
        if (Regex("\\bshare\\b").containsMatchIn(stripped) &&
            (mentionsReel || mentionsPost || explicitIg || (inIgContext && Regex("\\b(menu|button|open|kholo|isko|ise|this|ye)\\b").containsMatchIn(stripped)))
        ) {
            return result(InstagramAction.OPEN_SHARE_MENU, contextual = true)
        }

        // Read visible Reel Info
        if ((mentionsReel || (inIgContext && lastIgCtx == "REEL")) &&
            Regex("\\b(read|batao|padho|caption|details|info|creator)\\b").containsMatchIn(stripped) &&
            !Regex("\\bprofile\\b").containsMatchIn(stripped)
        ) {
            return result(InstagramAction.READ_REEL_INFO, contextual = true)
        }

        // Creator / Author Profile ("Iski profile kholo", "Open creator profile", "Open this profile" in Instagram)
        if (Regex("\\bprofile\\b").containsMatchIn(stripped) &&
            (Regex("\\b(creator|author|iski|uski|iska|uska|is reel|is post)\\b").containsMatchIn(stripped) ||
                ((inIgContext || explicitIg) && Regex("\\b(this|the|current)\\b").containsMatchIn(stripped))) &&
            Regex("\\b(open|kholo|khol|dikhao|show|view|go to)\\b").containsMatchIn(stripped)
        ) {
            return result(InstagramAction.OPEN_CREATOR_PROFILE, contextual = true)
        }

        // Section 3: Profile by @username, Own Profile, Explore, Reels Feed, Search, Search Result, Back
        if (hasHandle != null && Regex("\\b(profile|account|page)\\b").containsMatchIn(stripped)) {
            return result(InstagramAction.OPEN_PROFILE_BY_USERNAME, hasHandle)
        }
        if (Regex("\\b(my|meri|mera|own)\\s+(?:instagram\\s+)?profile\\b").containsMatchIn(stripped)) {
            return result(InstagramAction.OPEN_OWN_PROFILE)
        }
        if (Regex("\\bexplore\\b").containsMatchIn(stripped) &&
            (Regex("\\b(page|feed|tab|open|kholo|dikhao|show|instagram)\\b").containsMatchIn(stripped) || stripped == "explore")
        ) {
            return result(InstagramAction.OPEN_EXPLORE)
        }
        if (mentionsReel && (Regex("\\b(open|kholo|dikhao|show|tab|feed|watch|instagram|chalo)\\b").containsMatchIn(stripped) ||
                Regex("\\b(?:go|switch)\\s+to\\b").containsMatchIn(stripped)) &&
            !isNext && !isPrev && !mentionsPost &&
            !Regex("\\b(?:this|current|is|ye)\\s+reel\\b").containsMatchIn(stripped)
        ) {
            return result(InstagramAction.OPEN_REELS)
        }
        if (explicitIg && Regex("\\b(home|home feed|home page)\\b").containsMatchIn(stripped)) {
            return result(InstagramAction.OPEN_HOME)
        }
        if (Regex("\\b(first|top|1st|search)\\s+(?:search\\s+)?(?:result|page|profile|account)\\b").containsMatchIn(stripped) &&
            Regex("\\b(open|kholo|click|tap|select)\\b").containsMatchIn(stripped) &&
            (explicitIg || inIgContext || lastIgCtx == "SEARCH" || stripped.contains("search result"))
        ) {
            return result(InstagramAction.OPEN_SEARCH_RESULT, extractInstagramTargetName(stripped), contextual = true)
        }

        // Open Instagram Search vs Search Query ("Instagram par search kholo" vs "Search karo technology pages")
        val hasSearchVerb = Regex("\\b(search|dhundo|khojo)\\b").containsMatchIn(stripped)
        if (hasSearchVerb) {
            val isExplicitOpenSearch = (explicitIg || inIgContext) &&
                Regex("\\bsearch\\s+(?:kholo|khol|open|bar|tab|page)\\b|\\bopen\\s+(?:instagram\\s+)?search\\b")
                    .containsMatchIn(stripped)
            if (isExplicitOpenSearch) {
                return result(InstagramAction.OPEN_SEARCH)
            }
            val allowGenericIgSearch = explicitIg ||
                inIgContext ||
                lastIgCtx == "SEARCH" ||
                stripped.contains("#") ||
                hasHandle != null ||
                Regex("\\b(pages?|hashtag|creator|reels|followers)\\b").containsMatchIn(stripped)
            if (allowGenericIgSearch) {
                val query = extractInstagramSearchQuery(stripped)
                if (query.isNotBlank()) {
                    return result(InstagramAction.SEARCH_QUERY, query)
                }
                if (explicitIg || inIgContext) {
                    return result(InstagramAction.OPEN_SEARCH)
                }
            }
        }

        // Named profile without @ ("Instagram par Virat ki profile kholo")
        if (explicitIg && Regex("\\bprofile\\b").containsMatchIn(stripped) &&
            Regex("\\b(open|kholo|khol|dikhao|show|view)\\b").containsMatchIn(stripped)
        ) {
            val profileTarget = extractInstagramTargetName(stripped)
            return if (profileTarget != null) {
                result(InstagramAction.OPEN_PROFILE_BY_USERNAME, profileTarget)
            } else {
                result(InstagramAction.OPEN_OWN_PROFILE)
            }
        }

        // Previous screen inside Instagram
        if ((explicitIg && Regex("\\b(back|previous screen|wapas)\\b").containsMatchIn(stripped)) ||
            (inIgContext && stripped in setOf("previous screen", "wapas jao", "piche jao", "back to previous screen"))
        ) {
            return result(InstagramAction.NAVIGATE_BACK, contextual = true)
        }

        return null
    }

    private fun extractInstagramChatContact(stripped: String): String? {
        val patterns = listOf(
            Regex("\\bnickname\\s+([\\p{L}\\p{M}0-9_.@ -]+?)\\s+(?:ki|ka|ke)\\s+(?:instagram\\s+)?(?:chat|dm)\\b"),
            Regex("(?:instagram|insta|ig)\\s+(?:par|pe|on|in)\\s+([\\p{L}\\p{M}0-9_.@ -]+?)\\s+(?:ki|ka|ke)\\s+(?:chat|dm)\\b"),
            Regex("^([\\p{L}\\p{M}0-9_.@ -]+?)\\s+(?:ki|ka|ke)\\s+(?:instagram|insta)\\s+(?:chat|dm)\\b"),
            Regex("\\b(?:open|show|kholo)\\s+(?:instagram\\s+)?(?:chat|dm)\\s+(?:with|of|for)\\s+([\\p{L}\\p{M}0-9_.@ -]+)$")
        )
        for (regex in patterns) {
            regex.find(stripped)?.let { match ->
                val cleaned = cleanInstagramTarget(match.groupValues[1])
                if (cleaned.isNotBlank()) return cleaned
            }
        }
        return null
    }

    private fun extractInstagramTargetName(stripped: String): String? {
        Regex("@[a-z0-9._]{1,30}\\b").find(stripped)?.let { return it.value }
        val patterns = listOf(
            Regex("^(.+?)\\s+(?:ko|ki|ka|ke)\\s+(?:instagram\\s+)?(?:follow|unfollow|profile|chat|dm|shared|follow status)"),
            Regex("\\b(?:follow|unfollow|profile of|profile for|chat with|with)\\s+([\\p{L}\\p{M}0-9_.@-]+(?:\\s+[\\p{L}\\p{M}0-9_.@-]+)?)")
        )
        for (regex in patterns) {
            regex.find(stripped)?.let { match ->
                val cleaned = cleanInstagramTarget(match.groupValues[1])
                if (cleaned.isNotBlank()) return cleaned
            }
        }
        return null
    }

    private fun extractInstagramSearchQuery(stripped: String): String {
        val cleaned = stripped
            .replace(Regex("^(?:instagram|insta|ig)\\s+(?:par|pe|mein|on|in)\\s+"), "")
            .replace(Regex("^(?:open\\s+)?(?:instagram\\s+)?search\\s+(?:karo|kar|for|about|on instagram)?\\s*"), "")
            .replace(Regex("\\s+(?:on\\s+)?(?:instagram|insta|ig)\\s+(?:search\\s+)?(?:karo|kar|dhundo|khojo)?$"), "")
            .replace(Regex("\\s+(?:ko\\s+)?(?:search\\s+(?:karo|kar)|karo|dhundo|khojo)$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned in setOf("search", "open search", "kholo", "open")) "" else cleaned
    }

    private fun cleanInstagramTarget(raw: String): String {
        val stopWords = setOf(
            "mere", "meri", "mera", "my", "saved", "nickname", "instagram", "insta", "ig",
            "par", "pe", "in", "on", "of", "for", "with", "to", "ki", "ka", "ke", "ko",
            "account", "profile", "chat", "dm", "open", "kholo", "dikhao", "show",
            "follow", "unfollow", "karo", "kar", "please", "the", "this", "that", "is", "ye"
        )
        return raw.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && it !in stopWords }
            .joinToString(" ")
            .trim()
    }
}
