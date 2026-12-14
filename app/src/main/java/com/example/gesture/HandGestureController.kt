package com.example.gesture

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlin.math.abs
import kotlin.math.sqrt

enum class DetectedGesture(val label: String, val defaultActionDesc: String) {
    PROXIMITY_WAVE("Proximity Wave", "Wake & Listen"),
    WRIST_FLICK("Wrist Flick", "Toggle Flashlight"),
    AIR_SWIPE_LEFT("Air Swipe Left", "Navigate Back"),
    AIR_SWIPE_RIGHT("Air Swipe Right", "Open Quick Controls"),
    AIR_PALM_HOLD("Air Palm Hold", "Trigger Voice Core")
}

/**
 * Low-power hardware sensor gesture detector (Proximity Wave + Wrist Flick).
 * Uses SENSOR_DELAY_NORMAL and zero wake-locks to protect device battery.
 */
class HandGestureController(context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val proximitySensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
    private val accelSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val _gestures = MutableSharedFlow<DetectedGesture>(extraBufferCapacity = 8)
    val gestures: SharedFlow<DetectedGesture> = _gestures.asSharedFlow()

    private var proximityEnabled = false
    private var wristFlickEnabled = false

    private var nearEnteredAt = 0L
    private var lastProximityTriggerAt = 0L
    private var lastFlickTriggerAt = 0L
    private var lastAccelMag = 9.81f

    val hasProximitySensor: Boolean get() = proximitySensor != null
    val hasAccelSensor: Boolean get() = accelSensor != null

    fun updateRegistration(enableProximity: Boolean, enableWristFlick: Boolean) {
        if (enableProximity != proximityEnabled) {
            proximityEnabled = enableProximity
            if (enableProximity && proximitySensor != null) {
                sensorManager.registerListener(this, proximitySensor, SensorManager.SENSOR_DELAY_NORMAL)
            } else if (proximitySensor != null) {
                sensorManager.unregisterListener(this, proximitySensor)
            }
        }
        if (enableWristFlick != wristFlickEnabled) {
            wristFlickEnabled = enableWristFlick
            if (enableWristFlick && accelSensor != null) {
                sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_NORMAL)
            } else if (accelSensor != null) {
                sensorManager.unregisterListener(this, accelSensor)
            }
        }
    }

    fun release() {
        sensorManager.unregisterListener(this)
        proximityEnabled = false
        wristFlickEnabled = false
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        val now = System.currentTimeMillis()
        when (event.sensor.type) {
            Sensor.TYPE_PROXIMITY -> {
                val maxRange = event.sensor.maximumRange.coerceAtLeast(1f)
                val dist = event.values.firstOrNull() ?: return
                val isNear = dist < (maxRange * 0.6f)
                if (isNear) {
                    if (nearEnteredAt == 0L) nearEnteredAt = now
                } else if (nearEnteredAt > 0L) {
                    val holdMs = now - nearEnteredAt
                    nearEnteredAt = 0L
                    if (holdMs in 40L..950L && (now - lastProximityTriggerAt) > 1200L) {
                        lastProximityTriggerAt = now
                        _gestures.tryEmit(DetectedGesture.PROXIMITY_WAVE)
                    }
                }
            }

            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val mag = sqrt(x * x + y * y + z * z)
                val delta = abs(mag - lastAccelMag)
                lastAccelMag = mag
                if (delta > 13.5f && abs(x) > 10.5f && (now - lastFlickTriggerAt) > 1400L) {
                    lastFlickTriggerAt = now
                    _gestures.tryEmit(DetectedGesture.WRIST_FLICK)
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
