// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.ichi2.anki.BuildConfig
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.kiosk.KioskQrScannerActivity.ScanMode
import com.ichi2.anki.stealth.StealthStudySettingsDialogFragment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Control dialog for Kiosk mode: displays lock/break status, Device Owner status,
 * reward settings, Accessibility & controller unlock key setup, and Device Owner self-update.
 */
class KioskStatusDialogFragment : DialogFragment() {
    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var statusLineText: TextView
    private lateinit var deviceOwnerText: TextView
    private lateinit var qrStatusText: TextView
    private lateinit var accessibilityStatusText: TextView
    private lateinit var controllerUnlockText: TextView
    private lateinit var rewardRuleText: TextView
    private lateinit var rewardProgressText: TextView
    private lateinit var rewardProgressBar: LinearProgressIndicator
    private lateinit var bankedBreakText: TextView
    private lateinit var copyAdbBtn: MaterialButton
    private lateinit var registerOrChangeQrBtn: MaterialButton
    private lateinit var lockQrBtn: MaterialButton
    private lateinit var startBreakBtn: MaterialButton
    private lateinit var endBreakEarlyBtn: MaterialButton
    private lateinit var unlockQrBtn: MaterialButton
    private lateinit var openAccessibilityBtn: MaterialButton
    private lateinit var controllerUnlockBtn: MaterialButton
    private lateinit var studyNudgeSettingsBtn: MaterialButton
    private lateinit var stealthSettingsBtn: MaterialButton
    private lateinit var updateGithubBtn: MaterialButton
    private lateinit var updateLocalApkBtn: MaterialButton

    private val refreshTick =
        object : Runnable {
            override fun run() {
                if (isAdded && context != null) {
                    refreshUi()
                    uiHandler.postDelayed(this, 1000L)
                }
            }
        }

