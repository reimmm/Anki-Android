// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import com.ichi2.anki.common.utils.android.isRobolectric
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger

/**
 * Central settings and audio/foreground coordinator for Stealth Study features:
 * - 3-stage Auto Advance cycle with Dead-Man Switch (OFF -> DEAD_MAN -> NORMAL -> OFF)
 * - Stereo ear-sign panning (Left = question/again, Right = answer/good) and one-ear modes
 * - Bluetooth/headset-only audio output guard and stealth max volume cap
 * - Huawei Eyewear removal pause-only MediaSession toggle
 * - Built-in phone Volume +/- answer mapping (preserves Bluetooth Eyewear swipe volume)
 * - Face-down OLED blackout curtain, lift-to-lock, and Boss-Key disguise screen
 */
object StealthStudyManager {
    private const val PREFS_NAME = "stealth_study_prefs"

    const val DEFAULT_DEAD_MAN_LIMIT_CARDS = 5
    const val MIN_DEAD_MAN_LIMIT_CARDS = 1
    const val MAX_DEAD_MAN_LIMIT_CARDS = 50

    const val DEFAULT_MAX_VOLUME_PERCENT = 40
    const val MIN_MAX_VOLUME_PERCENT = 5
    const val MAX_MAX_VOLUME_PERCENT = 100

    const val DEFAULT_AOD_BRIGHTNESS_PERCENT = 15
    const val MIN_AOD_BRIGHTNESS_PERCENT = 1
    const val MAX_AOD_BRIGHTNESS_PERCENT = 80

    private const val KEY_DEAD_MAN_ENABLED = "dead_man_enabled"
    private const val KEY_DEAD_MAN_LIMIT_CARDS = "dead_man_limit_cards"
    private const val KEY_FEEDBACK_STYLE = "feedback_style"
    private const val KEY_AUDIO_CHANNEL_MODE = "audio_channel_mode"
    private const val KEY_BT_AUDIO_ONLY_ENABLED = "bt_audio_only_enabled"
    private const val KEY_VOLUME_CAP_ENABLED = "volume_cap_enabled"
    private const val KEY_MAX_VOLUME_PERCENT = "max_volume_percent"
    private const val KEY_EYEWEAR_PAUSE_ON_REMOVE = "eyewear_pause_on_remove"
    private const val KEY_VOLUME_BUTTONS_MODE = "volume_buttons_mode"
    private const val KEY_VOLUME_DOWN_LONG_ACTION = "volume_down_long_action"
    private const val KEY_FACE_DOWN_STEALTH = "face_down_stealth"
    private const val KEY_BOSS_KEY_STYLE = "boss_key_style"
    private const val KEY_LOCK_SCREEN_AOD_ENABLED = "lock_screen_aod_enabled"
    private const val KEY_LOCK_SCREEN_AOD_BRIGHTNESS_PERCENT = "lock_screen_aod_brightness_percent"
    private const val KEY_AOD_CARD_DISPLAY_MODE = "aod_card_display_mode"

    enum class AutoAdvanceMode {
        OFF,
        DEAD_MAN,
        NORMAL,
        ;

        val isEnabled: Boolean
            get() = this != OFF

        fun next(deadManEnabled: Boolean): AutoAdvanceMode =
            when (this) {
                OFF -> if (deadManEnabled) DEAD_MAN else NORMAL
                DEAD_MAN -> NORMAL
                NORMAL -> OFF
            }
    }

    enum class FeedbackStyle {
        EAR_SIGN,
        MARIMBA,
        SILENT,
    }

    enum class AudioChannelMode {
        STEREO_PANNING,
        LEFT_ONLY,
        RIGHT_ONLY,
        BOTH_NORMAL,
    }

    enum class VolumeButtonsMode {
        ALWAYS,
        STEALTH_ONLY,
        OFF,
    }

    enum class VolumeDownLongAction {
        UNDO,
        REPLAY_MEDIA,
    }

    enum class BossKeyStyle {
        CLOCK,
        CALCULATOR,
    }

