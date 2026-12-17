package com.example.voice

import com.example.ai.ConversationContextSnapshot
import com.example.context.AmbiguityStatus
import com.example.context.StructuredCommandMetadata
import com.example.messaging.LocalMessageStyleConverter
import com.example.messaging.MessageOutputStyle
import com.example.messaging.SocialPlatform

/**
 * Conversion rule selected by the offline parser based on explicit user instructions.
 */
enum class OfflineConversionRule {
    PRESERVE_VERBATIM,
    CONVERT_TO_ENGLISH,
    CONVERT_TO_HINGLISH,
    CONVERT_TO_HINDI
}

/**
 * Unified offline-first parse output exposing normalized app target, recipient,
 * language conversion rule, structured command metadata, and deterministic offline message body.
 */
data class OfflineParsedCommand(
    val command: NexusCommand,
    val detectedLanguage: DetectedLanguage,
    val appTarget: SocialPlatform?,
    val appTargetName: String?,
    val recipient: String?,
    val rawMessageBody: String?,
    val resolvedMessageBody: String?,
    val targetStyle: MessageOutputStyle,
    val conversionRule: OfflineConversionRule,
    val explicitStyleRequested: Boolean,
    val confidence: Float,
    val needsBodyDictation: Boolean = false,
    val ambiguityStatus: AmbiguityStatus = AmbiguityStatus.CLEAR,
    val structured: StructuredCommandMetadata? = null
)

/**
 * Self-contained offline-first Kotlin voice command parser module.
 * Combines multilingual NLU (`NexusIntentParser`), context resolution (`ContextResolver`),
 * platform resolution (`SocialPlatform`), and deterministic message conversion (`LocalMessageStyleConverter`)
 * with zero network calls.
 */
object OfflineVoiceCommandParser {

