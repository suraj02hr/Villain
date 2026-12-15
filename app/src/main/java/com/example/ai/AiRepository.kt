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
    val lastQuery: String? = null,
    val lastReply: String? = null
)

data class AiIntentInterpretation(
    val intent: String,
    val target: String?,
    val messageBody: String?,
    val platform: String?,
    val confidence: Double,
    val spokenReply: String,
    val needsConfirmation: Boolean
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
                description = "Contact name, app name, search query, destination, or alarm/timer spec",
                nullable = true
            ),
            "messageBody" to Schema.string(
                description = "Text message body or structured alarm metadata (e.g., 06:30 or 300s)",
                nullable = true
            ),
            "platform" to Schema.string(
                description = "whatsapp, instagram, snapchat, telegram, messenger, sms, flashlight, wifi, mobile_data, bluetooth, volume_up, volume_down, mute, unmute, timer, alarm, selfie, photo, play_pause, next, previous",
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
            )
        ),
        optionalProperties = listOf("target", "messageBody", "platform")
    )

    private val systemPrompt = content {
        text(
            "You are Nexus, an ultra-fast bilingual (Hindi, Hinglish, and Indian English) Android device assistant. " +
                "Interpret the user's voice command accurately into a single structured intent JSON. " +
                "Resolve pronouns like 'him', 'her', 'unhe', 'unka', or 'it' using conversation context when clear. " +
                "If speech is ambiguous or missing critical parameters (like who to call or message), set intent='CLARIFY' and ask briefly in spokenReply. " +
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
            if (!contextSnapshot.lastContactName.isNullOrBlank()) {
                append("Recent contact: ").append(contextSnapshot.lastContactName).append("\n")
            }
            if (!contextSnapshot.lastAppName.isNullOrBlank()) {
                append("Recent app: ").append(contextSnapshot.lastAppName).append("\n")
            }
            if (!contextSnapshot.lastQuery.isNullOrBlank()) {
                append("Recent search/topic: ").append(contextSnapshot.lastQuery).append("\n")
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
                needsConfirmation = obj.optBoolean("needsConfirmation", false)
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