    enum class AodCardDisplayMode {
        SINGLE_SIDE,
        FRONT_ONLY,
        BACK_ONLY,
    }

    enum class StealthScreenMode {
        NONE,
        BLACKOUT_MANUAL,
        BLACKOUT_FACE_DOWN,
        BOSS_KEY,
    }

    data class StealthSettings(
        val deadManEnabled: Boolean = true,
        val deadManLimitCards: Int = DEFAULT_DEAD_MAN_LIMIT_CARDS,
        val feedbackStyle: FeedbackStyle = FeedbackStyle.EAR_SIGN,
        val audioChannelMode: AudioChannelMode = AudioChannelMode.STEREO_PANNING,
        val btAudioOnlyEnabled: Boolean = true,
        val volumeCapEnabled: Boolean = true,
        val maxVolumePercent: Int = DEFAULT_MAX_VOLUME_PERCENT,
        val eyewearPauseOnRemoveEnabled: Boolean = true,
        val volumeButtonsMode: VolumeButtonsMode = VolumeButtonsMode.ALWAYS,
        val volumeDownLongAction: VolumeDownLongAction = VolumeDownLongAction.UNDO,
        val faceDownStealthEnabled: Boolean = true,
        val bossKeyStyle: BossKeyStyle = BossKeyStyle.CLOCK,
        val lockScreenAodEnabled: Boolean = true,
        val lockScreenAodBrightnessPercent: Int = DEFAULT_AOD_BRIGHTNESS_PERCENT,
        val aodCardDisplayMode: AodCardDisplayMode = AodCardDisplayMode.SINGLE_SIDE,
    )

    private val startedReviewerCount = AtomicInteger(0)
    private val foregroundReviewerCount = AtomicInteger(0)

    @VisibleForTesting
    internal var externalAudioConnectedOverrideForTesting: Boolean? = null

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSettings(context: Context): StealthSettings {
        val p = prefs(context)
        return StealthSettings(
            deadManEnabled = p.getBoolean(KEY_DEAD_MAN_ENABLED, true),
            deadManLimitCards =
                p
                    .getInt(KEY_DEAD_MAN_LIMIT_CARDS, DEFAULT_DEAD_MAN_LIMIT_CARDS)
                    .coerceIn(MIN_DEAD_MAN_LIMIT_CARDS, MAX_DEAD_MAN_LIMIT_CARDS),
            feedbackStyle = parseEnum(p.getString(KEY_FEEDBACK_STYLE, null), FeedbackStyle.EAR_SIGN),
            audioChannelMode = parseEnum(p.getString(KEY_AUDIO_CHANNEL_MODE, null), AudioChannelMode.STEREO_PANNING),
            btAudioOnlyEnabled = p.getBoolean(KEY_BT_AUDIO_ONLY_ENABLED, true),
            volumeCapEnabled = p.getBoolean(KEY_VOLUME_CAP_ENABLED, true),
            maxVolumePercent =
                p
                    .getInt(KEY_MAX_VOLUME_PERCENT, DEFAULT_MAX_VOLUME_PERCENT)
                    .coerceIn(MIN_MAX_VOLUME_PERCENT, MAX_MAX_VOLUME_PERCENT),
            eyewearPauseOnRemoveEnabled = p.getBoolean(KEY_EYEWEAR_PAUSE_ON_REMOVE, true),
            volumeButtonsMode = parseEnum(p.getString(KEY_VOLUME_BUTTONS_MODE, null), VolumeButtonsMode.ALWAYS),
            volumeDownLongAction = parseEnum(p.getString(KEY_VOLUME_DOWN_LONG_ACTION, null), VolumeDownLongAction.UNDO),
            faceDownStealthEnabled = p.getBoolean(KEY_FACE_DOWN_STEALTH, true),
            bossKeyStyle = parseEnum(p.getString(KEY_BOSS_KEY_STYLE, null), BossKeyStyle.CLOCK),
            lockScreenAodEnabled = p.getBoolean(KEY_LOCK_SCREEN_AOD_ENABLED, true),
            lockScreenAodBrightnessPercent =
                p
                    .getInt(KEY_LOCK_SCREEN_AOD_BRIGHTNESS_PERCENT, DEFAULT_AOD_BRIGHTNESS_PERCENT)
                    .coerceIn(MIN_AOD_BRIGHTNESS_PERCENT, MAX_AOD_BRIGHTNESS_PERCENT),
            aodCardDisplayMode = parseEnum(p.getString(KEY_AOD_CARD_DISPLAY_MODE, null), AodCardDisplayMode.SINGLE_SIDE),
        )
    }

