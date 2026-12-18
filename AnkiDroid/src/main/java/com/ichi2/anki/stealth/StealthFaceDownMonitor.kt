// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import kotlin.math.abs

/**
 * Monitors device orientation using [Sensor.TYPE_GRAVITY] (or low-pass filtered
 * [Sensor.TYPE_ACCELEROMETER]) so:
 * 1. Placing the phone face-down enables OLED blackout stealth mode (after a debounce window).
 * 2. Lifting / flipping the phone face-up from face-down immediately stops study and locks
 *    the Android screen, letting it look like checking a locked watch/clock screen.
 */
class StealthFaceDownMonitor(
    context: Context,
    private val onEnterFaceDown: () -> Unit,
    private val onLiftToLock: () -> Unit,
) : SensorEventListener {
    @VisibleForTesting
    internal enum class State {
        IDLE,
        FACE_DOWN,
        LOCKED_UNTIL_RESET,
    }

    private val sensorManager = context.applicationContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var isStarted = false
    private var useAccelerometerFilter = false
    private var hasGravitySample = false
    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = 0f

    @VisibleForTesting
    internal var state: State = State.IDLE
        private set
    private var candidateEnterSinceMs: Long = 0L
    private var candidateLiftSinceMs: Long = 0L

    fun start() {
        if (isStarted) return
        val sm = sensorManager ?: return
        val gravitySensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
        val targetSensor = gravitySensor ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        useAccelerometerFilter = gravitySensor == null
        resetState()
        isStarted = sm.registerListener(this, targetSensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() {
        if (isStarted) {
            sensorManager?.unregisterListener(this)
            isStarted = false
        }
        resetState()
    }

    private fun resetState() {
        state = State.IDLE
        candidateEnterSinceMs = 0L
        candidateLiftSinceMs = 0L
        hasGravitySample = false
        gravityX = 0f
        gravityY = 0f
        gravityZ = 0f
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val e = event ?: return
        if (e.values.size < 3) return
        val x: Float
        val y: Float
        val z: Float
        if (useAccelerometerFilter) {
            if (!hasGravitySample) {
                gravityX = e.values[0]
                gravityY = e.values[1]
                gravityZ = e.values[2]
                hasGravitySample = true
            } else {
                gravityX = ACCEL_ALPHA * gravityX + (1f - ACCEL_ALPHA) * e.values[0]
                gravityY = ACCEL_ALPHA * gravityY + (1f - ACCEL_ALPHA) * e.values[1]
                gravityZ = ACCEL_ALPHA * gravityZ + (1f - ACCEL_ALPHA) * e.values[2]
            }
            x = gravityX
            y = gravityY
            z = gravityZ
        } else {
            x = e.values[0]
            y = e.values[1]
            z = e.values[2]
        }
        processSample(x, y, z, SystemClock.elapsedRealtime())
    }

    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int,
    ) {
        // No-op
    }

    @VisibleForTesting
    internal fun processSample(
        x: Float,
        y: Float,
        z: Float,
        timestampMs: Long,
    ) {
        when (state) {
            State.IDLE -> {
                val isFaceDownNow = z <= FACE_DOWN_Z_THRESHOLD && abs(x) <= MAX_XY_TILT && abs(y) <= MAX_XY_TILT
                if (isFaceDownNow) {
                    if (candidateEnterSinceMs == 0L) {
                        candidateEnterSinceMs = timestampMs
                    } else if (timestampMs - candidateEnterSinceMs >= ENTER_DEBOUNCE_MS) {
                        state = State.FACE_DOWN
                        candidateEnterSinceMs = 0L
                        candidateLiftSinceMs = 0L
                        onEnterFaceDown()
                    }
                } else {
                    candidateEnterSinceMs = 0L
                }
            }
            State.FACE_DOWN -> {
                if (z >= LIFT_UP_Z_THRESHOLD) {
                    if (candidateLiftSinceMs == 0L) {
                        candidateLiftSinceMs = timestampMs
                    } else if (timestampMs - candidateLiftSinceMs >= LIFT_DEBOUNCE_MS) {
                        state = State.LOCKED_UNTIL_RESET
                        candidateLiftSinceMs = 0L
                        onLiftToLock()
                    }
                } else {
                    candidateLiftSinceMs = 0L
                }
            }
            State.LOCKED_UNTIL_RESET -> Unit
        }
    }

    companion object {
        private const val ACCEL_ALPHA = 0.8f
        internal const val FACE_DOWN_Z_THRESHOLD = -7.5f
        internal const val MAX_XY_TILT = 4.8f
        internal const val LIFT_UP_Z_THRESHOLD = -2.5f
        internal const val ENTER_DEBOUNCE_MS = 350L
        internal const val LIFT_DEBOUNCE_MS = 150L
    }
}
