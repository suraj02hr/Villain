package com.example.messaging

/**
 * Target writing style for generated social messages.
 */
enum class MessageOutputStyle(val label: String) {
    HINGLISH("Hinglish"),
    ENGLISH("English"),
    HINDI("Hindi")
}

/**
 * Supported messaging platforms with explicit package IDs and capability transparency.
 */
enum class SocialPlatform(
    val id: String,
    val displayName: String,
    val primaryPackage: String?,
    val fallbackPackages: List<String> = emptyList(),
    val capabilitySummary: String
) {
    WHATSAPP(
        id = "whatsapp",
        displayName = "WhatsApp",
        primaryPackage = "com.whatsapp",
        fallbackPackages = listOf("com.whatsapp.w4b"),
        capabilitySummary = "Opens contact chat with prefilled message (tap Send in WhatsApp)"
    ),
    INSTAGRAM(
        id = "instagram",
        displayName = "Instagram",
        primaryPackage = "com.instagram.android",
        capabilitySummary = "Prepares text via Instagram Share & copies to clipboard (pick DM & tap Send)"
    ),
    SNAPCHAT(
        id = "snapchat",
        displayName = "Snapchat",
        primaryPackage = "com.snapchat.android",
        capabilitySummary = "Prepares text via Snapchat Share & copies to clipboard (pick friend & Send)"
    ),
    TELEGRAM(
        id = "telegram",
        displayName = "Telegram",
        primaryPackage = "org.telegram.messenger",
        fallbackPackages = listOf("org.telegram.plus", "tw.nekomimi.nekogram"),
        capabilitySummary = "Opens chat / Telegram Share with prefilled message (tap Send in Telegram)"
    ),
    MESSENGER(
        id = "messenger",
        displayName = "Messenger",
        primaryPackage = "com.facebook.orca",
        fallbackPackages = listOf("com.facebook.mlite"),
        capabilitySummary = "Prepares text via Messenger Share & copies to clipboard (pick contact & Send)"
    ),
    SMS(
        id = "sms",
        displayName = "SMS",
        primaryPackage = null,
        capabilitySummary = "Opens system SMS conversation with recipient & message prefilled (tap Send)"
    );

    companion object {
        fun fromId(raw: String?): SocialPlatform = when (raw?.trim()?.lowercase()) {
            "instagram", "insta", "ig" -> INSTAGRAM
            "snapchat", "snap" -> SNAPCHAT
            "telegram", "tg" -> TELEGRAM
            "messenger", "fb messenger", "facebook messenger" -> MESSENGER
            "sms", "text message" -> SMS
            else -> WHATSAPP
        }
    }
}

enum class DeliveryCapability {
    PREFILLED_CONVERSATION,
    SHARE_TARGET_WITH_CLIPBOARD,
    APP_UNAVAILABLE
}

data class SocialMessageDispatchRequest(
    val platform: SocialPlatform,
    val recipientName: String,
    val phoneOrHandle: String?,
    val messageBody: String,
    val style: MessageOutputStyle
)

data class SocialMessageDispatchResult(
    val success: Boolean,
    val capability: DeliveryCapability,
    val title: String,
    val detail: String,
    val blockedPackageName: String? = null,
    val blockedAppLabel: String? = null,
    val copiedToClipboard: Boolean = false
)

enum class MessageFollowUpAction {
    CHANGE_MESSAGE,
    MAKE_HINGLISH,
    MAKE_ENGLISH,
    MAKE_HINDI,
    MAKE_SHORTER,
    SEND_IT,
    CANCEL
}

enum class WhatsAppStatusAction(val label: String) {
    OPEN_UPDATES("Open WhatsApp Updates"),
    OPEN_CONTACT_STATUS("Open Contact Status"),
    LIKE_STATUS("Like Status"),
    REACT_STATUS("React to Status"),
    NEXT_STATUS("Next Status"),
    PREVIOUS_STATUS("Previous Status")
}

enum class WhatsAppMediaAction(val label: String) {
    FIND_AND_OPEN("Find & Open Media"),
    DOWNLOAD_TO_GALLERY("Save to Gallery"),
    OPEN_IN_GALLERY("Open in Gallery"),
    OPEN_CHAT_MEDIA("Open WhatsApp Chat Media"),
    SHARE_VIA_WHATSAPP("Share via WhatsApp")
}

enum class WhatsAppMediaType(val label: String) {
    PHOTO("Photo"),
    VIDEO("Video"),
    ANY("Photo or Video")
}

data class WhatsAppMediaCandidate(
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val mediaType: WhatsAppMediaType,
    val timestampMillis: Long,
    val sizeBytes: Long,
    val sourceLabel: String
)

