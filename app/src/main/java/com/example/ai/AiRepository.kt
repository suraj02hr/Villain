package com.example.ai

import android.util.Log
import com.example.messaging.MessageOutputStyle
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val AI_TAG = "NexusAiRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

data class ConversationContextSnapshot(
    val lastContactName: String? = null,
    val lastAppName: String? = null,
    val lastInstagramContext: String? = null,
    val lastQuery: String? = null,
    val lastReply: String? = null,
    val currentScreenSection: String? = null,
    val selectedEntity: String? = null,
    val activeTask: String? = null,
    val lastIntent: String? = null,
    val lastCommandText: String? = null,
    val lastActionType: String? = null,
    val availableUiActions: Set<String> = emptySet(),
    val lastUpdatedTimestampMs: Long = 0L,
    val voiceLockSessionId: String? = null
)

data class AiIntentInterpretation(
    val intent: String,
    val target: String?,
    val messageBody: String?,
    val platform: String?,
    val confidence: Double,
    val spokenReply: String,
    val needsConfirmation: Boolean,
    val action: String? = null,
    val resolvedFromContext: Boolean = false
)

sealed interface AiInterpretationOutcome {
    data class Success(val interpretation: AiIntentInterpretation, val latencyMs: Long) : AiInterpretationOutcome
    data class Error(val message: String, val isAppCheckOrAuthError: Boolean = false) : AiInterpretationOutcome
}

sealed interface AiMessageConversionOutcome {
    data class Success(val convertedMessage: String, val latencyMs: Long) : AiMessageConversionOutcome
    data class Error(val message: String, val isAppCheckOrAuthError: Boolean = false) : AiMessageConversionOutcome
}

interface AiRepository {
    suspend fun interpretComplexCommand(
        utterance: String,
        alternatives: List<String>,
        contextSnapshot: ConversationContextSnapshot,
        sampleAppNames: List<String>,
        sampleContactNames: List<String>
    ): AiInterpretationOutcome

    suspend fun convertSocialMessage(
        rawMessage: String,
        targetStyle: MessageOutputStyle,
        platformName: String,
        recipientName: String,
        makeShorter: Boolean = false
    ): AiMessageConversionOutcome

    suspend fun summarizeScreenContent(
        appName: String,
        visibleLines: List<String>,
        languageLabel: String
    ): AiMessageConversionOutcome
}

/**
 * Production Gemini NLU bridge powered by Firebase AI Logic.
 * Uses gemini-4-hydrogen (ThinkingLevel.LOW) with split-timeout failover to
 * gemini-3.5-flash-lite (ThinkingLevel.MINIMAL) and strict structured JSON Schema output.
 */
class FirebaseAiIntentRepository : AiRepository {

    private val intentSchema = Schema.obj(
        properties = mapOf(
            "intent" to Schema.enumeration(
                values = listOf(
                    "CALL_CONTACT",
                    "SEND_MESSAGE",
                    "WHATSAPP_STATUS",
                    "WHATSAPP_MEDIA",
                    "INSTAGRAM_CONTROL",
                    "CONTEXTUAL_ACTION",
                    "GOOGLE_SEARCH",
                    "YOUTUBE_SEARCH",
                    "OPEN_APP",
                    "SYSTEM_CONTROL",
                    "SET_ALARM_TIMER",
                    "NAVIGATE_MAPS",
                    "OPEN_CAMERA",
                    "MEDIA_ACTION",
                    "CONVERSATIONAL_REPLY",
                    "CLARIFY",
                    "BLOCKED"
                ),
                description = "Resolved assistant action intent"
            ),
            "target" to Schema.string(
                description = "Contact name, app name, search query, destination, date hint, or alarm/timer spec",
                nullable = true
            ),
            "messageBody" to Schema.string(
                description = "Text message body, emoji reaction, date hint, or structured alarm metadata",
                nullable = true
            ),
            "platform" to Schema.string(
                description = "whatsapp, instagram, snapchat, telegram, messenger, sms, status_open, status_contact, status_like, status_react, status_next, status_previous, media_find_photo, media_find_video, media_save_gallery, media_open_gallery, media_chat, media_share_whatsapp, flashlight, wifi, mobile_data, bluetooth, brightness_up, brightness_down, volume_up, volume_down, mute, unmute, timer, alarm, selfie, photo, play_pause, next, previous, OR ContextualActionType (OPEN_CHAT, OPEN_FIRST_RESULT, FIND_ANOTHER_RESULT, OPEN_LATEST_POST, LIKE_CURRENT, SCROLL_NEXT, SCROLL_PREVIOUS, TOGGLE_CURRENT_SETTING, NAVIGATE_BACK, REPEAT_LAST_TASK)",
                nullable = true
            ),
            "confidence" to Schema.double(
                description = "Confidence between 0.0 and 1.0"
            ),
            "spokenReply" to Schema.string(
                description = "Concise 1-sentence natural reply in the user's language (Hindi, Hinglish, or English)"
            ),
            "needsConfirmation" to Schema.boolean(
                description = "True when executing sensitive external communication or ambiguous action"
            ),
            "resolvedFromContext" to Schema.boolean(
                description = "True if pronouns or missing nouns were resolved from conversation or screen context"
            )
        ),
        optionalProperties = listOf("target", "messageBody", "platform", "resolvedFromContext")
    )

