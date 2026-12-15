package com.example.messaging

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import java.net.URLEncoder

private const val MSG_TAG = "NexusSocialMessaging"

/**
 * Pluggable platform-specific handler contract so new social messaging apps can be added cleanly.
 */
interface SocialMessageHandler {
    val platform: SocialPlatform
    fun resolveInstalledPackage(context: Context): String?
    fun dispatch(context: Context, request: SocialMessageDispatchRequest): SocialMessageDispatchResult
}

/**
 * Central registry that inspects installed messaging apps and delegates each message
 * to the platform's officially supported Android integration path.
 * Never claims an unverified send/delivery and never logs private message text.
 */
class SocialMessagingRouter(private val context: Context) {

    private val handlers: Map<SocialPlatform, SocialMessageHandler> = listOf(
        WhatsAppMessageHandler(),
        InstagramMessageHandler(),
        SnapchatMessageHandler(),
        TelegramMessageHandler(),
        MessengerMessageHandler(),
        SmsMessageHandler()
    ).associateBy { it.platform }

    fun getHandler(platform: SocialPlatform): SocialMessageHandler =
        handlers.getValue(platform)

    fun detectInstalledPlatforms(): Map<SocialPlatform, String?> {
        return SocialPlatform.entries.associateWith { platform ->
            handlers.getValue(platform).resolveInstalledPackage(context)
        }
    }

    fun isPlatformAvailable(platform: SocialPlatform): Boolean {
        val handler = handlers.getValue(platform)
        return if (platform == SocialPlatform.SMS) true else handler.resolveInstalledPackage(context) != null
    }

    fun dispatch(
        request: SocialMessageDispatchRequest,
        permittedPackages: Set<String>
    ): SocialMessageDispatchResult {
        val handler = handlers.getValue(request.platform)
        val installedPkg = handler.resolveInstalledPackage(context)

        if (request.platform != SocialPlatform.SMS) {
            if (installedPkg == null) {
                Log.w(MSG_TAG, "Platform unavailable: ${request.platform.id}")
                return SocialMessageDispatchResult(
                    success = false,
                    capability = DeliveryCapability.APP_UNAVAILABLE,
                    title = "${request.platform.displayName} is not installed",
                    detail = "Install ${request.platform.displayName} or choose another messaging app like SMS."
                )
            }
            if (installedPkg !in permittedPackages &&
                request.platform.primaryPackage !in permittedPackages
            ) {
                return SocialMessageDispatchResult(
                    success = false,
                    capability = DeliveryCapability.APP_UNAVAILABLE,
                    title = "Permission required for ${request.platform.displayName}",
                    detail = "Grant green-tick permission to ${request.platform.displayName} in Apps before Nexus opens it.",
                    blockedPackageName = installedPkg,
                    blockedAppLabel = request.platform.displayName
                )
            }
        }

        Log.d(
            MSG_TAG,
            "Dispatching prepared message platform=${request.platform.id} style=${request.style.name} hasContactTarget=${!request.phoneOrHandle.isNullOrBlank()}"
        )
        return handler.dispatch(context, request)
    }
}

internal fun isPackageInstalled(context: Context, packageName: String): Boolean {
    return runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(packageName, 0)
        }
        true
    }.getOrDefault(false)
}

internal fun resolveFirstInstalled(context: Context, platform: SocialPlatform): String? {
    val candidates = listOfNotNull(platform.primaryPackage) + platform.fallbackPackages
    return candidates.firstOrNull { isPackageInstalled(context, it) }
}

internal fun copyToClipboard(context: Context, label: String, text: String): Boolean {
    return runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        true
    }.getOrDefault(false)
}

internal fun launchShareIntent(
    context: Context,
    packageName: String,
    messageBody: String
): Boolean {
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, messageBody)
        setPackage(packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return runCatching {
        context.startActivity(shareIntent)
        true
    }.getOrDefault(false)
}

class WhatsAppMessageHandler : SocialMessageHandler {
    override val platform = SocialPlatform.WHATSAPP

