// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.UserManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import timber.log.Timber

/**
 * Quick Settings tile ("Anki AOD") that launches [LockScreenAodStudyActivity] directly over the
 * lock screen without prompting to unlock (never calls `unlockAndRun()`).
 */
class LockScreenAodTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        tile.label = getString(R.string.aod_tile_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(R.string.aod_tile_subtitle)
        }
        tile.state = if (LockScreenAodStudyActivity.isVisible()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val userManager = getSystemService(USER_SERVICE) as? UserManager
        if (userManager?.isUserUnlocked == false) {
            Timber.i("User is credential-locked; skipping LockScreenAodTileService launch")
            return
        }

        val intent = LockScreenAodStudyActivity.createLaunchIntent(this)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent =
                    PendingIntent.getActivity(
                        this,
                        REQUEST_CODE_LAUNCH_AOD,
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }.onFailure { e ->
            Timber.e(e, "Failed to launch LockScreenAodStudyActivity from Quick Settings tile")
        }
    }

    companion object {
        private const val REQUEST_CODE_LAUNCH_AOD = 25013

        fun requestAddTile(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val statusBarManager = context.getSystemService(StatusBarManager::class.java)
                if (statusBarManager == null) {
                    showThemedToast(context, R.string.aod_tile_add_manual_toast, true)
                    return
                }
                val component = ComponentName(context, LockScreenAodTileService::class.java)
                val icon = Icon.createWithResource(context, R.drawable.ic_star_notify)
                runCatching {
                    statusBarManager.requestAddTileService(
                        component,
                        context.getString(R.string.aod_tile_label),
                        icon,
                        ContextCompat.getMainExecutor(context),
                    ) { result ->
                        when (result) {
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                                showThemedToast(context, R.string.aod_tile_added_toast, false)
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                                showThemedToast(context, R.string.aod_tile_already_added_toast, false)
                            else -> Unit
                        }
                    }
                }.onFailure { e ->
                    Timber.w(e, "Failed to request adding Quick Settings tile")
                    showThemedToast(context, R.string.aod_tile_add_manual_toast, true)
                }
            } else {
                showThemedToast(context, R.string.aod_tile_add_manual_toast, true)
            }
        }
    }
}