    private val systemPrompt = content {
        text(
            "You are Nexus, an ultra-fast bilingual (Hindi, Hinglish, and Indian English) context-aware Android assistant. " +
                "Interpret the user's voice command accurately into a single structured intent JSON. " +
                "Resolve references like 'this', 'that', 'it', 'him', 'her', 'next', 'previous', 'again', 'go back', 'unhe', 'isko', 'iski' ONLY when the provided context matches reliably; otherwise set intent='CLARIFY' and ask briefly. " +
                "For multi-step follow-ups on screen (open chat, open first result, find another website, find latest post, like this, toggle current setting, repeat last task), use intent='CONTEXTUAL_ACTION' with platform set to the ContextualActionType name and target set to the resolved entity if needed. " +
                "For WhatsApp Status requests, use intent='WHATSAPP_STATUS' with platform in {status_open, status_contact, status_like, status_react, status_next, status_previous}, target=contact name if any, messageBody=emoji if reacting. " +
                "For WhatsApp Photo/Video requests, use intent='WHATSAPP_MEDIA' with platform in {media_find_photo, media_find_video, media_save_gallery, media_open_gallery, media_chat, media_share_whatsapp}, target=contact name if any, messageBody=date hint if any. " +
                "For Instagram control requests (Reels, Posts, Explore/Search, Open DM Chat, Saved Reels/Posts, Archive, Follow/Unfollow), use intent='INSTAGRAM_CONTROL' with platform=action enum name and target=username/nickname/search query if any. " +
                "Keep spokenReply under 20 words, matching the user's language (Hindi/Devanagari for Hindi, natural English for English). " +
                "Never approve illegal or harmful actions (use intent='BLOCKED')."
        )
    }

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = intentSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private val messageSchema = Schema.obj(
        properties = mapOf(
            "convertedMessage" to Schema.string(
                description = "Natural conversational ordinary text message ready to send"
            )
        )
    )

    private val messageSystemPrompt = content {
        text(
            "You convert ordinary personal text messages for Indian social chat apps (WhatsApp, Instagram DM, Snapchat, Telegram, Messenger) ONLY into the requested output style. " +
                "Rules: " +
                "1) HINGLISH: natural everyday Indian chat typing in Roman/English letters (e.g., 'Main ghar aa raha hoon.', 'Tu kahan hai?'). " +
                "2) ENGLISH: natural, warm, everyday conversational English (never stiff or textbook). " +
                "3) HINDI: natural everyday Hindi in Devanagari script. " +
                "4) Strictly preserve EVERY detail: names, dates, numbers, times, locations, and exact meaning. Never omit, add, or invent words. " +
                "5) Output ONLY the single ready-to-send message string in JSON."
        )
    }

