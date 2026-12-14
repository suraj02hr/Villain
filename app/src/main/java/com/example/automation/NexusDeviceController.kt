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
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import com.example.data.DecryptedContactAlias
import com.example.service.NexusAccessibilityService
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
    val usedAccessibilityBridge: Boolean = false
)

/**
 * Real Android agent controller executing calls, messaging, Google search,
 * app launching (with user green-tick permission enforcement), and hardware/system actions.
 */
class NexusDeviceController(private val context: Context) {

    private var torchEnabledState = false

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
            is NexusCommand.SnapchatSelfieFilter -> executeSnapchatSelfie(command.filterStyle, permittedPackages)
            is NexusCommand.SystemControl -> executeSystemControl(command.target, command.state)
            is NexusCommand.OpenApp -> launchAppByQuery(command.appQuery, permittedPackages)
            is NexusCommand.AgentWake -> ExecutionResult(
                success = true,
                title = "${command.agentName} is ready",
                detail = "Listening for your next task — call, text, Google search, or open any ticked app."
            )
            is NexusCommand.Unknown -> ExecutionResult(
                success = false,
                title = "Command not recognized",
                detail = "Try \"Call Papa\", \"Search Google for AI\", \"Text John hi\", or \"Open Instagram\"."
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

    private suspend fun executeCall(
        contactQuery: String,
        encryptedAliases: List<DecryptedContactAlias>
    ): ExecutionResult {
        val resolvedPhone = resolvePhoneNumber(contactQuery, encryptedAliases)
            ?: return ExecutionResult(
                success = false,
                title = "Contact \"$contactQuery\" not found",
                detail = if (hasPermission(Manifest.permission.READ_CONTACTS)) {
                    "Add \"$contactQuery\" to Contacts or save a quick-alias in Privacy."
                } else {
                    "Grant Contacts permission so Nexus can dial \"$contactQuery\"."
                },
                needsPermission = if (hasPermission(Manifest.permission.READ_CONTACTS)) null else Manifest.permission.READ_CONTACTS
            )

        val canCallDirectly = hasPermission(Manifest.permission.CALL_PHONE)
        val action = if (canCallDirectly) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:${Uri.encode(resolvedPhone.second)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return runCatching {
            context.startActivity(intent)
            ExecutionResult(
                success = true,
                title = if (canCallDirectly) "Calling ${resolvedPhone.first}" else "Dialing ${resolvedPhone.first}",
                detail = "Target: ${resolvedPhone.second}"
            )
        }.getOrElse { err ->
            ExecutionResult(
                success = false,
                title = "Call failed",
                detail = err.localizedMessage ?: "No phone dialer available."
            )
        }
    }

    private suspend fun executeMessaging(
        recipientQuery: String,
        messageBody: String,
        platform: String,
        encryptedAliases: List<DecryptedContactAlias>,
        permittedPackages: Set<String>
    ): ExecutionResult {
        val targetPkg = when (platform) {
            "telegram" -> "org.telegram.messenger"
            "whatsapp" -> "com.whatsapp"
            else -> null
        }
        val targetLabel = when (platform) {
            "telegram" -> "Telegram"
            "whatsapp" -> "WhatsApp"
            else -> "SMS"
        }

        if (targetPkg != null && targetPkg !in permittedPackages) {
            return ExecutionResult(
                success = false,
                title = "Permission required for $targetLabel",
                detail = "Grant permission to $targetLabel (green tick in Apps) before Nexus can message via it.",
                blockedPackageName = targetPkg,
                blockedAppLabel = targetLabel
            )
        }

        val resolved = resolvePhoneNumber(recipientQuery, encryptedAliases)
        if (platform == "sms" && resolved != null) {
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(resolved.second)}")).apply {
                putExtra("sms_body", messageBody)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(smsIntent) }.isSuccess) {
                return ExecutionResult(
                    success = true,
                    title = "SMS ready for ${resolved.first}",
                    detail = "Pre-filled message: \"$messageBody\""
                )
            }
        }