    override fun resolveInstalledPackage(context: Context): String? =
        resolveFirstInstalled(context, platform)

    override fun dispatch(
        context: Context,
        request: SocialMessageDispatchRequest
    ): SocialMessageDispatchResult {
        val pkg = resolveInstalledPackage(context) ?: return SocialMessageDispatchResult(
            success = false,
            capability = DeliveryCapability.APP_UNAVAILABLE,
            title = "WhatsApp unavailable",
            detail = "WhatsApp is not installed on this device."
        )

        val digits = request.phoneOrHandle.orEmpty().replace(Regex("[^0-9+]"), "")
        if (digits.length >= 7) {
            val encoded = URLEncoder.encode(request.messageBody, "UTF-8")
            val nativeUri = Uri.parse("whatsapp://send?phone=$digits&text=$encoded")
            val webUri = Uri.parse("https://api.whatsapp.com/send?phone=$digits&text=$encoded")
            val launchedNative = runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, nativeUri).apply {
                        setPackage(pkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }.isSuccess
            val launchedWeb = if (!launchedNative) {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, webUri).apply {
                            setPackage(pkg)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                }.isSuccess
            } else {
                true
            }
            if (launchedNative || launchedWeb) {
                return SocialMessageDispatchResult(
                    success = true,
                    capability = DeliveryCapability.PREFILLED_CONVERSATION,
                    title = "WhatsApp chat opened for ${request.recipientName}",
                    detail = "Prefilled text in ${request.recipientName}'s chat. WhatsApp requires tapping Send in the app to finish (third-party apps cannot silently auto-send)."
                )
            }
        }

        val copied = copyToClipboard(context, "Nexus WhatsApp Draft", request.messageBody)
        return if (launchShareIntent(context, pkg, request.messageBody)) {
            SocialMessageDispatchResult(
                success = true,
                capability = DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD,
                title = "WhatsApp opened with message",
                detail = "Select ${request.recipientName} in WhatsApp and tap Send.",
                copiedToClipboard = copied
            )
        } else {
            SocialMessageDispatchResult(
                success = false,
                capability = DeliveryCapability.APP_UNAVAILABLE,
                title = "Could not open WhatsApp",
                detail = "Unable to launch WhatsApp share flow."
            )
        }
    }
}

class InstagramMessageHandler : SocialMessageHandler {
    override val platform = SocialPlatform.INSTAGRAM

    override fun resolveInstalledPackage(context: Context): String? =
        resolveFirstInstalled(context, platform)

    override fun dispatch(
        context: Context,
        request: SocialMessageDispatchRequest
    ): SocialMessageDispatchResult {
        val pkg = resolveInstalledPackage(context) ?: return SocialMessageDispatchResult(
            success = false,
            capability = DeliveryCapability.APP_UNAVAILABLE,
            title = "Instagram unavailable",
            detail = "Instagram is not installed on this device."
        )

        // Always copy message so even if Instagram opens profile or share chooser, user can paste in 1 tap
        val copied = copyToClipboard(context, "Nexus Instagram DM Draft", request.messageBody)

        // Try official Instagram share intent first (passes ordinary text into Instagram share/Direct flow)
        if (launchShareIntent(context, pkg, request.messageBody)) {
            return SocialMessageDispatchResult(
                success = true,
                capability = DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD,
                title = "Instagram opened — tap Send manually",
                detail = "Instagram does not allow automatic sending by third-party apps. Text is shared & copied to clipboard — pick ${request.recipientName} in Direct and tap Send.",
                copiedToClipboard = copied
            )
        }

        // Fallback: if handle starts with @ or username provided, open Instagram profile so user can tap Message & Paste
        val handle = request.phoneOrHandle?.trim()?.removePrefix("@")?.takeIf {
            it.isNotEmpty() && !it.all { ch -> ch.isDigit() || ch == '+' }
        }
        val profileIntent = if (handle != null) {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/$handle/")).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        return if (profileIntent != null && runCatching { context.startActivity(profileIntent) }.isSuccess) {
            SocialMessageDispatchResult(
                success = true,
                capability = DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD,
                title = "Instagram opened (message copied)",
                detail = "Open ${request.recipientName}'s DM, paste the copied ${request.style.label} message, and tap Send.",
                copiedToClipboard = copied
            )
        } else {
            SocialMessageDispatchResult(
                success = false,
                capability = DeliveryCapability.APP_UNAVAILABLE,
                title = "Could not open Instagram",
                detail = "Instagram did not accept share or launch intent."
            )
        }
    }
}

