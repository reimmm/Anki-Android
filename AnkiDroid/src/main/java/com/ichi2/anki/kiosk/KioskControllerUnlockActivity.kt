// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.DeckPicker
import com.ichi2.anki.Reviewer
import com.ichi2.anki.stealth.LockScreenAodStudyActivity
import com.ichi2.anki.stealth.StealthStudyManager
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Brief handoff activity launched by [KioskAccessibilityService] when the registered controller
 * unlock key is pressed on the lock screen. Dismisses the keyguard when Extend Unlock (Smart Lock)
 * or a non-secure lock screen is active, or displays AnkiDroid over the lock screen otherwise,
 * and opens the last selected deck directly in the Reviewer (or DeckPicker if no cards are due).
 */
class KioskControllerUnlockActivity : AppCompatActivity() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var launchedTarget = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }

        acquireBriefWakeLock()
        proceedToUnlockAndLaunch()
    }

    override fun onDestroy() {
        releaseWakeLock()
        super.onDestroy()
    }

    private fun acquireBriefWakeLock() {
        runCatching {
            val pm = getSystemService(POWER_SERVICE) as? PowerManager ?: return

            @Suppress("DEPRECATION")
            val wl =
                pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "$packageName:controller_unlock",
                )
            wl.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = wl
        }.onFailure { e ->
            Timber.w(e, "Failed to acquire brief wake lock for controller unlock")
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let {
                if (it.isHeld) it.release()
            }
        }
        wakeLock = null
    }

    private fun proceedToUnlockAndLaunch() {
        val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        if (km == null || !km.isKeyguardLocked) {
            launchLastDeckAndFinish(showOverLockScreen = false)
            return
        }

        if (StealthStudyManager.getSettings(this).lockScreenAodEnabled) {
            LockScreenAodStudyActivity.launch(this)
            finish()
            return
        }

        // When Extend Unlock (Smart Lock) is active or no PIN/biometric is set, isDeviceLocked is
        // false even while the lock screen is shown, so requestDismissKeyguard dismisses it cleanly.
        if (!km.isDeviceLocked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        launchLastDeckAndFinish(showOverLockScreen = false)
                    }

                    override fun onDismissCancelled() {
                        launchLastDeckAndFinish(showOverLockScreen = true)
                    }

                    override fun onDismissError() {
                        launchLastDeckAndFinish(showOverLockScreen = true)
                    }
                },
            )
        } else {
            // Secure lock screen without Extend Unlock: show the last deck over the lock screen
            // so the user can resume study immediately with the controller.
            launchLastDeckAndFinish(showOverLockScreen = true)
        }
    }

    private fun launchLastDeckAndFinish(showOverLockScreen: Boolean) {
        if (launchedTarget || isFinishing) return
        launchedTarget = true
        lifecycleScope.launch {
            val hasDueCards =
                runCatching {
                    withCol { sched.counts().count() > 0 }
                }.onFailure { e ->
                    Timber.w(e, "Could not inspect due card count; opening DeckPicker")
                }.getOrDefault(false)

            val deckPickerIntent =
                Intent(this@KioskControllerUnlockActivity, DeckPicker::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(KioskControllerUnlockManager.EXTRA_SHOW_OVER_LOCK_SCREEN, showOverLockScreen)
                }

            runCatching {
                if (hasDueCards) {
                    val reviewerIntent =
                        Reviewer.getIntent(this@KioskControllerUnlockActivity).apply {
                            action = Intent.ACTION_VIEW
                            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            putExtra(KioskControllerUnlockManager.EXTRA_SHOW_OVER_LOCK_SCREEN, showOverLockScreen)
                        }
                    startActivities(arrayOf(deckPickerIntent, reviewerIntent))
                } else {
                    startActivity(deckPickerIntent)
                }
            }.onFailure { e ->
                Timber.e(e, "Failed to launch AnkiDroid from controller unlock")
            }
            finish()
        }
    }

    companion object {
        private const val WAKE_LOCK_TIMEOUT_MS = 3_000L

        fun launch(context: Context) {
            runCatching {
                val intent =
                    Intent(context, KioskControllerUnlockActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_NO_ANIMATION,
                        )
                    }
                context.startActivity(intent)
            }.onFailure { e ->
                Timber.e(e, "Failed to start KioskControllerUnlockActivity")
            }
        }
    }
}
