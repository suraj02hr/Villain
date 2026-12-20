package com.example.service

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CapturedMessageNotification(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val sender: String,
    val message: String,
    val timestampMillis: Long,
    val canReply: Boolean,
    internal val replyAction: Notification.Action? = null,
    internal val replyRemoteInput: RemoteInput? = null
)

/**
 * Pure Kotlin parser/filter helper shared between [NexusNotificationListenerService]
 * and unit tests (zero Android dependency required for filtering & voice-intent matching).
 */
object NotificationVoiceHelper {
    val ALLOWED_PACKAGES = mapOf(
        "com.whatsapp" to "WhatsApp",
        "com.whatsapp.w4b" to "WhatsApp Business",
        "org.telegram.messenger" to "Telegram",
        "com.google.android.apps.messaging" to "Messages",
        "com.android.mms" to "Messages",
        "com.samsung.android.messaging" to "Messages"
    )

    private val sensitivePattern = Regex(
        "\\b(otp|one[\\s-]?time\\s+password|verification\\s+code|security\\s+code|cvv|pin|password|passcode|upi|debited|credited|a/c|account\\s+no|bank\\s+alert|txn)\\b",
        RegexOption.IGNORE_CASE
    )

    private val digitsOtpPattern = Regex("\\b\\d{4,8}\\b")

    fun isSensitiveOrOtp(title: String, text: String): Boolean {
        val combined = "$title $text"
        if (sensitivePattern.containsMatchIn(combined)) return true
        // Skip bare code alerts mentioning "code" alongside 4-8 digits
        if (combined.contains("code", ignoreCase = true) && digitsOtpPattern.containsMatchIn(combined)) {
            return true
        }
        return false
    }

    fun isReadNotificationsCommand(rawInput: String, wakeWord: String = "Nexus"): Boolean {
        val clean = normalize(rawInput, wakeWord)
        return clean in setOf(
            "read notifications",
            "read my notifications",
            "read notification",
            "read messages",
            "read my messages",
            "unread messages",
            "any new messages",
            "check notifications",
            "check messages",
            "notification padho",
            "notifications padho",
            "mere messages padho",
            "messages padho",
            "kya message aaya",
            "kya messages aaye",
            "whatsapp notification padho",
            "whatsapp messages padho"
        )
    }

    fun isClearNotificationsCommand(rawInput: String, wakeWord: String = "Nexus"): Boolean {
        val clean = normalize(rawInput, wakeWord)
        return clean in setOf(
            "clear notifications",
            "dismiss notifications",
            "clear unread messages",
            "notifications saaf karo",
            "notification clear karo"
        )
    }

    /**
     * Parses direct quick-reply voice commands such as:
     * - "reply to Papa I am coming home"
     * - "reply to Rahul: on my way"
     * - "reply okay coming" (senderQuery = null -> replies to most recent unread sender)
     * - "Papa ko reply karo main aa raha hoon"
     */
    fun parseQuickReplyCommand(
        rawInput: String,
        wakeWord: String = "Nexus"
    ): Pair<String?, String>? {
        val trimmed = stripWakePreserveCase(rawInput, wakeWord)
        if (trimmed.isBlank()) return null

        val patterns = listOf(
            // "reply to Papa: hello" / "reply to Papa hello"
            Regex("^reply\\s+(?:to\\s+)?([A-Za-z][A-Za-z0-9\\s]{0,24}?)\\s*[:,-]\\s*(.+)$", RegexOption.IGNORE_CASE),
            // "Papa ko reply karo main aa raha hoon"
            Regex("^([A-Za-z][A-Za-z0-9\\s]{0,24}?)\\s+ko\\s+(?:reply|jawab)\\s+(?:karo|do|de|bhejo)\\s*[:,-]?\\s*(.+)$", RegexOption.IGNORE_CASE),
            // "reply okay I am coming"
            Regex("^reply\\s*[:,-]?\\s+(.+)$", RegexOption.IGNORE_CASE)
        )

        val colonMatch = patterns[0].find(trimmed)
        if (colonMatch != null) {
            val sender = colonMatch.groupValues[1].trim()
            val body = colonMatch.groupValues[2].trim()
            if (sender.isNotEmpty() && body.isNotEmpty()) return sender to body
        }

        val hinglishMatch = patterns[1].find(trimmed)
        if (hinglishMatch != null) {
            val sender = hinglishMatch.groupValues[1].trim()
            val body = hinglishMatch.groupValues[2].trim()
            if (sender.isNotEmpty() && body.isNotEmpty()) return sender to body
        }

        val directMatch = patterns[2].find(trimmed)
        if (directMatch != null) {
            val body = directMatch.groupValues[1].trim()
            if (body.isNotEmpty()) return null to body
        }

        return null
    }

    fun formatForSpeech(items: List<CapturedMessageNotification>, maxItems: Int = 3): String {
        if (items.isEmpty()) return "No new messages."
        val subset = items.take(maxItems)
        val parts = subset.map { item ->
            val preview = item.message.replace(Regex("\\s+"), " ").trim().take(120)
            "${item.sender} on ${item.appLabel}: $preview"
        }
        val extra = items.size - subset.size
        return buildString {
            append(parts.joinToString(". "))
            if (extra > 0) append(". And $extra more.")
        }
    }