        if (platform == "whatsapp" && resolved != null) {
            val digitsOnly = resolved.second.replace(Regex("[^0-9+]"), "")
            val encodedText = URLEncoder.encode(messageBody, "UTF-8")
            val waUrl = "https://api.whatsapp.com/send?phone=$digitsOnly&text=$encodedText"
            val waIntent = Intent(Intent.ACTION_VIEW, Uri.parse(waUrl)).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(waIntent) }.isSuccess) {
                val bridgeActive = NexusAccessibilityService.isRunning()
                if (bridgeActive) {
                    NexusAccessibilityService.queuePendingAction("WHATSAPP_SEND")
                }
                return ExecutionResult(
                    success = true,
                    title = "WhatsApp ready for ${resolved.first}",
                    detail = "Message: \"$messageBody\"",
                    usedAccessibilityBridge = bridgeActive
                )
            }
        }

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, messageBody)
            if (targetPkg != null) setPackage(targetPkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(shareIntent) }.isSuccess) {
            ExecutionResult(
                success = true,
                title = "$targetLabel opened with message",
                detail = "Select \"$recipientQuery\" to send \"$messageBody\"."
            )
        } else {
            ExecutionResult(
                success = false,
                title = "$targetLabel unavailable",
                detail = "$targetLabel is not installed on this device."
            )
        }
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
            SystemControlTarget.BRIGHTNESS -> openSettingsScreen(
                Settings.ACTION_DISPLAY_SETTINGS,
                "Display & Brightness",
                "Opened Display brightness controls."
            )
            SystemControlTarget.SETTINGS -> openSettingsScreen(
                Settings.ACTION_SETTINGS,
                "System Settings",
                "Opened Android System Settings."
            )
            SystemControlTarget.VOLUME_UP -> adjustAudio(AudioManager.ADJUST_RAISE, "Volume increased")
            SystemControlTarget.VOLUME_DOWN -> adjustAudio(AudioManager.ADJUST_LOWER, "Volume decreased")
            SystemControlTarget.MUTE -> setRingerSilent(silent = true)
            SystemControlTarget.UNMUTE -> setRingerSilent(silent = false)
            SystemControlTarget.NAV_BACK -> performAccessibilityGlobal(
                NexusAccessibilityService.GlobalAction.BACK,
                "Navigated Back"
            )
            SystemControlTarget.NAV_HOME -> performAccessibilityGlobal(
                NexusAccessibilityService.GlobalAction.HOME,
                "Navigated Home"
            )
            SystemControlTarget.NAV_RECENTS -> performAccessibilityGlobal(
                NexusAccessibilityService.GlobalAction.RECENTS,
                "Opened Recents"
            )
            SystemControlTarget.NOTIFICATIONS -> performAccessibilityGlobal(
                NexusAccessibilityService.GlobalAction.NOTIFICATIONS,
                "Opened Notifications"
            )
            SystemControlTarget.QUICK_SETTINGS -> performAccessibilityGlobal(
                NexusAccessibilityService.GlobalAction.QUICK_SETTINGS,
                "Opened Quick Settings"
            )
        }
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

    private fun performAccessibilityGlobal(
        action: NexusAccessibilityService.GlobalAction,
        title: String
    ): ExecutionResult {
        val performed = NexusAccessibilityService.performAction(action)
        return if (performed) {
            ExecutionResult(
                success = true,
                title = title,
                detail = "Executed via Accessibility Bridge.",
                usedAccessibilityBridge = true
            )
        } else {
            ExecutionResult(
                success = false,
                title = "Accessibility Bridge off",
                detail = "Enable Nexus in Accessibility Settings for system navigation gestures."
            )
        }
    }

    private suspend fun launchAppByQuery(
        appQuery: String,
        permittedPackages: Set<String>
    ): ExecutionResult {
        val clean = appQuery.lowercase().trim()
        val apps = queryInstalledApps()

        val matched = apps.firstOrNull { it.label.equals(clean, ignoreCase = true) }
            ?: apps.firstOrNull { it.label.lowercase().contains(clean) }
            ?: apps.firstOrNull { clean.contains(it.label.lowercase()) }

        if (matched != null) {
            return launchAppByPackage(matched.packageName, matched.label, permittedPackages)
        }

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

        val digits = clean.replace(Regex("[^0-9+]"), "")
        if (digits.length >= 7) {
            return@withContext query to digits
        }

        val aliasMatch = encryptedAliases.firstOrNull {
            it.alias.lowercase() == clean || it.targetName.lowercase() == clean ||
                it.alias.lowercase().contains(clean)
        }
        if (aliasMatch != null) {
            return@withContext aliasMatch.targetName to aliasMatch.phoneNumber
        }

        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return@withContext null
        }

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            null
        )
        var fuzzyFallback: Pair<String, String>? = null
        cursor?.use { c ->
            val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext()) {
                val name = c.getString(nameIdx)?.trim() ?: continue
                val number = c.getString(numIdx)?.trim() ?: continue
                val lower = name.lowercase()
                if (lower == clean) {
                    return@withContext name to number
                }
                if (fuzzyFallback == null && (lower.contains(clean) || clean.contains(lower))) {
                    fuzzyFallback = name to number
                }
            }
        }
        fuzzyFallback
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
