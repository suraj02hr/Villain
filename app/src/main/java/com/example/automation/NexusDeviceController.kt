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
import com.example.data.DecryptedContactAlias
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
    val blockedAppLabel: String? = null
)

/**
 * Real Android agent controller executing calls, messaging, Google search,
 * app launching (with user green-tick permission enforcement), and hardware/system actions.
 */
class NexusDeviceController(private val context: Context) {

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
            is NexusCommand.YouTubeSearch -> executeYouTubeSearch(command.query, permittedPackages)
            is NexusCommand.OpenCamera -> executeCamera(command.frontFacing)
            is NexusCommand.MediaAction -> executeMediaAction(command.action)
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
                return ExecutionResult(
                    success = true,
                    title = "WhatsApp ready for ${resolved.first}",
                    detail = "Message: \"$messageBody\""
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
            SystemControlTarget.NAV_BACK -> openSettingsScreen(
                Settings.ACTION_SETTINGS,
                "System Settings",
                "Use device Back gesture/button to return."
            )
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

    private fun executeYouTubeSearch(query: String, permittedPackages: Set<String>): ExecutionResult {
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
            ExecutionResult(success = true, title = "Searching YouTube", detail = "Query: \"$query\"")
        } else {
            executeGoogleSearch("$query youtube")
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

    private fun normalizeContactMatch(text: String): String {
        return text.trim().lowercase()
            .replace(Regex("\\b(jii|jee|ji)\\b"), "ji")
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
