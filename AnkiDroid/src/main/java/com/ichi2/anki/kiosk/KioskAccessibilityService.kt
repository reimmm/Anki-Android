// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import com.ichi2.anki.stealth.LockScreenAodStudyActivity
import com.ichi2.anki.stealth.StealthStudyManager
import timber.log.Timber

/**
 * Lightweight AccessibilityService used exclusively for:
 * 1. Biometric-friendly screen locking via [GLOBAL_ACTION_LOCK_SCREEN] (Android 9+), which keeps
 *    fingerprint, face unlock, and Extend Unlock (Smart Lock) working unlike `dpm.lockNow()`.
 * 2. Detecting the user's registered Bluetooth controller + key on the lock screen to dismiss
 *    keyguard / show AnkiDroid and open the last studied deck while sharing the same button with
 *    in-app shortcuts (such as Auto Advance) when unlocked or studying.
 * 3. Triggering gentle study nudges on device unlock (`ACTION_USER_PRESENT`) and when opening
 *    user-selected target apps (`TYPE_WINDOW_STATE_CHANGED`, package name only, no window content).
 */
class KioskAccessibilityService : AccessibilityService() {
    private var lastTriggerElapsedMs: Long = 0L
    private var consumedUnlockKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN
    private var consumedUnlockAtMs: Long = 0L
    private var userPresentReceiverRegistered = false

    private val userPresentReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent?,
            ) {
                if (intent?.action == Intent.ACTION_USER_PRESENT) {
                    StudyNudgeManager.onDeviceUnlocked(context)
                }
            }
        }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        registerUserPresentReceiver()
        Timber.i("KioskAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg.isBlank() || pkg == packageName) return
        StudyNudgeManager.onForegroundPackageChanged(this, pkg)
    }

    override fun onInterrupt() {
        // No ongoing feedback to interrupt.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        unregisterUserPresentReceiver()
        if (instance === this) {
            instance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        unregisterUserPresentReceiver()
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    private fun registerUserPresentReceiver() {
        if (userPresentReceiverRegistered) return
        runCatching {
            ContextCompat.registerReceiver(
                this,
                userPresentReceiver,
                IntentFilter(Intent.ACTION_USER_PRESENT),
                ContextCompat.RECEIVER_EXPORTED,
            )
            userPresentReceiverRegistered = true
        }.onFailure { e ->
            Timber.w(e, "Failed to register ACTION_USER_PRESENT receiver")
        }
    }

    private fun unregisterUserPresentReceiver() {
        if (!userPresentReceiverRegistered) return
        runCatching {
            unregisterReceiver(userPresentReceiver)
        }
        userPresentReceiverRegistered = false
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val binding = KioskControllerUnlockManager.getBinding(this) ?: return false
        val now = SystemClock.elapsedRealtime()

        // Consume repeats and the matching ACTION_UP from the unlock press so the newly opened
        // Reviewer does not immediately toggle Auto Advance on that same button press.
        if (consumedUnlockKeyCode == event.keyCode && now - consumedUnlockAtMs < CONSUME_RELEASE_WINDOW_MS) {
            if (event.action == KeyEvent.ACTION_UP) {
                consumedUnlockKeyCode = KeyEvent.KEYCODE_UNKNOWN
                consumedUnlockAtMs = 0L
            }
            return true
        }

        // Only intercept while the Android lock screen is active and AnkiDroid is not already
        // resumed in the foreground (so the key continues working as Auto Advance during review).
        val keyguardManager = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        if (!keyguardManager.isKeyguardLocked || KioskControllerUnlockManager.isAnkiInForeground()) {
            return false
        }

        if (!KioskControllerUnlockManager.matches(binding, event)) {
            return false
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.repeatCount == 0 && now - lastTriggerElapsedMs >= UNLOCK_DEBOUNCE_MS) {
                lastTriggerElapsedMs = now
                consumedUnlockKeyCode = event.keyCode
                consumedUnlockAtMs = now
                if (StealthStudyManager.getSettings(this).lockScreenAodEnabled) {
                    Timber.i("Registered controller unlock key pressed (%s); launching AOD lock-screen study", binding.formatDisplayLabel())
                    LockScreenAodStudyActivity.launch(this)
                } else {
                    Timber.i("Registered controller unlock key pressed (%s); launching last deck", binding.formatDisplayLabel())
                    KioskControllerUnlockActivity.launch(this)
                }
            }
            return true
        }

        return false
    }

    companion object {
        private const val UNLOCK_DEBOUNCE_MS = 600L
        private const val CONSUME_RELEASE_WINDOW_MS = 1_500L

        @Volatile
        private var instance: KioskAccessibilityService? = null

        fun isRunning(): Boolean = instance != null

        fun performBiometricFriendlyLock(): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            val service = instance ?: return false
            return runCatching {
                service.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
            }.onFailure { e ->
                Timber.w(e, "Failed to perform GLOBAL_ACTION_LOCK_SCREEN")
            }.getOrDefault(false)
        }

        fun openAccessibilitySettings(context: Context): Boolean =
            runCatching {
                val intent =
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                context.startActivity(intent)
                true
            }.onFailure { e ->
                Timber.w(e, "Failed to open Accessibility settings")
            }.getOrDefault(false)
    }
}
