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
import com.ichi2.anki.stealth.StealthStudyManager.BossKeyStyle

/**
 * Group 1 (`AnkiDroid AA` > Study customization): Screen, lock-screen AOD & disguise settings.
 */
class AaDisplaySettingsDialogFragment : DialogFragment() {
    var onSettingsChanged: (() -> Unit)? = null

    private lateinit var aodEnabledSwitch: MaterialSwitch
    private lateinit var brightnessInput: EditText
    private lateinit var faceDownSwitch: MaterialSwitch
    private lateinit var bossKeyStyleBtn: MaterialButton

    private var selectedBossKeyStyle: BossKeyStyle = BossKeyStyle.CLOCK

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val ui = AaDialogUi(ctx)
        val settings = StealthStudyManager.getSettings(ctx)
        selectedBossKeyStyle = settings.bossKeyStyle

        val (scrollView, container) = ui.createScrollableContainer(paddingHorizontalDp = 24)

        // Lock-screen AOD
        ui.addSectionHeader(container, R.string.aa_display_section_aod, isFirst = true)
        ui.addDescription(container, R.string.stealth_lock_aod_summary)
        ui.addDescription(container, R.string.aod_settings_media_audio_note)
        aodEnabledSwitch = ui.addSwitch(container, R.string.stealth_lock_aod_enable, settings.lockScreenAodEnabled)
        ui.addFieldLabel(container, R.string.stealth_lock_aod_brightness_label)
        brightnessInput = ui.addNumberInput(container, settings.lockScreenAodBrightnessPercent)
        ui.addOutlinedButton(container, getString(R.string.stealth_lock_aod_open_now)) {
            saveValidAodInputsForPreview(ctx)
            LockScreenAodStudyActivity.launch(ctx)
            dismissAllowingStateLoss()
        }

        // Face-down blackout & Boss-Key disguise
        ui.addSectionHeader(container, R.string.aa_display_section_stealth)
        faceDownSwitch = ui.addSwitch(container, R.string.stealth_face_down_enable, settings.faceDownStealthEnabled)
        bossKeyStyleBtn =
            ui.addOutlinedButton(container) {
                showBossKeyStyleDialog(ctx)
            }

        refreshButtonLabels()

        val dialog =
            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.aa_display_title)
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
        val bossLabel =
            when (selectedBossKeyStyle) {
                BossKeyStyle.CLOCK -> getString(R.string.stealth_boss_style_clock)
                BossKeyStyle.CALCULATOR -> getString(R.string.stealth_boss_style_calculator)
            }
        bossKeyStyleBtn.text = getString(R.string.stealth_boss_style_button, bossLabel)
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

    private fun saveValidAodInputsForPreview(ctx: Context) {
        val current = StealthStudyManager.getSettings(ctx)
        val brightness =
            brightnessInput.text
                .toString()
                .trim()
                .toIntOrNull()
                ?.takeIf { it in StealthStudyManager.MIN_AOD_BRIGHTNESS_PERCENT..StealthStudyManager.MAX_AOD_BRIGHTNESS_PERCENT }
                ?: current.lockScreenAodBrightnessPercent
        val updated =
            current.copy(
                lockScreenAodEnabled = aodEnabledSwitch.isChecked,
                lockScreenAodBrightnessPercent = brightness,
                faceDownStealthEnabled = faceDownSwitch.isChecked,
                bossKeyStyle = selectedBossKeyStyle,
            )
        StealthStudyManager.saveSettings(ctx, updated)
        onSettingsChanged?.invoke()
    }

    private fun saveWithValidation(ctx: Context): Boolean {
        val brightness =
            brightnessInput.text
                .toString()
                .trim()
                .toIntOrNull()
        if (brightness == null ||
            brightness !in StealthStudyManager.MIN_AOD_BRIGHTNESS_PERCENT..StealthStudyManager.MAX_AOD_BRIGHTNESS_PERCENT
        ) {
            showThemedToast(ctx, R.string.aod_settings_brightness_invalid, false)
            return false
        }
        val updated =
            StealthStudyManager.getSettings(ctx).copy(
                lockScreenAodEnabled = aodEnabledSwitch.isChecked,
                lockScreenAodBrightnessPercent = brightness,
                faceDownStealthEnabled = faceDownSwitch.isChecked,
                bossKeyStyle = selectedBossKeyStyle,
            )
        StealthStudyManager.saveSettings(ctx, updated)
        onSettingsChanged?.invoke()
        showThemedToast(ctx, R.string.aa_display_saved_toast, false)
        return true
    }

    companion object {
        private const val TAG = "AaDisplaySettingsDialog"

        fun show(
            fragmentManager: FragmentManager,
            onSettingsChanged: (() -> Unit)? = null,
        ) {
            if (fragmentManager.isStateSaved) return
            val existing = fragmentManager.findFragmentByTag(TAG) as? AaDisplaySettingsDialogFragment
            if (existing != null) {
                existing.onSettingsChanged = onSettingsChanged
                return
            }
            AaDisplaySettingsDialogFragment()
                .apply {
                    this.onSettingsChanged = onSettingsChanged
                }.show(fragmentManager, TAG)
        }
    }
}
