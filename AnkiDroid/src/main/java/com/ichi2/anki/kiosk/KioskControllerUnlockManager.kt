// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.view.KeyEvent
import android.view.WindowManager
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages registration and matching for a specific hardware controller + key combination
 * that unlocks the Android lock screen (via Extend Unlock or show-when-locked fallback)
 * and opens the last studied Anki deck without triggering Auto Advance on the unlock press.
 */
object KioskControllerUnlockManager {
    private const val PREFS_NAME = "kiosk_state"
    private const val KEY_UNLOCK_KEY_CODE = "controller_unlock_key_code"
    private const val KEY_UNLOCK_VENDOR_ID = "controller_unlock_vendor_id"
    private const val KEY_UNLOCK_PRODUCT_ID = "controller_unlock_product_id"
    private const val KEY_UNLOCK_DEVICE_NAME = "controller_unlock_device_name"
    private const val KEY_UNLOCK_DEVICE_DESCRIPTOR = "controller_unlock_device_descriptor"

    const val EXTRA_SHOW_OVER_LOCK_SCREEN = "com.ichi2.anki.kiosk.EXTRA_SHOW_OVER_LOCK_SCREEN"

    private val resumedAnkiActivityCount = AtomicInteger(0)

    data class ControllerUnlockBinding(
        val keyCode: Int,
        val vendorId: Int,
        val productId: Int,
        val deviceName: String,
        val deviceDescriptor: String,
    ) {
        fun formatDisplayLabel(): String {
            val keyLabel = KeyEvent.keyCodeToString(keyCode).removePrefix("KEYCODE_")
            val name = deviceName.ifBlank { "Controller" }
            return "$name / $keyLabel"
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getBinding(context: Context): ControllerUnlockBinding? {
        val p = prefs(context)
        val keyCode = p.getInt(KEY_UNLOCK_KEY_CODE, KeyEvent.KEYCODE_UNKNOWN)
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN) return null
        return ControllerUnlockBinding(
            keyCode = keyCode,
            vendorId = p.getInt(KEY_UNLOCK_VENDOR_ID, 0),
            productId = p.getInt(KEY_UNLOCK_PRODUCT_ID, 0),
            deviceName = p.getString(KEY_UNLOCK_DEVICE_NAME, "").orEmpty(),
            deviceDescriptor = p.getString(KEY_UNLOCK_DEVICE_DESCRIPTOR, "").orEmpty(),
        )
    }

    /**
     * Registers the hardware controller and key code from [event] as the lock-screen unlock trigger.
     * Rejects virtual keyboards or unknown keys so only an actual external controller is stored.
     */
    fun registerBinding(
        context: Context,
        event: KeyEvent,
    ): ControllerUnlockBinding? {
        if (event.keyCode == KeyEvent.KEYCODE_UNKNOWN) return null
        val device = event.device ?: return null
        if (device.isVirtual || event.deviceId <= 0) return null
        val binding =
            ControllerUnlockBinding(
                keyCode = event.keyCode,
                vendorId = device.vendorId,
                productId = device.productId,
                deviceName = device.name.orEmpty(),
                deviceDescriptor = device.descriptor.orEmpty(),
            )
        saveBinding(context, binding)
        return binding
    }

    @VisibleForTesting
    internal fun saveBinding(
        context: Context,
        binding: ControllerUnlockBinding,
    ) {
        prefs(context).edit {
            putInt(KEY_UNLOCK_KEY_CODE, binding.keyCode)
            putInt(KEY_UNLOCK_VENDOR_ID, binding.vendorId)
            putInt(KEY_UNLOCK_PRODUCT_ID, binding.productId)
            putString(KEY_UNLOCK_DEVICE_NAME, binding.deviceName)
            putString(KEY_UNLOCK_DEVICE_DESCRIPTOR, binding.deviceDescriptor)
        }
    }

    fun clearBinding(context: Context) {
        prefs(context).edit {
            remove(KEY_UNLOCK_KEY_CODE)
            remove(KEY_UNLOCK_VENDOR_ID)
            remove(KEY_UNLOCK_PRODUCT_ID)
            remove(KEY_UNLOCK_DEVICE_NAME)
            remove(KEY_UNLOCK_DEVICE_DESCRIPTOR)
        }
    }

    fun matches(
        binding: ControllerUnlockBinding,
        event: KeyEvent,
    ): Boolean {
        val device = event.device ?: return false
        return matchesDevice(
            binding = binding,
            keyCode = event.keyCode,
            vendorId = device.vendorId,
            productId = device.productId,
            deviceName = device.name.orEmpty(),
            deviceDescriptor = device.descriptor.orEmpty(),
            isVirtual = device.isVirtual,
            deviceId = event.deviceId,
        )
    }

    @VisibleForTesting
    internal fun matchesDevice(
        binding: ControllerUnlockBinding,
        keyCode: Int,
        vendorId: Int,
        productId: Int,
        deviceName: String,
        deviceDescriptor: String,
        isVirtual: Boolean,
        deviceId: Int = 1,
    ): Boolean {
        if (isVirtual || deviceId <= 0) return false
        if (keyCode != binding.keyCode) return false
        if (binding.vendorId != 0 || binding.productId != 0) {
            return vendorId == binding.vendorId && productId == binding.productId
        }
        if (binding.deviceDescriptor.isNotEmpty() && deviceDescriptor.isNotEmpty()) {
            return deviceDescriptor == binding.deviceDescriptor
        }
        if (binding.deviceName.isNotEmpty()) {
            return deviceName == binding.deviceName
        }
        return false
    }

    fun onAnkiActivityResumed() {
        resumedAnkiActivityCount.incrementAndGet()
    }

    fun onAnkiActivityPaused() {
        resumedAnkiActivityCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
    }

    fun isAnkiInForeground(): Boolean = resumedAnkiActivityCount.get() > 0

    fun applyLockScreenFlagsIfNeeded(
        activity: Activity,
        intent: Intent?,
    ): Boolean {
        val showOverLockScreen = intent?.getBooleanExtra(EXTRA_SHOW_OVER_LOCK_SCREEN, false) == true
        if (!showOverLockScreen) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            activity.setShowWhenLocked(true)
            activity.setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            activity.window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        return true
    }

    fun clearLockScreenFlags(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            activity.setShowWhenLocked(false)
            activity.setTurnScreenOn(false)
        } else {
            @Suppress("DEPRECATION")
            activity.window.clearFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
    }

    fun showControllerKeyCaptureDialog(
        context: Context,
        onChanged: () -> Unit,
    ) {
        val existing = getBinding(context)
        val builder =
            AlertDialog
                .Builder(context)
                .setTitle(R.string.kiosk_controller_capture_title)
                .setMessage(R.string.kiosk_controller_capture_message)
                .setNegativeButton(R.string.dialog_cancel, null)

        if (existing != null) {
            builder.setNeutralButton(R.string.kiosk_controller_capture_clear) { _, _ ->
                clearBinding(context)
                showThemedToast(context, R.string.kiosk_controller_capture_cleared_toast, false)
                onChanged()
            }
        }

        val captureDialog = builder.create()
        captureDialog.setOnKeyListener { dialog, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                return@setOnKeyListener false
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val registered = registerBinding(context, event)
                if (registered != null) {
                    showThemedToast(
                        context,
                        context.getString(R.string.kiosk_controller_capture_saved_toast, registered.formatDisplayLabel()),
                        false,
                    )
                    dialog.dismiss()
                    onChanged()
                } else {
                    showThemedToast(context, R.string.kiosk_controller_capture_invalid_toast, false)
                }
                return@setOnKeyListener true
            }
            event.action == KeyEvent.ACTION_UP
        }
        captureDialog.show()
    }

    @VisibleForTesting
    internal fun resetForegroundCountForTesting() {
        resumedAnkiActivityCount.set(0)
    }
}
