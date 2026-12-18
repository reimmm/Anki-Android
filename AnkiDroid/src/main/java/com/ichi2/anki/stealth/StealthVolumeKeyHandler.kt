// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import androidx.annotation.VisibleForTesting
import com.ichi2.anki.kiosk.KioskControllerUnlockManager
import java.util.Locale

/**
 * Intercepts built-in phone Volume Up / Down hardware buttons for pocket-blind studying
 * (fallback when an external 8BitDo controller runs out of battery), while ignoring external
 * Bluetooth AVRCP / headset / controller volume keys so Huawei Eyewear swipe volume stays intact.
 *
 * Mapping:
 * - Volume Up short press   : Show Answer (front) / Good (back)
 * - Volume Up long press    : Cycle Auto Advance (Dead-Man -> Normal -> OFF)
 * - Volume Down short press : Show Answer (front) / Again (back)
 * - Volume Down long press  : Undo or Replay Media (configurable)
 */
class StealthVolumeKeyHandler(
    private val context: Context,
    private val onCommand: (VolumeCommand) -> Unit,
) {
    enum class VolumeCommand {
        SHOW_ANSWER,
        ANSWER_GOOD,
        ANSWER_AGAIN,
        TOGGLE_AUTO_ADVANCE,
        UNDO,
        REPLAY_MEDIA,
    }

    private val handler = Handler(Looper.getMainLooper())
    private var activeKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN
    private var longPressFired: Boolean = false
    private var pendingLongPressRunnable: Runnable? = null

    fun onKeyEvent(
        event: KeyEvent,
        isActive: Boolean,
        isShowingAnswer: Boolean,
        downLongAction: StealthStudyManager.VolumeDownLongAction,
    ): Boolean {
        if (!isActive || !isBuiltInVolumeKey(context, event)) {
            return false
        }

        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    cancelPending()
                    activeKeyCode = event.keyCode
                    longPressFired = false
                    val command =
                        when (event.keyCode) {
                            KeyEvent.KEYCODE_VOLUME_UP -> VolumeCommand.TOGGLE_AUTO_ADVANCE
                            KeyEvent.KEYCODE_VOLUME_DOWN ->
                                when (downLongAction) {
                                    StealthStudyManager.VolumeDownLongAction.UNDO -> VolumeCommand.UNDO
                                    StealthStudyManager.VolumeDownLongAction.REPLAY_MEDIA -> VolumeCommand.REPLAY_MEDIA
                                }
                            else -> null
                        }
                    if (command != null) {
                        val runnable =
                            Runnable {
                                if (activeKeyCode == event.keyCode && !longPressFired) {
                                    longPressFired = true
                                    onCommand(command)
                                }
                            }
                        pendingLongPressRunnable = runnable
                        handler.postDelayed(runnable, LONG_PRESS_MS)
                    }
                }
                true
            }
            KeyEvent.ACTION_UP -> {
                val matchedKey = activeKeyCode == event.keyCode
                val wasLongPress = longPressFired
                cancelPending()
                if (matchedKey && !wasLongPress) {
                    val shortCommand =
                        when (event.keyCode) {
                            KeyEvent.KEYCODE_VOLUME_UP ->
                                if (isShowingAnswer) VolumeCommand.ANSWER_GOOD else VolumeCommand.SHOW_ANSWER
                            KeyEvent.KEYCODE_VOLUME_DOWN ->
                                if (isShowingAnswer) VolumeCommand.ANSWER_AGAIN else VolumeCommand.SHOW_ANSWER
                            else -> null
                        }
                    if (shortCommand != null) {
                        onCommand(shortCommand)
                    }
                }
                true
            }
            else -> {
                // Consume KEYCODE_VOLUME_* cancellation cleanly so system volume does not shift mid-press.
                cancelPending()
                true
            }
        }
    }

    fun cancelPending() {
        pendingLongPressRunnable?.let { handler.removeCallbacks(it) }
        pendingLongPressRunnable = null
        activeKeyCode = KeyEvent.KEYCODE_UNKNOWN
        longPressFired = false
    }

    companion object {
        internal const val LONG_PRESS_MS = 450L

        fun isVolumeMappingActive(
            mode: StealthStudyManager.VolumeButtonsMode,
            stealthScreenMode: StealthStudyManager.StealthScreenMode,
        ): Boolean =
            when (mode) {
                StealthStudyManager.VolumeButtonsMode.ALWAYS -> true
                StealthStudyManager.VolumeButtonsMode.STEALTH_ONLY ->
                    stealthScreenMode != StealthStudyManager.StealthScreenMode.NONE
                StealthStudyManager.VolumeButtonsMode.OFF -> false
            }

        @VisibleForTesting
        internal fun isBuiltInVolumeKey(
            context: Context,
            event: KeyEvent,
        ): Boolean {
            if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) {
                return false
            }
            // Do not hijack a button explicitly registered as external controller unlock key.
            val unlockBinding = KioskControllerUnlockManager.getBinding(context)
            if (unlockBinding != null && KioskControllerUnlockManager.matches(unlockBinding, event)) {
                return false
            }
            val device = event.device
            return isBuiltInInputDevice(device)
        }

        internal fun isBuiltInInputDevice(device: InputDevice?): Boolean {
            if (device == null) return true
            if (device.isVirtual) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return !device.isExternal
            }
            val lowerName = device.name.orEmpty().lowercase(Locale.ROOT)
            if (lowerName.contains("avrcp") || lowerName.contains("bluetooth")) {
                return false
            }
            if (device.vendorId != 0 && device.productId != 0) {
                return false
            }
            return true
        }
    }
}
