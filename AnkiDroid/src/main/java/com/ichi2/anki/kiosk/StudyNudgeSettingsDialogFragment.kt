// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.app.Dialog
import android.content.Context
import android.content.Intent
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
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.libanki.DeckId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Configuration dialog for gentle study nudges:
 * - Target deck (default: last studied deck, or any specific deck)
 * - Device unlock overlay nudge (cards N, cooldown minutes)
 * - Target app launch overlay nudge (target apps, cards N, post-completion allowance M minutes)
 * - Idle reminder notification (notify X minutes after last review)
 */
class StudyNudgeSettingsDialogFragment : DialogFragment() {
    private var selectedDeckId: DeckId = StudyNudgeManager.TARGET_DECK_LAST_STUDIED
    private var selectedDeckName: String = ""
    private var selectedAppPackages: MutableSet<String> = mutableSetOf()

    private lateinit var deckSummaryBtn: MaterialButton
    private lateinit var unlockSwitch: MaterialSwitch
    private lateinit var unlockCardsInput: EditText
    private lateinit var unlockCooldownInput: EditText
    private lateinit var appSwitch: MaterialSwitch
    private lateinit var appCardsInput: EditText
    private lateinit var appAllowMinutesInput: EditText
    private lateinit var selectAppsBtn: MaterialButton
    private lateinit var reminderSwitch: MaterialSwitch
    private lateinit var reminderMinutesInput: EditText
    private lateinit var accessibilityHintBtn: MaterialButton

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val settings = StudyNudgeManager.getSettings(ctx)
        selectedDeckId = settings.targetDeckId
        selectedDeckName = settings.targetDeckName
        selectedAppPackages = settings.appPackages.toMutableSet()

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