    fun saveSettings(
        context: Context,
        settings: StealthSettings,
    ) {
        prefs(context).edit {
            putBoolean(KEY_DEAD_MAN_ENABLED, settings.deadManEnabled)
            putInt(
                KEY_DEAD_MAN_LIMIT_CARDS,
                settings.deadManLimitCards.coerceIn(MIN_DEAD_MAN_LIMIT_CARDS, MAX_DEAD_MAN_LIMIT_CARDS),
            )
            putString(KEY_FEEDBACK_STYLE, settings.feedbackStyle.name)
            putString(KEY_AUDIO_CHANNEL_MODE, settings.audioChannelMode.name)
            putBoolean(KEY_BT_AUDIO_ONLY_ENABLED, settings.btAudioOnlyEnabled)
            putBoolean(KEY_VOLUME_CAP_ENABLED, settings.volumeCapEnabled)
            putInt(
                KEY_MAX_VOLUME_PERCENT,
                settings.maxVolumePercent.coerceIn(MIN_MAX_VOLUME_PERCENT, MAX_MAX_VOLUME_PERCENT),
            )
            putBoolean(KEY_EYEWEAR_PAUSE_ON_REMOVE, settings.eyewearPauseOnRemoveEnabled)
            putString(KEY_VOLUME_BUTTONS_MODE, settings.volumeButtonsMode.name)
            putString(KEY_VOLUME_DOWN_LONG_ACTION, settings.volumeDownLongAction.name)
            putBoolean(KEY_FACE_DOWN_STEALTH, settings.faceDownStealthEnabled)
            putString(KEY_BOSS_KEY_STYLE, settings.bossKeyStyle.name)
            putBoolean(KEY_LOCK_SCREEN_AOD_ENABLED, settings.lockScreenAodEnabled)
            putInt(
                KEY_LOCK_SCREEN_AOD_BRIGHTNESS_PERCENT,
                settings.lockScreenAodBrightnessPercent.coerceIn(MIN_AOD_BRIGHTNESS_PERCENT, MAX_AOD_BRIGHTNESS_PERCENT),
            )
            putString(KEY_AOD_CARD_DISPLAY_MODE, settings.aodCardDisplayMode.name)
        }
    }

    fun isExternalAudioOutputConnected(context: Context): Boolean {
        externalAudioConnectedOverrideForTesting?.let { return it }
        if (isRobolectric) return true
        val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { isExternalAudioDeviceType(it.type) }
    }