    private fun buildMessageConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = messageSchema
        maxOutputTokens = 2048
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryMessageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildMessageConfig(ThinkingLevel.LOW),
            systemInstruction = messageSystemPrompt
        )
    }

    private val fallbackMessageModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildMessageConfig(ThinkingLevel.MINIMAL),
            systemInstruction = messageSystemPrompt
        )
    }

    override suspend fun interpretComplexCommand(
        utterance: String,
        alternatives: List<String>,
        contextSnapshot: ConversationContextSnapshot,
        sampleAppNames: List<String>,
        sampleContactNames: List<String>
    ): AiInterpretationOutcome {
        val started = System.currentTimeMillis()
        val prompt = buildString {
            append("User utterance: \"").append(utterance).append("\"\n")
            if (alternatives.size > 1) {
                append("ASR alternatives: ").append(alternatives.take(3).joinToString(" | ")).append("\n")
            }
            if (!contextSnapshot.lastAppName.isNullOrBlank()) {
                append("Current app: ").append(contextSnapshot.lastAppName).append("\n")
            }
            if (!contextSnapshot.currentScreenSection.isNullOrBlank()) {
                append("Current section: ").append(contextSnapshot.currentScreenSection).append("\n")
            }
            if (!contextSnapshot.selectedEntity.isNullOrBlank()) {
                append("Selected entity: ").append(contextSnapshot.selectedEntity).append("\n")
            }
            if (!contextSnapshot.activeTask.isNullOrBlank()) {
                append("Active task: ").append(contextSnapshot.activeTask).append("\n")
            }
            if (!contextSnapshot.lastContactName.isNullOrBlank()) {
                append("Recent contact: ").append(contextSnapshot.lastContactName).append("\n")
            }
            if (!contextSnapshot.lastQuery.isNullOrBlank()) {
                append("Recent search/topic: ").append(contextSnapshot.lastQuery).append("\n")
            }
            if (contextSnapshot.availableUiActions.isNotEmpty()) {
                append("Available screen actions: ").append(contextSnapshot.availableUiActions.joinToString(", ")).append("\n")
            }
            if (sampleContactNames.isNotEmpty()) {
                append("Known contacts: ").append(sampleContactNames.take(16).joinToString(", ")).append("\n")
            }
            if (sampleAppNames.isNotEmpty()) {
                append("Installed apps: ").append(sampleAppNames.take(20).joinToString(", ")).append("\n")
            }
        }

        return try {
            val rawJson = runWithFallback { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }

            if (rawJson.isBlank()) {
                return AiInterpretationOutcome.Error("AI returned an empty response.")
            }

            val obj = JSONObject(rawJson)
            val parsed = AiIntentInterpretation(
                intent = obj.optString("intent", "CLARIFY"),
                target = obj.optString("target").takeIf { it.isNotBlank() && it != "null" },
                messageBody = obj.optString("messageBody").takeIf { it.isNotBlank() && it != "null" },
                platform = obj.optString("platform").takeIf { it.isNotBlank() && it != "null" },
                confidence = obj.optDouble("confidence", 0.75).coerceIn(0.0, 1.0),
                spokenReply = obj.optString("spokenReply", "Done."),
                needsConfirmation = obj.optBoolean("needsConfirmation", false),
                resolvedFromContext = obj.optBoolean("resolvedFromContext", false)
            )
            AiInterpretationOutcome.Success(parsed, System.currentTimeMillis() - started)
        } catch (e: TimeoutCancellationException) {
            Log.e(AI_TAG, "Gemini intent resolution timed out after fallback", e)
            AiInterpretationOutcome.Error("AI interpretation timed out. Using fast local fallback.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(AI_TAG, "Firebase AI logic error", e)
            val msg = e.localizedMessage ?: "AI service unavailable."
            val isAuthIssue = msg.contains("403") || msg.contains("App Check", ignoreCase = true)
            AiInterpretationOutcome.Error(msg, isAppCheckOrAuthError = isAuthIssue)
        }
    }

    override suspend fun convertSocialMessage(
        rawMessage: String,
        targetStyle: MessageOutputStyle,
        platformName: String,
        recipientName: String,
        makeShorter: Boolean
    ): AiMessageConversionOutcome {
        val started = System.currentTimeMillis()
        val prompt = buildString {
            append("Platform: ").append(platformName).append("\n")
            append("Recipient: ").append(recipientName).append("\n")
            append("Requested output style: ").append(targetStyle.name).append("\n")
            if (makeShorter) {
                append("Instruction: Make the message concise and shorter while keeping every key detail.\n")
            }
            append("Source message: \"").append(rawMessage).append("\"\n")
        }

        return try {
            val rawJson = runWithFallback(primaryMessageModel, fallbackMessageModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        buffer.append(delta)
                    }
                }
                buffer.toString()
            }
            if (rawJson.isBlank()) {
                return AiMessageConversionOutcome.Error("AI returned an empty message conversion.")
            }
            val obj = JSONObject(rawJson)
            val text = obj.optString("convertedMessage").trim()
            if (text.isEmpty()) {
                AiMessageConversionOutcome.Error("Converted message was empty.")
            } else {
                AiMessageConversionOutcome.Success(text, System.currentTimeMillis() - started)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(AI_TAG, "Message conversion timed out after fallback")
            AiMessageConversionOutcome.Error("Message conversion timed out.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(AI_TAG, "Firebase AI message conversion failed", e)
            val msg = e.localizedMessage ?: "AI conversion unavailable."
            val isAuthIssue = msg.contains("403") || msg.contains("App Check", ignoreCase = true)
            AiMessageConversionOutcome.Error(msg, isAppCheckOrAuthError = isAuthIssue)
        }
    }

    override suspend fun summarizeScreenContent(
        appName: String,
        visibleLines: List<String>,
        languageLabel: String
    ): AiMessageConversionOutcome {
        val started = System.currentTimeMillis()
        val prompt = buildString {
            append("Summarize the following sanitized visible text from ").append(appName)
                .append(" in 1-2 short natural sentences (under 35 words) in ").append(languageLabel)
                .append(". Return ONLY JSON matching the schema with field 'convertedMessage'. ")
                .append("Ignore UI noise and never invent facts.\n\n")
            visibleLines.take(20).forEach { line ->
                append("- ").append(line).append("\n")
            }
        }
        return try {
            val rawJson = runWithFallback(primaryMessageModel, fallbackMessageModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    chunk.text?.takeIf { it.isNotEmpty() }?.let { buffer.append(it) }
                }
                buffer.toString()
            }
            if (rawJson.isBlank()) {
                return AiMessageConversionOutcome.Error("AI returned an empty summary.")
            }
            val text = JSONObject(rawJson).optString("convertedMessage").trim()
            if (text.isEmpty()) {
                AiMessageConversionOutcome.Error("Empty summary.")
            } else {
                AiMessageConversionOutcome.Success(text, System.currentTimeMillis() - started)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(AI_TAG, "Screen summary AI fallback failed", e)
            AiMessageConversionOutcome.Error(e.localizedMessage ?: "Summary unavailable.")
        }
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T = runWithFallback(primaryModel, fallbackModel, block)

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(AI_TAG, "Primary model timed out; failing over to gemini-3.5-flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(AI_TAG, "Primary model hit transient error; failing over to gemini-3.5-flash-lite", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }
}