class SnapchatMessageHandler : SocialMessageHandler {
    override val platform = SocialPlatform.SNAPCHAT

    override fun resolveInstalledPackage(context: Context): String? =
        resolveFirstInstalled(context, platform)

    override fun dispatch(
        context: Context,
        request: SocialMessageDispatchRequest
    ): SocialMessageDispatchResult {
        val pkg = resolveInstalledPackage(context) ?: return SocialMessageDispatchResult(
            success = false,
            capability = DeliveryCapability.APP_UNAVAILABLE,
            title = "Snapchat unavailable",
            detail = "Snapchat is not installed on this device."
        )

        val copied = copyToClipboard(context, "Nexus Snapchat Draft", request.messageBody)
        if (launchShareIntent(context, pkg, request.messageBody)) {
            return SocialMessageDispatchResult(
                success = true,
                capability = DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD,
                title = "Snapchat opened — tap Send manually",
                detail = "Snapchat does not allow automatic sending by third-party apps. Text is shared & copied to clipboard — pick ${request.recipientName} and tap Send.",
                copiedToClipboard = copied
            )
        }

        val launch = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (launch != null && runCatching { context.startActivity(launch) }.isSuccess) {
            SocialMessageDispatchResult(
                success = true,
                capability = DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD,
                title = "Snapchat opened (message copied)",
                detail = "Open ${request.recipientName}'s chat in Snapchat, paste, and tap Send.",
                copiedToClipboard = copied
            )
        } else {
            SocialMessageDispatchResult(
                success = false,
                capability = DeliveryCapability.APP_UNAVAILABLE,
                title = "Could not open Snapchat",
                detail = "Unable to launch Snapchat."
            )
        }
    }
}

class TelegramMessageHandler : SocialMessageHandler {
    override val platform = SocialPlatform.TELEGRAM

    override fun resolveInstalledPackage(context: Context): String? =
        resolveFirstInstalled(context, platform)

    override fun dispatch(
        context: Context,
        request: SocialMessageDispatchRequest
    ): SocialMessageDispatchResult {
        val pkg = resolveInstalledPackage(context) ?: return SocialMessageDispatchResult(
            success = false,
            capability = DeliveryCapability.APP_UNAVAILABLE,
            title = "Telegram unavailable",
            detail = "Telegram is not installed on this device."
        )

        val target = request.phoneOrHandle?.trim().orEmpty()
        val encoded = URLEncoder.encode(request.messageBody, "UTF-8")

        // If contact has a @username or valid phone digits, Telegram supports tg://msg?to=...&text=...
        val deepLinkUri = when {
            target.startsWith("@") && target.length > 2 ->
                Uri.parse("tg://resolve?domain=${Uri.encode(target.removePrefix("@"))}&text=$encoded")
            target.replace(Regex("[^0-9+]"), "").length >= 7 -> {
                val digits = target.replace(Regex("[^0-9+]"), "")
                Uri.parse("tg://msg?to=${Uri.encode(digits)}&text=$encoded")
            }
            else -> null
        }

        val copied = copyToClipboard(context, "Nexus Telegram Draft", request.messageBody)
        if (deepLinkUri != null) {
            val tgIntent = Intent(Intent.ACTION_VIEW, deepLinkUri).apply {
                setPackage(pkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(tgIntent) }.isSuccess) {
                return SocialMessageDispatchResult(
                    success = true,
                    capability = DeliveryCapability.PREFILLED_CONVERSATION,
                    title = "Telegram chat opened for ${request.recipientName}",
                    detail = "Prefilled ${request.style.label} message ready (copied to clipboard as backup). Tap Send in Telegram.",
                    copiedToClipboard = copied
                )
            }
        }

        return if (launchShareIntent(context, pkg, request.messageBody)) {
            SocialMessageDispatchResult(
                success = true,
                capability = DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD,
                title = "Telegram opened with message",
                detail = "Select ${request.recipientName} in Telegram and tap Send.",
                copiedToClipboard = copied
            )
        } else {
            SocialMessageDispatchResult(
                success = false,
                capability = DeliveryCapability.APP_UNAVAILABLE,
                title = "Could not open Telegram",
                detail = "Telegram did not accept the share request."
            )
        }
    }
}

