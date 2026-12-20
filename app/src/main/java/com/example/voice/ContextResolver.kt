package com.example.voice

import com.example.ai.ConversationContextSnapshot
import com.example.context.AmbiguityStatus
import com.example.context.CommandRiskLevel
import com.example.context.ContextualActionType
import com.example.context.StructuredCommandMetadata
import com.example.instagram.InstagramAction
import com.example.messaging.WhatsAppStatusAction

/**
 * Context-aware resolution and structured metadata builder integrated directly into
 * [NexusIntentParser]. Resolves short follow-ups, pronouns, demonstratives, and active-screen
 * actions without guessing when context is absent or unreliable.
 */
object ContextResolver {

    private val leadingTransitionRegex = Regex(
        "^(?:ok|okay|alright|accha|achha|well|so)?\\s*(?:now|then|also|ab|abhi|phir|fir|uske baad)\\s+"
    )

    private val ambiguousReferenceCueRegex = Regex(
        "\\b(this|that|it|him|her|them|his|her|their|there|same|again|next|previous|prev|" +
            "isko|ise|is|uski|uska|usko|use|unhe|ye|wo|agla|agle|pichla|pichhla|pichle|dobara|wapas)\\b"
    )

    fun stripLeadingTransitions(text: String): String {
        var out = text.trim()
        repeat(2) {
            val next = out.replace(leadingTransitionRegex, "").trim()
            if (next == out) return@repeat
            out = next
        }
        return out
    }