    fun parse(
        rawInput: String,
        customWakeWord: String = "Nexus",
        context: ConversationContextSnapshot = ConversationContextSnapshot(),
        asrConfidence: Float = 1.0f
    ): OfflineParsedCommand {
        val analysis = NexusIntentParser.analyze(
            rawInput = rawInput,
            customWakeWord = customWakeWord,
            context = context,
            asrConfidence = asrConfidence
        )

        return when (val cmd = analysis.command) {
            is NexusCommand.WhatsAppMessage -> {
                val platform = SocialPlatform.fromId(cmd.platform)
                val rule = resolveConversionRule(cmd.explicitStyleRequested, cmd.targetStyle)
                val resolvedBody = if (cmd.explicitStyleRequested) {
                    LocalMessageStyleConverter.convertOffline(cmd.messageBody, cmd.targetStyle)
                } else {
                    cmd.messageBody.trim()
                }
                OfflineParsedCommand(
                    command = cmd,
                    detectedLanguage = cmd.language,
                    appTarget = platform,
                    appTargetName = platform.displayName,
                    recipient = cmd.recipientQuery,
                    rawMessageBody = cmd.messageBody,
                    resolvedMessageBody = resolvedBody,
                    targetStyle = cmd.targetStyle,
                    conversionRule = rule,
                    explicitStyleRequested = cmd.explicitStyleRequested,
                    confidence = analysis.confidence,
                    needsBodyDictation = false,
                    ambiguityStatus = analysis.ambiguityStatus,
                    structured = analysis.structured
                )
            }

            is NexusCommand.MessageDraftNeeded -> {
                val platform = SocialPlatform.fromId(cmd.platform)
                val rule = resolveConversionRule(cmd.explicitStyleRequested, cmd.targetStyle)
                OfflineParsedCommand(
                    command = cmd,
                    detectedLanguage = cmd.language,
                    appTarget = platform,
                    appTargetName = platform.displayName,
                    recipient = cmd.recipientQuery,
                    rawMessageBody = null,
                    resolvedMessageBody = null,
                    targetStyle = cmd.targetStyle,
                    conversionRule = rule,
                    explicitStyleRequested = cmd.explicitStyleRequested,
                    confidence = analysis.confidence,
                    needsBodyDictation = true,
                    ambiguityStatus = analysis.ambiguityStatus,
                    structured = analysis.structured
                )
            }

            is NexusCommand.CallContact -> OfflineParsedCommand(
                command = cmd,
                detectedLanguage = cmd.language,
                appTarget = null,
                appTargetName = "Phone",
                recipient = cmd.contactQuery,
                rawMessageBody = null,
                resolvedMessageBody = null,
                targetStyle = MessageOutputStyle.HINGLISH,
                conversionRule = OfflineConversionRule.PRESERVE_VERBATIM,
                explicitStyleRequested = false,
                confidence = analysis.confidence,
                ambiguityStatus = analysis.ambiguityStatus,
                structured = analysis.structured
            )

            is NexusCommand.OpenApp -> OfflineParsedCommand(
                command = cmd,
                detectedLanguage = cmd.language,
                appTarget = matchSocialPlatformIfApplicable(cmd.appQuery),
                appTargetName = cmd.appQuery,
                recipient = null,
                rawMessageBody = null,
                resolvedMessageBody = null,
                targetStyle = MessageOutputStyle.HINGLISH,
                conversionRule = OfflineConversionRule.PRESERVE_VERBATIM,
                explicitStyleRequested = false,
                confidence = analysis.confidence,
                ambiguityStatus = analysis.ambiguityStatus,
                structured = analysis.structured
            )

            is NexusCommand.SnapchatSelfieFilter -> OfflineParsedCommand(
                command = cmd,
                detectedLanguage = cmd.language,
                appTarget = SocialPlatform.SNAPCHAT,
                appTargetName = SocialPlatform.SNAPCHAT.displayName,
                recipient = null,
                rawMessageBody = null,
                resolvedMessageBody = null,
                targetStyle = MessageOutputStyle.HINGLISH,
                conversionRule = OfflineConversionRule.PRESERVE_VERBATIM,
                explicitStyleRequested = false,
                confidence = analysis.confidence,
                ambiguityStatus = analysis.ambiguityStatus,
                structured = analysis.structured
            )

            is NexusCommand.WhatsAppStatusControl -> OfflineParsedCommand(
                command = cmd,
                detectedLanguage = cmd.language,
                appTarget = SocialPlatform.WHATSAPP,
                appTargetName = SocialPlatform.WHATSAPP.displayName,
                recipient = cmd.contactQuery,
                rawMessageBody = cmd.emoji,
                resolvedMessageBody = cmd.emoji,
                targetStyle = MessageOutputStyle.HINGLISH,
                conversionRule = OfflineConversionRule.PRESERVE_VERBATIM,
                explicitStyleRequested = false,
                confidence = analysis.confidence,
                ambiguityStatus = analysis.ambiguityStatus,
                structured = analysis.structured
            )

            is NexusCommand.WhatsAppMediaCommand -> OfflineParsedCommand(
                command = cmd,
                detectedLanguage = cmd.language,
                appTarget = SocialPlatform.WHATSAPP,
                appTargetName = SocialPlatform.WHATSAPP.displayName,
                recipient = cmd.contactQuery,
                rawMessageBody = cmd.dateHint,
                resolvedMessageBody = cmd.dateHint,
                targetStyle = MessageOutputStyle.HINGLISH,
                conversionRule = OfflineConversionRule.PRESERVE_VERBATIM,
                explicitStyleRequested = false,
                confidence = analysis.confidence,
                ambiguityStatus = analysis.ambiguityStatus,
                structured = analysis.structured
            )

            is NexusCommand.InstagramControl -> OfflineParsedCommand(
                command = cmd,
                detectedLanguage = cmd.language,
                appTarget = SocialPlatform.INSTAGRAM,
                appTargetName = SocialPlatform.INSTAGRAM.displayName,
                recipient = cmd.targetQuery,
                rawMessageBody = cmd.action.name,
                resolvedMessageBody = cmd.action.label,
                targetStyle = MessageOutputStyle.HINGLISH,
                conversionRule = OfflineConversionRule.PRESERVE_VERBATIM,
                explicitStyleRequested = false,
                confidence = analysis.confidence,
                ambiguityStatus = analysis.ambiguityStatus,
                structured = analysis.structured
            )

            is NexusCommand.ContextualAction -> OfflineParsedCommand(
                command = cmd,
                detectedLanguage = cmd.language,
                appTarget = cmd.targetApp?.let { matchSocialPlatformIfApplicable(it) },
                appTargetName = cmd.targetApp,
                recipient = cmd.targetEntity,
                rawMessageBody = cmd.inputText ?: cmd.action.name,
                resolvedMessageBody = cmd.inputText ?: cmd.action.label,
                targetStyle = MessageOutputStyle.HINGLISH,
                conversionRule = OfflineConversionRule.PRESERVE_VERBATIM,
                explicitStyleRequested = false,
                confidence = analysis.confidence,
                ambiguityStatus = analysis.ambiguityStatus,
                structured = analysis.structured
            )

            else -> OfflineParsedCommand(
                command = cmd,
                detectedLanguage = cmd.language,
                appTarget = null,
                appTargetName = analysis.structured?.targetApp,
                recipient = analysis.structured?.targetEntity,
                rawMessageBody = null,
                resolvedMessageBody = null,
                targetStyle = MessageOutputStyle.HINGLISH,
                conversionRule = OfflineConversionRule.PRESERVE_VERBATIM,
                explicitStyleRequested = false,
                confidence = analysis.confidence,
                ambiguityStatus = analysis.ambiguityStatus,
                structured = analysis.structured
            )
        }
    }

    private fun resolveConversionRule(
        explicitStyleRequested: Boolean,
        targetStyle: MessageOutputStyle
    ): OfflineConversionRule {
        if (!explicitStyleRequested) return OfflineConversionRule.PRESERVE_VERBATIM
        return when (targetStyle) {
            MessageOutputStyle.ENGLISH -> OfflineConversionRule.CONVERT_TO_ENGLISH
            MessageOutputStyle.HINGLISH -> OfflineConversionRule.CONVERT_TO_HINGLISH
            MessageOutputStyle.HINDI -> OfflineConversionRule.CONVERT_TO_HINDI
        }
    }

    private fun matchSocialPlatformIfApplicable(appQuery: String): SocialPlatform? {
        return when (appQuery.trim().lowercase()) {
            "whatsapp", "wa" -> SocialPlatform.WHATSAPP
            "instagram", "insta", "ig" -> SocialPlatform.INSTAGRAM
            "snapchat", "snap" -> SocialPlatform.SNAPCHAT
            "telegram", "tg" -> SocialPlatform.TELEGRAM
            "messenger", "facebook messenger", "fb messenger" -> SocialPlatform.MESSENGER
            "sms" -> SocialPlatform.SMS
            else -> null
        }
    }
}