class MessengerMessageHandler : SocialMessageHandler {
    override val platform = SocialPlatform.MESSENGER

    override fun resolveInstalledPackage(context: Context): String? =
        resolveFirstInstalled(context, platform)

    override fun dispatch(
        context: Context,
        request: SocialMessageDispatchRequest
    ): SocialMessageDispatchResult {
        val pkg = resolveInstalledPackage(context) ?: return SocialMessageDispatchResult(
            success = false,
            capability = DeliveryCapability.APP_UNAVAILABLE,
            title = "Messenger unavailable",
            detail = "Facebook Messenger is not installed on this device."
        )

        val copied = copyToClipboard(context, "Nexus Messenger Draft", request.messageBody)
        if (launchShareIntent(context, pkg, request.messageBody)) {
            return SocialMessageDispatchResult(
                success = true,
                capability = DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD,
                title = "Messenger opened — tap Send manually",
                detail = "Messenger does not allow automatic sending by third-party apps. Text is shared & copied — pick ${request.recipientName} and tap Send.",
                copiedToClipboard = copied
            )
        }

        val launch = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (launch != null && runCatching { context.startActivity(launch) }.isSuccess) {
            SocialMessageDispatchResult(
                success = true,
                capability = DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD,
                title = "Messenger opened (message copied)",
                detail = "Open ${request.recipientName}'s thread, paste the copied message, and tap Send.",
                copiedToClipboard = copied
            )
        } else {
            SocialMessageDispatchResult(
                success = false,
                capability = DeliveryCapability.APP_UNAVAILABLE,
                title = "Could not open Messenger",
                detail = "Unable to launch Facebook Messenger."
            )
        }
    }
}

class SmsMessageHandler : SocialMessageHandler {
    override val platform = SocialPlatform.SMS

    override fun resolveInstalledPackage(context: Context): String? = "sms_system"

    override fun dispatch(
        context: Context,
        request: SocialMessageDispatchRequest
    ): SocialMessageDispatchResult {
        val digits = request.phoneOrHandle.orEmpty().replace(Regex("[^0-9+]"), "")
        if (digits.length >= 7) {
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(digits)}")).apply {
                putExtra("sms_body", request.messageBody)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(smsIntent) }.isSuccess) {
                return SocialMessageDispatchResult(
                    success = true,
                    capability = DeliveryCapability.PREFILLED_CONVERSATION,
                    title = "SMS ready for ${request.recipientName}",
                    detail = "SMS app opened with prefilled ${request.style.label} message. Tap Send to deliver."
                )
            }
        }

        val genericSms = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, request.messageBody)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(genericSms) }.isSuccess) {
            SocialMessageDispatchResult(
                success = true,
                capability = DeliveryCapability.SHARE_TARGET_WITH_CLIPBOARD,
                title = "Message chooser opened",
                detail = "Choose ${request.recipientName} and tap Send."
            )
        } else {
            SocialMessageDispatchResult(
                success = false,
                capability = DeliveryCapability.APP_UNAVAILABLE,
                title = "SMS app unavailable",
                detail = "No SMS client found on this device."
            )
        }
    }
}