    private val qrScanLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (isAdded && context != null) {
                refreshUi()
                if (result.resultCode == Activity.RESULT_OK) {
                    val snapshot = KioskManager.getStatusSnapshot(requireContext())
                    // Keep dialog open after registering QR so user can immediately scan to lock
                    if (snapshot.isLocked || !snapshot.hasQrKey) {
                        dismissAllowingStateLoss()
                    }
                }
            }
        }

    private val localApkPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null && isAdded && context != null) {
                installLocalApkUri(requireContext(), uri)
            }
        }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val density = ctx.resources.displayMetrics.density

        fun dp(value: Int): Int = (value * density).toInt()

        val container =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(12), dp(24), dp(8))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

        fun addInfoText(bold: Boolean = false): TextView =
            TextView(ctx).apply {
                textSize = if (bold) 16f else 14f
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, dp(4), 0, dp(4))
                setTextIsSelectable(true)
                container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }

        fun addActionButton(): MaterialButton =
            MaterialButton(ctx).apply {
                val params =
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = dp(6)
                    }
                container.addView(this, params)
            }

        statusLineText = addInfoText(bold = true)
        deviceOwnerText = addInfoText()
        qrStatusText = addInfoText()
        accessibilityStatusText = addInfoText()
        controllerUnlockText = addInfoText()
        rewardRuleText = addInfoText()
        rewardProgressText = addInfoText()

        rewardProgressBar =
            LinearProgressIndicator(ctx).apply {
                val params =
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = dp(4)
                        bottomMargin = dp(8)
                    }
                container.addView(this, params)
            }

        bankedBreakText = addInfoText(bold = true)

        copyAdbBtn =
            addActionButton().apply {
                text = getString(R.string.kiosk_action_copy_adb)
                setOnClickListener {
                    val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val cmd = KioskManager.getAdbDeviceOwnerCommand(ctx)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("adb_device_owner", cmd))
                    showThemedToast(ctx, R.string.kiosk_adb_copied, true)
                }
            }

        registerOrChangeQrBtn =
            addActionButton().apply {
                setOnClickListener {
                    qrScanLauncher.launch(KioskQrScannerActivity.createIntent(ctx, ScanMode.REGISTER_KEY))
                }
            }

        lockQrBtn =
            addActionButton().apply {
                text = getString(R.string.kiosk_action_lock_qr)
                setOnClickListener {
                    showLockRewardConfigDialog(ctx)
                }
            }

        startBreakBtn =
            addActionButton().apply {
                setOnClickListener {
                    val act = activity ?: return@setOnClickListener
                    if (KioskManager.startBreak(act) > 0L) {
                        dismissAllowingStateLoss()
                    }
                }
            }

        endBreakEarlyBtn =
            addActionButton().apply {
                text = getString(R.string.kiosk_action_end_break_early)
                setOnClickListener {
                    KioskManager.endBreakEarlyAndRelock(ctx)
                    dismissAllowingStateLoss()
                }
            }

        unlockQrBtn =
            addActionButton().apply {
                text = getString(R.string.kiosk_action_unlock_qr)
                setOnClickListener {
                    qrScanLauncher.launch(KioskQrScannerActivity.createIntent(ctx, ScanMode.UNLOCK))
                }
            }

        openAccessibilityBtn =
            addActionButton().apply {
                text = getString(R.string.kiosk_action_open_accessibility)
                setOnClickListener {
                    KioskAccessibilityService.openAccessibilitySettings(ctx)
                }
            }

        controllerUnlockBtn =
            addActionButton().apply {
                setOnClickListener {
                    showControllerKeyCaptureDialog(ctx)
                }
            }

        studyNudgeSettingsBtn =
            addActionButton().apply {
                text = getString(R.string.study_nudge_open_settings)
                setOnClickListener {
                    StudyNudgeSettingsDialogFragment.show(parentFragmentManager)
                }
            }

        stealthSettingsBtn =
            addActionButton().apply {
                text = getString(R.string.stealth_open_settings_from_kiosk)
                setOnClickListener {
                    StealthStudySettingsDialogFragment.show(parentFragmentManager)
                }
            }

        updateGithubBtn =
            addActionButton().apply {
                text = getString(R.string.kiosk_action_update_github)
                setOnClickListener {
                    checkAndPromptGithubUpdate(ctx)
                }
            }

        updateLocalApkBtn =
            addActionButton().apply {
                text = getString(R.string.kiosk_action_update_local_apk)
                setOnClickListener {
                    localApkPickerLauncher.launch(
                        arrayOf("application/vnd.android.package-archive", "application/octet-stream"),
                    )
                }
            }

        val scrollView =
            ScrollView(ctx).apply {
                addView(container)
            }

        refreshUi()

        return AlertDialog
            .Builder(ctx)
            .setTitle(R.string.kiosk_mode)
            .setView(scrollView)
            .setNegativeButton(R.string.close, null)
            .create()
    }

    override fun onStart() {
        super.onStart()
        uiHandler.removeCallbacks(refreshTick)
        uiHandler.post(refreshTick)
        lifecycleScope.launch {
            val ctx = context ?: return@launch
            KioskManager.reconcileReviewedCardsFromCollection(ctx)
            if (isAdded && context != null) {
                refreshUi()
            }
        }
    }

    override fun onStop() {
        uiHandler.removeCallbacks(refreshTick)
        super.onStop()
    }

    private fun refreshUi() {
        val ctx = context ?: return
        val snap = KioskManager.getStatusSnapshot(ctx)

        statusLineText.text =
            when {
                snap.isBreakActive ->
                    getString(R.string.kiosk_status_break, KioskManager.formatDuration(snap.remainingBreakMillis))
                snap.isLocked -> getString(R.string.kiosk_status_locked)
                else -> getString(R.string.kiosk_status_unlocked)
            }

        deviceOwnerText.text =
            if (snap.isDeviceOwner) {
                getString(R.string.kiosk_device_owner_active)
            } else {
                getString(R.string.kiosk_device_owner_inactive, KioskManager.getAdbDeviceOwnerCommand(ctx))
            }

        qrStatusText.text =
            if (snap.hasQrKey) {
                getString(R.string.kiosk_qr_status_registered)
            } else {
                getString(R.string.kiosk_qr_status_unregistered)
            }

        val accessibilityActive = KioskAccessibilityService.isRunning()
        accessibilityStatusText.text =
            getString(
                if (accessibilityActive) {
                    R.string.kiosk_accessibility_status_active
                } else {
                    R.string.kiosk_accessibility_status_inactive
                },
            )

        val controllerBinding = KioskControllerUnlockManager.getBinding(ctx)
        controllerUnlockText.text =
            if (controllerBinding != null) {
                getString(R.string.kiosk_controller_unlock_registered, controllerBinding.formatDisplayLabel())
            } else {
                getString(R.string.kiosk_controller_unlock_unregistered)
            }

        rewardRuleText.text =
            getString(
                R.string.kiosk_reward_rule_summary,
                snap.cardsPerUnit,
                snap.minutesPerUnit,
            )

        rewardProgressText.text =
            getString(
                R.string.kiosk_reward_progress_summary,
                snap.cardsUntilNextReward,
                snap.progressInCurrentUnit,
                snap.cardsPerUnit,
            )

        rewardProgressBar.max = snap.cardsPerUnit
        rewardProgressBar.progress = snap.progressInCurrentUnit

        bankedBreakText.text =
            getString(
                R.string.kiosk_reward_banked_summary,
                KioskManager.formatDuration(snap.bankedBreakMillis),
            )

        copyAdbBtn.visibility = if (!snap.isDeviceOwner && !snap.isLocked) View.VISIBLE else View.GONE

        if (!snap.isLocked) {
            registerOrChangeQrBtn.visibility = View.VISIBLE
            registerOrChangeQrBtn.text =
                getString(
                    if (snap.hasQrKey) R.string.kiosk_action_change_qr else R.string.kiosk_action_register_qr,
                )
            lockQrBtn.visibility = if (snap.hasQrKey) View.VISIBLE else View.GONE
            startBreakBtn.visibility = View.GONE
            endBreakEarlyBtn.visibility = View.GONE
            unlockQrBtn.visibility = View.GONE

            openAccessibilityBtn.visibility =
                if (!accessibilityActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
            controllerUnlockBtn.visibility = View.VISIBLE
            controllerUnlockBtn.text =
                getString(
                    if (controllerBinding != null) {
                        R.string.kiosk_action_change_controller_key
                    } else {
                        R.string.kiosk_action_register_controller_key
                    },
                )
            studyNudgeSettingsBtn.visibility = View.VISIBLE
            stealthSettingsBtn.visibility = View.VISIBLE
            updateGithubBtn.visibility = View.VISIBLE
            updateLocalApkBtn.visibility = View.VISIBLE
        } else {
            registerOrChangeQrBtn.visibility = View.GONE
            lockQrBtn.visibility = View.GONE
            unlockQrBtn.visibility = View.VISIBLE
            openAccessibilityBtn.visibility = View.GONE
            controllerUnlockBtn.visibility = View.GONE
            studyNudgeSettingsBtn.visibility = View.GONE
            stealthSettingsBtn.visibility = View.GONE
            updateGithubBtn.visibility = View.GONE
            updateLocalApkBtn.visibility = View.GONE
            if (snap.isBreakActive) {
                startBreakBtn.visibility = View.GONE
                endBreakEarlyBtn.visibility = View.VISIBLE
            } else {
                endBreakEarlyBtn.visibility = View.GONE
                if (snap.bankedBreakMillis > 0L) {
                    startBreakBtn.visibility = View.VISIBLE
                    startBreakBtn.text =
                        getString(
                            R.string.kiosk_action_start_break,
                            KioskManager.formatDuration(snap.bankedBreakMillis),
                        )
                } else {
                    startBreakBtn.visibility = View.GONE
                }
            }
        }
    }

    private fun showControllerKeyCaptureDialog(ctx: Context) {
        val existing = KioskControllerUnlockManager.getBinding(ctx)
        val builder =
            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.kiosk_controller_capture_title)
                .setMessage(R.string.kiosk_controller_capture_message)
                .setNegativeButton(R.string.dialog_cancel, null)

        if (existing != null) {
            builder.setNeutralButton(R.string.kiosk_controller_capture_clear) { _, _ ->
                KioskControllerUnlockManager.clearBinding(ctx)
                showThemedToast(ctx, R.string.kiosk_controller_capture_cleared_toast, false)
                refreshUi()
            }
        }

        val captureDialog = builder.create()
        captureDialog.setOnKeyListener { dialog, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                return@setOnKeyListener false
            }
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val registered = KioskControllerUnlockManager.registerBinding(ctx, event)
                if (registered != null) {
                    showThemedToast(
                        ctx,
                        getString(R.string.kiosk_controller_capture_saved_toast, registered.formatDisplayLabel()),
                        false,
                    )
                    dialog.dismiss()
                    refreshUi()
                } else {
                    showThemedToast(ctx, R.string.kiosk_controller_capture_invalid_toast, false)
                }
                return@setOnKeyListener true
            }
            event.action == KeyEvent.ACTION_UP
        }
        captureDialog.show()
    }

    private fun checkAndPromptGithubUpdate(ctx: Context) {
        val checkingDialog =
            AlertDialog
                .Builder(ctx)
                .setMessage(R.string.kiosk_update_checking)
                .setCancelable(false)
                .create()
        checkingDialog.show()

        lifecycleScope.launch {
            val result = KioskSelfUpdater.fetchLatestRelease()
            checkingDialog.dismiss()
            if (!isAdded || context == null) return@launch

            result
                .onSuccess { release ->
                    val isNewer = KioskSelfUpdater.isNewerRelease(BuildConfig.VERSION_NAME, release.tagName)
                    val title =
                        getString(
                            if (isNewer) R.string.kiosk_update_available_title else R.string.kiosk_update_up_to_date_title,
                            release.tagName,
                        )
                    val message =
                        getString(
                            R.string.kiosk_update_confirm_message,
                            BuildConfig.VERSION_NAME,
                            release.tagName,
                        )
                    AlertDialog
                        .Builder(ctx)
                        .setTitle(title)
                        .setMessage(message)
                        .setPositiveButton(R.string.kiosk_update_download_now) { _, _ ->
                            downloadAndInstallFromGithub(ctx, release.apkUrl)
                        }.setNegativeButton(R.string.dialog_cancel, null)
                        .show()
                }.onFailure { e ->
                    showThemedToast(
                        ctx,
                        getString(R.string.kiosk_update_failed_toast, e.message ?: "network error"),
                        false,
                    )
                }
        }
    }

    private fun downloadAndInstallFromGithub(
        ctx: Context,
        apkUrl: String,
    ) {
        val density = ctx.resources.displayMetrics.density
        val pad = (24 * density).toInt()
        val messageView =
            TextView(ctx).apply {
                text = getString(R.string.kiosk_update_downloading, 0)
                textSize = 14f
            }
        val progressBar =
            LinearProgressIndicator(ctx).apply {
                isIndeterminate = true
                max = 100
                layoutParams =
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = (12 * density).toInt()
                    }
            }
        val box =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, pad / 2)
                addView(messageView)
                addView(progressBar)
            }
        val progressDialog =
            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.kiosk_action_update_github)
                .setView(box)
                .setCancelable(false)
                .create()
        progressDialog.show()

        lifecycleScope.launch {
            val downloadResult =
                KioskSelfUpdater.downloadApkToCache(ctx, apkUrl) { downloaded, total ->
                    if (total > 0L) {
                        val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                        uiHandler.post {
                            if (progressDialog.isShowing) {
                                progressBar.isIndeterminate = false
                                progressBar.progress = pct
                                messageView.text = getString(R.string.kiosk_update_downloading, pct)
                            }
                        }
                    }
                }
            val apkFile =
                downloadResult.getOrElse { e ->
                    progressDialog.dismiss()
                    if (isAdded && context != null) {
                        showThemedToast(
                            ctx,
                            getString(R.string.kiosk_update_failed_toast, e.message ?: "download error"),
                            false,
                        )
                    }
                    return@launch
                }

            withContext(Dispatchers.Main) {
                if (progressDialog.isShowing) {
                    progressBar.isIndeterminate = true
                    messageView.text = getString(R.string.kiosk_update_installing)
                }
            }

            val installResult = KioskSelfUpdater.installApkFile(ctx, apkFile, fromStoreOrNetwork = true)
            progressDialog.dismiss()
            if (!isAdded || context == null) return@launch

            installResult
                .onSuccess {
                    showThemedToast(ctx, R.string.kiosk_update_committed_toast, false)
                }.onFailure { e ->
                    KioskSelfUpdater.cleanupCache(ctx)
                    showThemedToast(
                        ctx,
                        getString(R.string.kiosk_update_failed_toast, e.message ?: "install error"),
                        false,
                    )
                }
        }
    }

    private fun installLocalApkUri(
        ctx: Context,
        uri: Uri,
    ) {
        val progressDialog =
            AlertDialog
                .Builder(ctx)
                .setMessage(R.string.kiosk_update_installing)
                .setCancelable(false)
                .create()
        progressDialog.show()

        lifecycleScope.launch {
            val copyResult = KioskSelfUpdater.copyUriToCache(ctx, uri)
            val apkFile =
                copyResult.getOrElse { e ->
                    progressDialog.dismiss()
                    if (isAdded && context != null) {
                        showThemedToast(
                            ctx,
                            getString(R.string.kiosk_update_failed_toast, e.message ?: "read error"),
                            false,
                        )
                    }
                    return@launch
                }

            val installResult = KioskSelfUpdater.installApkFile(ctx, apkFile, fromStoreOrNetwork = false)
            progressDialog.dismiss()
            if (!isAdded || context == null) return@launch

            installResult
                .onSuccess {
                    showThemedToast(ctx, R.string.kiosk_update_committed_toast, false)
                }.onFailure { e ->
                    KioskSelfUpdater.cleanupCache(ctx)
                    showThemedToast(
                        ctx,
                        getString(R.string.kiosk_update_failed_toast, e.message ?: "install error"),
                        false,
                    )
                }
        }
    }

    private fun showLockRewardConfigDialog(ctx: Context) {
        val density = ctx.resources.displayMetrics.density

        fun dp(value: Int): Int = (value * density).toInt()

        val form =
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(12), dp(24), dp(8))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

        val cardsLabel =
            TextView(ctx).apply {
                text = getString(R.string.kiosk_lock_config_cards_label)
                textSize = 14f
            }
        val currentCards = KioskManager.getRewardCardsPerUnit(ctx)
        val cardsInput =
            EditText(ctx).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(currentCards.toString())
                setSelection(text.length)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

        val minutesLabel =
            TextView(ctx).apply {
                text = getString(R.string.kiosk_lock_config_minutes_label)
                textSize = 14f
                setPadding(0, dp(12), 0, 0)
            }
        val currentMinutes = KioskManager.getRewardMinutesPerUnit(ctx)
        val minutesInput =
            EditText(ctx).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(currentMinutes.toString())
                setSelection(text.length)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

        form.addView(cardsLabel)
        form.addView(cardsInput)
        form.addView(minutesLabel)
        form.addView(minutesInput)

        val configDialog =
            AlertDialog
                .Builder(ctx)
                .setTitle(R.string.kiosk_lock_config_title)
                .setView(form)
                .setPositiveButton(R.string.kiosk_lock_config_proceed, null)
                .setNegativeButton(R.string.dialog_cancel, null)
                .create()

        configDialog.setOnShowListener {
            configDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val cards =
                    cardsInput.text
                        ?.toString()
                        ?.trim()
                        ?.toIntOrNull()
                val minutes =
                    minutesInput.text
                        ?.toString()
                        ?.trim()
                        ?.toIntOrNull()
                if (cards == null || cards < 1 || minutes == null || minutes < 1) {
                    showThemedToast(ctx, R.string.kiosk_lock_config_invalid, false)
                    return@setOnClickListener
                }
                configDialog.dismiss()
                qrScanLauncher.launch(
                    KioskQrScannerActivity.createIntent(
                        context = ctx,
                        mode = ScanMode.LOCK,
                        rewardCards = cards,
                        rewardMinutes = minutes,
                    ),
                )
            }
        }
        configDialog.show()
    }

    companion object {
        private const val TAG = "KioskStatusDialog"

        fun show(fragmentManager: FragmentManager) {
            if (fragmentManager.isStateSaved) return
            val existing = fragmentManager.findFragmentByTag(TAG) as? DialogFragment
            existing?.dismissAllowingStateLoss()
            KioskStatusDialogFragment().show(fragmentManager, TAG)
        }
    }
}
