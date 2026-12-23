package com.example

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.ai.configureAppCheck
import com.example.messaging.WhatsAppMediaType
import com.example.service.NexusAssistantService
import com.example.ui.NexusViewModel
import com.example.ui.screens.AgentHomeScreen
import com.example.ui.screens.AppPermissionsScreen
import com.example.ui.screens.IntroSplashScreen
import com.example.ui.screens.PrivacySecurityScreen
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.NexusTheme
import com.example.voice.VoicePipelinePhase

private const val ROUTE_HOME = "home"
private const val ROUTE_APPS = "apps"
private const val ROUTE_PRIVACY = "privacy"

private data class NavTab(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

class MainActivity : ComponentActivity() {

    private val viewModel: NexusViewModel by viewModels()
    private var skipIntroFromTrigger by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        handleIntentTrigger(intent)

        setContent {
            NexusTheme {
                var showIntro by rememberSaveable { mutableStateOf(!skipIntroFromTrigger) }

                LaunchedEffect(skipIntroFromTrigger) {
                    if (skipIntroFromTrigger) showIntro = false
                }

                Crossfade(
                    targetState = showIntro,
                    animationSpec = tween(durationMillis = 480),
                    label = "intro_transition"
                ) { introVisible ->
                    if (introVisible) {
                        IntroSplashScreen(
                            onFinished = { showIntro = false }
                        )
                    } else {
                        NexusRootApp(viewModel = viewModel)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntentTrigger(intent)
    }

    private fun handleIntentTrigger(intent: Intent?) {
        if (intent?.getBooleanExtra(NexusAssistantService.EXTRA_AUTO_LISTEN, false) == true) {
            intent.removeExtra(NexusAssistantService.EXTRA_AUTO_LISTEN)
            skipIntroFromTrigger = true
            if (viewModel.deviceController.hasPermission(Manifest.permission.RECORD_AUDIO)) {
                viewModel.startListening()
            }
        }
    }
}

@Composable
fun NexusRootApp(viewModel: NexusViewModel) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val lifecycleOwner = LocalLifecycleOwner.current

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val permittedApps by viewModel.permittedApps.collectAsStateWithLifecycle()
    val ownerProfile by viewModel.ownerProfile.collectAsStateWithLifecycle()
    val speechState by viewModel.speechState.collectAsStateWithLifecycle()
    val isSpeaking by viewModel.isSpeaking.collectAsStateWithLifecycle()
    val isAgentSessionActive by viewModel.isAgentSessionActive.collectAsStateWithLifecycle()
    val pendingConfirmation by viewModel.pendingConfirmation.collectAsStateWithLifecycle()
    val lastPipelineLatencyMs by viewModel.lastPipelineLatencyMs.collectAsStateWithLifecycle()
    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
    val appIcons by viewModel.appIcons.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val lastExecution by viewModel.lastExecution.collectAsStateWithLifecycle()
    val lastGesture by viewModel.lastGesture.collectAsStateWithLifecycle()
    val enrollmentState by viewModel.enrollmentState.collectAsStateWithLifecycle()
    val speakerAuth by viewModel.speakerAuth.collectAsStateWithLifecycle()
    val selfTestResult by viewModel.selfTestResult.collectAsStateWithLifecycle()
    val batteryPercent by viewModel.batteryPercent.collectAsStateWithLifecycle()
    val torchOn by viewModel.torchOn.collectAsStateWithLifecycle()
    val isEditSessionUnlocked by viewModel.isEditSessionUnlocked.collectAsStateWithLifecycle()
    val whatsappMediaState by viewModel.whatsappMediaState.collectAsStateWithLifecycle()
    val contactAliases by viewModel.contactAliases.collectAsStateWithLifecycle()
    val contextDashboard by viewModel.contextDashboard.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val pinnedFavorites by viewModel.pinnedFavorites.collectAsStateWithLifecycle()
    val failedCommands by viewModel.failedCommands.collectAsStateWithLifecycle()
    val lastCrashSnapshot by viewModel.lastCrashSnapshot.collectAsStateWithLifecycle()
    val routines by viewModel.routines.collectAsStateWithLifecycle()
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val historyRetentionHours by viewModel.historyRetentionHours.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val openAccessibilitySettings: () -> Unit = {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }
    }
    var deviceScreenLockAvailable by remember { mutableStateOf(viewModel.isDeviceScreenLockSet()) }
    var notificationListenerGranted by remember {
        mutableStateOf(com.example.service.NexusNotificationListenerService.isPermissionGranted(context))
    }
    var pendingStepUpApprovalAction by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationListenerGranted =
                    com.example.service.NexusNotificationListenerService.isPermissionGranted(context)
                viewModel.refreshSystemSnapshot()
                viewModel.loadInstalledApps()
                deviceScreenLockAvailable = viewModel.isDeviceScreenLockSet()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val stepUpCredentialLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingStepUpApprovalAction
        pendingStepUpApprovalAction = null
        callback?.invoke(result.resultCode == Activity.RESULT_OK)
    }

    val launchDeviceStepUpAuth: (String, String, (Boolean) -> Unit) -> Unit = { title, subtitle, onResult ->
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val launchLegacyConfirmIntent: () -> Unit = {
            @Suppress("DEPRECATION")
            val confirmIntent = runCatching {
                km?.createConfirmDeviceCredentialIntent(title, subtitle)
            }.getOrNull()
            if (confirmIntent != null) {
                pendingStepUpApprovalAction = onResult
                runCatching {
                    stepUpCredentialLauncher.launch(confirmIntent)
                }.onFailure {
                    pendingStepUpApprovalAction = null
                    onResult(false)
                }
            } else {
                // No credential prompt available on this ROM; allow edit safely without crashing
                onResult(true)
            }
        }

        if (km?.isDeviceSecure != true) {
            onResult(true)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bm = context.getSystemService(BiometricManager::class.java)
            val strongOrCred = BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
            val weakOrCred = BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL

            val chosenAuthenticators = when {
                bm?.canAuthenticate(strongOrCred) == BiometricManager.BIOMETRIC_SUCCESS -> strongOrCred
                bm?.canAuthenticate(weakOrCred) == BiometricManager.BIOMETRIC_SUCCESS -> weakOrCred
                bm?.canAuthenticate(BiometricManager.Authenticators.DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS ->
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
                else -> null
            }

            if (chosenAuthenticators != null) {
                var finished = false
                val executor = ContextCompat.getMainExecutor(context)
                val started = runCatching {
                    val prompt = BiometricPrompt.Builder(context)
                        .setTitle(title)
                        .setSubtitle(subtitle)
                        .setAllowedAuthenticators(chosenAuthenticators)
                        .build()
                    prompt.authenticate(
                        CancellationSignal(),
                        executor,
                        object : BiometricPrompt.AuthenticationCallback() {
                            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                                if (!finished) {
                                    finished = true
                                    onResult(true)
                                }
                            }

                            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                                if (!finished) {
                                    finished = true
                                    onResult(false)
                                }
                            }
                        }
                    )
                }
                if (started.isFailure) {
                    launchLegacyConfirmIntent()
                }
            } else {
                launchLegacyConfirmIntent()
            }
        } else {
            launchLegacyConfirmIntent()
        }
    }

    val requireOwnerEdit: (() -> Unit) -> Unit = { action ->
        val needsGate = settings.ownerEditLockEnabled &&
            !isEditSessionUnlocked &&
            viewModel.isDeviceScreenLockSet()
        if (!needsGate) {
            action()
        } else {
            launchDeviceStepUpAuth(
                "Owner Verification",
                "Confirm your phone PIN, pattern, or biometric to edit Nexus."
            ) { approved ->
                if (approved) {
                    viewModel.unlockEditSession()
                    action()
                }
            }
        }
    }

    val requireSecurityAuth: (String, () -> Unit) -> Unit = { reason, action ->
        if (isEditSessionUnlocked) {
            action()
        } else if (viewModel.isDeviceScreenLockSet()) {
            launchDeviceStepUpAuth("Nexus Security Check", reason) { approved ->
                if (approved) {
                    viewModel.unlockEditSession()
                    action()
                }
            }
        } else {
            requireOwnerEdit(action)
        }
    }

    val speechFallbackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            viewModel.onSpeechFallbackResult(matches)
        }
    }

    var pendingOverlayAfterMic by remember { mutableStateOf(false) }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshSystemSnapshot()
        if (Settings.canDrawOverlays(context) &&
            viewModel.deviceController.hasPermission(Manifest.permission.RECORD_AUDIO)
        ) {
            viewModel.toggleBackgroundService(true)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshSystemSnapshot()
        if (granted) {
            if (pendingOverlayAfterMic) {
                pendingOverlayAfterMic = false
                if (!Settings.canDrawOverlays(context)) {
                    val overlayIntent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    overlayPermissionLauncher.launch(overlayIntent)
                } else {
                    viewModel.toggleBackgroundService(true)
                }
            } else {
                viewModel.activateAgentAndListen()
            }
        } else {
            pendingOverlayAfterMic = false
        }
    }

    val contactsAndCallLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshSystemSnapshot()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshSystemSnapshot()
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        viewModel.onMediaPickedFromPicker(uri)
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        viewModel.onWhatsAppFolderLinked(uri)
    }

    LaunchedEffect(Unit) {
        viewModel.refreshSystemSnapshot()
    }

    LaunchedEffect(viewModel) {
        viewModel.speechFallbackEvents.collect { fallbackIntent ->
            runCatching { speechFallbackLauncher.launch(fallbackIntent) }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.photoPickerEvents.collect { mediaType ->
            val type = when (mediaType) {
                WhatsAppMediaType.PHOTO -> ActivityResultContracts.PickVisualMedia.ImageOnly
                WhatsAppMediaType.VIDEO -> ActivityResultContracts.PickVisualMedia.VideoOnly
                WhatsAppMediaType.ANY -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
            }
            runCatching { photoPickerLauncher.launch(PickVisualMediaRequest(type)) }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.folderPickerEvents.collect {
            runCatching { folderPickerLauncher.launch(null) }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.deviceStepUpEvents.collect { req ->
            launchDeviceStepUpAuth(
                "Confirm Sensitive Voice Action",
                req.rawText
            ) { approved ->
                viewModel.completeStepUpAuth(approved)
            }
        }
    }

    val triggerVoiceAgent: () -> Unit = {
        if (!permissions.micGranted) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            viewModel.toggleListening()
        }
    }

    val tabs = listOf(
        NavTab(ROUTE_HOME, "Home", Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),
        NavTab(ROUTE_APPS, "Apps", Icons.Rounded.Apps, Icons.Outlined.Apps, "nav_apps"),
        NavTab(ROUTE_PRIVACY, "Privacy", Icons.Rounded.Shield, Icons.Outlined.Shield, "nav_privacy")
    )

    val navigateTab: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            MaterialTheme.colorScheme.background,
            MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            MaterialTheme.colorScheme.background
        )
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(bgBrush)
    ) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
                    ) {
                        AlwaysOnVoiceDock(
                            agentName = settings.wakeWord,
                            isListening = speechState.isListening || speakerAuth.isVerifying,
                            isMicLive = speechState.isMicHardwareActive,
                            isSpeaking = isSpeaking,
                            phase = speechState.phase,
                            isAgentActive = isAgentSessionActive || permissions.backgroundServiceActive || speechState.isListening,
                            voiceLockArmed = settings.ownerVoiceLockEnabled && ownerProfile != null,
                            partialText = speechState.partialText,
                            errorMessage = speechState.errorMessage,
                            onMicClick = triggerVoiceAgent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        )
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            tabs.forEach { tab ->
                                val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTab(tab.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label, style = MaterialTheme.typography.labelMedium) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = ChampagneGold,
                                        selectedTextColor = ChampagneGold,
                                        indicatorColor = GoldContainer,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            tabs.forEach { tab ->
                                val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTab(tab.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label) },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = ChampagneGold,
                                        selectedTextColor = ChampagneGold,
                                        indicatorColor = GoldContainer
                                    ),
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_HOME,
                    modifier = Modifier.fillMaxSize()
                ) {
                    composable(ROUTE_HOME) {
                        AgentHomeScreen(
                            settings = settings,
                            speechState = speechState,
                            isSpeaking = isSpeaking,
                            pendingConfirmation = pendingConfirmation,
                            lastPipelineLatencyMs = lastPipelineLatencyMs,
                            speakerAuth = speakerAuth,
                            hasEnrolledVoice = ownerProfile != null,
                            lastExecution = lastExecution,
                            lastGesture = lastGesture,
                            permissions = permissions,
                            permittedAppsCount = permittedApps.size,
                            torchOn = torchOn,
                            hasProximitySensor = viewModel.gestureController.hasProximitySensor,
                            hasAccelSensor = viewModel.gestureController.hasAccelSensor,
                            onOrbClick = viewModel::toggleListening,
                            onStopSpeaking = viewModel::stopSpeaking,
                            onConfirmPending = viewModel::confirmPendingAction,
                            onCancelPending = viewModel::cancelPendingAction,
                            onSelectDisambiguatedContact = viewModel::selectAmbiguousContact,
                            onChangeDraftStyle = viewModel::changeDraftStyle,
                            onShortenDraft = viewModel::shortenDraftMessage,
                            onChangeDraftMessage = viewModel::requestDraftRedictate,
                            onSelectSpeechLanguage = viewModel::setSpeechLanguage,
                            onSetAutoSendMessages = { enable ->
                                requireOwnerEdit { viewModel.setAutoSendMessages(enable) }
                            },
                            onRunCommand = viewModel::processTextCommand,
                            onVerifyOwnerNow = viewModel::verifyOwnerVoiceNow,
                            onLockSession = viewModel::lockVoiceSession,
                            onUpdateWakeWord = { word ->
                                requireOwnerEdit { viewModel.updateWakeWord(word) }
                            },
                            onToggleBackgroundService = { enable ->
                                requireOwnerEdit {
                                    if (enable && !viewModel.deviceController.hasPermission(Manifest.permission.RECORD_AUDIO)) {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    } else {
                                        viewModel.toggleBackgroundService(enable)
                                    }
                                }
                            },
                            onSetProximityWave = { enable ->
                                requireOwnerEdit { viewModel.setProximityWave(enable) }
                            },
                            onSetWristFlick = { enable ->
                                requireOwnerEdit { viewModel.setWristFlick(enable) }
                            },
                            onSystemControl = viewModel::executeQuickSystemControl,
                            onGrantAndLaunchBlockedApp = { pkg, label ->
                                requireOwnerEdit { viewModel.grantAndLaunchApp(pkg, label) }
                            },
                            onRequestMicPermission = {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            onRequestNotificationPermission = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onRequestContactsAndCall = {
                                contactsAndCallLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.READ_CONTACTS,
                                        Manifest.permission.CALL_PHONE
                                    )
                                )
                            },
                            onToggleFloatingHomeMic = { enable ->
                                requireOwnerEdit {
                                    if (!enable) {
                                        viewModel.toggleBackgroundService(false)
                                    } else if (!viewModel.deviceController.hasPermission(Manifest.permission.RECORD_AUDIO)) {
                                        pendingOverlayAfterMic = true
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    } else if (!Settings.canDrawOverlays(context)) {
                                        val overlayIntent = Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                        overlayPermissionLauncher.launch(overlayIntent)
                                    } else {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        viewModel.toggleBackgroundService(true)
                                    }
                                }
                            },
                            whatsappMediaState = whatsappMediaState,
                            onPickMedia = { viewModel.requestMediaPicker(WhatsAppMediaType.ANY) },
                            onLinkWhatsAppFolder = { viewModel.requestWhatsAppFolderLink() },
                            onSelectMediaCandidate = viewModel::selectMediaCandidate,
                            onSaveActiveMediaToGallery = viewModel::saveActiveMediaToGallery,
                            onOpenActiveMediaInGallery = viewModel::openActiveMediaInGallery,
                            onShareActiveMediaOnWhatsApp = { viewModel.shareActiveMediaOnWhatsApp(null) },
                            onOpenSuggestedChatMedia = viewModel::openSuggestedChatMedia,
                            onClearActiveMedia = viewModel::clearActiveWhatsAppMedia,
                            onOpenAccessibilitySettings = openAccessibilitySettings,
                            diagnostics = diagnostics,
                            onOpenOverlaySettings = {
                                runCatching {
                                    overlayPermissionLauncher.launch(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                }
                            },
                            onOpenBatterySettings = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            },
                            onTestMic = viewModel::runMicDiagnosticTest,
                            onTestAccessibility = viewModel::runAccessibilityDiagnosticTest,
                            contextDashboard = contextDashboard,
                            onClearContext = viewModel::clearConversationContext,
                            pinnedFavorites = pinnedFavorites,
                            failedCommands = failedCommands,
                            lastCrashSnapshot = lastCrashSnapshot,
                            onTogglePinFavorite = viewModel::togglePinnedFavorite,
                            onRemoveFavorite = viewModel::removePinnedFavorite,
                            onDismissFailedCommand = viewModel::dismissFailedCommand,
                            onClearAllFailedCommands = viewModel::clearAllFailedCommands,
                            onDismissCrashReport = viewModel::dismissCrashReport,
                            routines = routines,
                            onRunRoutine = viewModel::runRoutine,
                            onSaveRoutine = viewModel::saveCustomRoutine,
                            onDeleteRoutine = viewModel::deleteCustomRoutine,
                            notificationListenerGranted = notificationListenerGranted,
                            onOpenNotificationListenerSettings = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            },
                            auditLogs = auditLogs,
                            historyRetentionHours = historyRetentionHours,
                            onSetHistoryRetentionHours = viewModel::setHistoryRetentionHours,
                            onClearHistory = viewModel::clearCommandHistory
                        )
                    }

                    composable(ROUTE_APPS) {
                        AppPermissionsScreen(
                            installedApps = installedApps,
                            appIcons = appIcons,
                            permittedApps = permittedApps,
                            onToggleAppPermission = { pkg ->
                                requireOwnerEdit { viewModel.toggleAppPermission(pkg) }
                            },
                            onGrantAll = {
                                requireOwnerEdit { viewModel.grantAllInstalledApps() }
                            },
                            onRevokeAll = {
                                requireOwnerEdit { viewModel.revokeAllInstalledApps() }
                            }
                        )
                    }

                    composable(ROUTE_PRIVACY) {
                        PrivacySecurityScreen(
                            settings = settings,
                            ownerProfile = ownerProfile,
                            enrollmentState = enrollmentState,
                            speakerAuth = speakerAuth,
                            selfTestResult = selfTestResult,
                            permissions = permissions,
                            batteryPercent = batteryPercent,
                            isEditSessionUnlocked = isEditSessionUnlocked,
                            deviceScreenLockAvailable = deviceScreenLockAvailable,
                            onRunSelfTest = viewModel::runSecuritySelfTest,
                            onRecordEnrollmentSample = {
                                if (ownerProfile != null && enrollmentState.stepIndex == 0) {
                                    requireSecurityAuth("Authenticate to re-enroll your VoiceLock profile") {
                                        viewModel.recordEnrollmentSample()
                                    }
                                } else {
                                    requireOwnerEdit { viewModel.recordEnrollmentSample() }
                                }
                            },
                            onVerifyOwnerNow = viewModel::verifyOwnerVoiceNow,
                            onDeleteVoiceprint = {
                                requireSecurityAuth("Authenticate to remove your VoiceLock profile") {
                                    viewModel.deleteOwnerVoiceprint()
                                }
                            },
                            onSetOwnerLock = { enable ->
                                if (!enable) {
                                    requireSecurityAuth("Authenticate to disable VoiceLock protection") {
                                        viewModel.setOwnerVoiceLock(false)
                                    }
                                } else {
                                    requireOwnerEdit { viewModel.setOwnerVoiceLock(true) }
                                }
                            },
                            onSetVoiceLockStrictMode = { strict ->
                                if (!strict) {
                                    requireSecurityAuth("Authenticate to switch VoiceLock from Strict to Balanced") {
                                        viewModel.setVoiceLockStrictMode(false)
                                    }
                                } else {
                                    requireOwnerEdit { viewModel.setVoiceLockStrictMode(true) }
                                }
                            },
                            onSetVoiceLockConsent = viewModel::setVoiceLockConsent,
                            onSetOwnerEditLock = { enable ->
                                if (enable) {
                                    viewModel.setOwnerEditLock(true)
                                } else {
                                    requireOwnerEdit { viewModel.setOwnerEditLock(false) }
                                }
                            },
                            onUnlockEditSession = { requireOwnerEdit {} },
                            onLockEditSession = viewModel::lockEditSession,
                            onUpdateWakeWord = { word ->
                                requireOwnerEdit { viewModel.updateWakeWord(word) }
                            },
                            onWipeAllVault = {
                                requireSecurityAuth("Authenticate to wipe all VoiceLock & encrypted vault data") {
                                    viewModel.wipeAllVaultData()
                                }
                            },
                            onRequestMicPermission = {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            contactAliases = contactAliases,
                            onSaveContactAlias = { alias, targetName, phoneOrHandle ->
                                requireOwnerEdit { viewModel.saveContactAlias(alias, targetName, phoneOrHandle) }
                            },
                            onDeleteContactAlias = { id ->
                                requireOwnerEdit { viewModel.deleteContactAlias(id) }
                            },
                            onOpenAccessibilitySettings = openAccessibilitySettings,
                            onSetStrictOnDeviceOnly = viewModel::setStrictOnDeviceOnly,
                            onSetFloatingMicSizeDp = viewModel::setFloatingMicSizeDp,
                            onSetFloatingMicIdleOpacity = viewModel::setFloatingMicIdleOpacity,
                            onSetFloatingMicAutoEdgeSnap = viewModel::setFloatingMicAutoEdgeSnap,
                            onExportBackup = viewModel::exportEncryptedBackup,
                            onImportBackup = viewModel::importEncryptedBackup
                        )
                    }
                }
                }
                if (useRail) {
                    AlwaysOnVoiceDock(
                        agentName = settings.wakeWord,
                        isListening = speechState.isListening || speakerAuth.isVerifying,
                        isMicLive = speechState.isMicHardwareActive,
                        isSpeaking = isSpeaking,
                        phase = speechState.phase,
                        isAgentActive = isAgentSessionActive || permissions.backgroundServiceActive || speechState.isListening,
                        voiceLockArmed = settings.ownerVoiceLockEnabled && ownerProfile != null,
                        partialText = speechState.partialText,
                        errorMessage = speechState.errorMessage,
                        onMicClick = triggerVoiceAgent,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .widthIn(max = 520.dp)
                            .padding(horizontal = 24.dp, vertical = 14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AlwaysOnVoiceDock(
    agentName: String,
    isListening: Boolean,
    isMicLive: Boolean,
    isSpeaking: Boolean,
    phase: VoicePipelinePhase,
    isAgentActive: Boolean,
    voiceLockArmed: Boolean,
    partialText: String,
    errorMessage: String?,
    onMicClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalHapticFeedback.current
    val pulseTransition = rememberInfiniteTransition(label = "dock_mic_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isListening) 1.12f else 1.03f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isListening) 650 else 1800),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dock_pulse_scale"
    )
    val inPipeline = phase == VoicePipelinePhase.VERIFYING_SPEAKER ||
        phase == VoicePipelinePhase.UNDERSTANDING ||
        phase == VoicePipelinePhase.EXECUTING

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(
            width = if (isListening) 1.5.dp else 1.dp,
            color = if (isListening) MaterialTheme.colorScheme.primary else ChampagneGold.copy(alpha = 0.55f)
        ),
        shadowElevation = 6.dp,
        modifier = modifier
            .clip(RoundedCornerShape(28.dp))
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onMicClick()
            }
            .testTag("always_on_voice_btn")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = if (isListening || isMicLive) listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.secondary
                                ) else listOf(
                                    ChampagneGold,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                                )
                            )
                        )
                ) {
                    Icon(
                        imageVector = if (isListening || isMicLive) Icons.Rounded.GraphicEq else Icons.Rounded.Mic,
                        contentDescription = "Activate $agentName voice mic",
                        tint = MaterialTheme.colorScheme.background,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            isListening && partialText.isNotBlank() -> "\"$partialText\""
                            isListening -> "Mic Live • Listening..."
                            phase == VoicePipelinePhase.VERIFYING_SPEAKER -> "Verifying speaker & liveness..."
                            phase == VoicePipelinePhase.UNDERSTANDING -> "Understanding command..."
                            phase == VoicePipelinePhase.EXECUTING -> "Executing securely..."
                            phase == VoicePipelinePhase.AWAITING_CONFIRMATION -> "Confirm or Verify Phone Lock"
                            isSpeaking -> "Speaking... Tap mic to interrupt"
                            errorMessage != null -> errorMessage
                            else -> "Tap Mic • Talk to $agentName"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = when {
                            isListening || inPipeline -> MaterialTheme.colorScheme.primary
                            errorMessage != null || phase == VoicePipelinePhase.REJECTED -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            voiceLockArmed && isAgentActive -> "VoiceLock Armed • Foreground Guard Active"
                            voiceLockArmed -> "VoiceLock Armed • Parallel Anti-Spoof Ready"
                            isAgentActive -> "Agent active • Hindi & Indian English ready"
                            else -> "Opens mic & activates agent anywhere"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                color = if (isListening || isMicLive) MaterialTheme.colorScheme.errorContainer
                else if (isAgentActive || isSpeaking || inPipeline) GoldContainer
                else MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (isListening || isMicLive) Icons.Rounded.Mic else Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = if (isListening || isMicLive) MaterialTheme.colorScheme.error
                        else if (isAgentActive || isSpeaking || inPipeline) ChampagneGold
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = when {
                            isListening || isMicLive -> "MIC LIVE"
                            inPipeline -> phase.badgeLabel
                            isSpeaking -> "VOICE"
                            voiceLockArmed -> "LOCKED"
                            isAgentActive -> "ACTIVE"
                            else -> "READY"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isListening || isMicLive) MaterialTheme.colorScheme.error
                        else if (isAgentActive || isSpeaking || inPipeline || voiceLockArmed) ChampagneGold
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
