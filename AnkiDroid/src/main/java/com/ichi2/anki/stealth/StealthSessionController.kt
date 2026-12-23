// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ichi2.anki.cardviewer.CardAudioFocusManager
import com.ichi2.anki.kiosk.KioskManager
import com.ichi2.anki.settings.Prefs
import timber.log.Timber

/**
 * Per-reviewer coordinator attaching all stealth protections and controls to either
 * [com.ichi2.anki.ui.windows.reviewer.ReviewerFragment] or legacy [com.ichi2.anki.Reviewer]:
 * - [StealthOverlayView] (OLED blackout & Boss-Key clock/calculator)
 * - [StealthVolumeKeyHandler] (built-in Volume +/- answers, preserves BT Eyewear volume)
 * - [StealthFaceDownMonitor] (face-down blackout, lift-to-lock clock disguise)
 * - [StealthMediaSessionController] (Huawei Eyewear removal pause-only)
 * - `ACTION_AUDIO_BECOMING_NOISY` & [AudioDeviceCallback] disconnect emergency stop
 * - Volume cap observer on `Settings.System.CONTENT_URI`
 */
class StealthSessionController(
    private val activity: Activity,
    private val allowFaceDownMonitor: Boolean,
    private val keepImmersiveOnOverlayExit: Boolean = false,
    private val forceEarphonesOnly: Boolean = false,
    private val onOverlayModeChanged: ((StealthStudyManager.StealthScreenMode) -> Unit)? = null,
    private val host: Host,
) {
    interface Host {
        fun isStudyingActive(): Boolean

        fun isShowingAnswer(): Boolean

        fun onStealthVolumeCommand(command: StealthVolumeKeyHandler.VolumeCommand)

        fun onStopStudyFromStealthEvent(fromDisconnect: Boolean)

        fun onFaceDownLiftLockTriggered()

        fun onScreenOffDetected()
    }

    private val handler = Handler(Looper.getMainLooper())
    private val audioManager = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var currentScreenMode = StealthStudyManager.StealthScreenMode.NONE
    private var savedScreenBrightness: Float = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    private var hasSavedBrightness = false
    private var isResumed = false
    private var noisyReceiverRegistered = false
    private var audioCallbackRegistered = false
    private var volumeObserverRegistered = false
    private var volumeReceiverRegistered = false
    private var screenOffReceiverRegistered = false
    private var overlayView: StealthOverlayView? = null

    private fun getOrCreateOverlayView(): StealthOverlayView =
        overlayView ?: StealthOverlayView(
            context = activity,
            onExitRequested = {
                setScreenMode(StealthStudyManager.StealthScreenMode.NONE)
            },
            onClockAnswerRequested = { isGood ->
                val command =
                    if (host.isShowingAnswer()) {
                        if (isGood) {
                            StealthVolumeKeyHandler.VolumeCommand.ANSWER_GOOD
                        } else {
                            StealthVolumeKeyHandler.VolumeCommand.ANSWER_AGAIN
                        }
                    } else {
                        StealthVolumeKeyHandler.VolumeCommand.SHOW_ANSWER
                    }
                host.onStealthVolumeCommand(command)
            },
        ).also { overlay ->
            val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content)
            contentRoot?.addView(
                overlay,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            overlayView = overlay
        }

    private val volumeKeyHandler =
        StealthVolumeKeyHandler(activity) { command ->
            host.onStealthVolumeCommand(command)
        }

    private val mediaSessionController =
        StealthMediaSessionController(activity) {
            handler.post {
                host.onStopStudyFromStealthEvent(fromDisconnect = false)
            }
        }

    private val faceDownMonitor: StealthFaceDownMonitor? =
        if (allowFaceDownMonitor) {
            StealthFaceDownMonitor(
                context = activity,
                onEnterFaceDown = {
                    if (isResumed &&
                        StealthStudyManager.getSettings(activity).faceDownStealthEnabled &&
                        currentScreenMode == StealthStudyManager.StealthScreenMode.NONE
                    ) {
                        setScreenMode(StealthStudyManager.StealthScreenMode.BLACKOUT_FACE_DOWN)
                    }
                },
                onLiftToLock = {
                    if (isResumed &&
                        StealthStudyManager.getSettings(activity).faceDownStealthEnabled &&
                        currentScreenMode == StealthStudyManager.StealthScreenMode.BLACKOUT_FACE_DOWN
                    ) {
                        host.onFaceDownLiftLockTriggered()
                        val locked = KioskManager.lockDeviceScreen(activity)
                        if (!locked) {
                            setScreenMode(StealthStudyManager.StealthScreenMode.NONE)
                        }
                    }
                },
            )
        } else {
            null
        }

    private val becomingNoisyReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent?,
            ) {
                if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                    Timber.i("ACTION_AUDIO_BECOMING_NOISY -> stopping study immediately")
                    host.onStopStudyFromStealthEvent(fromDisconnect = true)
                }
            }
        }

    private val volumeChangedReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent?,
            ) {
                if (intent?.action == ACTION_VOLUME_CHANGED) {
                    StealthStudyManager.enforceVolumeCapIfNeeded(activity)
                }
            }
        }

    private val screenOffReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent?,
            ) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    Timber.i("ACTION_SCREEN_OFF -> turning Auto Advance OFF and stopping audio")
                    host.onScreenOffDetected()
                }
            }
        }

    private val audioDeviceCallback =
        object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                val removedExternal =
                    removedDevices?.any { StealthStudyManager.isExternalAudioDeviceType(it.type) } == true
                if (removedExternal &&
                    (
                        StealthStudyManager.shouldBlockSpeakerAudio(activity, forceRequireExternalAudio = forceEarphonesOnly) ||
                            StealthStudyManager.getSettings(activity).eyewearPauseOnRemoveEnabled
                    )
                ) {
                    Timber.i("External audio device removed -> stopping study for safety")
                    host.onStopStudyFromStealthEvent(fromDisconnect = true)
                }
            }
        }

    private val volumeObserver =
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                StealthStudyManager.enforceVolumeCapIfNeeded(activity)
            }
        }

    fun isOverlayShowing(): Boolean = currentScreenMode != StealthStudyManager.StealthScreenMode.NONE

    fun toggleManualBlackout() {
        val next =
            if (currentScreenMode == StealthStudyManager.StealthScreenMode.BLACKOUT_MANUAL) {
                StealthStudyManager.StealthScreenMode.NONE
            } else {
                StealthStudyManager.StealthScreenMode.BLACKOUT_MANUAL
            }
        setScreenMode(next)
    }

    fun toggleBossKey() {
        val next =
            if (currentScreenMode == StealthStudyManager.StealthScreenMode.BOSS_KEY) {
                StealthStudyManager.StealthScreenMode.NONE
            } else {
                StealthStudyManager.StealthScreenMode.BOSS_KEY
            }
        setScreenMode(next)
    }

    fun setScreenMode(mode: StealthStudyManager.StealthScreenMode) {
        if (mode == currentScreenMode) return
        val window = activity.window ?: return
        val settings = StealthStudyManager.getSettings(activity)

        if (mode != StealthStudyManager.StealthScreenMode.NONE && !hasSavedBrightness) {
            savedScreenBrightness = window.attributes.screenBrightness
            hasSavedBrightness = true
        }

        currentScreenMode = mode

        when (mode) {
            StealthStudyManager.StealthScreenMode.NONE -> {
                overlayView?.hide()
                val attrs = window.attributes
                attrs.screenBrightness = savedScreenBrightness
                window.attributes = attrs
                hasSavedBrightness = false
                if (!keepImmersiveOnOverlayExit && !Prefs.keepScreenOn) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                if (!keepImmersiveOnOverlayExit) {
                    WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
                }
            }
            StealthStudyManager.StealthScreenMode.BLACKOUT_MANUAL,
            StealthStudyManager.StealthScreenMode.BLACKOUT_FACE_DOWN,
            -> {
                getOrCreateOverlayView().showMode(mode, settings.bossKeyStyle)
                val attrs = window.attributes
                attrs.screenBrightness = 0.01f
                window.attributes = attrs
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    hide(WindowInsetsCompat.Type.systemBars())
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
            StealthStudyManager.StealthScreenMode.BOSS_KEY -> {
                getOrCreateOverlayView().showMode(mode, settings.bossKeyStyle)
                val attrs = window.attributes
                attrs.screenBrightness = savedScreenBrightness
                window.attributes = attrs
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    hide(WindowInsetsCompat.Type.systemBars())
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        }
        onOverlayModeChanged?.invoke(mode)
    }

    fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val settings = StealthStudyManager.getSettings(activity)
        val active = StealthVolumeKeyHandler.isVolumeMappingActive(settings.volumeButtonsMode, currentScreenMode)
        return volumeKeyHandler.onKeyEvent(
            event = event,
            isActive = active,
            isShowingAnswer = host.isShowingAnswer(),
            downLongAction = settings.volumeDownLongAction,
        )
    }

    fun syncPlaybackState() {
        if (!isResumed) return
        mediaSessionController.updatePlaybackActive(host.isStudyingActive())
    }

    fun refreshSettings() {
        StealthStudyManager.enforceVolumeCapIfNeeded(activity)
        if (!isResumed) return
        if (StealthStudyManager.getSettings(activity).faceDownStealthEnabled) {
            faceDownMonitor?.start()
        } else {
            faceDownMonitor?.stop()
            if (currentScreenMode == StealthStudyManager.StealthScreenMode.BLACKOUT_FACE_DOWN) {
                setScreenMode(StealthStudyManager.StealthScreenMode.NONE)
            }
        }
        syncPlaybackState()
    }

    fun onResume() {
        isResumed = true
        StealthStudyManager.onReviewerResumed()
        StealthStudyManager.enforceVolumeCapIfNeeded(activity)

        if (!noisyReceiverRegistered) {
            runCatching {
                ContextCompat.registerReceiver(
                    activity,
                    becomingNoisyReceiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                noisyReceiverRegistered = true
            }
        }

        if (!volumeReceiverRegistered) {
            runCatching {
                ContextCompat.registerReceiver(
                    activity,
                    volumeChangedReceiver,
                    IntentFilter(ACTION_VOLUME_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                volumeReceiverRegistered = true
            }
        }

        if (!screenOffReceiverRegistered) {
            runCatching {
                ContextCompat.registerReceiver(
                    activity,
                    screenOffReceiver,
                    IntentFilter(Intent.ACTION_SCREEN_OFF),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                screenOffReceiverRegistered = true
            }
        }

        val am = audioManager
        if (!audioCallbackRegistered && am != null) {
            runCatching {
                am.registerAudioDeviceCallback(audioDeviceCallback, handler)
                audioCallbackRegistered = true
            }
        }

        if (!volumeObserverRegistered) {
            runCatching {
                activity.contentResolver.registerContentObserver(
                    Settings.System.CONTENT_URI,
                    true,
                    volumeObserver,
                )
                volumeObserverRegistered = true
            }
        }

        CardAudioFocusManager.setOnAudioFocusLostListener {
            handler.post {
                if (StealthStudyManager.getSettings(activity).eyewearPauseOnRemoveEnabled) {
                    Timber.i("Audio focus lost while studying -> stopping study")
                    host.onStopStudyFromStealthEvent(fromDisconnect = false)
                }
            }
        }

        if (StealthStudyManager.getSettings(activity).faceDownStealthEnabled) {
            faceDownMonitor?.start()
        }
        syncPlaybackState()
    }

    fun onPause() {
        isResumed = false
        StealthStudyManager.onReviewerPaused()
        volumeKeyHandler.cancelPending()
        faceDownMonitor?.stop()
        if (currentScreenMode == StealthStudyManager.StealthScreenMode.BLACKOUT_FACE_DOWN) {
            setScreenMode(StealthStudyManager.StealthScreenMode.NONE)
        }
        CardAudioFocusManager.setOnAudioFocusLostListener(null)

        if (noisyReceiverRegistered) {
            runCatching { activity.unregisterReceiver(becomingNoisyReceiver) }
            noisyReceiverRegistered = false
        }
        if (volumeReceiverRegistered) {
            runCatching { activity.unregisterReceiver(volumeChangedReceiver) }
            volumeReceiverRegistered = false
        }
        if (screenOffReceiverRegistered) {
            runCatching { activity.unregisterReceiver(screenOffReceiver) }
            screenOffReceiverRegistered = false
        }
        val am = audioManager
        if (audioCallbackRegistered && am != null) {
            runCatching { am.unregisterAudioDeviceCallback(audioDeviceCallback) }
            audioCallbackRegistered = false
        }
        if (volumeObserverRegistered) {
            runCatching { activity.contentResolver.unregisterContentObserver(volumeObserver) }
            volumeObserverRegistered = false
        }
        mediaSessionController.deactivate()
    }

    fun onDestroy() {
        onPause()
        mediaSessionController.release()
        if (currentScreenMode != StealthStudyManager.StealthScreenMode.NONE) {
            setScreenMode(StealthStudyManager.StealthScreenMode.NONE)
        }
        (overlayView?.parent as? ViewGroup)?.removeView(overlayView)
        overlayView = null
    }

    companion object {
        private const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    }
}
