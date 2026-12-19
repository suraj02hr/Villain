package com.example.automation

import android.Manifest
import android.annotation.SuppressLint
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import com.example.accessibility.NexusAccessibilityService
import com.example.context.ContextualActionType
import com.example.data.DecryptedContactAlias
import com.example.instagram.InstagramAction
import com.example.instagram.InstagramContextType
import com.example.instagram.InstagramTargetResolver
import com.example.instagram.NexusInstagramManager
import com.example.messaging.DeliveryCapability
import com.example.messaging.SocialMessageDispatchRequest
import com.example.messaging.SocialMessagingRouter
import com.example.messaging.SocialPlatform
import com.example.messaging.WhatsAppMediaAction
import com.example.messaging.WhatsAppStatusAndMediaManager
import com.example.voice.DesiredToggleState
import com.example.voice.NexusCommand
import com.example.voice.SystemControlTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder

data class InstalledAppInfo(
    val label: String,
    val packageName: String,
    val isFeaturedAgentApp: Boolean = false
)

data class ExecutionResult(
    val success: Boolean,
    val title: String,
    val detail: String,
    val needsPermission: String? = null,
    val blockedPackageName: String? = null,
    val blockedAppLabel: String? = null,
    val ambiguousContacts: List<Pair<String, String>> = emptyList(),
    val deliveryCapability: DeliveryCapability? = null,
    val needsAccessibilitySetup: Boolean = false
)

/**
 * Real Android agent controller executing calls, messaging, Google search,
 * app launching (with user green-tick permission enforcement), and hardware/system actions.
 */
class NexusDeviceController(private val context: Context) {

    val socialRouter = SocialMessagingRouter(context)
    val whatsappMediaManager = WhatsAppStatusAndMediaManager(context)
    val instagramManager = NexusInstagramManager(context)

    private var torchEnabledState = false

    @Volatile
    private var cachedApps: List<InstalledAppInfo> = emptyList()

    @Volatile
    private var cachedContacts: List<Pair<String, String>> = emptyList()

    private val featuredPackagesOrder = listOf(
        "com.instagram.android",
        "com.google.android.youtube",
        "com.snapchat.android",
        "com.whatsapp",
        "org.telegram.messenger",
        "com.facebook.katana"
    )

    private val commonAppPackages = mapOf(
        "whatsapp" to "com.whatsapp",
        "whats app" to "com.whatsapp",
        "instagram" to "com.instagram.android",
        "insta" to "com.instagram.android",
        "snapchat" to "com.snapchat.android",
        "snap" to "com.snapchat.android",
        "youtube" to "com.google.android.youtube",
        "yt" to "com.google.android.youtube",
        "telegram" to "org.telegram.messenger",
        "tg" to "org.telegram.messenger",
        "facebook" to "com.facebook.katana",
        "fb" to "com.facebook.katana",
        "spotify" to "com.spotify.music",
        "chrome" to "com.android.chrome",
        "google" to "com.google.android.googlequicksearchbox",
        "maps" to "com.google.android.apps.maps",
        "gmail" to "com.google.android.gm",
        "phone" to "com.google.android.dialer",
        "camera" to "com.android.camera",
        "settings" to "com.android.settings"
    )

