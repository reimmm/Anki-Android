// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.app.Dialog
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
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
import com.ichi2.anki.kiosk.KioskAccessibilityService
import com.ichi2.anki.kiosk.KioskControllerUnlockManager
import com.ichi2.anki.stealth.StealthStudyManager.AodCardDisplayMode

/**
 * Focused configuration dialog for lock-screen AOD study display and launch shortcuts:
 * - Section 1: AOD enable toggle, single-side card display mode, brightness %, and preview
 * - Section 2: Quick Settings tile ("Anki AOD"), 8BitDo lock-screen key, Digital Assistant,
 *   and Accessibility service shortcut
 */
class AodLockScreenSettingsDialogFragment : DialogFragment() {
    var onSettingsChanged: (() -> Unit)? = null

    private lateinit var aodEnabledSwitch: MaterialSwitch
    private lateinit var cardModeBtn: MaterialButton
    private lateinit var brightnessInput: EditText
    private lateinit var controllerStatusText: TextView
    private lateinit var controllerKeyBtn: MaterialButton
    private lateinit var accessibilityStatusText: TextView
    private lateinit var accessibilityBtn: MaterialButton

    private var selectedCardMode: AodCardDisplayMode = AodCardDisplayMode.SINGLE_SIDE

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val settings = StealthStudyManager.getSettings(ctx)
        selectedCardMode = settings.aodCardDisplayMode

        val density = ctx.resources.displayMetrics.density

        fun dp(value: Int): Int = (value * density).toInt()

