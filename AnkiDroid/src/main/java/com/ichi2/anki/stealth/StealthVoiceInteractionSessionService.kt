// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.ichi2.anki.IntentHandler
import timber.log.Timber

/**
 * Handles system Assist invocations routed through [VoiceInteractionService].
 * When the study screen is already in the foreground, toggles Auto Advance in place;
 * otherwise launches [StealthAssistActivity] to unlock/wake and open the last studied deck.
 */
class StealthVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = StealthVoiceInteractionSession(this)

    private class StealthVoiceInteractionSession(
        context: Context,
    ) : VoiceInteractionSession(context) {
        override fun onPrepareShow(
            args: Bundle?,
            showFlags: Int,
        ) {
            super.onPrepareShow(args, showFlags)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setUiEnabled(false)
            }
        }

        override fun onShow(
            args: Bundle?,
            showFlags: Int,
        ) {
            super.onShow(args, showFlags)
            StealthStudyManager.stopBluetoothScoIfNeeded(context)
            Timber.i("Digital assistant session triggered (flags=%d)", showFlags)

            if (StealthStudyManager.isReviewerVisible()) {
                runCatching {
                    context.sendBroadcast(
                        Intent(IntentHandler.ACTION_TOGGLE_AUTO_ADVANCE).setPackage(context.packageName),
                    )
                }.onFailure { e ->
                    Timber.w(e, "Failed to toggle Auto Advance from assistant session")
                }
                hide()
                return
            }

            val launchIntent = StealthAssistActivity.createLaunchIntent(context)
            val launchedViaSession =
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startAssistantActivity(launchIntent)
                    } else {
                        startVoiceActivity(launchIntent)
                    }
                    true
                }.getOrDefault(false)

            if (!launchedViaSession) {
                runCatching {
                    context.startActivity(launchIntent)
                }.onFailure { e ->
                    Timber.w(e, "Failed to launch StealthAssistActivity from assistant session")
                }
            }
            hide()
        }
    }
}
