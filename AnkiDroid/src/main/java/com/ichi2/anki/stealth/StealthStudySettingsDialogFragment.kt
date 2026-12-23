// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.kiosk.KioskControllerUnlockManager
import com.ichi2.anki.stealth.StealthStudyManager.AudioChannelMode
import com.ichi2.anki.stealth.StealthStudyManager.BossKeyStyle
import com.ichi2.anki.stealth.StealthStudyManager.FeedbackStyle
import com.ichi2.anki.stealth.StealthStudyManager.StealthScreenMode
import com.ichi2.anki.stealth.StealthStudyManager.StealthSettings
import com.ichi2.anki.stealth.StealthStudyManager.VolumeButtonsMode
import com.ichi2.anki.stealth.StealthStudyManager.VolumeDownLongAction

/**
 * Configuration & quick-launch dialog for Stealth Study features (Digital Assistant integration,
 * Dead-Man Auto Advance + auto-Undo, stereo ear-sign panning & one-ear output, BT audio guard &
 * max volume cap, Eyewear removal stop-only pause, built-in Volume +/- controls, face-down lock,
 * OLED blackout, Boss-Key screen, and Lock-screen AOD study mode).
 */
class StealthStudySettingsDialogFragment : DialogFragment() {
    var onQuickModeSelected: ((StealthScreenMode) -> Unit)? = null
    var onSettingsChanged: (() -> Unit)? = null

    private lateinit var deadManSwitch: MaterialSwitch
    private lateinit var deadManLimitInput: EditText
    private lateinit var feedbackStyleBtn: MaterialButton
    private lateinit var channelModeBtn: MaterialButton
    private lateinit var btOnlySwitch: MaterialSwitch
    private lateinit var volumeCapSwitch: MaterialSwitch
    private lateinit var maxVolumeInput: EditText
    private lateinit var eyewearPauseSwitch: MaterialSwitch
    private lateinit var volumeButtonsModeBtn: MaterialButton
    private lateinit var volumeDownLongBtn: MaterialButton
    private lateinit var faceDownSwitch: MaterialSwitch
    private lateinit var bossKeyStyleBtn: MaterialButton
    private lateinit var lockScreenAodSwitch: MaterialSwitch
    private lateinit var lockScreenAodBrightnessInput: EditText

    private var selectedFeedbackStyle = FeedbackStyle.EAR_SIGN
    private var selectedChannelMode = AudioChannelMode.STEREO_PANNING
    private var selectedVolumeButtonsMode = VolumeButtonsMode.ALWAYS
    private var selectedVolumeDownLong = VolumeDownLongAction.UNDO
    private var selectedBossKeyStyle = BossKeyStyle.CLOCK

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val settings = StealthStudyManager.getSettings(ctx)
        selectedFeedbackStyle = settings.feedbackStyle
        selectedChannelMode = settings.audioChannelMode
        selectedVolumeButtonsMode = settings.volumeButtonsMode
        selectedVolumeDownLong = settings.volumeDownLongAction
        selectedBossKeyStyle = settings.bossKeyStyle

        val density = ctx.resources.displayMetrics.density

        fun dp(value: Int): Int = (value * density).toInt()

