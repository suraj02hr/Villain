package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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
import com.example.gesture.DetectedGesture
import com.example.gesture.HandGestureController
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
 * Holds ZERO CPU WakeLocks, renders the draggable Floating Home Mic logo when overlay
 * permission is granted, and wakes Nexus voice listening instantly on tap or wave.
 */
class NexusAssistantService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var gestureController: HandGestureController
    private var floatingMicOverlay: FloatingMicOverlay? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    gestureController.updateRegistration(enableProximity = false, enableWristFlick = false)
                    _screenLockedTimestamp.value = System.currentTimeMillis()
                }
                Intent.ACTION_SCREEN_ON -> {
                    gestureController.updateRegistration(enableProximity = true, enableWristFlick = false)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        gestureController = HandGestureController(this)
        gestureController.updateRegistration(enableProximity = true, enableWristFlick = false)

        floatingMicOverlay = FloatingMicOverlay(this) {
            launchVoiceListenFromBackground()
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(screenReceiver, filter)
        }

        serviceScope.launch {
            gestureController.gestures.collect { gesture ->
                if (gesture == DetectedGesture.PROXIMITY_WAVE) {
                    launchVoiceListenFromBackground()
                }
            }
        }
        _isServiceRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            floatingMicOverlay?.hide()
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasMic) {
            runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            }.onFailure {
                startForeground(NOTIFICATION_ID, notification)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (Settings.canDrawOverlays(this)) {
            floatingMicOverlay?.show()
        } else {
            floatingMicOverlay?.hide()
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep foreground service and floating mic bubble alive after the app window is closed
        if (Settings.canDrawOverlays(this)) {
            floatingMicOverlay?.show()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        _isServiceRunning.value = false
        floatingMicOverlay?.hide()
        floatingMicOverlay = null
        runCatching { unregisterReceiver(screenReceiver) }
        gestureController.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun launchVoiceListenFromBackground() {
        val launchIntent = Intent(this@NexusAssistantService, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra(EXTRA_AUTO_LISTEN, true)
        }
        runCatching { startActivity(launchIntent) }
    }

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
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_AUTO_LISTEN, true)
        }
        val openPending = PendingIntent.getActivity(
            this,
            101,
            openIntent,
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
            .addAction(0, "Voice Listen", openPending)
            .addAction(0, "Sleep", stopPending)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "nexus_core_channel"
        const val NOTIFICATION_ID = 4096
        const val ACTION_STOP = "com.example.nexus.ACTION_STOP_CORE"
        const val ACTION_REFRESH_OVERLAY = "com.example.nexus.ACTION_REFRESH_OVERLAY"
        const val EXTRA_AUTO_LISTEN = "extra_auto_listen"

        private val _isServiceRunning = MutableStateFlow(false)
        val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

        private val _screenLockedTimestamp = MutableStateFlow(0L)
        val screenLockedTimestamp: StateFlow<Long> = _screenLockedTimestamp.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, NexusAssistantService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun refreshOverlay(context: Context) {
            val intent = Intent(context, NexusAssistantService::class.java).apply {
                action = ACTION_REFRESH_OVERLAY
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, NexusAssistantService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