        val container =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(12), dp(24), dp(8))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

        fun addSectionTitle(resId: Int) {
            container.addView(
                TextView(ctx).apply {
                    text = getString(resId)
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(0, dp(12), 0, dp(4))
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        }

        fun addNote(resId: Int): TextView =
            TextView(ctx)
                .apply {
                    text = getString(resId)
                    textSize = 12.5f
                    setPadding(0, dp(2), 0, dp(6))
                }.also {
                    container.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                }

        fun addFieldLabel(resId: Int) {
            container.addView(
                TextView(ctx).apply {
                    text = getString(resId)
                    textSize = 13f
                    setPadding(0, dp(6), 0, 0)
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        }

        fun addOutlinedButton(): MaterialButton =
            MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                val params =
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = dp(6)
                    }
                container.addView(this, params)
            }

        // 1. Lock-screen AOD card display
        addSectionTitle(R.string.aod_settings_section_display)
        aodEnabledSwitch =
            MaterialSwitch(ctx).apply {
                text = getString(R.string.stealth_lock_aod_enable)
                isChecked = settings.lockScreenAodEnabled
                setPadding(0, dp(4), 0, dp(4))
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }

        cardModeBtn =
            addOutlinedButton().apply {
                setOnClickListener { showCardModeDialog(ctx) }
            }

        addNote(R.string.aod_settings_media_audio_note)

        addFieldLabel(R.string.stealth_lock_aod_brightness_label)
        brightnessInput =
            EditText(ctx).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(settings.lockScreenAodBrightnessPercent.toString())
                setSelection(text.length)
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }

        addOutlinedButton().apply {
            text = getString(R.string.stealth_lock_aod_open_now)
            setOnClickListener {
                saveInputsOnly(ctx)
                LockScreenAodStudyActivity.launch(ctx)
                dismissAllowingStateLoss()
            }
        }

        // 2. Lock-screen launch shortcuts
        addSectionTitle(R.string.aod_settings_section_launch)
        addNote(R.string.stealth_lock_aod_summary)

        addOutlinedButton().apply {
            text = getString(R.string.stealth_lock_aod_add_tile)
            setOnClickListener {
                LockScreenAodTileService.requestAddTile(ctx)
            }
        }

        controllerStatusText =
            TextView(ctx).apply {
                textSize = 12.5f
                setPadding(0, dp(10), 0, dp(2))
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        controllerKeyBtn =
            addOutlinedButton().apply {
                setOnClickListener {
                    KioskControllerUnlockManager.showControllerKeyCaptureDialog(ctx) {
                        refreshDynamicStatus(ctx)
                    }
                }
            }

        addOutlinedButton().apply {
            text = getString(R.string.stealth_open_assistant_settings)
            setOnClickListener {
                StealthStudyManager.openDigitalAssistantSettings(ctx)
            }
        }

        accessibilityStatusText =
            TextView(ctx).apply {
                textSize = 12.5f
                setPadding(0, dp(10), 0, dp(2))
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        accessibilityBtn =
            addOutlinedButton().apply {
                text = getString(R.string.kiosk_action_open_accessibility)
                setOnClickListener {
                    KioskAccessibilityService.openAccessibilitySettings(ctx)
                }
            }

        refreshButtonLabels()
        refreshDynamicStatus(ctx)

        val scrollView = ScrollView(ctx).apply { addView(container) }
        val dialog =
            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.aod_settings_title)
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
        if (::accessibilityStatusText.isInitialized) {
            refreshDynamicStatus(ctx)
        }
    }

    private fun refreshButtonLabels() {
        val modeLabel =
            when (selectedCardMode) {
                AodCardDisplayMode.SINGLE_SIDE -> getString(R.string.aod_card_mode_single_side)
                AodCardDisplayMode.FRONT_ONLY -> getString(R.string.aod_card_mode_front_only)
                AodCardDisplayMode.BACK_ONLY -> getString(R.string.aod_card_mode_back_only)
            }
        cardModeBtn.text = getString(R.string.aod_card_mode_button, modeLabel)
    }

    private fun refreshDynamicStatus(ctx: Context) {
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

        val accessibilityActive = KioskAccessibilityService.isRunning()
        accessibilityStatusText.text =
            getString(
                if (accessibilityActive) {
                    R.string.kiosk_accessibility_status_active
                } else {
                    R.string.kiosk_accessibility_status_inactive
                },
            )
        accessibilityBtn.visibility =
            if (!accessibilityActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                View.VISIBLE
            } else {
                View.GONE
            }
    }

    private fun showCardModeDialog(ctx: Context) {
        val entries = AodCardDisplayMode.entries
        val labels =
            arrayOf(
                getString(R.string.aod_card_mode_single_side),
                getString(R.string.aod_card_mode_front_only),
                getString(R.string.aod_card_mode_back_only),
            )
        AlertDialog
            .Builder(ctx)
            .setTitle(R.string.aod_card_mode_title)
            .setSingleChoiceItems(labels, entries.indexOf(selectedCardMode)) { d, which ->
                selectedCardMode = entries[which]
                refreshButtonLabels()
                d.dismiss()
            }.show()
    }

    private fun saveInputsOnly(ctx: Context) {
        val brightness =
            brightnessInput.text
                .toString()
                .trim()
                .toIntOrNull()
                ?.takeIf { it in StealthStudyManager.MIN_AOD_BRIGHTNESS_PERCENT..StealthStudyManager.MAX_AOD_BRIGHTNESS_PERCENT }
                ?: StealthStudyManager.getSettings(ctx).lockScreenAodBrightnessPercent
        val updated =
            StealthStudyManager.getSettings(ctx).copy(
                lockScreenAodEnabled = aodEnabledSwitch.isChecked,
                lockScreenAodBrightnessPercent = brightness,
                aodCardDisplayMode = selectedCardMode,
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
                aodCardDisplayMode = selectedCardMode,
            )
        StealthStudyManager.saveSettings(ctx, updated)
        onSettingsChanged?.invoke()
        showThemedToast(ctx, R.string.aod_settings_saved_toast, false)
        return true
    }

    companion object {
        private const val TAG = "AodLockScreenSettingsDialog"

        fun show(
            fragmentManager: FragmentManager,
            onSettingsChanged: (() -> Unit)? = null,
        ) {
            if (fragmentManager.isStateSaved) return
            val existing = fragmentManager.findFragmentByTag(TAG) as? AodLockScreenSettingsDialogFragment
            if (existing != null) {
                existing.onSettingsChanged = onSettingsChanged
                return
            }
            AodLockScreenSettingsDialogFragment()
                .apply {
                    this.onSettingsChanged = onSettingsChanged
                }.show(fragmentManager, TAG)
        }
    }
}