        val container =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(12), dp(24), dp(8))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

        fun addSectionTitle(resId: Int) {
            val tv =
                TextView(ctx).apply {
                    text = getString(resId)
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(0, dp(14), 0, dp(4))
                }
            container.addView(tv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        fun addNote(resId: Int) {
            val tv =
                TextView(ctx).apply {
                    text = getString(resId)
                    textSize = 12.5f
                    setPadding(0, dp(2), 0, dp(6))
                }
            container.addView(tv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        fun addSwitch(
            resId: Int,
            checked: Boolean,
        ): MaterialSwitch =
            MaterialSwitch(ctx).apply {
                text = getString(resId)
                isChecked = checked
                setPadding(0, dp(4), 0, dp(4))
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }

        fun addFieldLabel(resId: Int) {
            val tv =
                TextView(ctx).apply {
                    text = getString(resId)
                    textSize = 13f
                    setPadding(0, dp(6), 0, 0)
                }
            container.addView(tv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        fun addNumberInput(initial: Int): EditText =
            EditText(ctx).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(initial.toString())
                setSelection(text.length)
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }

        fun addOutlinedButton(): MaterialButton =
            MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                val params =
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = dp(4)
                    }
                container.addView(this, params)
            }

        // Quick actions when opened from Reviewer
        if (onQuickModeSelected != null) {
            addSectionTitle(R.string.stealth_section_quick_actions)
            addOutlinedButton().apply {
                text = getString(R.string.stealth_action_start_blackout)
                setOnClickListener {
                    saveInputsOnly(ctx)
                    onQuickModeSelected?.invoke(StealthScreenMode.BLACKOUT_MANUAL)
                    dismissAllowingStateLoss()
                }
            }
            addOutlinedButton().apply {
                text = getString(R.string.stealth_action_start_boss_key)
                setOnClickListener {
                    saveInputsOnly(ctx)
                    onQuickModeSelected?.invoke(StealthScreenMode.BOSS_KEY)
                    dismissAllowingStateLoss()
                }
            }
        }

        // 1. Digital Assistant
        addSectionTitle(R.string.stealth_section_assistant)
        addNote(R.string.stealth_assistant_summary)
        addOutlinedButton().apply {
            text = getString(R.string.stealth_open_assistant_settings)
            setOnClickListener {
                StealthStudyManager.openDigitalAssistantSettings(ctx)
            }
        }

        // 2. Dead-Man Switch + Auto-Undo
        addSectionTitle(R.string.stealth_section_dead_man)
        addNote(R.string.stealth_dead_man_summary)
        deadManSwitch = addSwitch(R.string.stealth_dead_man_enable, settings.deadManEnabled)
        addFieldLabel(R.string.stealth_dead_man_limit_label)
        deadManLimitInput = addNumberInput(settings.deadManLimitCards)

        // 3. Stereo Ear-Sign & Channel Panning
        addSectionTitle(R.string.stealth_section_audio_channel)
        feedbackStyleBtn =
            addOutlinedButton().apply {
                setOnClickListener { showFeedbackStyleDialog(ctx) }
            }
        channelModeBtn =
            addOutlinedButton().apply {
                setOnClickListener { showChannelModeDialog(ctx) }
            }

        // 4. Open-Ear Audio Safety & Huawei Eyewear
        addSectionTitle(R.string.stealth_section_safety)
        btOnlySwitch = addSwitch(R.string.stealth_bt_only_enable, settings.btAudioOnlyEnabled)
        volumeCapSwitch = addSwitch(R.string.stealth_volume_cap_enable, settings.volumeCapEnabled)
        addFieldLabel(R.string.stealth_volume_cap_percent_label)
        maxVolumeInput = addNumberInput(settings.maxVolumePercent)
        eyewearPauseSwitch = addSwitch(R.string.stealth_eyewear_pause_enable, settings.eyewearPauseOnRemoveEnabled)

        // 5. Built-in Phone Volume Buttons (8BitDo low-battery fallback)
        addSectionTitle(R.string.stealth_section_volume_buttons)
        addNote(R.string.stealth_volume_buttons_summary)
        volumeButtonsModeBtn =
            addOutlinedButton().apply {
                setOnClickListener { showVolumeButtonsModeDialog(ctx) }
            }
        volumeDownLongBtn =
            addOutlinedButton().apply {
                setOnClickListener { showVolumeDownLongDialog(ctx) }
            }

        // 6. Face-Down Blackout, Lift-to-Lock & Boss-Key Screen
        addSectionTitle(R.string.stealth_section_screen)
        faceDownSwitch = addSwitch(R.string.stealth_face_down_enable, settings.faceDownStealthEnabled)
        bossKeyStyleBtn =
            addOutlinedButton().apply {
                setOnClickListener { showBossKeyStyleDialog(ctx) }
            }

        // 7. Lock-screen AOD Study (8BitDo & Quick Settings Tile)
        addSectionTitle(R.string.stealth_section_lock_aod)
        addNote(R.string.stealth_lock_aod_summary)
        val controllerBinding = KioskControllerUnlockManager.getBinding(ctx)
        val controllerStatusLabel =
            controllerBinding?.formatDisplayLabel()
                ?: getString(R.string.stealth_lock_aod_controller_unregistered)
        container.addView(
            TextView(ctx).apply {
                text = getString(R.string.stealth_lock_aod_controller_status, controllerStatusLabel)
                textSize = 12.5f
                setPadding(0, dp(2), 0, dp(6))
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        lockScreenAodSwitch = addSwitch(R.string.stealth_lock_aod_enable, settings.lockScreenAodEnabled)
        addFieldLabel(R.string.stealth_lock_aod_brightness_label)
        lockScreenAodBrightnessInput = addNumberInput(settings.lockScreenAodBrightnessPercent)
        addOutlinedButton().apply {
            text = getString(R.string.stealth_lock_aod_add_tile)
            setOnClickListener {
                LockScreenAodTileService.requestAddTile(ctx)
            }
        }
        addOutlinedButton().apply {
            text = getString(R.string.stealth_lock_aod_open_now)
            setOnClickListener {
                saveInputsOnly(ctx)
                LockScreenAodStudyActivity.launch(ctx)
                dismissAllowingStateLoss()
            }
        }

        refreshButtonLabels()

        val scrollView = ScrollView(ctx).apply { addView(container) }
        val dialog =
            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.stealth_study_settings_title)
                .setView(scrollView)
                .setPositiveButton(R.string.dialog_ok, null)
                .setNegativeButton(R.string.dialog_cancel, null)
                .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (saveWithValidation(ctx)) {
                    dialog.dismiss()
                }
            }
        }
        return dialog
    }

    private fun refreshButtonLabels() {
        val feedbackLabel =
            when (selectedFeedbackStyle) {
                FeedbackStyle.EAR_SIGN -> getString(R.string.stealth_feedback_ear_sign)
                FeedbackStyle.MARIMBA -> getString(R.string.stealth_feedback_marimba)
                FeedbackStyle.SILENT -> getString(R.string.stealth_feedback_silent)
            }
        feedbackStyleBtn.text = getString(R.string.stealth_feedback_style_button, feedbackLabel)

        val channelLabel =
            when (selectedChannelMode) {
                AudioChannelMode.STEREO_PANNING -> getString(R.string.stealth_channel_stereo)
                AudioChannelMode.LEFT_ONLY -> getString(R.string.stealth_channel_left_only)
                AudioChannelMode.RIGHT_ONLY -> getString(R.string.stealth_channel_right_only)
                AudioChannelMode.BOTH_NORMAL -> getString(R.string.stealth_channel_both)
            }
        channelModeBtn.text = getString(R.string.stealth_channel_mode_button, channelLabel)

        val volModeLabel =
            when (selectedVolumeButtonsMode) {
                VolumeButtonsMode.ALWAYS -> getString(R.string.stealth_vol_mode_always)
                VolumeButtonsMode.STEALTH_ONLY -> getString(R.string.stealth_vol_mode_stealth_only)
                VolumeButtonsMode.OFF -> getString(R.string.stealth_vol_mode_off)
            }
        volumeButtonsModeBtn.text = getString(R.string.stealth_vol_mode_button, volModeLabel)

        val volDownLongLabel =
            when (selectedVolumeDownLong) {
                VolumeDownLongAction.UNDO -> getString(R.string.undo)
                VolumeDownLongAction.REPLAY_MEDIA -> getString(R.string.replay_media)
            }
        volumeDownLongBtn.text = getString(R.string.stealth_vol_down_long_button, volDownLongLabel)

        val bossLabel =
            when (selectedBossKeyStyle) {
                BossKeyStyle.CLOCK -> getString(R.string.stealth_boss_style_clock)
                BossKeyStyle.CALCULATOR -> getString(R.string.stealth_boss_style_calculator)
            }
        bossKeyStyleBtn.text = getString(R.string.stealth_boss_style_button, bossLabel)
    }

    private fun showFeedbackStyleDialog(ctx: Context) {
        val entries = FeedbackStyle.entries
        val labels =
            arrayOf(
                getString(R.string.stealth_feedback_ear_sign),
                getString(R.string.stealth_feedback_marimba),
                getString(R.string.stealth_feedback_silent),
            )
        AlertDialog
            .Builder(ctx)
            .setTitle(R.string.stealth_feedback_style_title)
            .setSingleChoiceItems(labels, entries.indexOf(selectedFeedbackStyle)) { d, which ->
                selectedFeedbackStyle = entries[which]
                refreshButtonLabels()
                d.dismiss()
            }.show()
    }

    private fun showChannelModeDialog(ctx: Context) {
        val entries = AudioChannelMode.entries
        val labels =
            arrayOf(
                getString(R.string.stealth_channel_stereo),
                getString(R.string.stealth_channel_left_only),
                getString(R.string.stealth_channel_right_only),
                getString(R.string.stealth_channel_both),
            )
        AlertDialog
            .Builder(ctx)
            .setTitle(R.string.stealth_channel_mode_title)
            .setSingleChoiceItems(labels, entries.indexOf(selectedChannelMode)) { d, which ->
                selectedChannelMode = entries[which]
                refreshButtonLabels()
                d.dismiss()
            }.show()
    }

    private fun showVolumeButtonsModeDialog(ctx: Context) {
        val entries = VolumeButtonsMode.entries
        val labels =
            arrayOf(
                getString(R.string.stealth_vol_mode_always),
                getString(R.string.stealth_vol_mode_stealth_only),
                getString(R.string.stealth_vol_mode_off),
            )
        AlertDialog
            .Builder(ctx)
            .setTitle(R.string.stealth_vol_mode_title)
            .setSingleChoiceItems(labels, entries.indexOf(selectedVolumeButtonsMode)) { d, which ->
                selectedVolumeButtonsMode = entries[which]
                refreshButtonLabels()
                d.dismiss()
            }.show()
    }

    private fun showVolumeDownLongDialog(ctx: Context) {
        val entries = VolumeDownLongAction.entries
        val labels =
            arrayOf(
                getString(R.string.undo),
                getString(R.string.replay_media),
            )
        AlertDialog
            .Builder(ctx)
            .setTitle(R.string.stealth_vol_down_long_title)
            .setSingleChoiceItems(labels, entries.indexOf(selectedVolumeDownLong)) { d, which ->
                selectedVolumeDownLong = entries[which]
                refreshButtonLabels()
                d.dismiss()
            }.show()
    }

    private fun showBossKeyStyleDialog(ctx: Context) {
        val entries = BossKeyStyle.entries
        val labels =
            arrayOf(
                getString(R.string.stealth_boss_style_clock),
                getString(R.string.stealth_boss_style_calculator),
            )
        AlertDialog
            .Builder(ctx)
            .setTitle(R.string.stealth_boss_style_title)
            .setSingleChoiceItems(labels, entries.indexOf(selectedBossKeyStyle)) { d, which ->
                selectedBossKeyStyle = entries[which]
                refreshButtonLabels()
                d.dismiss()
            }.show()
    }

    private fun buildSettingsOrNull(): StealthSettings? {
        val deadManLimit =
            deadManLimitInput.text
                .toString()
                .trim()
                .toIntOrNull()
        val maxVol =
            maxVolumeInput.text
                .toString()
                .trim()
                .toIntOrNull()
        val aodBrightness =
            lockScreenAodBrightnessInput.text
                .toString()
                .trim()
                .toIntOrNull()
        if (deadManLimit == null ||
            deadManLimit !in StealthStudyManager.MIN_DEAD_MAN_LIMIT_CARDS..StealthStudyManager.MAX_DEAD_MAN_LIMIT_CARDS ||
            maxVol == null ||
            maxVol !in StealthStudyManager.MIN_MAX_VOLUME_PERCENT..StealthStudyManager.MAX_MAX_VOLUME_PERCENT ||
            aodBrightness == null ||
            aodBrightness !in StealthStudyManager.MIN_AOD_BRIGHTNESS_PERCENT..StealthStudyManager.MAX_AOD_BRIGHTNESS_PERCENT
        ) {
            return null
        }
        return StealthSettings(
            deadManEnabled = deadManSwitch.isChecked,
            deadManLimitCards = deadManLimit,
            feedbackStyle = selectedFeedbackStyle,
            audioChannelMode = selectedChannelMode,
            btAudioOnlyEnabled = btOnlySwitch.isChecked,
            volumeCapEnabled = volumeCapSwitch.isChecked,
            maxVolumePercent = maxVol,
            eyewearPauseOnRemoveEnabled = eyewearPauseSwitch.isChecked,
            volumeButtonsMode = selectedVolumeButtonsMode,
            volumeDownLongAction = selectedVolumeDownLong,
            faceDownStealthEnabled = faceDownSwitch.isChecked,
            bossKeyStyle = selectedBossKeyStyle,
            lockScreenAodEnabled = lockScreenAodSwitch.isChecked,
            lockScreenAodBrightnessPercent = aodBrightness,
        )
    }

    private fun saveInputsOnly(ctx: Context) {
        val built = buildSettingsOrNull() ?: return
        StealthStudyManager.saveSettings(ctx, built)
        StealthStudyManager.enforceVolumeCapIfNeeded(ctx)
        onSettingsChanged?.invoke()
    }

    private fun saveWithValidation(ctx: Context): Boolean {
        val built = buildSettingsOrNull()
        if (built == null) {
            showThemedToast(ctx, R.string.stealth_invalid_numbers, false)
            return false
        }
        StealthStudyManager.saveSettings(ctx, built)
        StealthStudyManager.enforceVolumeCapIfNeeded(ctx)
        onSettingsChanged?.invoke()
        showThemedToast(ctx, R.string.stealth_settings_saved_toast, false)
        return true
    }

    companion object {
        private const val TAG = "StealthStudySettingsDialog"

        fun show(
            fragmentManager: FragmentManager,
            onSettingsChanged: (() -> Unit)? = null,
            onQuickModeSelected: ((StealthScreenMode) -> Unit)? = null,
        ) {
            if (fragmentManager.isStateSaved) return
            val existing = fragmentManager.findFragmentByTag(TAG) as? StealthStudySettingsDialogFragment
            if (existing != null) {
                existing.onSettingsChanged = onSettingsChanged
                existing.onQuickModeSelected = onQuickModeSelected
                return
            }
            StealthStudySettingsDialogFragment()
                .apply {
                    this.onSettingsChanged = onSettingsChanged
                    this.onQuickModeSelected = onQuickModeSelected
                }.show(fragmentManager, TAG)
        }
    }
}
