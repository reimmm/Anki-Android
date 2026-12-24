// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.button.MaterialButton
import com.ichi2.anki.BuildConfig
import com.ichi2.anki.R
import com.ichi2.anki.kiosk.AaSystemDialogFragment
import com.ichi2.anki.kiosk.KioskAccessibilityService
import com.ichi2.anki.kiosk.KioskControllerUnlockManager
import com.ichi2.anki.kiosk.KioskManager
import com.ichi2.anki.kiosk.KioskStatusDialogFragment
import com.ichi2.anki.kiosk.StudyNudgeManager
import com.ichi2.anki.kiosk.StudyNudgeSettingsDialogFragment
import com.ichi2.anki.stealth.StealthStudyManager.AudioChannelMode
import com.ichi2.anki.stealth.StealthStudyManager.BossKeyStyle
import com.ichi2.anki.stealth.StealthStudyManager.FeedbackStyle
import com.ichi2.anki.stealth.StealthStudyManager.StealthScreenMode
import com.ichi2.anki.stealth.StealthStudyManager.VolumeButtonsMode

/**
 * Unified role-based hub dialog for all AnkiDroid AA custom features.
 *
 * Groups settings cleanly by responsibility using [AaDialogUi]:
 * - Quick actions (when opened from an active study screen)
 * - Study customization: Display/AOD/disguise, Audio/earphone safety, Controls/Auto Advance/shortcuts
 * - Habits & device management: Study nudges, Kiosk mode, Permissions & app updates
 *
 * When Kiosk mode is actively locked, opens [KioskStatusDialogFragment] directly so lock controls
 * stay front and center and non-Kiosk settings remain inaccessible.
 */
class AaHubDialogFragment : DialogFragment() {
    var onSettingsChanged: (() -> Unit)? = null
    var onQuickModeSelected: ((StealthScreenMode) -> Unit)? = null

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val kioskSnap = KioskManager.getStatusSnapshot(ctx)
        if (kioskSnap.isLocked) {
            val fm = parentFragmentManager
            return AlertDialog
                .Builder(ctx)
                .setTitle(R.string.kiosk_mode)
                .setMessage(R.string.kiosk_status_locked)
                .setPositiveButton(R.string.dialog_ok) { _, _ ->
                    KioskStatusDialogFragment.show(fm)
                }.create()
        }

        val ui = AaDialogUi(ctx)
        val (scrollView, container) = ui.createScrollableContainer(paddingHorizontalDp = 20)
        val fm = parentFragmentManager
        val settingsCb = onSettingsChanged

