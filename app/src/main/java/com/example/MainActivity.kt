package com.example

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Home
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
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
import com.example.service.NexusAssistantService
import com.example.ui.NexusViewModel
import com.example.ui.screens.AgentHomeScreen
import com.example.ui.screens.AppPermissionsScreen
import com.example.ui.screens.IntroSplashScreen
import com.example.ui.screens.PrivacySecurityScreen
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.GoldContainer
import com.example.ui.theme.NexusTheme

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        handleIntentTrigger(intent)

        setContent {
            NexusTheme {
                var showIntro by rememberSaveable { mutableStateOf(true) }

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
    val context = LocalContext.current
    var deviceScreenLockAvailable by remember { mutableStateOf(viewModel.isDeviceScreenLockSet()) }
    var pendingOwnerEditAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSystemSnapshot()
                viewModel.loadInstalledApps()
                deviceScreenLockAvailable = viewModel.isDeviceScreenLockSet()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val deviceCredentialLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val pending = pendingOwnerEditAction
        pendingOwnerEditAction = null
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.unlockEditSession()
            pending?.invoke()
        }
    }

    val requireOwnerEdit: (() -> Unit) -> Unit = { action ->
        val needsGate = settings.ownerEditLockEnabled &&
            !isEditSessionUnlocked &&
            viewModel.isDeviceScreenLockSet()
        if (!needsGate) {
            action()
        } else {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            @Suppress("DEPRECATION")
            val confirmIntent = km?.createConfirmDeviceCredentialIntent(
                "Owner Verification",
                "Confirm your phone PIN, pattern, or biometric to edit Nexus."
            )
            if (confirmIntent != null) {
                pendingOwnerEditAction = action
                deviceCredentialLauncher.launch(confirmIntent)
            } else {
                viewModel.unlockEditSession()
                action()
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshSystemSnapshot()
        if (granted) viewModel.toggleListening()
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

    LaunchedEffect(Unit) {
        viewModel.refreshSystemSnapshot()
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
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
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
                            onRunCommand = viewModel::processTextCommand,
                            onVerifyOwnerNow = viewModel::verifyOwnerVoiceNow,
                            onLockSession = viewModel::lockVoiceSession,
                            onUpdateWakeWord = { word ->
                                requireOwnerEdit { viewModel.updateWakeWord(word) }
                            },
                            onToggleBackgroundService = { enable ->
                                requireOwnerEdit { viewModel.toggleBackgroundService(enable) }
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
                            }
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
                                requireOwnerEdit { viewModel.recordEnrollmentSample() }
                            },
                            onVerifyOwnerNow = viewModel::verifyOwnerVoiceNow,
                            onDeleteVoiceprint = {
                                requireOwnerEdit { viewModel.deleteOwnerVoiceprint() }
                            },
                            onSetOwnerLock = { enable ->
                                requireOwnerEdit { viewModel.setOwnerVoiceLock(enable) }
                            },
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
                            onOpenAccessibilitySettings = viewModel::openAccessibilitySettings,
                            onWipeAllVault = {
                                requireOwnerEdit { viewModel.wipeAllVaultData() }
                            },
                            onRequestMicPermission = {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        )
                    }
                }
            }
        }
    }
}
