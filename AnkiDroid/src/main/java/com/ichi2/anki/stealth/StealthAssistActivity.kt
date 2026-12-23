// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.UserManager
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.DeckPicker
import com.ichi2.anki.IntentHandler
import com.ichi2.anki.Reviewer
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.common.storage.StorageDecision
import com.ichi2.anki.kiosk.KioskControllerUnlockManager
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Entry point for Android Digital Assistant / voice command triggers (`ACTION_ASSIST`,
 * `ACTION_VOICE_COMMAND`, or [StealthVoiceInteractionSessionService]).
 *
 * - Immediately releases Bluetooth HFP SCO audio so card playback routes via clean A2DP.
 * - If AnkiDroid's study screen is already active in the foreground, toggles Auto Advance in place.
 * - Otherwise wakes the screen / dismisses keyguard (when allowed) and opens the last studied deck
 *   directly in the Reviewer (or DeckPicker when 0 cards remain).
 */
class StealthAssistActivity : AppCompatActivity() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var launchedTarget = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StealthStudyManager.stopBluetoothScoIfNeeded(this)

        if (StealthStudyManager.isReviewerVisible()) {
            runCatching {
                sendBroadcast(
                    Intent(IntentHandler.ACTION_TOGGLE_AUTO_ADVANCE).setPackage(packageName),
                )
            }.onFailure { e ->
                Timber.w(e, "Failed to toggle Auto Advance from StealthAssistActivity")
            }
            finish()
            return
        }

        val userManager = getSystemService(USER_SERVICE) as? UserManager
        if (userManager?.isUserUnlocked == false) {
            Timber.i("User is still credential-locked; skipping assistant launch")
            finish()
            return
        }

        if (CollectionHelper.storageDecision(sharedPrefs()) == StorageDecision.Undecided) {
            runCatching {
                val mainIntent =
                    Intent(this, IntentHandler::class.java).apply {
                        action = Intent.ACTION_MAIN
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    }
                startActivity(mainIntent)
            }.onFailure { e ->
                Timber.w(e, "Failed to delegate undecided storage launch to IntentHandler")
            }
            finish()
            return
        }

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
                    "$packageName:stealth_assist",
                )
            wl.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = wl
        }.onFailure { e ->
            Timber.w(e, "Failed to acquire brief wake lock for assistant launch")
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
                Intent(this@StealthAssistActivity, DeckPicker::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(KioskControllerUnlockManager.EXTRA_SHOW_OVER_LOCK_SCREEN, showOverLockScreen)
                }

            runCatching {
                if (hasDueCards) {
                    val reviewerIntent =
                        Reviewer.getIntent(this@StealthAssistActivity).apply {
                            action = Intent.ACTION_VIEW
                            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            putExtra(KioskControllerUnlockManager.EXTRA_SHOW_OVER_LOCK_SCREEN, showOverLockScreen)
                        }
                    startActivities(arrayOf(deckPickerIntent, reviewerIntent))
                } else {
                    startActivity(deckPickerIntent)
                }
            }.onFailure { e ->
                Timber.e(e, "Failed to launch AnkiDroid from StealthAssistActivity")
            }
            finish()
        }
    }

    companion object {
        private const val WAKE_LOCK_TIMEOUT_MS = 3_000L

        fun createLaunchIntent(context: Context): Intent =
            Intent(context, StealthAssistActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION,
                )
            }
    }
}
