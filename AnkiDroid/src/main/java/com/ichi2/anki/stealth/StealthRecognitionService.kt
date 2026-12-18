// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Minimal RecognitionService stub referenced by [stealth_voice_interaction_service.xml] so AOSP
 * VoiceInteractionManagerService keeps AnkiDroid AA active as a valid digital assistant across
 * Android versions. Marked `selectableAsDefault="false"` so it does not pollute dictation pickers.
 */
class StealthRecognitionService : RecognitionService() {
    override fun onStartListening(
        recognizerIntent: Intent?,
        listener: Callback?,
    ) {
        runCatching { listener?.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onCancel(listener: Callback?) {
        // No-op stub
    }

    override fun onStopListening(listener: Callback?) {
        // No-op stub
    }
}
