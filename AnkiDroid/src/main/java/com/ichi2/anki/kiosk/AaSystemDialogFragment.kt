// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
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
import com.ichi2.anki.stealth.AaDialogUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Group 6 (`AnkiDroid AA` > Habits & device management): Single home for system permissions
 * (Accessibility service & Device Owner ADB command) and app self-updates (GitHub / local APK).
 */
class AaSystemDialogFragment : DialogFragment() {
    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var accessibilityStatusText: TextView
    private lateinit var openAccessibilityBtn: MaterialButton
    private lateinit var deviceOwnerText: TextView
    private lateinit var copyAdbBtn: MaterialButton

    private val localApkPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null && isAdded && context != null) {
                installLocalApkUri(requireContext(), uri)
            }
        }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val ctx = requireContext()
        val ui = AaDialogUi(ctx)
        val (scrollView, container) = ui.createScrollableContainer(paddingHorizontalDp = 24)

        // 1. System permissions (single consolidated place)
        ui.addSectionHeader(container, R.string.kiosk_section_permissions, isFirst = true)
        accessibilityStatusText = ui.addStatusRow(container)
        openAccessibilityBtn =
            ui.addOutlinedButton(container, getString(R.string.kiosk_action_open_accessibility)) {
                KioskAccessibilityService.openAccessibilitySettings(ctx)
            }
        deviceOwnerText = ui.addStatusRow(container, selectable = true)
        copyAdbBtn =
            ui.addOutlinedButton(container, getString(R.string.kiosk_action_copy_adb)) {
                val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val cmd = KioskManager.getAdbDeviceOwnerCommand(ctx)
                clipboard?.setPrimaryClip(ClipData.newPlainText("adb_device_owner", cmd))
                showThemedToast(ctx, R.string.kiosk_adb_copied, true)
            }

        // 2. App updates
        ui.addSectionHeader(container, R.string.kiosk_section_updates)
        ui.addDescription(container, getString(R.string.aa_system_current_version, BuildConfig.VERSION_NAME))
        ui.addOutlinedButton(container, getString(R.string.kiosk_action_update_github)) {
            checkAndPromptGithubUpdate(ctx)
        }
        ui.addOutlinedButton(container, getString(R.string.kiosk_action_update_local_apk)) {
            localApkPickerLauncher.launch(
                arrayOf("application/vnd.android.package-archive", "application/octet-stream"),
            )
        }

        refreshStatus(ctx)

        return AlertDialog
            .Builder(ctx)
            .setTitle(R.string.aa_system_title)
            .setView(scrollView)
            .setNegativeButton(R.string.close, null)
            .create()
    }

    override fun onResume() {
        super.onResume()
        val ctx = context ?: return
        if (::accessibilityStatusText.isInitialized) {
            refreshStatus(ctx)
        }
    }

    private fun refreshStatus(ctx: Context) {
        val accessibilityActive = KioskAccessibilityService.isRunning()
        accessibilityStatusText.text =
            getString(
                if (accessibilityActive) {
                    R.string.kiosk_accessibility_status_active
                } else {
                    R.string.kiosk_accessibility_status_inactive
                },
            )
        openAccessibilityBtn.visibility = if (!accessibilityActive) View.VISIBLE else View.GONE

        val snap = KioskManager.getStatusSnapshot(ctx)
        deviceOwnerText.text =
            if (snap.isDeviceOwner) {
                getString(R.string.kiosk_device_owner_active)
            } else {
                getString(R.string.kiosk_device_owner_inactive, KioskManager.getAdbDeviceOwnerCommand(ctx))
            }
        copyAdbBtn.visibility = if (!snap.isDeviceOwner) View.VISIBLE else View.GONE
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

    companion object {
        private const val TAG = "AaSystemDialog"

        fun show(fragmentManager: FragmentManager) {
            if (fragmentManager.isStateSaved) return
            val existing = fragmentManager.findFragmentByTag(TAG) as? DialogFragment
            existing?.dismissAllowingStateLoss()
            AaSystemDialogFragment().show(fragmentManager, TAG)
        }
    }
}
