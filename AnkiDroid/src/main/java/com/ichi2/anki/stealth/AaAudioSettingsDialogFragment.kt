// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.settings.Prefs
import com.ichi2.anki.stealth.StealthStudyManager.AudioChannelMode
import com.ichi2.anki.stealth.StealthStudyManager.FeedbackStyle

/**
 * Group 2 (`AnkiDroid AA` > Study customization): Audio feedback, stereo routing & earphone safety.
 * Directly reads/writes `Prefs.soundFeedbackMuteGood` and `Prefs.duckBackgroundAudio` so settings
 * stay in sync with standard AnkiDroid preferences.
 */
class AaAudioSettingsDialogFragment : DialogFragment() {
    var onSettingsChanged: (() -> Unit)? = null

    private lateinit var feedbackStyleBtn: MaterialButton
    private lateinit var channelModeBtn: MaterialButton
    private lateinit var muteGoodSwitch: MaterialSwitch
    private lateinit var btOnlySwitch: MaterialSwitch
    private lateinit var volumeCapSwitch: MaterialSwitch
    private lateinit var maxVolumeInput: EditText
    private lateinit var eyewearPauseSwitch: MaterialSwitch
    private lateinit var duckBgmSwitch: MaterialSwitch

    private var selectedFeedbackStyle: FeedbackStyle = FeedbackStyle.EAR_SIGN
    private var selectedChannelMode: AudioChannelMode = AudioChannelMode.STEREO_PANNING

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val ui = AaDialogUi(ctx)
        val settings = StealthStudyManager.getSettings(ctx)
        selectedFeedbackStyle = settings.feedbackStyle
        selectedChannelMode = settings.audioChannelMode

        val (scrollView, container) = ui.createScrollableContainer(paddingHorizontalDp = 24)

        // Feedback & ear channel routing
        ui.addSectionHeader(container, R.string.aa_audio_section_feedback, isFirst = true)
        feedbackStyleBtn =
            ui.addOutlinedButton(container) {
                showFeedbackStyleDialog(ctx)
            }
        channelModeBtn =
            ui.addOutlinedButton(container) {
                showChannelModeDialog(ctx)
            }
        muteGoodSwitch = ui.addSwitch(container, R.string.sound_feedback_mute_good, Prefs.soundFeedbackMuteGood)

        // Earphone safety & BGM ducking
        ui.addSectionHeader(container, R.string.aa_audio_section_safety)
        btOnlySwitch = ui.addSwitch(container, R.string.stealth_bt_only_enable, settings.btAudioOnlyEnabled)
        volumeCapSwitch = ui.addSwitch(container, R.string.stealth_volume_cap_enable, settings.volumeCapEnabled)
        ui.addFieldLabel(container, R.string.stealth_volume_cap_percent_label)
        maxVolumeInput = ui.addNumberInput(container, settings.maxVolumePercent)
        eyewearPauseSwitch =
            ui.addSwitch(container, R.string.stealth_eyewear_pause_enable, settings.eyewearPauseOnRemoveEnabled)
        duckBgmSwitch = ui.addSwitch(container, R.string.duck_background_audio, Prefs.duckBackgroundAudio)

        refreshButtonLabels()

        val dialog =
            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.aa_audio_title)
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

    private fun saveWithValidation(ctx: Context): Boolean {
        val maxVol =
            maxVolumeInput.text
                .toString()
                .trim()
                .toIntOrNull()
        if (maxVol == null ||
            maxVol !in StealthStudyManager.MIN_MAX_VOLUME_PERCENT..StealthStudyManager.MAX_MAX_VOLUME_PERCENT
        ) {
            showThemedToast(ctx, R.string.aa_audio_volume_invalid, false)
            return false
        }
        val updated =
            StealthStudyManager.getSettings(ctx).copy(
                feedbackStyle = selectedFeedbackStyle,
                audioChannelMode = selectedChannelMode,
                btAudioOnlyEnabled = btOnlySwitch.isChecked,
                volumeCapEnabled = volumeCapSwitch.isChecked,
                maxVolumePercent = maxVol,
                eyewearPauseOnRemoveEnabled = eyewearPauseSwitch.isChecked,
            )
        StealthStudyManager.saveSettings(ctx, updated)
        Prefs.soundFeedbackMuteGood = muteGoodSwitch.isChecked
        Prefs.duckBackgroundAudio = duckBgmSwitch.isChecked
        StealthStudyManager.enforceVolumeCapIfNeeded(ctx)
        onSettingsChanged?.invoke()
        showThemedToast(ctx, R.string.aa_audio_saved_toast, false)
        return true
    }

    companion object {
        private const val TAG = "AaAudioSettingsDialog"

        fun show(
            fragmentManager: FragmentManager,
            onSettingsChanged: (() -> Unit)? = null,
        ) {
            if (fragmentManager.isStateSaved) return
            val existing = fragmentManager.findFragmentByTag(TAG) as? AaAudioSettingsDialogFragment
            if (existing != null) {
                existing.onSettingsChanged = onSettingsChanged
                return
            }
            AaAudioSettingsDialogFragment()
                .apply {
                    this.onSettingsChanged = onSettingsChanged
                }.show(fragmentManager, TAG)
        }
    }
}
