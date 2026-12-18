// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.os.Bundle
import android.service.voice.VoiceInteractionService
import timber.log.Timber

/**
 * Allows Android to list AnkiDroid AA under Settings -> Default apps -> Digital assistant app
 * so Bluetooth earbuds (such as Huawei Eyewear temple hold) or power-button long press can
 * trigger AnkiDroid AA directly. Keeps memory usage minimal and avoids touching storage at boot.
 */
class StealthVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        Timber.d("StealthVoiceInteractionService ready")
    }

    override fun onLaunchVoiceAssistFromKeyguard() {
        super.onLaunchVoiceAssistFromKeyguard()
        StealthStudyManager.stopBluetoothScoIfNeeded(this)
        val launched =
            runCatching {
                showSession(Bundle(), 0)
                true
            }.onFailure { e ->
                Timber.w(e, "showSession failed from keyguard; falling back to StealthAssistActivity")
            }.getOrDefault(false)
        if (!launched) {
            runCatching {
                startActivity(StealthAssistActivity.createLaunchIntent(this))
            }.onFailure { e ->
                Timber.w(e, "Fallback StealthAssistActivity launch failed from keyguard")
            }
        }
    }
}
