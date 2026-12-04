// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import timber.log.Timber

/**
 * Receives completion / confirmation callbacks from [PackageInstaller.Session.commit] initiated by
 * [KioskSelfUpdater].
 */
class KioskSelfUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != KioskSelfUpdater.ACTION_SELF_UPDATE_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching {
                        context.startActivity(confirmIntent)
                    }.onFailure { e ->
                        Timber.e(e, "Failed to launch PackageInstaller confirmation UI")
                        showThemedToast(context, context.getString(R.string.kiosk_update_failed_toast, message), false)
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Timber.i("Self-update succeeded")
                KioskSelfUpdater.cleanupCache(context)
                showThemedToast(context, R.string.kiosk_update_success_toast, false)
            }
            else -> {
                Timber.w("Self-update failed: status=%d message=%s", status, message)
                KioskSelfUpdater.cleanupCache(context)
                val detail = message.ifBlank { "status=$status" }
                showThemedToast(context, context.getString(R.string.kiosk_update_failed_toast, detail), false)
            }
        }
    }
}