    fun normalizeCommandKey(raw: String, wakeWord: String = "Nexus"): String =
        normalize(raw, wakeWord)

    private fun normalize(input: String, wakeWord: String): String {
        var text = input.lowercase()
            .replace(Regex("[,!?.।:;]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        val wakes = listOf(wakeWord.lowercase().trim(), "nexus").filter { it.isNotBlank() }.distinct()
        for (wake in wakes) {
            for (prefix in listOf("hey $wake ", "ok $wake ", "okay $wake ", "arey $wake ", "bhai $wake ", "suno $wake ", "oye $wake ", "$wake ")) {
                if (text.startsWith(prefix)) {
                    text = text.removePrefix(prefix).trim()
                }
            }
        }
        return text
    }

    private fun stripWakePreserveCase(input: String, wakeWord: String): String {
        var text = input.trim()
        val wakes = listOf(wakeWord.trim(), "Nexus").filter { it.isNotBlank() }.distinct()
        for (wake in wakes) {
            val r = Regex("^(?:hey|ok|okay|arey|bhai|suno|oye)?\\s*${Regex.escape(wake)}[,\\s]+", RegexOption.IGNORE_CASE)
            text = text.replaceFirst(r, "").trim()
        }
        return text
    }
}

/**
 * Opt-in, privacy-first [NotificationListenerService] for on-demand reading and voice replies
 * on WhatsApp, Telegram, and SMS notifications.
 *
 * Guarantees:
 * - Strictly silent on arrival (never interrupts apps or speaks automatically).
 * - Filters out OTPs, verification codes, PINs, and banking alerts before buffering.
 * - Bounded in-memory ring buffer (max 12 items); ZERO disk or cloud persistence.
 */
class NexusNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
    }

    override fun onListenerDisconnected() {
        _isConnected.value = false
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        val pkg = posted.packageName ?: return
        val appLabel = NotificationVoiceHelper.ALLOWED_PACKAGES[pkg] ?: return
        val notification = posted.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (title.isEmpty() || text.isEmpty()) return
        if (NotificationVoiceHelper.isSensitiveOrOtp(title, text)) return

        val (replyAction, remoteInput) = findDirectReplyAction(notification)
        val entry = CapturedMessageNotification(
            key = posted.key,
            packageName = pkg,
            appLabel = appLabel,
            sender = title.take(60),
            message = text.take(240),
            timestampMillis = posted.postTime,
            canReply = replyAction != null && remoteInput != null,
            replyAction = replyAction,
            replyRemoteInput = remoteInput
        )

        val updated = listOf(entry) + _recentMessages.value.filterNot {
            it.key == entry.key || (it.packageName == entry.packageName && it.sender == entry.sender && it.message == entry.message)
        }
        _recentMessages.value = updated.take(MAX_BUFFERED)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        _recentMessages.value = _recentMessages.value.filterNot { it.key == key }
    }

    private fun findDirectReplyAction(notification: Notification): Pair<Notification.Action?, RemoteInput?> {
        val actions = notification.actions ?: return null to null
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val textInput = inputs.firstOrNull { it.allowFreeFormInput } ?: continue
            if (action.actionIntent != null) {
                return action to textInput
            }
        }
        return null to null
    }

    companion object {
        private const val MAX_BUFFERED = 12

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _recentMessages = MutableStateFlow<List<CapturedMessageNotification>>(emptyList())
        val recentMessages: StateFlow<List<CapturedMessageNotification>> = _recentMessages.asStateFlow()

        fun isPermissionGranted(context: Context): Boolean {
            return runCatching {
                val enabled = Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners"
                ).orEmpty()
                val flat = ComponentName(context, NexusNotificationListenerService::class.java).flattenToString()
                enabled.contains(flat)
            }.getOrDefault(false)
        }

        fun clearBuffer() {
            _recentMessages.value = emptyList()
        }

        fun sendQuickReply(
            context: Context,
            senderQuery: String?,
            replyBody: String
        ): Result<CapturedMessageNotification> {
            val cleanBody = replyBody.trim()
            if (cleanBody.isEmpty()) return Result.failure(IllegalArgumentException("Empty reply"))

            val candidates = _recentMessages.value.filter { it.canReply }
            val target = if (senderQuery.isNullOrBlank()) {
                candidates.firstOrNull()
            } else {
                val q = senderQuery.trim().lowercase()
                candidates.firstOrNull { it.sender.lowercase() == q }
                    ?: candidates.firstOrNull { it.sender.lowercase().contains(q) || q.contains(it.sender.lowercase()) }
            } ?: return Result.failure(NoSuchElementException("No replyable message found"))

            val action = target.replyAction ?: return Result.failure(IllegalStateException("Reply unavailable"))
            val remoteInput = target.replyRemoteInput ?: return Result.failure(IllegalStateException("RemoteInput unavailable"))
            val pendingIntent: PendingIntent = action.actionIntent
                ?: return Result.failure(IllegalStateException("Reply intent unavailable"))

            return runCatching {
                val fillIn = Intent()
                val bundle = Bundle().apply {
                    putCharSequence(remoteInput.resultKey, cleanBody)
                }
                RemoteInput.addResultsToIntent(arrayOf(remoteInput), fillIn, bundle)
                pendingIntent.send(context, 0, fillIn)
                _recentMessages.value = _recentMessages.value.filterNot { it.key == target.key }
                target
            }
        }
    }
}