        fun addFieldLabel(resId: Int) {
            val tv =
                TextView(ctx).apply {
                    text = getString(resId)
                    textSize = 13f
                    setPadding(0, dp(6), 0, 0)
                }
            container.addView(tv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        fun addNumberInput(initialValue: Int): EditText =
            EditText(ctx).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(initialValue.toString())
                setSelection(text.length)
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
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

        // Accessibility hint if service is not running
        accessibilityHintBtn =
            MaterialButton(ctx).apply {
                text = getString(R.string.kiosk_action_open_accessibility)
                visibility = if (KioskAccessibilityService.isRunning()) View.GONE else View.VISIBLE
                setOnClickListener {
                    KioskAccessibilityService.openAccessibilitySettings(ctx)
                }
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }

        // Common: Target Deck
        addSectionTitle(R.string.study_nudge_section_deck)
        deckSummaryBtn =
            MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setOnClickListener { showDeckPickerDialog(ctx) }
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        refreshDeckButtonLabel()

        // 1. Device unlock nudge
        addSectionTitle(R.string.study_nudge_section_unlock)
        unlockSwitch = addSwitch(R.string.study_nudge_unlock_enable, settings.unlockEnabled)
        addFieldLabel(R.string.study_nudge_cards_label)
        unlockCardsInput = addNumberInput(settings.unlockCards)
        addFieldLabel(R.string.study_nudge_unlock_cooldown_label)
        unlockCooldownInput = addNumberInput(settings.unlockCooldownMinutes)

        // 2. Target app launch nudge
        addSectionTitle(R.string.study_nudge_section_app)
        appSwitch = addSwitch(R.string.study_nudge_app_enable, settings.appEnabled)
        selectAppsBtn =
            MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                setOnClickListener { showAppMultiSelectDialog(ctx) }
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        refreshAppsButtonLabel()
        addFieldLabel(R.string.study_nudge_cards_label)
        appCardsInput = addNumberInput(settings.appCards)
        addFieldLabel(R.string.study_nudge_app_allow_minutes_label)
        appAllowMinutesInput = addNumberInput(settings.appAllowMinutes)

        // 3. Idle reminder notification
        addSectionTitle(R.string.study_nudge_section_reminder)
        reminderSwitch = addSwitch(R.string.study_nudge_reminder_enable, settings.reminderEnabled)
        addFieldLabel(R.string.study_nudge_reminder_minutes_label)
        reminderMinutesInput = addNumberInput(settings.reminderMinutes)

        val scrollView =
            ScrollView(ctx).apply {
                addView(container)
            }

        val dialog =
            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.study_nudge_title)
                .setView(scrollView)
                .setPositiveButton(R.string.dialog_ok, null)
                .setNegativeButton(R.string.dialog_cancel, null)
                .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (saveFromInputs(ctx)) {
                    dialog.dismiss()
                }
            }
        }
        return dialog
    }

    override fun onResume() {
        super.onResume()
        if (::accessibilityHintBtn.isInitialized) {
            accessibilityHintBtn.visibility = if (KioskAccessibilityService.isRunning()) View.GONE else View.VISIBLE
        }
    }

    private fun refreshDeckButtonLabel() {
        val label =
            if (selectedDeckId == StudyNudgeManager.TARGET_DECK_LAST_STUDIED) {
                getString(R.string.study_nudge_deck_last_studied)
            } else {
                selectedDeckName.ifBlank { "#$selectedDeckId" }
            }
        deckSummaryBtn.text = getString(R.string.study_nudge_deck_button, label)
    }

    private fun refreshAppsButtonLabel() {
        selectAppsBtn.text = getString(R.string.study_nudge_select_apps_button, selectedAppPackages.size)
    }

    private fun showDeckPickerDialog(ctx: Context) {
        lifecycleScope.launch {
            val decks =
                runCatching {
                    withCol { decks.allNamesAndIds(skipEmptyDefault = false, includeFiltered = true) }
                }.getOrDefault(emptyList())
            if (!isAdded || context == null) return@launch

            val labels = ArrayList<String>(decks.size + 1)
            val ids = ArrayList<DeckId>(decks.size + 1)
            labels.add(getString(R.string.study_nudge_deck_last_studied))
            ids.add(StudyNudgeManager.TARGET_DECK_LAST_STUDIED)
            for (deck in decks) {
                labels.add(deck.name)
                ids.add(deck.id)
            }
            val checkedIndex = ids.indexOf(selectedDeckId).coerceAtLeast(0)

            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.study_nudge_section_deck)
                .setSingleChoiceItems(labels.toTypedArray(), checkedIndex) { dialog, which ->
                    selectedDeckId = ids[which]
                    selectedDeckName = if (which == 0) "" else labels[which]
                    refreshDeckButtonLabel()
                    dialog.dismiss()
                }.setNegativeButton(R.string.dialog_cancel, null)
                .show()
        }
    }

    private fun showAppMultiSelectDialog(ctx: Context) {
        lifecycleScope.launch {
            val installedApps =
                withContext(Dispatchers.IO) {
                    val pm = ctx.packageManager
                    val queryIntent =
                        Intent(Intent.ACTION_MAIN).apply {
                            addCategory(Intent.CATEGORY_LAUNCHER)
                        }
                    pm
                        .queryIntentActivities(queryIntent, 0)
                        .mapNotNull { resolveInfo ->
                            val pkg = resolveInfo.activityInfo?.packageName ?: return@mapNotNull null
                            if (pkg == ctx.packageName) return@mapNotNull null
                            val appLabel =
                                resolveInfo
                                    .loadLabel(pm)
                                    .toString()
                                    .trim()
                                    .ifEmpty { pkg }
                            pkg to appLabel
                        }.distinctBy { it.first }
                        .sortedBy { it.second.lowercase() }
                }
            if (!isAdded || context == null) return@launch

            val labels = installedApps.map { "${it.second} (${it.first})" }.toTypedArray()
            val packages = installedApps.map { it.first }
            val checked = BooleanArray(packages.size) { i -> packages[i] in selectedAppPackages }

            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.study_nudge_select_apps_title)
                .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    if (isChecked) {
                        selectedAppPackages.add(packages[which])
                    } else {
                        selectedAppPackages.remove(packages[which])
                    }
                }.setPositiveButton(R.string.dialog_ok) { _, _ ->
                    refreshAppsButtonLabel()
                }.setNegativeButton(R.string.dialog_cancel, null)
                .show()
        }
    }

    private fun saveFromInputs(ctx: Context): Boolean {
        val unlockCards =
            unlockCardsInput.text
                ?.toString()
                ?.trim()
                ?.toIntOrNull()
        val unlockCooldown =
            unlockCooldownInput.text
                ?.toString()
                ?.trim()
                ?.toIntOrNull()
        val appCards =
            appCardsInput.text
                ?.toString()
                ?.trim()
                ?.toIntOrNull()
        val appAllowMinutes =
            appAllowMinutesInput.text
                ?.toString()
                ?.trim()
                ?.toIntOrNull()
        val reminderMinutes =
            reminderMinutesInput.text
                ?.toString()
                ?.trim()
                ?.toIntOrNull()

        if (unlockCards == null || unlockCards < 1 ||
            unlockCooldown == null || unlockCooldown < 0 ||
            appCards == null || appCards < 1 ||
            appAllowMinutes == null || appAllowMinutes < 1 ||
            reminderMinutes == null || reminderMinutes < 1
        ) {
            showThemedToast(ctx, R.string.study_nudge_invalid_numbers, false)
            return false
        }

        StudyNudgeManager.saveSettings(
            ctx,
            StudyNudgeManager.NudgeSettings(
                targetDeckId = selectedDeckId,
                targetDeckName = selectedDeckName,
                unlockEnabled = unlockSwitch.isChecked,
                unlockCards = unlockCards,
                unlockCooldownMinutes = unlockCooldown,
                appEnabled = appSwitch.isChecked,
                appCards = appCards,
                appAllowMinutes = appAllowMinutes,
                appPackages = selectedAppPackages.toSet(),
                reminderEnabled = reminderSwitch.isChecked,
                reminderMinutes = reminderMinutes,
            ),
        )
        showThemedToast(ctx, R.string.study_nudge_saved_toast, false)
        return true
    }

    companion object {
        private const val TAG = "StudyNudgeSettingsDialog"

        fun show(fragmentManager: FragmentManager) {
            if (fragmentManager.isStateSaved) return
            val existing = fragmentManager.findFragmentByTag(TAG) as? DialogFragment
            existing?.dismissAllowingStateLoss()
            StudyNudgeSettingsDialogFragment().show(fragmentManager, TAG)
        }
    }
}