    fun resolveContextualFollowUp(
        raw: String,
        stripped: String,
        lang: DetectedLanguage,
        wakeMatched: Boolean,
        context: ConversationContextSnapshot,
        asrConfidence: Float
    ): IntentAnalysis? {
        val clean = stripLeadingTransitions(stripped)
        val hasAnyContext = hasReliableContext(context)
        val inIg = context.lastAppName.equals("Instagram", ignoreCase = true)
        val inWa = context.lastAppName.equals("WhatsApp", ignoreCase = true)
        val inBrowser = context.lastAppName.equals("Browser", ignoreCase = true) ||
            context.lastAppName.equals("Chrome", ignoreCase = true) ||
            context.lastAppName.equals("Google", ignoreCase = true) ||
            !context.lastQuery.isNullOrBlank() ||
            "OPEN_RESULT" in context.availableUiActions

        fun missingContext(prompt: String, entityHint: String? = null): IntentAnalysis {
            val cmd = NexusCommand.ClarificationNeeded(
                rawText = raw,
                strippedText = stripped,
                language = lang,
                wakeWordMatched = wakeMatched,
                prompt = prompt
            )
            return IntentAnalysis(
                command = cmd,
                confidence = 0.42f * asrConfidence,
                requiresConfirmation = false,
                shouldConsultAi = false,
                isContextDependent = true,
                ambiguityStatus = AmbiguityStatus.MISSING_REFERENCE,
                riskLevel = CommandRiskLevel.LOW
            )
        }

        // 1. Open "<person>'s chat" / "Now open Mom's chat" / "Papa ki chat kholo" (multi-turn chat switching)
        //    Leave explicit "instagram par ..." chat commands for parseInstagramControl so existing IG behavior holds.
        val mentionsExplicitIg = clean.contains("instagram") || Regex("\\b(?:insta|ig)\\b").containsMatchIn(clean)
        if (!mentionsExplicitIg) {
            extractChatOpenTarget(clean)?.let { target ->
                val targetApp = when {
                    clean.contains("whatsapp") || Regex("\\bwa\\b").containsMatchIn(clean) -> "WhatsApp"
                    clean.contains("telegram") || Regex("\\btg\\b").containsMatchIn(clean) -> "Telegram"
                    inIg -> "Instagram"
                    else -> "WhatsApp"
                }
                return IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.OPEN_CHAT,
                        targetApp = targetApp,
                        targetEntity = target
                    ),
                    confidence = 0.93f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
        }

        // 2. "Send him that I'm coming home" / "Text him ..." / "Unhe bhej do ..." / "Call him again"
        val mentionsPersonPronoun = Regex("\\b(him|her|them|unhe|use|usko|unse)\\b").containsMatchIn(clean)
        if (clean in setOf("call again", "dobara call karo", "redial", "call him again", "call her again") ||
            (mentionsPersonPronoun && Regex("\\b(call|phone|dial|ring)\\b").containsMatchIn(clean))
        ) {
            val contact = context.lastContactName?.takeIf { it.isNotBlank() }
                ?: return missingContext(
                    if (lang == DetectedLanguage.ENGLISH) {
                        "Who should I call? Please name the contact."
                    } else {
                        "Kisko call karna hai? Contact ka naam bataiye."
                    }
                )
            return IntentAnalysis(
                command = NexusCommand.CallContact(raw, stripped, lang, wakeMatched, contact),
                confidence = 0.90f * asrConfidence,
                requiresConfirmation = true,
                shouldConsultAi = false,
                isContextDependent = true,
                ambiguityStatus = AmbiguityStatus.CLEAR,
                riskLevel = CommandRiskLevel.MEDIUM
            )
        }

        if (mentionsPersonPronoun &&
            Regex("\\b(text|message|whatsapp|telegram|sms|dm|send|tell|bol|bhej|bhejo|likho)\\b").containsMatchIn(clean)
        ) {
            val contact = context.lastContactName?.takeIf { it.isNotBlank() }
                ?: return missingContext(
                    if (lang == DetectedLanguage.ENGLISH) {
                        "Who should I send that message to? Please say the contact name."
                    } else {
                        "Ye message kisko bhejna hai? Naam bataiye."
                    }
                )
            val platform = when {
                clean.contains("telegram") -> "telegram"
                clean.contains("sms") -> "sms"
                inIg && !clean.contains("whatsapp") -> "instagram"
                else -> "whatsapp"
            }
            val body = extractPronounMessageBody(raw, clean)
            if (body.isNotBlank()) {
                return IntentAnalysis(
                    command = NexusCommand.WhatsAppMessage(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        recipientQuery = contact,
                        messageBody = body,
                        platform = platform
                    ),
                    confidence = 0.91f * asrConfidence,
                    requiresConfirmation = true,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.MEDIUM
                )
            }
            return IntentAnalysis(
                command = NexusCommand.MessageDraftNeeded(
                    rawText = raw,
                    strippedText = stripped,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    recipientQuery = contact,
                    platform = platform
                ),
                confidence = 0.89f * asrConfidence,
                requiresConfirmation = false,
                shouldConsultAi = false,
                isContextDependent = true,
                ambiguityStatus = AmbiguityStatus.CLEAR,
                riskLevel = CommandRiskLevel.LOW
            )
        }

        // 3. Creator / His / Her Profile follow-up
        val asksProfileFollowUp = Regex("\\bprofile\\b").containsMatchIn(clean) &&
            Regex("\\b(his|her|their|creator|author|iski|uski|iska|uska|is reel|is post)\\b").containsMatchIn(clean) &&
            Regex("\\b(open|kholo|khol|dikhao|show|view|go to)\\b").containsMatchIn(clean)
        if (asksProfileFollowUp) {
            val onReelOrPost = context.lastInstagramContext in setOf("REEL", "POST") ||
                "OPEN_CREATOR_PROFILE" in context.availableUiActions
            val personHint = context.selectedEntity?.takeIf {
                it.isNotBlank() && !it.equals("Reels", ignoreCase = true) && !it.equals("Instagram", ignoreCase = true)
            } ?: context.lastContactName?.takeIf { it.isNotBlank() }

            if (onReelOrPost || (inIg && personHint != null)) {
                val cmd = if (onReelOrPost && personHint == null) {
                    NexusCommand.InstagramControl(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = InstagramAction.OPEN_CREATOR_PROFILE,
                        useCurrentContext = true
                    )
                } else {
                    NexusCommand.InstagramControl(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = InstagramAction.OPEN_CREATOR_PROFILE,
                        targetQuery = personHint,
                        useCurrentContext = true
                    )
                }
                return IntentAnalysis(
                    command = cmd,
                    confidence = 0.92f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
            if (Regex("\\b(his|her|their|uski|uska)\\b").containsMatchIn(clean)) {
                return missingContext(
                    if (lang == DetectedLanguage.ENGLISH) {
                        "Which creator or person's profile should I open?"
                    } else {
                        "Kiski profile kholni hai? Naam ya username bataiye."
                    }
                )
            }
        }

        // 3b. Active-app "Open the comments" / "Open this profile" / "Pause this video" / "Resume this video"
        val asksComments = Regex("\\bcomments?\\b").containsMatchIn(clean) &&
            Regex("\\b(open|show|view|kholo|khol|dikhao|dekho)\\b|^comments?$").containsMatchIn(clean)
        if (asksComments && hasAnyContext && !context.lastAppName.isNullOrBlank()) {
            return if (inIg) {
                IntentAnalysis(
                    command = NexusCommand.InstagramControl(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = InstagramAction.OPEN_COMMENTS,
                        useCurrentContext = true
                    ),
                    confidence = 0.92f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            } else {
                IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.OPEN_COMMENTS,
                        targetApp = context.lastAppName
                    ),
                    confidence = 0.90f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
        }

        val asksThisProfile = Regex("\\b(?:open|view|show|go to)\\s+(?:this|the)\\s+(?:profile|channel)\\b").containsMatchIn(clean) ||
            clean in setOf("open profile", "open this profile", "open the profile", "ye profile kholo", "is profile ko kholo")
        if (asksThisProfile) {
            return when {
                inIg -> IntentAnalysis(
                    command = NexusCommand.InstagramControl(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = InstagramAction.OPEN_CREATOR_PROFILE,
                        useCurrentContext = true
                    ),
                    confidence = 0.91f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
                hasAnyContext && !context.lastAppName.isNullOrBlank() -> IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.OPEN_PROFILE,
                        targetApp = context.lastAppName
                    ),
                    confidence = 0.89f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
                else -> missingContext(
                    if (lang == DetectedLanguage.ENGLISH) {
                        "Open a Reel, post, or video first so I know which profile to open."
                    } else {
                        "Pehle koi Reel, post ya video kholen taaki main uski profile khol sakoon."
                    }
                )
            }
        }

        val asksPauseVideo = clean in setOf(
            "pause this video", "pause the video", "pause video", "stop this video",
            "is video ko roko", "video roko", "video pause karo", "pause this"
        )
        val asksResumeVideo = clean in setOf(
            "resume this video", "resume the video", "resume video", "play this video",
            "play the video", "unpause this video", "video chalao", "video resume karo", "resume this"
        )
        if (asksPauseVideo || asksResumeVideo) {
            return when {
                inIg -> IntentAnalysis(
                    command = NexusCommand.InstagramControl(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = if (asksPauseVideo) InstagramAction.PAUSE_REEL else InstagramAction.RESUME_REEL,
                        useCurrentContext = true
                    ),
                    confidence = 0.92f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
                hasAnyContext && !context.lastAppName.isNullOrBlank() -> IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = if (asksPauseVideo) ContextualActionType.PAUSE_MEDIA else ContextualActionType.RESUME_MEDIA,
                        targetApp = context.lastAppName
                    ),
                    confidence = 0.90f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
                else -> IntentAnalysis(
                    command = NexusCommand.MediaAction(raw, stripped, lang, wakeMatched, "PLAY_PAUSE"),
                    confidence = 0.86f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = false,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
        }

        // 4. "Find his latest post" / "Open her latest post" / "Uski latest post dikhao"
        val asksLatestPostFollowUp = Regex("\\b(latest|recent|last|newest|first)\\s+post\\b").containsMatchIn(clean) &&
            Regex("\\b(his|her|their|iski|uski|iska|uska|find|open|show|dikhao|kholo)\\b").containsMatchIn(clean)
        if (asksLatestPostFollowUp) {
            val targetPerson = context.selectedEntity?.takeIf {
                it.isNotBlank() && !it.equals("Reels", ignoreCase = true) && !it.equals("Instagram", ignoreCase = true)
            } ?: context.lastContactName?.takeIf { it.isNotBlank() }
            if (inIg || targetPerson != null) {
                return IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.OPEN_LATEST_POST,
                        targetApp = "Instagram",
                        targetEntity = targetPerson
                    ),
                    confidence = 0.90f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
            return missingContext(
                if (lang == DetectedLanguage.ENGLISH) {
                    "Whose latest post should I find?"
                } else {
                    "Kiski latest post dhoondhni hai?"
                }
            )
        }

        // 5. "Open the first result" / "Open first website" / "Find another website"
        val asksFirstResult = Regex("\\b(?:open|click|select|kholo|show)\\s+(?:the\\s+)?(?:first|1st|top)\\s+(?:result|link|website|site|page)\\b")
            .containsMatchIn(clean)
        if (asksFirstResult && !mentionsExplicitIg && context.lastInstagramContext != "SEARCH") {
            if (inBrowser) {
                return IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.OPEN_FIRST_RESULT,
                        targetApp = "Browser",
                        targetEntity = context.lastQuery ?: context.selectedEntity,
                        inputText = context.lastQuery
                    ),
                    confidence = 0.91f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
            return missingContext(
                if (lang == DetectedLanguage.ENGLISH) {
                    "No active search results found. What would you like me to search?"
                } else {
                    "Abhi koi search result active nahi hai. Kya search karoon?"
                }
            )
        }

        val asksAnotherWebsite = Regex("\\b(another|different|next|other|dusri|doosri|aur)\\s+(website|site|result|link|page)\\b")
            .containsMatchIn(clean)
        if (asksAnotherWebsite) {
            if (inBrowser) {
                return IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.FIND_ANOTHER_RESULT,
                        targetApp = "Browser",
                        targetEntity = context.lastQuery ?: context.selectedEntity,
                        inputText = context.lastQuery
                    ),
                    confidence = 0.90f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
            return missingContext(
                if (lang == DetectedLanguage.ENGLISH) {
                    "What topic are you searching for so I can find another website?"
                } else {
                    "Kis topic ke liye dusri website dhoondhni hai?"
                }
            )
        }

        // 6. "Turn it on" / "Turn it off" / "Isse on karo" / "Isse band karo"
        val isPronounToggle = Regex(
            "^(?:turn|switch|set|kar|karo)\\s+(?:it|this|that|isse|isko|ise)\\s+(on|off|chalu|band|enable|disable)(?:\\s+(?:karo|kar|do))?$|" +
                "^(?:it|this|that|isse|isko|ise)\\s+(?:ko\\s+)?(on|off|chalu|band)\\s+(?:karo|kar|kar do|kardo)$|" +
                "^(?:enable|disable)\\s+(?:it|this|that)$"
        ).find(clean)
        if (isPronounToggle != null) {
            val desired = if (Regex("\\b(off|band|disable)\\b").containsMatchIn(clean)) {
                DesiredToggleState.OFF
            } else {
                DesiredToggleState.ON
            }
            val settingContext = listOfNotNull(
                context.selectedEntity,
                context.currentScreenSection,
                context.lastIntent
            ).joinToString(" ").lowercase()

            val mappedTarget = when {
                settingContext.contains("bluetooth") -> SystemControlTarget.BLUETOOTH
                settingContext.contains("wi-fi") || settingContext.contains("wifi") -> SystemControlTarget.WIFI
                settingContext.contains("mobile data") || settingContext.contains("data") -> SystemControlTarget.MOBILE_DATA
                settingContext.contains("flashlight") || settingContext.contains("torch") -> SystemControlTarget.FLASHLIGHT
                else -> null
            }
            if (mappedTarget != null) {
                return IntentAnalysis(
                    command = NexusCommand.SystemControl(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        target = mappedTarget,
                        state = desired
                    ),
                    confidence = 0.92f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
            if (context.lastAppName.equals("Settings", ignoreCase = true) ||
                "TOGGLE" in context.availableUiActions
            ) {
                return IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.TOGGLE_CURRENT_SETTING,
                        targetApp = "Settings",
                        targetEntity = context.selectedEntity ?: context.currentScreenSection,
                        desiredState = desired
                    ),
                    confidence = 0.89f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
            return missingContext(
                if (lang == DetectedLanguage.ENGLISH) {
                    "Which setting should I turn ${if (desired == DesiredToggleState.ON) "on" else "off"}?"
                } else {
                    "Kaunsi setting ${if (desired == DesiredToggleState.ON) "on" else "off"} karni hai?"
                }
            )
        }

        // 7. Short Like follow-up ("Like this", "Like it", "Isko like kar do", "Isse like karo")
        val isShortLike = clean in setOf(
            "like this", "like it", "like this one", "like", "isko like kar do",
            "isko like karo", "isse like karo", "ispe like karo", "ye like karo", "like kar do"
        )
        if (isShortLike) {
            return when {
                inIg || context.lastInstagramContext in setOf("REEL", "POST") -> {
                    val act = if (context.lastInstagramContext == "POST") {
                        InstagramAction.LIKE_POST
                    } else {
                        InstagramAction.LIKE_REEL
                    }
                    IntentAnalysis(
                        command = NexusCommand.InstagramControl(
                            rawText = raw,
                            strippedText = stripped,
                            language = lang,
                            wakeWordMatched = wakeMatched,
                            action = act,
                            useCurrentContext = true
                        ),
                        confidence = 0.92f * asrConfidence,
                        requiresConfirmation = false,
                        shouldConsultAi = false,
                        isContextDependent = true,
                        ambiguityStatus = AmbiguityStatus.CLEAR,
                        riskLevel = CommandRiskLevel.LOW
                    )
                }
                inWa && (context.currentScreenSection?.contains("Status", ignoreCase = true) == true) -> {
                    IntentAnalysis(
                        command = NexusCommand.WhatsAppStatusControl(
                            rawText = raw,
                            strippedText = stripped,
                            language = lang,
                            wakeWordMatched = wakeMatched,
                            action = WhatsAppStatusAction.LIKE_STATUS,
                            contactQuery = context.lastContactName
                        ),
                        confidence = 0.91f * asrConfidence,
                        requiresConfirmation = false,
                        shouldConsultAi = false,
                        isContextDependent = true,
                        ambiguityStatus = AmbiguityStatus.CLEAR,
                        riskLevel = CommandRiskLevel.LOW
                    )
                }
                "LIKE" in context.availableUiActions -> {
                    IntentAnalysis(
                        command = NexusCommand.ContextualAction(
                            rawText = raw,
                            strippedText = stripped,
                            language = lang,
                            wakeWordMatched = wakeMatched,
                            action = ContextualActionType.LIKE_CURRENT,
                            targetApp = context.lastAppName
                        ),
                        confidence = 0.88f * asrConfidence,
                        requiresConfirmation = false,
                        shouldConsultAi = false,
                        isContextDependent = true,
                        ambiguityStatus = AmbiguityStatus.CLEAR,
                        riskLevel = CommandRiskLevel.LOW
                    )
                }
                else -> missingContext(
                    if (lang == DetectedLanguage.ENGLISH) {
                        "What post, reel, or status would you like me to like?"
                    } else {
                        "Kya like karna hai? Pehle Instagram Reel, Post ya WhatsApp Status kholen."
                    }
                )
            }
        }

        // 8. Short Next / Previous follow-up ("Next", "Next one", "Agla", "Previous", "Previous one", "Pichla")
        val isShortNext = clean in setOf("next", "next one", "agla", "agle", "scroll next", "scroll down")
        val isShortPrev = clean in setOf("previous", "prev", "previous one", "pichla", "pichhla", "pichle", "scroll up")
        if (isShortNext || isShortPrev) {
            return when {
                inIg || context.lastInstagramContext in setOf("REEL", "POST") -> {
                    val act = when {
                        isShortNext && context.lastInstagramContext == "POST" -> InstagramAction.NEXT_POST
                        isShortNext -> InstagramAction.NEXT_REEL
                        context.lastInstagramContext == "POST" -> InstagramAction.PREVIOUS_POST
                        else -> InstagramAction.PREVIOUS_REEL
                    }
                    IntentAnalysis(
                        command = NexusCommand.InstagramControl(
                            rawText = raw,
                            strippedText = stripped,
                            language = lang,
                            wakeWordMatched = wakeMatched,
                            action = act,
                            useCurrentContext = true
                        ),
                        confidence = 0.93f * asrConfidence,
                        requiresConfirmation = false,
                        shouldConsultAi = false,
                        isContextDependent = true,
                        ambiguityStatus = AmbiguityStatus.CLEAR,
                        riskLevel = CommandRiskLevel.LOW
                    )
                }
                inWa && (context.currentScreenSection?.contains("Status", ignoreCase = true) == true) -> {
                    IntentAnalysis(
                        command = NexusCommand.WhatsAppStatusControl(
                            rawText = raw,
                            strippedText = stripped,
                            language = lang,
                            wakeWordMatched = wakeMatched,
                            action = if (isShortNext) WhatsAppStatusAction.NEXT_STATUS else WhatsAppStatusAction.PREVIOUS_STATUS
                        ),
                        confidence = 0.92f * asrConfidence,
                        requiresConfirmation = false,
                        shouldConsultAi = false,
                        isContextDependent = true,
                        ambiguityStatus = AmbiguityStatus.CLEAR,
                        riskLevel = CommandRiskLevel.LOW
                    )
                }
                inBrowser && isShortNext -> {
                    IntentAnalysis(
                        command = NexusCommand.ContextualAction(
                            rawText = raw,
                            strippedText = stripped,
                            language = lang,
                            wakeWordMatched = wakeMatched,
                            action = ContextualActionType.FIND_ANOTHER_RESULT,
                            targetApp = "Browser",
                            targetEntity = context.lastQuery,
                            inputText = context.lastQuery
                        ),
                        confidence = 0.89f * asrConfidence,
                        requiresConfirmation = false,
                        shouldConsultAi = false,
                        isContextDependent = true,
                        ambiguityStatus = AmbiguityStatus.CLEAR,
                        riskLevel = CommandRiskLevel.LOW
                    )
                }
                hasAnyContext && ("SCROLL" in context.availableUiActions || !context.lastAppName.isNullOrBlank()) -> {
                    IntentAnalysis(
                        command = NexusCommand.ContextualAction(
                            rawText = raw,
                            strippedText = stripped,
                            language = lang,
                            wakeWordMatched = wakeMatched,
                            action = if (isShortNext) ContextualActionType.SCROLL_NEXT else ContextualActionType.SCROLL_PREVIOUS,
                            targetApp = context.lastAppName
                        ),
                        confidence = 0.87f * asrConfidence,
                        requiresConfirmation = false,
                        shouldConsultAi = false,
                        isContextDependent = true,
                        ambiguityStatus = AmbiguityStatus.CLEAR,
                        riskLevel = CommandRiskLevel.LOW
                    )
                }
                else -> missingContext(
                    if (lang == DetectedLanguage.ENGLISH) {
                        "Which list, reel, or status should I move to the ${if (isShortNext) "next" else "previous"} item?"
                    } else {
                        "Kis screen par ${if (isShortNext) "agla" else "pichla"} item kholna hai?"
                    }
                )
            }
        }

        // 9. Context-aware "Go back" / "Wapas" / "Wapas jao" / "Previous screen"
        //    Preserves SystemControl(NAV_BACK) when no active app context exists so backward-compatibility holds.
        val isBackPhrase = clean in setOf("go back", "back", "wapas", "wapas jao", "piche jao", "previous screen")
        if (isBackPhrase && hasAnyContext && !context.lastAppName.isNullOrBlank()) {
            return if (inIg) {
                IntentAnalysis(
                    command = NexusCommand.InstagramControl(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = InstagramAction.NAVIGATE_BACK,
                        useCurrentContext = true
                    ),
                    confidence = 0.92f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            } else {
                IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.NAVIGATE_BACK,
                        targetApp = context.lastAppName
                    ),
                    confidence = 0.91f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
        }

        // 10. Repeat / Continue / Same ("Again", "Do it again", "Same", "Continue", "Dobara", "Wahi karo")
        val isRepeat = clean in setOf("again", "do it again", "repeat", "same", "same again", "dobara", "dobara karo", "phir se", "wahi karo")
        val isContinue = clean in setOf("continue", "keep going", "aage badho", "continue karo")
        if (isRepeat || isContinue) {
            val prevCmd = context.lastCommandText?.takeIf { it.isNotBlank() }
            if (prevCmd != null) {
                return IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = if (isContinue) ContextualActionType.CONTINUE_TASK else ContextualActionType.REPEAT_LAST_TASK,
                        targetApp = context.lastAppName,
                        targetEntity = context.selectedEntity ?: context.lastContactName,
                        inputText = prevCmd
                    ),
                    confidence = 0.89f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
            return missingContext(
                if (lang == DetectedLanguage.ENGLISH) {
                    "There is no recent task to ${if (isContinue) "continue" else "repeat"}."
                } else {
                    "Abhi koi pichla task nahi hai jise dobara chalaya ja sake."
                }
            )
        }

        // 11. Unresolved vague demonstrative without actionable noun ("Open this", "Do that", "Open there")
        if (clean in setOf("open this", "open that", "do this", "do that", "open there", "go there", "ye kholo", "wo kholo", "wahan jao")) {
            if (inBrowser && clean in setOf("open this", "open that", "ye kholo", "wo kholo")) {
                return IntentAnalysis(
                    command = NexusCommand.ContextualAction(
                        rawText = raw,
                        strippedText = stripped,
                        language = lang,
                        wakeWordMatched = wakeMatched,
                        action = ContextualActionType.OPEN_FIRST_RESULT,
                        targetApp = "Browser",
                        targetEntity = context.lastQuery,
                        inputText = context.lastQuery
                    ),
                    confidence = 0.86f * asrConfidence,
                    requiresConfirmation = false,
                    shouldConsultAi = false,
                    isContextDependent = true,
                    ambiguityStatus = AmbiguityStatus.CLEAR,
                    riskLevel = CommandRiskLevel.LOW
                )
            }
            return missingContext(
                if (lang == DetectedLanguage.ENGLISH) {
                    "What exactly would you like me to open or do?"
                } else {
                    "Kripya bataiye kya kholna ya karna hai?"
                }
            )
        }

        // 11b. Screen-anchored "Read this" / "Summarize this" / "Ye padho" / "Is chat ka summary do"
        val asksReadOrSummarize = clean in setOf(
            "read this", "read screen", "summarize this", "summary", "whats on screen",
            "what is on screen", "ye padho", "ise padho", "screen padho",
            "is chat ka summary do", "summary batao", "screen summarize karo", "summarize karo"
        )
        if (asksReadOrSummarize) {
            return IntentAnalysis(
                command = NexusCommand.ContextualAction(
                    rawText = raw,
                    strippedText = stripped,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    action = ContextualActionType.READ_AND_SUMMARIZE_SCREEN,
                    targetApp = context.lastAppName
                ),
                confidence = 0.92f * asrConfidence,
                requiresConfirmation = false,
                shouldConsultAi = false,
                isContextDependent = true,
                ambiguityStatus = AmbiguityStatus.CLEAR,
                riskLevel = CommandRiskLevel.LOW
            )
        }

        // 11c. Screen-anchored "Share this" / "Save this" / "Thoda aur neeche" / "Thoda upar"
        val asksShareThis = clean in setOf("share this", "share it", "ise share karo", "isko share karo", "ye share karo")
        if (asksShareThis && hasAnyContext && !context.lastAppName.isNullOrBlank()) {
            return IntentAnalysis(
                command = NexusCommand.ContextualAction(
                    rawText = raw,
                    strippedText = stripped,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    action = ContextualActionType.OPEN_SHARE,
                    targetApp = context.lastAppName
                ),
                confidence = 0.90f * asrConfidence,
                requiresConfirmation = false,
                shouldConsultAi = false,
                isContextDependent = true,
                ambiguityStatus = AmbiguityStatus.CLEAR,
                riskLevel = CommandRiskLevel.LOW
            )
        }

        val asksSaveThis = clean in setOf("save this", "save it", "bookmark this", "isko save karo", "ise save karo", "ye save karo")
        if (asksSaveThis && hasAnyContext && !context.lastAppName.isNullOrBlank()) {
            return IntentAnalysis(
                command = NexusCommand.ContextualAction(
                    rawText = raw,
                    strippedText = stripped,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    action = ContextualActionType.SAVE_CURRENT,
                    targetApp = context.lastAppName
                ),
                confidence = 0.90f * asrConfidence,
                requiresConfirmation = false,
                shouldConsultAi = false,
                isContextDependent = true,
                ambiguityStatus = AmbiguityStatus.CLEAR,
                riskLevel = CommandRiskLevel.LOW
            )
        }

        val asksScrollMoreDown = clean in setOf(
            "scroll down more", "scroll more", "thoda aur neeche", "aur neeche", "aur neeche jao", "neeche jao", "neeche karo"
        )
        val asksScrollMoreUp = clean in setOf(
            "scroll up more", "thoda upar", "aur upar", "aur upar jao", "upar jao", "upar karo"
        )
        if ((asksScrollMoreDown || asksScrollMoreUp) && hasAnyContext && !context.lastAppName.isNullOrBlank()) {
            return IntentAnalysis(
                command = NexusCommand.ContextualAction(
                    rawText = raw,
                    strippedText = stripped,
                    language = lang,
                    wakeWordMatched = wakeMatched,
                    action = if (asksScrollMoreDown) ContextualActionType.SCROLL_NEXT else ContextualActionType.SCROLL_PREVIOUS,
                    targetApp = context.lastAppName
                ),
                confidence = 0.90f * asrConfidence,
                requiresConfirmation = false,
                shouldConsultAi = false,
                isContextDependent = true,
                ambiguityStatus = AmbiguityStatus.CLEAR,
                riskLevel = CommandRiskLevel.LOW
            )
        }

        return null
    }

    /**
     * Populates unified [StructuredCommandMetadata] on every returned [IntentAnalysis]
     * without altering any existing command types.
     */
    fun enrichStructuredMetadata(
        analysis: IntentAnalysis,
        context: ConversationContextSnapshot,
        asrConfidence: Float = 1.0f
    ): IntentAnalysis {
        val cmd = analysis.command
        val screenSummary = buildList {
            context.lastAppName?.takeIf { it.isNotBlank() }?.let { add(it) }
            context.currentScreenSection?.takeIf { it.isNotBlank() }?.let { add(it) }
        }.joinToString(" / ").ifBlank { null }

        val prevRef = context.lastCommandText ?: context.activeTask

        val (intentName, targetApp, actionName, targetEntity, inputText, permissions, params, risk) =
            extractCommandParts(cmd, analysis.riskLevel)

        val ambiguity = when {
            analysis.ambiguityStatus != AmbiguityStatus.CLEAR -> analysis.ambiguityStatus
            cmd is NexusCommand.ClarificationNeeded -> {
                if (ambiguousReferenceCueRegex.containsMatchIn(cmd.strippedText)) {
                    AmbiguityStatus.MISSING_REFERENCE
                } else {
                    AmbiguityStatus.AMBIGUOUS_TARGET
                }
            }
            asrConfidence < 0.55f -> AmbiguityStatus.LOW_ASR_CONFIDENCE
            else -> AmbiguityStatus.CLEAR
        }

        val metadata = StructuredCommandMetadata(
            intent = intentName,
            targetApp = targetApp,
            action = actionName,
            targetEntity = targetEntity,
            inputText = inputText,
            screenContext = screenSummary,
            previousTaskRef = prevRef,
            requiredPermissions = permissions,
            confidenceScore = analysis.confidence.coerceIn(0f, 1f),
            ambiguityStatus = ambiguity,
            riskLevel = risk,
            executionParams = params,
            resolvedFromContext = analysis.isContextDependent
        )

        return analysis.copy(
            ambiguityStatus = ambiguity,
            riskLevel = risk,
            structured = metadata
        )
    }

    private data class CommandParts(
        val intent: String,
        val targetApp: String?,
        val action: String,
        val targetEntity: String?,
        val inputText: String?,
        val permissions: List<String>,
        val params: Map<String, String>,
        val risk: CommandRiskLevel
    )

    private fun extractCommandParts(
        cmd: NexusCommand,
        baseRisk: CommandRiskLevel
    ): CommandParts = when (cmd) {
        is NexusCommand.CallContact -> CommandParts(
            intent = "CALL_CONTACT",
            targetApp = "Phone",
            action = "DIAL_OR_CALL",
            targetEntity = cmd.contactQuery,
            inputText = null,
            permissions = listOf("CALL_PHONE", "READ_CONTACTS"),
            params = mapOf("contact" to cmd.contactQuery),
            risk = CommandRiskLevel.MEDIUM
        )
        is NexusCommand.WhatsAppMessage -> CommandParts(
            intent = "SEND_MESSAGE",
            targetApp = cmd.platform.replaceFirstChar { it.uppercase() },
            action = "SEND_${cmd.platform.uppercase()}_MESSAGE",
            targetEntity = cmd.recipientQuery,
            inputText = cmd.messageBody,
            permissions = listOf("READ_CONTACTS"),
            params = mapOf("platform" to cmd.platform, "style" to cmd.targetStyle.name),
            risk = CommandRiskLevel.MEDIUM
        )
        is NexusCommand.MessageDraftNeeded -> CommandParts(
            intent = "DRAFT_MESSAGE",
            targetApp = cmd.platform.replaceFirstChar { it.uppercase() },
            action = "REQUEST_MESSAGE_BODY",
            targetEntity = cmd.recipientQuery,
            inputText = null,
            permissions = listOf("READ_CONTACTS"),
            params = mapOf("platform" to cmd.platform),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.MessageFollowUp -> CommandParts(
            intent = "MESSAGE_FOLLOW_UP",
            targetApp = "Messaging",
            action = cmd.action.name,
            targetEntity = null,
            inputText = null,
            permissions = emptyList(),
            params = mapOf("followUp" to cmd.action.name),
            risk = if (cmd.action.name == "SEND_IT") CommandRiskLevel.MEDIUM else CommandRiskLevel.LOW
        )
        is NexusCommand.WhatsAppStatusControl -> CommandParts(
            intent = "WHATSAPP_STATUS",
            targetApp = "WhatsApp",
            action = cmd.action.name,
            targetEntity = cmd.contactQuery,
            inputText = cmd.emoji,
            permissions = listOf("READ_CONTACTS"),
            params = buildMap {
                cmd.emoji?.let { put("emoji", it) }
            },
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.WhatsAppMediaCommand -> CommandParts(
            intent = "WHATSAPP_MEDIA",
            targetApp = "WhatsApp",
            action = cmd.action.name,
            targetEntity = cmd.contactQuery,
            inputText = cmd.dateHint,
            permissions = emptyList(),
            params = buildMap {
                put("mediaType", cmd.mediaType.name)
                cmd.dateHint?.let { put("dateHint", it) }
            },
            risk = if (cmd.action.name == "SHARE_VIA_WHATSAPP") CommandRiskLevel.MEDIUM else CommandRiskLevel.LOW
        )
        is NexusCommand.InstagramControl -> {
            val usesA11y = cmd.action !in setOf(
                com.example.instagram.InstagramAction.OPEN_HOME,
                com.example.instagram.InstagramAction.OPEN_EXPLORE,
                com.example.instagram.InstagramAction.OPEN_PROFILE_BY_USERNAME,
                com.example.instagram.InstagramAction.OPEN_OWN_PROFILE
            )
            CommandParts(
                intent = "INSTAGRAM_CONTROL",
                targetApp = "Instagram",
                action = cmd.action.name,
                targetEntity = cmd.targetQuery,
                inputText = null,
                permissions = if (usesA11y) listOf("ACCESSIBILITY_SERVICE") else emptyList(),
                params = mapOf("accessibility" to usesA11y.toString()),
                risk = if (cmd.action.isSensitive) CommandRiskLevel.MEDIUM else CommandRiskLevel.LOW
            )
        }
        is NexusCommand.ContextualAction -> CommandParts(
            intent = "CONTEXTUAL_ACTION",
            targetApp = cmd.targetApp,
            action = cmd.action.name,
            targetEntity = cmd.targetEntity,
            inputText = cmd.inputText,
            permissions = if (cmd.action in setOf(
                    ContextualActionType.OPEN_FIRST_RESULT,
                    ContextualActionType.FIND_ANOTHER_RESULT,
                    ContextualActionType.OPEN_LATEST_POST,
                    ContextualActionType.LIKE_CURRENT,
                    ContextualActionType.SCROLL_NEXT,
                    ContextualActionType.SCROLL_PREVIOUS,
                    ContextualActionType.OPEN_COMMENTS,
                    ContextualActionType.OPEN_PROFILE,
                    ContextualActionType.OPEN_SHARE,
                    ContextualActionType.SAVE_CURRENT,
                    ContextualActionType.PAUSE_MEDIA,
                    ContextualActionType.RESUME_MEDIA,
                    ContextualActionType.CLICK_BY_LABEL,
                    ContextualActionType.READ_AND_SUMMARIZE_SCREEN,
                    ContextualActionType.PLAY_MUSIC_SEARCH,
                    ContextualActionType.TOGGLE_CURRENT_SETTING
                )
            ) listOf("ACCESSIBILITY_SERVICE") else emptyList(),
            params = buildMap {
                cmd.desiredState?.let { put("desiredState", it.name) }
            },
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.GoogleSearch -> CommandParts(
            intent = "WEB_SEARCH",
            targetApp = "Browser",
            action = "GOOGLE_SEARCH",
            targetEntity = cmd.query,
            inputText = cmd.query,
            permissions = listOf("INTERNET"),
            params = mapOf("query" to cmd.query),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.YouTubeSearch -> CommandParts(
            intent = "YOUTUBE_SEARCH",
            targetApp = "YouTube",
            action = "SEARCH_OR_PLAY",
            targetEntity = cmd.query,
            inputText = cmd.query,
            permissions = listOf("INTERNET"),
            params = mapOf("query" to cmd.query),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.SnapchatSelfieFilter -> CommandParts(
            intent = "SNAPCHAT_FILTER",
            targetApp = "Snapchat",
            action = "SELFIE_FILTER",
            targetEntity = cmd.filterStyle,
            inputText = null,
            permissions = emptyList(),
            params = mapOf("filterStyle" to cmd.filterStyle),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.SystemControl -> CommandParts(
            intent = "SYSTEM_CONTROL",
            targetApp = "Settings",
            action = cmd.target.name,
            targetEntity = cmd.target.displayName,
            inputText = cmd.state.name,
            permissions = emptyList(),
            params = mapOf("target" to cmd.target.name, "state" to cmd.state.name),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.OpenApp -> CommandParts(
            intent = "OPEN_APP",
            targetApp = cmd.appQuery.replaceFirstChar { it.uppercase() },
            action = "LAUNCH_APP",
            targetEntity = cmd.appQuery,
            inputText = null,
            permissions = emptyList(),
            params = mapOf("app" to cmd.appQuery),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.AgentWake -> CommandParts(
            intent = "WAKE",
            targetApp = "Nexus",
            action = "WAKE_AGENT",
            targetEntity = cmd.agentName,
            inputText = null,
            permissions = emptyList(),
            params = emptyMap(),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.SetAlarmOrTimer -> CommandParts(
            intent = if (cmd.isTimer) "SET_TIMER" else "SET_ALARM",
            targetApp = "Clock",
            action = if (cmd.isTimer) "CREATE_TIMER" else "CREATE_ALARM",
            targetEntity = cmd.label,
            inputText = null,
            permissions = emptyList(),
            params = buildMap {
                cmd.hour?.let { put("hour", it.toString()) }
                cmd.minute?.let { put("minute", it.toString()) }
                cmd.durationSeconds?.let { put("durationSeconds", it.toString()) }
            },
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.NavigateMaps -> CommandParts(
            intent = "NAVIGATION",
            targetApp = "Maps",
            action = "NAVIGATE_TO",
            targetEntity = cmd.destination,
            inputText = null,
            permissions = emptyList(),
            params = mapOf("destination" to cmd.destination),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.OpenCamera -> CommandParts(
            intent = "CAMERA",
            targetApp = "Camera",
            action = if (cmd.frontFacing) "SELFIE_CAMERA" else "OPEN_CAMERA",
            targetEntity = null,
            inputText = null,
            permissions = listOf("CAMERA"),
            params = mapOf("frontFacing" to cmd.frontFacing.toString()),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.MediaAction -> CommandParts(
            intent = "MEDIA_CONTROL",
            targetApp = "Media",
            action = cmd.action,
            targetEntity = null,
            inputText = null,
            permissions = emptyList(),
            params = emptyMap(),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.ConfirmAction -> CommandParts(
            intent = "CONFIRM_ACTION",
            targetApp = "Nexus",
            action = "CONFIRM",
            targetEntity = null,
            inputText = null,
            permissions = emptyList(),
            params = emptyMap(),
            risk = CommandRiskLevel.MEDIUM
        )
        is NexusCommand.CancelAction -> CommandParts(
            intent = "CANCEL_ACTION",
            targetApp = "Nexus",
            action = "CANCEL",
            targetEntity = null,
            inputText = null,
            permissions = emptyList(),
            params = emptyMap(),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.ClarificationNeeded -> CommandParts(
            intent = "CLARIFICATION_NEEDED",
            targetApp = null,
            action = "ASK_USER",
            targetEntity = null,
            inputText = cmd.prompt,
            permissions = emptyList(),
            params = emptyMap(),
            risk = baseRisk
        )
        is NexusCommand.ConversationalReply -> CommandParts(
            intent = "CONVERSATIONAL_REPLY",
            targetApp = "Nexus",
            action = "RESPOND",
            targetEntity = null,
            inputText = cmd.message,
            permissions = emptyList(),
            params = emptyMap(),
            risk = CommandRiskLevel.LOW
        )
        is NexusCommand.SensitiveActionRequest -> CommandParts(
            intent = "SENSITIVE_ACTION",
            targetApp = "Security",
            action = cmd.actionType,
            targetEntity = null,
            inputText = cmd.summary,
            permissions = listOf("BIOMETRIC_OR_PIN"),
            params = emptyMap(),
            risk = CommandRiskLevel.HIGH
        )
        is NexusCommand.LegalBlocked -> CommandParts(
            intent = "BLOCKED_SAFETY",
            targetApp = "Security",
            action = "BLOCK_REQUEST",
            targetEntity = null,
            inputText = cmd.reason,
            permissions = emptyList(),
            params = emptyMap(),
            risk = CommandRiskLevel.HIGH
        )
        is NexusCommand.Unknown -> CommandParts(
            intent = "UNKNOWN",
            targetApp = null,
            action = "UNRECOGNIZED",
            targetEntity = null,
            inputText = cmd.strippedText,
            permissions = emptyList(),
            params = emptyMap(),
            risk = CommandRiskLevel.LOW
        )
    }

    private fun extractChatOpenTarget(clean: String): String? {
        val personChars = "[\\p{L}\\p{M}0-9_.@ -]+?"
        val patterns = listOf(
            // "Open Papa's chat", "Now open Mom's chat", "Open Rahul chat on WhatsApp"
            Regex("^(?:open|show|view|go to)\\s+(?:the\\s+)?(?:whatsapp\\s+|telegram\\s+)?($personChars)(?:'s|s')?\\s+(?:chat|conversation|dm)(?:\\s+(?:on|in)\\s+(?:whatsapp|telegram))?$"),
            // "Open chat with Papa", "Open chat of Mom"
            Regex("^(?:open|show|view)\\s+(?:whatsapp\\s+|telegram\\s+)?(?:chat|conversation|dm)\\s+(?:with|of|for)\\s+($personChars)(?:\\s+(?:on|in)\\s+(?:whatsapp|telegram))?$"),
            // "Papa ki chat kholo", "WhatsApp par Papa ki chat kholo"
            Regex("^(?:(?:whatsapp|wa|telegram|tg)\\s+(?:par|pe|on)\\s+)?($personChars)\\s+(?:ki|ka|ke)\\s+(?:whatsapp\\s+)?(?:chat|conversation)\\s+(?:kholo|khol|dikhao|open)(?:\\s+karo)?$")
        )
        val stopTokens = setOf("the", "my", "mera", "meri", "this", "that", "chat", "open", "whatsapp", "telegram")
        for (regex in patterns) {
            regex.find(clean)?.let { match ->
                val candidate = match.groupValues[1]
                    .replace(Regex("'s\\b"), "")
                    .split(Regex("\\s+"))
                    .filter { it.isNotBlank() && it !in stopTokens }
                    .joinToString(" ")
                    .trim()
                if (candidate.isNotBlank()) return candidate
            }
        }
        return null
    }

    private fun extractPronounMessageBody(raw: String, clean: String): String {
        val rawDelim = Regex("(?i)^.+?(?:\\b(?:him|her|them|unhe|use|usko)\\b\\s+(?:that|saying|ki)\\s+|\\b(?:saying|that|ki)\\b\\s+)(.+)$")
            .find(raw.trim())
            ?.groupValues?.getOrNull(1)?.trim()
        if (!rawDelim.isNullOrBlank()) return rawDelim

        return clean
            .replace(
                Regex("^(?:send|text|message|whatsapp|telegram|sms|dm|tell|bol do|bol|bata do|bhejo|bhej do|likho)\\s+"),
                ""
            )
            .replace(Regex("^(?:to\\s+)?(?:him|her|them|unhe|use|usko)\\s+"), "")
            .replace(Regex("^(?:on\\s+(?:whatsapp|telegram|sms)\\s+|whatsapp\\s+pe\\s+|pe\\s+|par\\s+)?(?:saying|that|ki)\\s+"), "")
            .replace(Regex("\\s+(?:bhejo|bhej do|karo)$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun hasReliableContext(context: ConversationContextSnapshot): Boolean {
        return !context.lastAppName.isNullOrBlank() ||
            !context.lastContactName.isNullOrBlank() ||
            !context.lastInstagramContext.isNullOrBlank() ||
            !context.lastQuery.isNullOrBlank() ||
            !context.currentScreenSection.isNullOrBlank() ||
            !context.selectedEntity.isNullOrBlank() ||
            !context.lastCommandText.isNullOrBlank() ||
            context.availableUiActions.isNotEmpty()
    }
}
