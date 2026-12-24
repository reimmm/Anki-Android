// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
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
import com.ichi2.anki.stealth.AaDialogUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Group 4 (`AnkiDroid AA` > Habits & device management): Gentle study nudges.
 * Accessibility permissions are centralized in [AaSystemDialogFragment].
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

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val ui = AaDialogUi(ctx)
        val settings = StudyNudgeManager.getSettings(ctx)
        selectedDeckId = settings.targetDeckId
        selectedDeckName = settings.targetDeckName
        selectedAppPackages = settings.appPackages.toMutableSet()

        val (scrollView, container) = ui.createScrollableContainer(paddingHorizontalDp = 24)

        // Common: Target Deck
        ui.addSectionHeader(container, R.string.study_nudge_section_deck, isFirst = true)
        deckSummaryBtn =
            ui.addOutlinedButton(container) {
                showDeckPickerDialog(ctx)
            }
        refreshDeckButtonLabel()

        // Device unlock nudge
        ui.addSectionHeader(container, R.string.study_nudge_section_unlock)
        unlockSwitch = ui.addSwitch(container, R.string.study_nudge_unlock_enable, settings.unlockEnabled)
        ui.addFieldLabel(container, R.string.study_nudge_cards_label)
        unlockCardsInput = ui.addNumberInput(container, settings.unlockCards)
        ui.addFieldLabel(container, R.string.study_nudge_unlock_cooldown_label)
        unlockCooldownInput = ui.addNumberInput(container, settings.unlockCooldownMinutes)

        // Target app launch nudge
        ui.addSectionHeader(container, R.string.study_nudge_section_app)
        appSwitch = ui.addSwitch(container, R.string.study_nudge_app_enable, settings.appEnabled)
        selectAppsBtn =
            ui.addOutlinedButton(container) {
                showAppMultiSelectDialog(ctx)
            }
        refreshAppsButtonLabel()
        ui.addFieldLabel(container, R.string.study_nudge_cards_label)
        appCardsInput = ui.addNumberInput(container, settings.appCards)
        ui.addFieldLabel(container, R.string.study_nudge_app_allow_minutes_label)
        appAllowMinutesInput = ui.addNumberInput(container, settings.appAllowMinutes)

        // Idle reminder notification
        ui.addSectionHeader(container, R.string.study_nudge_section_reminder)
        reminderSwitch = ui.addSwitch(container, R.string.study_nudge_reminder_enable, settings.reminderEnabled)
        ui.addFieldLabel(container, R.string.study_nudge_reminder_minutes_label)
        reminderMinutesInput = ui.addNumberInput(container, settings.reminderMinutes)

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
