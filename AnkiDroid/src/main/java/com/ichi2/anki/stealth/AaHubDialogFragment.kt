// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.ichi2.anki.BuildConfig
import com.ichi2.anki.R
import com.ichi2.anki.kiosk.KioskManager
import com.ichi2.anki.kiosk.KioskStatusDialogFragment
import com.ichi2.anki.kiosk.StudyNudgeManager
import com.ichi2.anki.kiosk.StudyNudgeSettingsDialogFragment
import com.ichi2.anki.stealth.StealthStudyManager.AodCardDisplayMode
import com.ichi2.anki.stealth.StealthStudyManager.AudioChannelMode
import com.ichi2.anki.stealth.StealthStudyManager.FeedbackStyle
import com.ichi2.anki.stealth.StealthStudyManager.StealthScreenMode

/**
 * Unified hub dialog for all AnkiDroid AA custom features, consolidating the previously
 * scattered overflow menu entries into a single clean menu with quick actions (when studying)
 * and 4 categorized cards with live status subtitles.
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
            view?.post { }
            return AlertDialog
                .Builder(ctx)
                .setTitle(R.string.kiosk_mode)
                .setMessage(R.string.kiosk_status_locked)
                .setPositiveButton(R.string.dialog_ok) { _, _ ->
                    KioskStatusDialogFragment.show(fm)
                }.create()
        }

        val density = ctx.resources.displayMetrics.density

        fun dp(value: Int): Int = (value * density).toInt()

        val container =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(10), dp(20), dp(8))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

        // Quick actions row shown only when opened from an active study screen
        if (onQuickModeSelected != null) {
            container.addView(
                TextView(ctx).apply {
                    text = getString(R.string.aa_hub_quick_section)
                    textSize = 13f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(dp(4), dp(2), dp(4), dp(6))
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )

            val quickRow =
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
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
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(4) },
            )
            quickRow.addView(
                bossKeyBtn,
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(4) },
            )
            container.addView(quickRow)

            container.addView(
                MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.stealth_lock_aod_open_now)
                    setOnClickListener {
                        LockScreenAodStudyActivity.launch(ctx)
                        dismissAllowingStateLoss()
                    }
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(10)
                },
            )
        }

        fun addCategoryCard(
            titleResId: Int,
            subtitle: String,
            onClick: () -> Unit,
        ) {
            val card =
                MaterialCardView(ctx).apply {
                    radius = dp(12).toFloat()
                    cardElevation = 0f
                    strokeWidth = dp(1)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onClick() }
                }
            val inner =
                LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                }
            inner.addView(
                TextView(ctx).apply {
                    text = getString(titleResId)
                    textSize = 15f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                },
            )
            inner.addView(
                TextView(ctx).apply {
                    text = subtitle
                    textSize = 12.5f
                    alpha = 0.78f
                    setPadding(0, dp(2), 0, 0)
                },
            )
            card.addView(inner)
            container.addView(
                card,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(6)
                },
            )
        }

        val fm = parentFragmentManager
        val settingsCb = onSettingsChanged

        // 1. Lock-screen AOD & launch shortcuts
        addCategoryCard(
            titleResId = R.string.aa_hub_aod_title,
            subtitle = buildAodSummary(ctx),
        ) {
            dismissAllowingStateLoss()
            AodLockScreenSettingsDialogFragment.show(fm, onSettingsChanged = settingsCb)
        }

        // 2. Stealth study, audio & keys
        addCategoryCard(
            titleResId = R.string.aa_hub_stealth_title,
            subtitle = buildStealthSummary(ctx),
        ) {
            dismissAllowingStateLoss()
            StealthStudySettingsDialogFragment.show(fm, onSettingsChanged = settingsCb)
        }

        // 3. Study nudges & reminders
        addCategoryCard(
            titleResId = R.string.aa_hub_nudge_title,
            subtitle = buildNudgeSummary(ctx),
        ) {
            dismissAllowingStateLoss()
            StudyNudgeSettingsDialogFragment.show(fm)
        }

        // 4. Kiosk mode & app updates
        addCategoryCard(
            titleResId = R.string.aa_hub_kiosk_title,
            subtitle =
                getString(
                    if (kioskSnap.isDeviceOwner) {
                        R.string.aa_hub_kiosk_summary_owner
                    } else {
                        R.string.aa_hub_kiosk_summary_standard
                    },
                    BuildConfig.VERSION_NAME,
                ),
        ) {
            dismissAllowingStateLoss()
            KioskStatusDialogFragment.show(fm)
        }

        val scrollView = ScrollView(ctx).apply { addView(container) }
        return AlertDialog
            .Builder(ctx)
            .setTitle(R.string.aa_menu_title)
            .setView(scrollView)
            .setNegativeButton(R.string.close, null)
            .create()
    }

    private fun buildAodSummary(ctx: Context): String {
        val s = StealthStudyManager.getSettings(ctx)
        if (!s.lockScreenAodEnabled) {
            return getString(R.string.aa_hub_aod_summary_off)
        }
        val modeLabel =
            when (s.aodCardDisplayMode) {
                AodCardDisplayMode.SINGLE_SIDE -> getString(R.string.aod_card_mode_single_side)
                AodCardDisplayMode.FRONT_ONLY -> getString(R.string.aod_card_mode_front_only)
                AodCardDisplayMode.BACK_ONLY -> getString(R.string.aod_card_mode_back_only)
            }
        return getString(R.string.aa_hub_aod_summary_on, modeLabel, s.lockScreenAodBrightnessPercent)
    }

    private fun buildStealthSummary(ctx: Context): String {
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
        return getString(R.string.aa_hub_stealth_summary, feedback, channel)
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