        // Quick actions (only when opened from an active study screen)
        if (onQuickModeSelected != null) {
            ui.addGroupHeader(container, R.string.aa_hub_quick_section, isFirst = true)

            val quickRow =
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams =
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            WRAP_CONTENT,
                        )
                }
            val blackoutBtn =
                MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.aa_hub_quick_blackout)
                    setOnClickListener {
                        onQuickModeSelected?.invoke(StealthScreenMode.BLACKOUT_MANUAL)
                        dismissAllowingStateLoss()
                    }
                }
            val bossKeyBtn =
                MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.aa_hub_quick_boss_key)
                    setOnClickListener {
                        onQuickModeSelected?.invoke(StealthScreenMode.BOSS_KEY)
                        dismissAllowingStateLoss()
                    }
                }
            quickRow.addView(
                blackoutBtn,
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = ui.dp(4) },
            )
            quickRow.addView(
                bossKeyBtn,
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = ui.dp(4) },
            )
            container.addView(quickRow)

            ui.addOutlinedButton(container, getString(R.string.stealth_lock_aod_open_now)) {
                LockScreenAodStudyActivity.launch(ctx)
                dismissAllowingStateLoss()
            }
        }

        // Group 1: Study customization
        ui.addGroupHeader(container, R.string.aa_hub_group_study, isFirst = onQuickModeSelected == null)

        ui.addHubCard(
            container = container,
            titleResId = R.string.aa_hub_display_title,
            subtitle = buildDisplaySummary(ctx),
        ) {
            dismissAllowingStateLoss()
            AaDisplaySettingsDialogFragment.show(fm, onSettingsChanged = settingsCb)
        }

        ui.addHubCard(
            container = container,
            titleResId = R.string.aa_hub_audio_title,
            subtitle = buildAudioSummary(ctx),
        ) {
            dismissAllowingStateLoss()
            AaAudioSettingsDialogFragment.show(fm, onSettingsChanged = settingsCb)
        }

        ui.addHubCard(
            container = container,
            titleResId = R.string.aa_hub_controls_title,
            subtitle = buildControlsSummary(ctx),
        ) {
            dismissAllowingStateLoss()
            AaControlsSettingsDialogFragment.show(fm, onSettingsChanged = settingsCb)
        }

        // Group 2: Habits & device management
        ui.addGroupHeader(container, R.string.aa_hub_group_management)

        ui.addHubCard(
            container = container,
            titleResId = R.string.aa_hub_nudge_title,
            subtitle = buildNudgeSummary(ctx),
        ) {
            dismissAllowingStateLoss()
            StudyNudgeSettingsDialogFragment.show(fm)
        }

        ui.addHubCard(
            container = container,
            titleResId = R.string.aa_hub_kiosk_title,
            subtitle = buildKioskSummary(kioskSnap),
        ) {
            dismissAllowingStateLoss()
            KioskStatusDialogFragment.show(fm)
        }

        ui.addHubCard(
            container = container,
            titleResId = R.string.aa_hub_system_title,
            subtitle = buildSystemSummary(kioskSnap),
        ) {
            dismissAllowingStateLoss()
            AaSystemDialogFragment.show(fm)
        }

        return AlertDialog
            .Builder(ctx)
            .setTitle(R.string.aa_menu_title)
            .setView(scrollView)
            .setNegativeButton(R.string.close, null)
            .create()
    }

    private fun buildDisplaySummary(ctx: Context): String {
        val s = StealthStudyManager.getSettings(ctx)
        val faceDown = getString(if (s.faceDownStealthEnabled) R.string.aa_hub_facedown_on else R.string.aa_hub_facedown_off)
        val boss =
            getString(
                when (s.bossKeyStyle) {
                    BossKeyStyle.CLOCK -> R.string.aa_hub_boss_clock
                    BossKeyStyle.CALCULATOR -> R.string.aa_hub_boss_calc
                },
            )
        return if (s.lockScreenAodEnabled) {
            getString(R.string.aa_hub_display_summary_on, s.lockScreenAodBrightnessPercent, faceDown, boss)
        } else {
            getString(R.string.aa_hub_display_summary_off, faceDown, boss)
        }
    }

    private fun buildAudioSummary(ctx: Context): String {
        val s = StealthStudyManager.getSettings(ctx)
        val feedback =
            when (s.feedbackStyle) {
                FeedbackStyle.EAR_SIGN -> getString(R.string.stealth_feedback_ear_sign)
                FeedbackStyle.MARIMBA -> getString(R.string.stealth_feedback_marimba)
                FeedbackStyle.SILENT -> getString(R.string.stealth_feedback_silent)
            }
        val channel =
            when (s.audioChannelMode) {
                AudioChannelMode.STEREO_PANNING -> getString(R.string.stealth_channel_stereo)
                AudioChannelMode.LEFT_ONLY -> getString(R.string.stealth_channel_left_only)
                AudioChannelMode.RIGHT_ONLY -> getString(R.string.stealth_channel_right_only)
                AudioChannelMode.BOTH_NORMAL -> getString(R.string.stealth_channel_both)
            }
        return getString(
            if (s.btAudioOnlyEnabled) R.string.aa_hub_audio_summary_bt else R.string.aa_hub_audio_summary_all,
            feedback,
            channel,
        )
    }

    private fun buildControlsSummary(ctx: Context): String {
        val s = StealthStudyManager.getSettings(ctx)
        val deadMan =
            if (s.deadManEnabled) {
                getString(R.string.aa_hub_controls_deadman_on, s.deadManLimitCards)
            } else {
                getString(R.string.aa_hub_controls_deadman_off)
            }
        val vol =
            getString(
                when (s.volumeButtonsMode) {
                    VolumeButtonsMode.ALWAYS -> R.string.aa_hub_vol_always
                    VolumeButtonsMode.STEALTH_ONLY -> R.string.aa_hub_vol_stealth
                    VolumeButtonsMode.OFF -> R.string.aa_hub_vol_off
                },
            )
        val key =
            getString(
                if (KioskControllerUnlockManager.getBinding(ctx) != null) {
                    R.string.aa_hub_controls_key_set
                } else {
                    R.string.aa_hub_controls_key_unset
                },
            )
        return getString(R.string.aa_hub_controls_summary, deadMan, vol, key)
    }

    private fun buildNudgeSummary(ctx: Context): String {
        val s = StudyNudgeManager.getSettings(ctx)
        val active =
            buildList {
                if (s.unlockEnabled) add(getString(R.string.aa_hub_nudge_unlock))
                if (s.appEnabled) add(getString(R.string.aa_hub_nudge_app))
                if (s.reminderEnabled) add(getString(R.string.aa_hub_nudge_reminder))
            }
        return if (active.isEmpty()) {
            getString(R.string.aa_hub_nudge_summary_off)
        } else {
            getString(R.string.aa_hub_nudge_summary_on, active.joinToString(" / "))
        }
    }

    private fun buildKioskSummary(snap: KioskManager.KioskStatusSnapshot): String {
        val qr = getString(if (snap.hasQrKey) R.string.aa_hub_kiosk_qr_set else R.string.aa_hub_kiosk_qr_unset)
        val status =
            if (snap.isBreakActive) {
                getString(R.string.kiosk_status_break, KioskManager.formatDuration(snap.remainingBreakMillis))
            } else {
                getString(R.string.kiosk_status_unlocked)
            }
        val base = getString(R.string.aa_hub_kiosk_summary, status, qr)
        return if (snap.bankedBreakMillis > 0L) {
            "$base · ${KioskManager.formatDuration(snap.bankedBreakMillis)}"
        } else {
            base
        }
    }

    private fun buildSystemSummary(snap: KioskManager.KioskStatusSnapshot): String {
        val accessibility =
            getString(
                if (KioskAccessibilityService.isRunning()) {
                    R.string.aa_hub_state_active
                } else {
                    R.string.aa_hub_state_inactive
                },
            )
        val owner =
            getString(
                if (snap.isDeviceOwner) {
                    R.string.aa_hub_state_active
                } else {
                    R.string.aa_hub_state_inactive
                },
            )
        return getString(R.string.aa_hub_system_summary, accessibility, owner, BuildConfig.VERSION_NAME)
    }

    companion object {
        private const val TAG = "AaHubDialog"

        fun show(
            context: Context,
            fragmentManager: FragmentManager,
            onSettingsChanged: (() -> Unit)? = null,
            onQuickModeSelected: ((StealthScreenMode) -> Unit)? = null,
        ) {
            if (fragmentManager.isStateSaved) return
            if (KioskManager.getStatusSnapshot(context).isLocked) {
                KioskStatusDialogFragment.show(fragmentManager)
                return
            }
            val existing = fragmentManager.findFragmentByTag(TAG) as? AaHubDialogFragment
            if (existing != null) {
                existing.onSettingsChanged = onSettingsChanged
                existing.onQuickModeSelected = onQuickModeSelected
                return
            }
            AaHubDialogFragment()
                .apply {
                    this.onSettingsChanged = onSettingsChanged
                    this.onQuickModeSelected = onQuickModeSelected
                }.show(fragmentManager, TAG)
        }
    }
}