    suspend fun queryInstalledApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }

        val featuredSet = featuredPackagesOrder.toSet()
        resolveInfos
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm).toString().trim()
                if (label.isEmpty()) null else InstalledAppInfo(
                    label = label,
                    packageName = pkg,
                    isFeaturedAgentApp = pkg in featuredSet
                )
            }
            .distinctBy { it.packageName }
            .sortedWith(
                compareBy<InstalledAppInfo> {
                    val idx = featuredPackagesOrder.indexOf(it.packageName)
                    if (idx >= 0) idx else Int.MAX_VALUE
                }.thenBy { it.label.lowercase() }
            )
            .also { cachedApps = it }
    }

    @SuppressLint("Range")
    suspend fun warmContactCache() = withContext(Dispatchers.IO) {
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) return@withContext
        val list = ArrayList<Pair<String, String>>(128)
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                null
            )?.use { c ->
                val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (c.moveToNext()) {
                    val name = c.getString(nameIdx)?.trim() ?: continue
                    val number = c.getString(numIdx)?.trim() ?: continue
                    if (name.isNotEmpty() && number.isNotEmpty()) {
                        list.add(name to number)
                    }
                }
            }
        }
        if (list.isNotEmpty()) {
            cachedContacts = list
        }
    }

    suspend fun loadAppIcon(packageName: String): ImageBitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            val bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
                drawable.bitmap
            } else {
                val w = drawable.intrinsicWidth.coerceIn(48, 128)
                val h = drawable.intrinsicHeight.coerceIn(48, 128)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                    val canvas = Canvas(bmp)
                    drawable.setBounds(0, 0, canvas.width, canvas.height)
                    drawable.draw(canvas)
                }
            }
            bitmap.asImageBitmap()
        }.getOrNull()
    }

    suspend fun executeCommand(
        command: NexusCommand,
        encryptedAliases: List<DecryptedContactAlias>,
        permittedPackages: Set<String>
    ): ExecutionResult = withContext(Dispatchers.Main) {
        when (command) {
            is NexusCommand.GoogleSearch -> executeGoogleSearch(command.query)
            is NexusCommand.CallContact -> executeCall(command.contactQuery, encryptedAliases)
            is NexusCommand.WhatsAppMessage -> executeMessaging(
                recipientQuery = command.recipientQuery,
                messageBody = command.messageBody,
                platform = command.platform,
                encryptedAliases = encryptedAliases,
                permittedPackages = permittedPackages
            )
            is NexusCommand.WhatsAppStatusControl -> executeWhatsAppStatusControl(
                command = command,
                encryptedAliases = encryptedAliases,
                permittedPackages = permittedPackages
            )
            is NexusCommand.WhatsAppMediaCommand -> executeWhatsAppMediaFallback(
                command = command,
                encryptedAliases = encryptedAliases,
                permittedPackages = permittedPackages
            )
            is NexusCommand.InstagramControl -> executeInstagramControl(
                command = command,
                encryptedAliases = encryptedAliases,
                permittedPackages = permittedPackages
            ).first
            is NexusCommand.ContextualAction -> executeContextualAction(
                command = command,
                encryptedAliases = encryptedAliases,
                permittedPackages = permittedPackages
            )
            is NexusCommand.SnapchatSelfieFilter -> executeSnapchatSelfie(command.filterStyle, permittedPackages)
            is NexusCommand.SystemControl -> executeSystemControl(command.target, command.state)
            is NexusCommand.OpenApp -> launchAppByQuery(command.appQuery, permittedPackages)
            is NexusCommand.AgentWake -> ExecutionResult(
                success = true,
                title = "${command.agentName} is ready",
                detail = "Listening for your next task — call, text, Google search, or open any ticked app."
            )
            is NexusCommand.SetAlarmOrTimer -> executeAlarmOrTimer(command)
            is NexusCommand.NavigateMaps -> executeMapsNavigation(command.destination)
            is NexusCommand.YouTubeSearch -> executeYouTubeSearch(
                query = command.query,
                permittedPackages = permittedPackages,
                autoPlay = command.autoPlay
            )
            is NexusCommand.OpenCamera -> executeCamera(command.frontFacing)
            is NexusCommand.MediaAction -> executeMediaAction(command.action)
            is NexusCommand.MessageDraftNeeded -> ExecutionResult(
                success = false,
                title = "Message text needed",
                detail = "Tell Nexus what to write to ${command.recipientQuery} on ${SocialPlatform.fromId(command.platform).displayName}."
            )
            is NexusCommand.MessageFollowUp -> ExecutionResult(
                success = false,
                title = "No active message draft",
                detail = "Prepare a message first, e.g. \"WhatsApp par Papa ko message bhejo\"."
            )
            is NexusCommand.ConfirmAction -> ExecutionResult(
                success = false,
                title = "Nothing pending to confirm",
                detail = "Speak a command first, such as \"Call Papa Jii\" or \"Open Instagram\"."
            )
            is NexusCommand.CancelAction -> ExecutionResult(
                success = true,
                title = "Cancelled",
                detail = "Action cancelled."
            )
            is NexusCommand.ClarificationNeeded -> ExecutionResult(
                success = false,
                title = "Need more details",
                detail = command.prompt
            )
            is NexusCommand.ConversationalReply -> ExecutionResult(
                success = true,
                title = "Nexus Assistant",
                detail = command.message
            )
            is NexusCommand.SensitiveActionRequest -> ExecutionResult(
                success = true,
                title = "Security check verified",
                detail = "${command.summary} Complete sensitive changes inside the Privacy tab or payment app."
            )
            is NexusCommand.LegalBlocked -> ExecutionResult(
                success = false,
                title = "Task blocked for safety",
                detail = command.reason
            )
            is NexusCommand.Unknown -> ExecutionResult(
                success = false,
                title = "Command not recognized",
                detail = "Try \"Call Papa Jii\", \"Search Google for AI\", \"Text John hi\", or \"Open Instagram\"."
            )
        }
    }

    fun launchAppByPackage(
        packageName: String,
        label: String = packageName,
        permittedPackages: Set<String>? = null
    ): ExecutionResult {
        if (permittedPackages != null && packageName !in permittedPackages) {
            return ExecutionResult(
                success = false,
                title = "Permission required for $label",
                detail = "Grant permission to $label (green tick in Apps) before Nexus can open it.",
                blockedPackageName = packageName,
                blockedAppLabel = label
            )
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        return if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            ExecutionResult(
                success = true,
                title = "Opened $label",
                detail = "Agent launched $label locally."
            )
        } else {
            ExecutionResult(
                success = false,
                title = "$label not installed",
                detail = "Could not find $label ($packageName) on this device."
            )
        }
    }

    private fun executeGoogleSearch(query: String): ExecutionResult {
        val clean = query.trim()
        val webSearchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
            putExtra(SearchManager.QUERY, clean)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(webSearchIntent) }.isSuccess) {
            return ExecutionResult(
                success = true,
                title = "Searching Google",
                detail = "Query: \"$clean\""
            )
        }

        val encoded = URLEncoder.encode(clean, "UTF-8")
        val browserIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=$encoded")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(browserIntent) }.isSuccess) {
            ExecutionResult(
                success = true,
                title = "Google Search opened",
                detail = "Searching browser for \"$clean\"."
            )
        } else {
            ExecutionResult(
                success = false,
                title = "No browser available",
                detail = "Unable to open Google search on this device."
            )
        }
    }

    fun getCachedAppNames(): List<String> = cachedApps.map { it.label }

    fun getCachedContactNames(): List<String> = cachedContacts.map { it.first }.distinct()

    fun getCachedContactPairs(): List<Pair<String, String>> = cachedContacts

    suspend fun executeInstagramControl(
        command: NexusCommand.InstagramControl,
        encryptedAliases: List<DecryptedContactAlias>,
        permittedPackages: Set<String>
    ): Pair<ExecutionResult, InstagramContextType?> {
        if (hasPermission(Manifest.permission.READ_CONTACTS) && cachedContacts.isEmpty()) {
            warmContactCache()
        }
        val outcome = instagramManager.executeAction(
            action = command.action,
            targetQuery = command.targetQuery,
            permittedPackages = permittedPackages,
            encryptedAliases = encryptedAliases,
            phoneContacts = cachedContacts,
            allowSensitiveRead = true
        )
        val exec = ExecutionResult(
            success = outcome.success,
            title = outcome.title,
            detail = outcome.detail,
            blockedPackageName = outcome.blockedPackageName,
            blockedAppLabel = outcome.blockedAppLabel,
            ambiguousContacts = outcome.ambiguousCandidates,
            needsAccessibilitySetup = outcome.requiresAccessibilitySetup
        )
        return exec to outcome.updatedContext
    }

    fun detectInstalledMessagingPlatforms(): Map<SocialPlatform, String?> =
        socialRouter.detectInstalledPlatforms()

    fun executeSocialMessageDirect(
        request: SocialMessageDispatchRequest,
        permittedPackages: Set<String>
    ): ExecutionResult {
        val dispatchResult = socialRouter.dispatch(request, permittedPackages)
        return ExecutionResult(
            success = dispatchResult.success,
            title = dispatchResult.title,
            detail = dispatchResult.detail,
            blockedPackageName = dispatchResult.blockedPackageName,
            blockedAppLabel = dispatchResult.blockedAppLabel,
            deliveryCapability = dispatchResult.capability
        )
    }

    suspend fun findContactCandidates(
        contactQuery: String,
        encryptedAliases: List<DecryptedContactAlias>
    ): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val clean = contactQuery.trim().lowercase()
        if (clean.isEmpty()) return@withContext emptyList()
        val normClean = normalizeContactMatch(clean)

        val digits = clean.replace(Regex("[^0-9+]"), "")
        if (digits.length >= 7) {
            return@withContext listOf(contactQuery to digits)
        }

        // 1. Check encrypted aliases (exact first, then partial)
        val exactAlias = encryptedAliases.filter {
            it.alias.lowercase() == clean ||
                it.targetName.lowercase() == clean ||
                normalizeContactMatch(it.alias) == normClean ||
                normalizeContactMatch(it.targetName) == normClean
        }
        if (exactAlias.isNotEmpty()) {
            return@withContext exactAlias.map { it.targetName to it.phoneNumber }.distinctBy { it.second }
        }

        val partialAliases = encryptedAliases.filter {
            it.alias.lowercase().contains(clean) ||
                normalizeContactMatch(it.alias).contains(normClean) ||
                it.targetName.lowercase().contains(clean)
        }.map { it.targetName to it.phoneNumber }

        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return@withContext partialAliases.distinctBy { it.second }
        }

        if (cachedContacts.isEmpty()) {
            warmContactCache()
        }

        val exactMatches = cachedContacts.filter {
            it.first.lowercase() == clean || normalizeContactMatch(it.first) == normClean
        }
        if (exactMatches.isNotEmpty()) {
            return@withContext (partialAliases + exactMatches).distinctBy { normalizeNumber(it.second) }
        }

        val partialMatches = cachedContacts.filter {
            val lower = it.first.lowercase()
            val normName = normalizeContactMatch(it.first)
            lower.contains(clean) || clean.contains(lower) ||
                normName.contains(normClean) || normClean.contains(normName)
        }

        (partialAliases + partialMatches).distinctBy { normalizeNumber(it.second) }
    }

    fun executeDirectCall(contactName: String, phoneNumber: String): ExecutionResult {
        val canCallDirectly = hasPermission(Manifest.permission.CALL_PHONE)
        val action = if (canCallDirectly) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:${Uri.encode(phoneNumber)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            ExecutionResult(
                success = true,
                title = if (canCallDirectly) "Calling $contactName" else "Dialing $contactName",
                detail = "Target: $phoneNumber"
            )
        }.getOrElse { err ->
            ExecutionResult(
                success = false,
                title = "Call failed",
                detail = err.localizedMessage ?: "No phone dialer available."
            )
        }
    }

    private suspend fun executeCall(
        contactQuery: String,
        encryptedAliases: List<DecryptedContactAlias>
    ): ExecutionResult {
        val candidates = findContactCandidates(contactQuery, encryptedAliases)
        if (candidates.isEmpty()) {
            return ExecutionResult(
                success = false,
                title = "Contact \"$contactQuery\" not found",
                detail = if (hasPermission(Manifest.permission.READ_CONTACTS)) {
                    "Add \"$contactQuery\" to Contacts or save a quick-alias in Privacy."
                } else {
                    "Grant Contacts permission so Nexus can dial \"$contactQuery\"."
                },
                needsPermission = if (hasPermission(Manifest.permission.READ_CONTACTS)) null else Manifest.permission.READ_CONTACTS
            )
        }

        if (candidates.size > 1) {
            return ExecutionResult(
                success = false,
                title = "Multiple contacts match \"$contactQuery\"",
                detail = "Choose the exact contact to call safely.",
                ambiguousContacts = candidates.take(4)
            )
        }

        val resolvedPhone = candidates.first()
        return executeDirectCall(resolvedPhone.first, resolvedPhone.second)
    }

    private suspend fun executeMessaging(
        recipientQuery: String,
        messageBody: String,
        platform: String,
        encryptedAliases: List<DecryptedContactAlias>,
        permittedPackages: Set<String>
    ): ExecutionResult {
        val socialPlatform = SocialPlatform.fromId(platform)
        var candidates = findContactCandidates(recipientQuery, encryptedAliases)
        if (candidates.isEmpty() && socialPlatform == SocialPlatform.INSTAGRAM) {
            candidates = InstagramTargetResolver.resolveAccountCandidates(
                query = recipientQuery,
                encryptedAliases = encryptedAliases,
                phoneContacts = cachedContacts
            )
        }
        if (candidates.size > 1) {
            return ExecutionResult(
                success = false,
                title = "Multiple contacts match \"$recipientQuery\"",
                detail = "Choose the exact contact before opening ${socialPlatform.displayName}.",
                ambiguousContacts = candidates.take(4)
            )
        }
        val resolved = candidates.firstOrNull()
        val request = SocialMessageDispatchRequest(
            platform = socialPlatform,
            recipientName = resolved?.first ?: recipientQuery,
            phoneOrHandle = resolved?.second,
            messageBody = messageBody,
            style = com.example.messaging.MessageOutputStyle.HINGLISH
        )
        return executeSocialMessageDirect(request, permittedPackages)
    }

    suspend fun executeWhatsAppStatusControl(
        command: NexusCommand.WhatsAppStatusControl,
        encryptedAliases: List<DecryptedContactAlias>,
        permittedPackages: Set<String>
    ): ExecutionResult {
        whatsappMediaManager.checkWhatsAppPermission(permittedPackages)?.let { return it }
        var resolvedName: String? = null
        val query = command.contactQuery?.takeIf { it.isNotBlank() }
        if (query != null) {
            val candidates = findContactCandidates(query, encryptedAliases)
            if (candidates.isEmpty()) {
                return ExecutionResult(
                    success = false,
                    title = "Contact \"$query\" not found",
                    detail = if (hasPermission(Manifest.permission.READ_CONTACTS)) {
                        "No saved contact matched \"$query\"."
                    } else {
                        "Grant Contacts permission so Nexus can look up \"$query\"."
                    },
                    needsPermission = if (hasPermission(Manifest.permission.READ_CONTACTS)) null else Manifest.permission.READ_CONTACTS
                )
            }
            if (candidates.size > 1) {
                return ExecutionResult(
                    success = false,
                    title = "Multiple contacts match \"$query\"",
                    detail = "Select the exact contact for this WhatsApp Status action:",
                    ambiguousContacts = candidates.take(4)
                )
            }
            resolvedName = candidates.first().first
        }
        return whatsappMediaManager.executeStatusAction(
            action = command.action,
            resolvedContactName = resolvedName,
            emoji = command.emoji,
            permittedPackages = permittedPackages
        )
    }

    private suspend fun executeWhatsAppMediaFallback(
        command: NexusCommand.WhatsAppMediaCommand,
        encryptedAliases: List<DecryptedContactAlias>,
        permittedPackages: Set<String>
    ): ExecutionResult {
        if (command.action == WhatsAppMediaAction.OPEN_IN_GALLERY) {
            return whatsappMediaManager.openSystemGalleryApp()
        }
        val query = command.contactQuery?.takeIf { it.isNotBlank() }
        if (query != null && command.action == WhatsAppMediaAction.OPEN_CHAT_MEDIA) {
            val candidates = findContactCandidates(query, encryptedAliases)
            if (candidates.size == 1) {
                val target = candidates.first()
                return whatsappMediaManager.openWhatsAppChatMedia(target.first, target.second, permittedPackages)
            }
        }
        return ExecutionResult(
            success = false,
            title = "Use the Media Hub to pick or link WhatsApp media",
            detail = "Pick a photo/video or link your WhatsApp Media folder cleanly without broad storage permissions."
        )
    }

    private fun executeSnapchatSelfie(
        filterStyle: String,
        permittedPackages: Set<String>
    ): ExecutionResult {
        val snapPkg = "com.snapchat.android"
        if (snapPkg !in permittedPackages) {
            return ExecutionResult(
                success = false,
                title = "Permission required for Snapchat",
                detail = "Grant permission to Snapchat (green tick in Apps) so Nexus can open it.",
                blockedPackageName = snapPkg,
                blockedAppLabel = "Snapchat"
            )
        }

        val snapIntent = context.packageManager.getLaunchIntentForPackage(snapPkg)
        if (snapIntent != null) {
            snapIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(snapIntent)
            return ExecutionResult(
                success = true,
                title = "Snapchat launched ($filterStyle)",
                detail = "Opened Snapchat for selfie lenses."
            )
        }

        val selfieCam = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
            putExtra("android.intent.extras.CAMERA_FACING", 1)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(selfieCam) }.isSuccess) {
            ExecutionResult(
                success = true,
                title = "Front Camera opened",
                detail = "Snapchat isn't installed; opened selfie camera instead."
            )
        } else {
            ExecutionResult(
                success = false,
                title = "Snapchat not installed",
                detail = "Install Snapchat to launch selfie filters."
            )
        }
    }

    suspend fun executeContextualAction(
        command: NexusCommand.ContextualAction,
        encryptedAliases: List<DecryptedContactAlias>,
        permittedPackages: Set<String>
    ): ExecutionResult {
        return when (command.action) {
            ContextualActionType.OPEN_CHAT -> {
                val target = command.targetEntity?.takeIf { it.isNotBlank() }
                    ?: return ExecutionResult(
                        success = false,
                        title = "Contact name needed",
                        detail = "Say which contact's chat should be opened."
                    )
                val platformName = command.targetApp ?: "WhatsApp"
                if (platformName.equals("Instagram", ignoreCase = true)) {
                    return executeInstagramControl(
                        command = NexusCommand.InstagramControl(
                            rawText = command.rawText,
                            strippedText = command.strippedText,
                            language = command.language,
                            wakeWordMatched = command.wakeWordMatched,
                            action = InstagramAction.OPEN_DM_CHAT,
                            targetQuery = target,
                            useCurrentContext = true
                        ),
                        encryptedAliases = encryptedAliases,
                        permittedPackages = permittedPackages
                    ).first
                }
                whatsappMediaManager.checkWhatsAppPermission(permittedPackages)?.let { return it }
                val candidates = findContactCandidates(target, encryptedAliases)
                if (candidates.isEmpty()) {
                    return ExecutionResult(
                        success = false,
                        title = "Contact \"$target\" not found",
                        detail = if (hasPermission(Manifest.permission.READ_CONTACTS)) {
                            "No saved contact matched \"$target\"."
                        } else {
                            "Grant Contacts permission so Nexus can open \"$target\"'s chat."
                        },
                        needsPermission = if (hasPermission(Manifest.permission.READ_CONTACTS)) null else Manifest.permission.READ_CONTACTS
                    )
                }
                if (candidates.size > 1) {
                    return ExecutionResult(
                        success = false,
                        title = "Multiple contacts match \"$target\"",
                        detail = "Select the exact contact whose chat you want to open:",
                        ambiguousContacts = candidates.take(4)
                    )
                }
                val resolved = candidates.first()
                openWhatsAppChatDirect(resolved.first, resolved.second)
            }

            ContextualActionType.PLAY_MUSIC_SEARCH -> executeMusicSearchAndPlay(
                query = command.inputText.orEmpty().ifBlank { command.targetEntity.orEmpty() },
                preferredApp = command.targetApp,
                permittedPackages = permittedPackages
            )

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
            ContextualActionType.TOGGLE_CURRENT_SETTING,
            ContextualActionType.NAVIGATE_BACK -> {
                val svc = NexusAccessibilityService.getActiveInstance()
                if (svc != null && NexusAccessibilityService.isConnected()) {
                    val outcome = svc.executeContextualUiAction(
                        action = command.action,
                        targetQuery = command.targetEntity,
                        desiredState = command.desiredState,
                        permittedPackages = permittedPackages
                    )
                    if (outcome.success) {
                        return ExecutionResult(
                            success = true,
                            title = outcome.title,
                            detail = outcome.detail
                        )
                    }
                    if (command.action == ContextualActionType.PAUSE_MEDIA ||
                        command.action == ContextualActionType.RESUME_MEDIA
                    ) {
                        return executeMediaAction("PLAY_PAUSE")
                    }
                    // Fallback for browser "Find another website" if search query exists and screen wasn't clickable
                    if (command.action == ContextualActionType.FIND_ANOTHER_RESULT &&
                        !command.inputText.isNullOrBlank()
                    ) {
                        return executeGoogleSearch("${command.inputText} alternative guide")
                    }
                    ExecutionResult(
                        success = false,
                        title = outcome.title,
                        detail = outcome.detail
                    )
                } else if (command.action == ContextualActionType.PAUSE_MEDIA ||
                    command.action == ContextualActionType.RESUME_MEDIA
                ) {
                    executeMediaAction("PLAY_PAUSE")
                } else if (command.action == ContextualActionType.FIND_ANOTHER_RESULT &&
                    !command.inputText.isNullOrBlank()
                ) {
                    executeGoogleSearch("${command.inputText} alternative site")
                } else {
                    ExecutionResult(
                        success = false,
                        title = "Accessibility Control needed",
                        detail = "Enable Nexus Accessibility Control in Privacy to perform '${command.action.label}' on screen.",
                        needsAccessibilitySetup = true
                    )
                }
            }

            ContextualActionType.REPEAT_LAST_TASK,
            ContextualActionType.CONTINUE_TASK -> ExecutionResult(
                success = false,
                title = "No repeatable task available",
                detail = "Speak a command first so Nexus can repeat or continue it."
            )
        }
    }

    fun openWhatsAppChatDirect(contactName: String, phone: String): ExecutionResult {
        val digits = phone.replace(Regex("[^0-9]"), "")
        val normalizedPhone = if (digits.length == 10) "91$digits" else digits
        val waIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://wa.me/$normalizedPhone")
        ).apply {
            setPackage("com.whatsapp")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(waIntent) }.isSuccess) {
            ExecutionResult(
                success = true,
                title = "Opened $contactName's chat",
                detail = "Navigated to $contactName on WhatsApp."
            )
        } else {
            launchAppByPackage("com.whatsapp", "WhatsApp")
        }
    }

    fun executeSystemControl(
        target: SystemControlTarget,
        state: DesiredToggleState
    ): ExecutionResult {
        return when (target) {
            SystemControlTarget.FLASHLIGHT -> toggleFlashlight(state)
            SystemControlTarget.WIFI -> openConnectivityPanel(isWifi = true)
            SystemControlTarget.MOBILE_DATA -> openConnectivityPanel(isWifi = false)
            SystemControlTarget.BLUETOOTH -> openSettingsScreen(
                Settings.ACTION_BLUETOOTH_SETTINGS,
                "Bluetooth Settings",
                "Opened Bluetooth controls."
            )
            SystemControlTarget.BRIGHTNESS -> adjustBrightness(state)
            SystemControlTarget.SETTINGS -> openSettingsScreen(
                Settings.ACTION_SETTINGS,
                "System Settings",
                "Opened Android System Settings."
            )
            SystemControlTarget.VOLUME_UP -> adjustAudio(AudioManager.ADJUST_RAISE, "Volume increased")
            SystemControlTarget.VOLUME_DOWN -> adjustAudio(AudioManager.ADJUST_LOWER, "Volume decreased")
            SystemControlTarget.MUTE -> setRingerSilent(silent = true)
            SystemControlTarget.UNMUTE -> setRingerSilent(silent = false)
            SystemControlTarget.NAV_BACK -> {
                val svc = NexusAccessibilityService.getActiveInstance()
                if (svc != null && NexusAccessibilityService.isConnected() && svc.performGlobalBack()) {
                    ExecutionResult(
                        success = true,
                        title = "Navigated back",
                        detail = "Returned to the previous screen."
                    )
                } else {
                    ExecutionResult(
                        success = false,
                        title = "Accessibility Control needed",
                        detail = "Enable Accessibility Control in Privacy for hands-free Back navigation.",
                        needsAccessibilitySetup = true
                    )
                }
            }
            SystemControlTarget.NAV_HOME -> navigateHomeScreen()
            SystemControlTarget.NAV_RECENTS -> navigateHomeScreen()
            SystemControlTarget.NOTIFICATIONS -> openSettingsScreen(
                Settings.ACTION_SETTINGS,
                "System Settings",
                "Opened Android settings."
            )
            SystemControlTarget.QUICK_SETTINGS -> openConnectivityPanel(isWifi = true)
        }
    }

    private fun adjustBrightness(state: DesiredToggleState): ExecutionResult {
        if (state != DesiredToggleState.TOGGLE && Settings.System.canWrite(context)) {
            return runCatching {
                val cr = context.contentResolver
                val current = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
                val delta = if (state == DesiredToggleState.ON) 38 else -38
                val next = (current + delta).coerceIn(15, 255)
                Settings.System.putInt(
                    cr,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, next)
                val pct = ((next / 255f) * 100f).toInt().coerceIn(5, 100)
                ExecutionResult(
                    success = true,
                    title = if (state == DesiredToggleState.ON) "Brightness increased ($pct%)" else "Brightness decreased ($pct%)",
                    detail = "Adjusted screen brightness."
                )
            }.getOrElse {
                openSettingsScreen(
                    Settings.ACTION_DISPLAY_SETTINGS,
                    "Display & Brightness",
                    "Opened Display brightness controls."
                )
            }
        }
        return openSettingsScreen(
            Settings.ACTION_DISPLAY_SETTINGS,
            "Display & Brightness",
            "Opened Display brightness controls."
        )
    }

    private fun toggleFlashlight(state: DesiredToggleState): ExecutionResult {
        return runCatching {
            val camManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = camManager.cameraIdList.firstOrNull { id ->
                camManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ExecutionResult(
                success = false,
                title = "No flash hardware",
                detail = "Device does not report a camera torch."
            )
            val next = when (state) {
                DesiredToggleState.ON -> true
                DesiredToggleState.OFF -> false
                DesiredToggleState.TOGGLE -> !torchEnabledState
            }
            camManager.setTorchMode(cameraId, next)
            torchEnabledState = next
            ExecutionResult(
                success = true,
                title = if (next) "Flashlight ON" else "Flashlight OFF",
                detail = "Toggled hardware torch."
            )
        }.getOrElse { err ->
            ExecutionResult(
                success = false,
                title = "Flashlight unavailable",
                detail = err.localizedMessage ?: "Unable to toggle torch."
            )
        }
    }

    private fun openConnectivityPanel(isWifi: Boolean): ExecutionResult {
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (isWifi) Settings.Panel.ACTION_WIFI else Settings.Panel.ACTION_INTERNET_CONNECTIVITY
        } else {
            if (isWifi) Settings.ACTION_WIFI_SETTINGS else Settings.ACTION_DATA_ROAMING_SETTINGS
        }
        val title = if (isWifi) "Wi-Fi Quick Panel" else "Mobile Data Panel"
        val detail = "Opened system connectivity control panel."
        return openSettingsScreen(action, title, detail)
    }

    private fun openSettingsScreen(action: String, title: String, detail: String): ExecutionResult {
        val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        return if (runCatching { context.startActivity(intent) }.isSuccess) {
            ExecutionResult(success = true, title = title, detail = detail)
        } else {
            val fallback = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            runCatching { context.startActivity(fallback) }
            ExecutionResult(success = true, title = "Settings opened", detail = detail)
        }
    }

    private fun adjustAudio(direction: Int, title: String): ExecutionResult {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        return ExecutionResult(success = true, title = title, detail = "Adjusted media volume.")
    }

    private fun setRingerSilent(silent: Boolean): ExecutionResult {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return runCatching {
            audio.ringerMode = if (silent) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
            ExecutionResult(
                success = true,
                title = if (silent) "Silent / Vibrate" else "Ring Mode",
                detail = "Updated ringer mode."
            )
        }.getOrElse {
            adjustAudio(
                if (silent) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                if (silent) "Media muted" else "Media unmuted"
            )
        }
    }

    private fun navigateHomeScreen(): ExecutionResult {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(homeIntent) }.isSuccess) {
            ExecutionResult(success = true, title = "Home Screen", detail = "Navigated to launcher home.")
        } else {
            ExecutionResult(success = false, title = "Home unavailable", detail = "Could not open home launcher.")
        }
    }

    private fun executeAlarmOrTimer(cmd: NexusCommand.SetAlarmOrTimer): ExecutionResult {
        val intent = if (cmd.isTimer) {
            Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, cmd.durationSeconds ?: 60)
                putExtra(AlarmClock.EXTRA_MESSAGE, cmd.label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, cmd.hour ?: 7)
                putExtra(AlarmClock.EXTRA_MINUTES, cmd.minute ?: 0)
                putExtra(AlarmClock.EXTRA_MESSAGE, cmd.label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return if (runCatching { context.startActivity(intent) }.isSuccess) {
            ExecutionResult(
                success = true,
                title = if (cmd.isTimer) "Timer Set" else "Alarm Set",
                detail = if (cmd.isTimer) "Duration: ${cmd.durationSeconds}s"
                else "Time: %02d:%02d".format(cmd.hour ?: 7, cmd.minute ?: 0)
            )
        } else {
            ExecutionResult(
                success = false,
                title = "Clock app unavailable",
                detail = "No clock app found to set alarm or timer."
            )
        }
    }

    private fun executeMapsNavigation(destination: String): ExecutionResult {
        val encoded = URLEncoder.encode(destination.trim(), "UTF-8")
        val mapIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(mapIntent) }.isSuccess) {
            ExecutionResult(success = true, title = "Navigating", detail = "Destination: \"$destination\"")
        } else {
            executeGoogleSearch("$destination directions")
        }
    }

    private suspend fun executeYouTubeSearch(
        query: String,
        permittedPackages: Set<String>,
        autoPlay: Boolean = false
    ): ExecutionResult {
        val ytPkg = "com.google.android.youtube"
        if (ytPkg !in permittedPackages) {
            return ExecutionResult(
                success = false,
                title = "Permission required for YouTube",
                detail = "Grant permission to YouTube (green tick in Apps) before Nexus can open it.",
                blockedPackageName = ytPkg,
                blockedAppLabel = "YouTube"
            )
        }
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val ytIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.youtube.com/results?search_query=$encoded")
        ).apply {
            setPackage(ytPkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(ytIntent) }.isSuccess) {
            if (autoPlay && NexusAccessibilityService.isConnected()) {
                val played = NexusAccessibilityService.getActiveInstance()
                    ?.autoClickFirstYouTubeResult() == true
                if (played) {
                    return ExecutionResult(
                        success = true,
                        title = "Playing \"$query\" on YouTube",
                        detail = "Opened and tapped the first matching YouTube video/Short."
                    )
                }
            }
            ExecutionResult(
                success = true,
                title = if (autoPlay) "Opened YouTube results for \"$query\"" else "Searching YouTube",
                detail = if (autoPlay) {
                    if (NexusAccessibilityService.isConnected()) "Could not confirm first video tap automatically — pick a video on screen."
                    else "Enable Accessibility Control to auto-play the first YouTube video."
                } else "Query: \"$query\""
            )
        } else {
            executeGoogleSearch("$query youtube")
        }
    }

    private suspend fun executeMusicSearchAndPlay(
        query: String,
        preferredApp: String?,
        permittedPackages: Set<String>
    ): ExecutionResult {
        val clean = query.trim()
        if (clean.isEmpty()) {
            return executeMediaAction("PLAY_PAUSE")
        }
        val spotifyPkg = "com.spotify.music"
        val wantsSpotify = preferredApp.equals("Spotify", ignoreCase = true)
        val spotifyInstalled = runCatching {
            context.packageManager.getLaunchIntentForPackage(spotifyPkg) != null
        }.getOrDefault(false)

        if (wantsSpotify && spotifyInstalled && spotifyPkg in permittedPackages) {
            val playFromSearch = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                setPackage(spotifyPkg)
                putExtra(android.app.SearchManager.QUERY, clean)
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val startedPlay = runCatching { context.startActivity(playFromSearch) }.isSuccess
            val launched = if (startedPlay) true else {
                val searchUri = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("spotify:search:${Uri.encode(clean)}")
                ).apply {
                    setPackage(spotifyPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(searchUri) }.isSuccess
            }
            if (launched) {
                val autoTapped = if (NexusAccessibilityService.isConnected()) {
                    NexusAccessibilityService.getActiveInstance()?.autoPlayFirstSpotifyResult() == true
                } else false
                return ExecutionResult(
                    success = true,
                    title = if (autoTapped) "Playing \"$clean\" on Spotify" else "Opened \"$clean\" on Spotify",
                    detail = if (autoTapped) "Started playback via Spotify." else "Spotify search opened for \"$clean\"."
                )
            }
        }

        // Generic music search intent fallback across installed players
        val genericPlay = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(android.app.SearchManager.QUERY, clean)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(genericPlay) }.isSuccess) {
            ExecutionResult(
                success = true,
                title = "Playing \"$clean\"",
                detail = "Sent play-from-search to your music app."
            )
        } else {
            executeYouTubeSearch(clean, permittedPackages, autoPlay = true)
        }
    }

    suspend fun attemptWhatsAppAutoSendIfEnabled(
        platform: SocialPlatform,
        recipientName: String,
        phoneOrHandle: String?,
        initialResult: ExecutionResult,
        autoSendEnabled: Boolean
    ): ExecutionResult {
        if (!autoSendEnabled || !initialResult.success) return initialResult
        if (platform != SocialPlatform.WHATSAPP) return initialResult
        if (initialResult.deliveryCapability != DeliveryCapability.PREFILLED_CONVERSATION) return initialResult
        val svc = NexusAccessibilityService.getActiveInstance()
        if (svc == null || !NexusAccessibilityService.isConnected()) return initialResult
        val sent = svc.autoClickWhatsAppSendButton(
            expectedRecipient = recipientName,
            expectedPhoneDigits = phoneOrHandle
        )
        return if (sent) {
            initialResult.copy(
                title = "Sent to $recipientName on WhatsApp",
                detail = "Verified recipient chat and tapped Send via Accessibility Control."
            )
        } else {
            initialResult.copy(
                detail = "Opened $recipientName's chat prefilled. Could not safely verify the Send button, so please tap Send."
            )
        }
    }

    private fun executeCamera(frontFacing: Boolean): ExecutionResult {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
            if (frontFacing) putExtra("android.intent.extras.CAMERA_FACING", 1)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(intent) }.isSuccess) {
            ExecutionResult(
                success = true,
                title = if (frontFacing) "Selfie Camera Opened" else "Camera Opened",
                detail = "Ready to capture."
            )
        } else {
            ExecutionResult(success = false, title = "Camera unavailable", detail = "No camera app available.")
        }
    }

    private fun executeMediaAction(action: String): ExecutionResult {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val keyCode = when (action) {
            "NEXT" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "PREVIOUS" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return ExecutionResult(success = true, title = "Media Control", detail = "Sent $action to active player.")
    }

    private suspend fun launchAppByQuery(
        appQuery: String,
        permittedPackages: Set<String>
    ): ExecutionResult {
        val clean = appQuery.lowercase().trim()

        // Fast-path 1: instant O(1) match in memory-cached app list
        val fastCached = cachedApps.firstOrNull { it.label.equals(clean, ignoreCase = true) }
            ?: cachedApps.firstOrNull { it.label.lowercase().contains(clean) }
            ?: cachedApps.firstOrNull { clean.contains(it.label.lowercase()) }
        if (fastCached != null) {
            return launchAppByPackage(fastCached.packageName, fastCached.label, permittedPackages)
        }

        // Fast-path 2: instant known package match without querying PackageManager
        val knownPkg = commonAppPackages.entries.firstOrNull { (k, _) ->
            clean == k || clean.contains(k)
        }?.value
        if (knownPkg != null) {
            return launchAppByPackage(
                knownPkg,
                appQuery.replaceFirstChar { it.uppercase() },
                permittedPackages
            )
        }

        val apps = queryInstalledApps()
        val matched = apps.firstOrNull { it.label.equals(clean, ignoreCase = true) }
            ?: apps.firstOrNull { it.label.lowercase().contains(clean) }
            ?: apps.firstOrNull { clean.contains(it.label.lowercase()) }
        if (matched != null) {
            return launchAppByPackage(matched.packageName, matched.label, permittedPackages)
        }

        if (clean.contains("camera") || clean.contains("photo") || clean.contains("selfie")) {
            val cam = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(cam) }.isSuccess) {
                return ExecutionResult(true, "Camera launched", "Opened system camera.")
            }
        }

        return ExecutionResult(
            success = false,
            title = "\"$appQuery\" not found",
            detail = "Check installed apps in the Apps tab."
        )
    }

    @SuppressLint("Range")
    private suspend fun resolvePhoneNumber(
        query: String,
        encryptedAliases: List<DecryptedContactAlias>
    ): Pair<String, String>? = withContext(Dispatchers.IO) {
        val clean = query.trim().lowercase()
        if (clean.isEmpty()) return@withContext null
        val normClean = normalizeContactMatch(clean)

        val digits = clean.replace(Regex("[^0-9+]"), "")
        if (digits.length >= 7) {
            return@withContext query to digits
        }

        val aliasMatch = encryptedAliases.firstOrNull {
            it.alias.lowercase() == clean || it.targetName.lowercase() == clean
        } ?: encryptedAliases.firstOrNull {
            normalizeContactMatch(it.alias) == normClean || normalizeContactMatch(it.targetName) == normClean
        } ?: encryptedAliases.firstOrNull {
            it.alias.lowercase().contains(clean) || normalizeContactMatch(it.alias).contains(normClean)
        }
        if (aliasMatch != null) {
            return@withContext aliasMatch.targetName to aliasMatch.phoneNumber
        }

        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return@withContext null
        }

        // Fast-path: resolve from pre-warmed in-memory contact index (<0.1ms)
        findBestContactMatch(cachedContacts, clean, normClean)?.let { return@withContext it }

        warmContactCache()
        findBestContactMatch(cachedContacts, clean, normClean)
    }

    private fun findBestContactMatch(
        contacts: List<Pair<String, String>>,
        clean: String,
        normClean: String
    ): Pair<String, String>? {
        if (contacts.isEmpty()) return null
        return contacts.firstOrNull { it.first.lowercase() == clean }
            ?: contacts.firstOrNull { normalizeContactMatch(it.first) == normClean }
            ?: contacts.firstOrNull {
                val lower = it.first.lowercase()
                lower.contains(clean) || clean.contains(lower)
            }
            ?: contacts.firstOrNull {
                val normName = normalizeContactMatch(it.first)
                normName.contains(normClean) || normClean.contains(normName)
            }
    }

    private fun normalizeNumber(number: String): String {
        val digits = number.replace(Regex("[^0-9]"), "")
        return if (digits.length > 10) digits.takeLast(10) else digits
    }

    private fun normalizeContactMatch(text: String): String {
        return text.trim().lowercase()
            .replace(Regex("\\b(jii|jee|ji)\\b"), "ji")
            .replace("ph", "f")
            .replace("w", "v")
            .replace("sh", "s")
            .replace("aa", "a")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace(Regex("\\s+"), " ")
    }

    fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    fun isCellularConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    fun isTorchOn(): Boolean = torchEnabledState

    fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
