// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.kiosk.KioskControllerUnlockManager
import com.ichi2.anki.stealth.StealthStudyManager.VolumeButtonsMode
import com.ichi2.anki.stealth.StealthStudyManager.VolumeDownLongAction

/**
 * Group 3 (`AnkiDroid AA` > Study customization): Auto Advance Dead-Man Switch, phone Volume +/-
 * answer keys, 8BitDo lock-screen launch key, Quick Settings tile, and Digital Assistant shortcut.
 */
class AaControlsSettingsDialogFragment : DialogFragment() {
    var onSettingsChanged: (() -> Unit)? = null

    private lateinit var deadManSwitch: MaterialSwitch
    private lateinit var deadManLimitInput: EditText
    private lateinit var volumeButtonsModeBtn: MaterialButton
    private lateinit var volumeDownLongBtn: MaterialButton
    private lateinit var controllerStatusText: TextView
    private lateinit var controllerKeyBtn: MaterialButton

    private var selectedVolumeButtonsMode: VolumeButtonsMode = VolumeButtonsMode.ALWAYS
    private var selectedVolumeDownLong: VolumeDownLongAction = VolumeDownLongAction.UNDO

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val ui = AaDialogUi(ctx)
        val settings = StealthStudyManager.getSettings(ctx)
        selectedVolumeButtonsMode = settings.volumeButtonsMode
        selectedVolumeDownLong = settings.volumeDownLongAction

        val (scrollView, container) = ui.createScrollableContainer(paddingHorizontalDp = 24)

        // Auto Advance & Dead-Man Switch
        ui.addSectionHeader(container, R.string.aa_controls_section_aa, isFirst = true)
        ui.addDescription(container, R.string.stealth_dead_man_summary)
        deadManSwitch = ui.addSwitch(container, R.string.stealth_dead_man_enable, settings.deadManEnabled)
        ui.addFieldLabel(container, R.string.stealth_dead_man_limit_label)
        deadManLimitInput = ui.addNumberInput(container, settings.deadManLimitCards)

        // Phone Volume +/- keys
        ui.addSectionHeader(container, R.string.aa_controls_section_volume)
        ui.addDescription(container, R.string.stealth_volume_buttons_summary)
        volumeButtonsModeBtn =
            ui.addOutlinedButton(container) {
                showVolumeButtonsModeDialog(ctx)
            }
        volumeDownLongBtn =
            ui.addOutlinedButton(container) {
                showVolumeDownLongDialog(ctx)
            }

        // Launch shortcuts (8BitDo key, Quick Tile, Digital Assistant)
        ui.addSectionHeader(container, R.string.aa_controls_section_shortcuts)
        controllerStatusText = ui.addStatusRow(container)
        controllerKeyBtn =
            ui.addOutlinedButton(container) {
                KioskControllerUnlockManager.showControllerKeyCaptureDialog(ctx) {
                    refreshControllerStatus(ctx)
                }
            }
        ui.addOutlinedButton(container, getString(R.string.stealth_lock_aod_add_tile)) {
            LockScreenAodTileService.requestAddTile(ctx)
        }
        ui.addOutlinedButton(container, getString(R.string.stealth_open_assistant_settings)) {
            StealthStudyManager.openDigitalAssistantSettings(ctx)
        }

        refreshButtonLabels()
        refreshControllerStatus(ctx)

        val dialog =
            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.aa_controls_title)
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

    override fun onResume() {
        super.onResume()
        val ctx = context ?: return
        if (::controllerStatusText.isInitialized) {
            refreshControllerStatus(ctx)
        }
    }

    private fun refreshButtonLabels() {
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
    }

    private fun refreshControllerStatus(ctx: Context) {
        val binding = KioskControllerUnlockManager.getBinding(ctx)
        val controllerLabel =
            binding?.formatDisplayLabel()
                ?: getString(R.string.stealth_lock_aod_controller_unregistered)
        controllerStatusText.text = getString(R.string.stealth_lock_aod_controller_status, controllerLabel)
        controllerKeyBtn.text =
            getString(
                if (binding != null) {
                    R.string.kiosk_action_change_controller_key
                } else {
                    R.string.kiosk_action_register_controller_key
                },
            )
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

    private fun saveWithValidation(ctx: Context): Boolean {
        val deadManLimit =
            deadManLimitInput.text
                .toString()
                .trim()
                .toIntOrNull()
        if (deadManLimit == null ||
            deadManLimit !in StealthStudyManager.MIN_DEAD_MAN_LIMIT_CARDS..StealthStudyManager.MAX_DEAD_MAN_LIMIT_CARDS
        ) {
            showThemedToast(ctx, R.string.aa_controls_deadman_invalid, false)
            return false
        }
        val updated =
            StealthStudyManager.getSettings(ctx).copy(
                deadManEnabled = deadManSwitch.isChecked,
                deadManLimitCards = deadManLimit,
                volumeButtonsMode = selectedVolumeButtonsMode,
                volumeDownLongAction = selectedVolumeDownLong,
            )
        StealthStudyManager.saveSettings(ctx, updated)
        onSettingsChanged?.invoke()
        showThemedToast(ctx, R.string.aa_controls_saved_toast, false)
        return true
    }

    companion object {
        private const val TAG = "AaControlsSettingsDialog"

        fun show(
            fragmentManager: FragmentManager,
            onSettingsChanged: (() -> Unit)? = null,
        ) {
            if (fragmentManager.isStateSaved) return
            val existing = fragmentManager.findFragmentByTag(TAG) as? AaControlsSettingsDialogFragment
            if (existing != null) {
                existing.onSettingsChanged = onSettingsChanged
                return
            }
            AaControlsSettingsDialogFragment()
                .apply {
                    this.onSettingsChanged = onSettingsChanged
                }.show(fragmentManager, TAG)
        }
    }
}
