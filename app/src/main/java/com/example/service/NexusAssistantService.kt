package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.agent.NexusAgentRuntime
import com.example.gesture.DetectedGesture
import com.example.gesture.HandGestureController
import com.example.routines.RoutineTriggerMatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Battery-safe background core service.
 * Holds ZERO CPU WakeLocks, renders the draggable Floating Mic bubble when overlay permission is
 * granted, and activates [NexusAgentRuntime] directly in the background without opening MainActivity.
 */
class NexusAssistantService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var gestureController: HandGestureController
    private lateinit var agentRuntime: NexusAgentRuntime
    private var floatingMicOverlay: FloatingMicOverlay? = null
    private var isInForeground = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    gestureController.updateRegistration(enableProximity = false, enableWristFlick = false)
                    agentRuntime.deactivateAgentSession()
                    _screenLockedTimestamp.value = System.currentTimeMillis()
                }
                Intent.ACTION_SCREEN_ON -> {
                    gestureController.updateRegistration(enableProximity = true, enableWristFlick = false)
                }
            }
        }
    }

    private var lastBluetoothTriggerMs = 0L
    private val bluetoothTriggerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastBluetoothTriggerMs < 10_000L) return

            val deviceName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                ContextCompat.checkSelfPermission(
                    this@NexusAssistantService,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                null
            } else {
                val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                runCatching { device?.name }.getOrNull()
            }

            val match = RoutineTriggerMatcher.findBluetoothMatch(agentRuntime.routines.value, deviceName)
            if (match != null) {
                lastBluetoothTriggerMs = now
                NexusHapticHelper.pulseConfirm(this@NexusAssistantService)
                agentRuntime.runRoutine(match)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        agentRuntime = NexusAgentRuntime.getInstance(applicationContext)
        gestureController = HandGestureController(this)
        gestureController.updateRegistration(enableProximity = true, enableWristFlick = false)

        floatingMicOverlay = FloatingMicOverlay(
            context = this,
            onMicTap = { agentRuntime.onFloatingMicTapped(fromOverlay = true) },
            onSummarizeScreen = { agentRuntime.processTextCommand("summarize this") },
            onReadNotifications = { agentRuntime.processTextCommand("read my notifications") },
            onRunRoutineById = { id ->
                agentRuntime.routines.value.firstOrNull { it.id == id }?.let { routine ->
                    agentRuntime.runRoutine(routine)
                }
            },
            onSleepSession = { agentRuntime.deactivateAgentSession() },
            onDoubleTap = {
                val fav = agentRuntime.pinnedFavorites.value.firstOrNull()
                if (!fav.isNullOrBlank()) {
                    agentRuntime.processTextCommand(fav)
                } else {
                    val topRoutine = NexusAppWidgetProvider.prioritizeRoutines(agentRuntime.routines.value, limit = 1).firstOrNull()
                    if (topRoutine != null) {
                        agentRuntime.runRoutine(topRoutine)
                    } else {
                        agentRuntime.onFloatingMicTapped(fromOverlay = true)
                    }
                }
            },
            onTripleTap = { agentRuntime.deactivateAgentSession() }
        )

        serviceScope.launch {
            agentRuntime.floatingMicVisualState.collect { visualState ->
                floatingMicOverlay?.setVisualState(visualState)
            }
        }

        serviceScope.launch {
            agentRuntime.overlayCaption.collect { caption ->
                floatingMicOverlay?.setCaption(caption)
            }
        }

        serviceScope.launch {
            agentRuntime.settings.collect { cfg ->
                floatingMicOverlay?.updateAppearance(
                    sizeDp = cfg.floatingMicSizeDp,
                    idleOpacity = cfg.floatingMicIdleOpacity,
                    autoEdgeSnap = cfg.floatingMicAutoEdgeSnap
                )
            }
        }

        serviceScope.launch {
            agentRuntime.routines.collect { allRoutines ->
                val prioritized = NexusAppWidgetProvider.prioritizeRoutines(allRoutines, limit = 3)
                floatingMicOverlay?.updateTopRoutines(prioritized.map { it.name to it.id })
                NexusAppWidgetProvider.refreshAllWidgets(this@NexusAssistantService)
                RoutineTriggerScheduler.syncSchedules(this@NexusAssistantService, allRoutines)
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        val btFilter = IntentFilter(BluetoothDevice.ACTION_ACL_CONNECTED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
            runCatching { registerReceiver(bluetoothTriggerReceiver, btFilter, RECEIVER_EXPORTED) }
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenReceiver, filter)
            @Suppress("UnspecifiedRegisterReceiverFlag")
            runCatching { registerReceiver(bluetoothTriggerReceiver, btFilter) }
        }

        serviceScope.launch {
            gestureController.gestures.collect { gesture ->
                if (gesture == DetectedGesture.PROXIMITY_WAVE) {
                    agentRuntime.activateBackgroundSession(fromOverlay = true)
                }
            }
        }
        _isServiceRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                agentRuntime.deactivateAgentSession()
                floatingMicOverlay?.hide()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_LISTEN_BACKGROUND -> {
                if (!ensureForegroundSafe()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                syncOverlayVisibility()
                agentRuntime.activateBackgroundSession(fromOverlay = true)
                return START_STICKY
            }

            ACTION_REFRESH_OVERLAY -> {
                if (!isInForeground && !ensureForegroundSafe()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                syncOverlayVisibility()
                return START_STICKY
            }
        }

        if (!ensureForegroundSafe()) {
            stopSelf()
            return START_NOT_STICKY
        }

        syncOverlayVisibility()
        return START_STICKY
    }

    /**
     * Promotes this service to foreground safely across Android 8–15+.
     * Never falls back to an untyped `startForeground()` on Android 14+ when
     * `foregroundServiceType="microphone"` is declared, avoiding `MissingForegroundServiceTypeException`.
     */
    private fun ensureForegroundSafe(): Boolean {
        val notification = buildNotification()
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (!hasMic) return false
            val started = runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            }.isSuccess
            isInForeground = started
            return started
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (hasMic) {
                val started = runCatching {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                }.isSuccess
                if (started) {
                    isInForeground = true
                    return true
                }
            }
            val fallbackStarted = runCatching {
                startForeground(NOTIFICATION_ID, notification)
            }.isSuccess
            isInForeground = fallbackStarted
            return fallbackStarted
        }

        val started = runCatching {
            startForeground(NOTIFICATION_ID, notification)
        }.isSuccess
        isInForeground = started
        return started
    }

    private fun syncOverlayVisibility() {
        if (Settings.canDrawOverlays(this)) {
            floatingMicOverlay?.show()
            floatingMicOverlay?.setVisualState(agentRuntime.floatingMicVisualState.value)
            floatingMicOverlay?.setCaption(agentRuntime.overlayCaption.value)
        } else {
            floatingMicOverlay?.hide()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep foreground service and floating mic bubble alive after the app window is closed
        syncOverlayVisibility()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        _isServiceRunning.value = false
        isInForeground = false
        floatingMicOverlay?.hide()
        floatingMicOverlay = null
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(bluetoothTriggerReceiver) }
        gestureController.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openDashboardIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            101,
            openDashboardIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val listenBgIntent = Intent(this, NexusAssistantService::class.java).apply {
            action = ACTION_LISTEN_BACKGROUND
        }
        val listenBgPending = PendingIntent.getService(
            this,
            103,
            listenBgIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, NexusAssistantService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            102,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_nexus_tile)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_body))
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Voice Listen", listenBgPending)
            .addAction(0, "Sleep", stopPending)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "nexus_core_channel"
        const val NOTIFICATION_ID = 4096
        const val ACTION_STOP = "com.example.nexus.ACTION_STOP_CORE"
        const val ACTION_REFRESH_OVERLAY = "com.example.nexus.ACTION_REFRESH_OVERLAY"
        const val ACTION_LISTEN_BACKGROUND = "com.example.nexus.ACTION_LISTEN_BACKGROUND"
        const val EXTRA_AUTO_LISTEN = "extra_auto_listen"

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        private val _screenLockedTimestamp = MutableStateFlow(0L)
        val screenLockedTimestamp: StateFlow<Long> = _screenLockedTimestamp.asStateFlow()

        fun start(context: Context) {
            val hasMic = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !hasMic) {
                return
            }
            val intent = Intent(context, NexusAssistantService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun refreshOverlay(context: Context) {
            if (!_isServiceRunning.value) return
            val intent = Intent(context, NexusAssistantService::class.java).apply {
                action = ACTION_REFRESH_OVERLAY
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            if (!_isServiceRunning.value) return
            val intent = Intent(context, NexusAssistantService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