    internal fun isExternalAudioDeviceType(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && type == AudioDeviceInfo.TYPE_USB_HEADSET) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && type == AudioDeviceInfo.TYPE_HEARING_AID) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && type == AudioDeviceInfo.TYPE_BLE_BROADCAST) {
            return true
        }
        return false
    }

    fun shouldBlockSpeakerAudio(
        context: Context,
        forceRequireExternalAudio: Boolean = false,
    ): Boolean {
        val settings = getSettings(context)
        val requireExternal =
            settings.btAudioOnlyEnabled ||
                forceRequireExternalAudio ||
                LockScreenAodStudyActivity.isVisible()
        return requireExternal && !isExternalAudioOutputConnected(context)
    }

    fun enforceVolumeCapIfNeeded(context: Context) {
        val settings = getSettings(context)
        if (!settings.volumeCapEnabled) return
        val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            val maxStreamVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (maxStreamVolume <= 0) return
            val maxAllowed = ((maxStreamVolume * settings.maxVolumePercent) / 100f).toInt().coerceIn(1, maxStreamVolume)
            val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (current > maxAllowed) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxAllowed, 0)
            }
        }.onFailure { e ->
            Timber.w(e, "Failed to enforce stealth max volume cap")
        }
    }

    fun getCardMediaChannelVolumes(context: Context): Pair<Float, Float> =
        when (getSettings(context).audioChannelMode) {
            AudioChannelMode.LEFT_ONLY -> 1.0f to 0.0f
            AudioChannelMode.RIGHT_ONLY -> 0.0f to 1.0f
            AudioChannelMode.STEREO_PANNING, AudioChannelMode.BOTH_NORMAL -> 1.0f to 1.0f
        }

    fun getCardTtsPan(context: Context): Float =
        when (getSettings(context).audioChannelMode) {
            AudioChannelMode.LEFT_ONLY -> -1.0f
            AudioChannelMode.RIGHT_ONLY -> 1.0f
            AudioChannelMode.STEREO_PANNING, AudioChannelMode.BOTH_NORMAL -> 0.0f
        }

    fun resolveFeedbackVolumes(
        context: Context,
        preferRightEar: Boolean?,
    ): Pair<Float, Float> =
        when (getSettings(context).audioChannelMode) {
            AudioChannelMode.LEFT_ONLY -> 1.0f to 0.0f
            AudioChannelMode.RIGHT_ONLY -> 0.0f to 1.0f
            AudioChannelMode.BOTH_NORMAL -> 1.0f to 1.0f
            AudioChannelMode.STEREO_PANNING ->
                when (preferRightEar) {
                    true -> 0.0f to 1.0f
                    false -> 1.0f to 0.0f
                    null -> 0.85f to 0.85f
                }
        }

    fun stopBluetoothScoIfNeeded(context: Context) {
        val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            @Suppress("DEPRECATION")
            audioManager.stopBluetoothSco()
            @Suppress("DEPRECATION")
            if (audioManager.isBluetoothScoOn) {
                audioManager.isBluetoothScoOn = false
            }
        }.onFailure { e ->
            Timber.w(e, "Failed to stop Bluetooth SCO after assistant trigger")
        }
    }

    fun openDigitalAssistantSettings(context: Context): Boolean {
        val actions =
            listOf(
                Settings.ACTION_VOICE_INPUT_SETTINGS,
                Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
                Settings.ACTION_SETTINGS,
            )
        for (action in actions) {
            val started =
                runCatching {
                    val intent =
                        Intent(action).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
            if (started) return true
        }
        return false
    }

    fun onReviewerStarted() {
        startedReviewerCount.incrementAndGet()
    }

    fun onReviewerStopped() {
        startedReviewerCount.updateAndGet { count -> (count - 1).coerceAtLeast(0) }
    }

    fun onReviewerResumed() {
        foregroundReviewerCount.incrementAndGet()
    }

    fun onReviewerPaused() {
        foregroundReviewerCount.updateAndGet { count -> (count - 1).coerceAtLeast(0) }
    }

    fun isReviewerInForeground(): Boolean = foregroundReviewerCount.get() > 0

    fun isReviewerVisible(): Boolean = startedReviewerCount.get() > 0 || foregroundReviewerCount.get() > 0

    @VisibleForTesting
    internal fun resetForTesting(context: Context? = null) {
        externalAudioConnectedOverrideForTesting = null
        startedReviewerCount.set(0)
        foregroundReviewerCount.set(0)
        context?.let { prefs(it).edit { clear() } }
    }

    private inline fun <reified E : Enum<E>> parseEnum(
        raw: String?,
        defaultValue: E,
    ): E {
        if (raw.isNullOrBlank()) return defaultValue
        return enumValues<E>().firstOrNull { it.name == raw } ?: defaultValue
    }
}
