// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.ui.windows.reviewer

import android.content.Context
import android.media.AudioAttributes
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.R
import com.ichi2.anki.stealth.StealthStudyManager.AutoAdvanceMode
import com.ichi2.anki.stealth.StealthStudyManager.FeedbackStyle
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ReviewerSoundFeedbackTest {
    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `feedback audio uses media stream attributes`() {
        val attributes = ReviewerSoundFeedback.feedbackAudioAttributes
        assertEquals(AudioAttributes.USAGE_MEDIA, attributes.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_MUSIC, attributes.contentType)
    }

    @Test
    fun `all raw sound feedback wav resources are present and valid`() {
        val rawIds =
            listOf(
                R.raw.sound_feedback_good,
                R.raw.sound_feedback_hard,
                R.raw.sound_feedback_easy,
                R.raw.sound_feedback_again,
                R.raw.sound_feedback_aa_on,
                R.raw.sound_feedback_aa_off,
                R.raw.sound_earsign_question,
                R.raw.sound_earsign_answer,
                R.raw.sound_earsign_again,
                R.raw.sound_earsign_good,
                R.raw.sound_earsign_aa_deadman,
                R.raw.sound_earsign_aa_normal,
                R.raw.sound_earsign_aa_off,
                R.raw.sound_earsign_deadman_stop,
            )
        for (resId in rawIds) {
            val bytes = context.resources.openRawResource(resId).use { it.readBytes() }
            assertTrue(bytes.size > 44, "WAV resource $resId is unexpectedly small")
            assertEquals("RIFF", bytes.copyOfRange(0, 4).decodeToString())
            assertEquals("WAVE", bytes.copyOfRange(8, 12).decodeToString())
        }
    }

    @Test
    fun `good answer feedback is skipped only when muted across styles`() {
        val unmutedEar = ReviewerSoundFeedback(context, isGoodMuted = { false }, feedbackStyleProvider = { FeedbackStyle.EAR_SIGN })
        assertNotNull(unmutedEar.soundIdForRating(Rating.AGAIN, FeedbackStyle.EAR_SIGN))
        assertNotNull(unmutedEar.soundIdForRating(Rating.HARD, FeedbackStyle.EAR_SIGN))
        assertNotNull(unmutedEar.soundIdForRating(Rating.GOOD, FeedbackStyle.EAR_SIGN))
        assertNotNull(unmutedEar.soundIdForRating(Rating.EASY, FeedbackStyle.EAR_SIGN))
        assertNull(unmutedEar.soundIdForRating(Rating.UNRECOGNIZED, FeedbackStyle.EAR_SIGN))

        val mutedMarimba = ReviewerSoundFeedback(context, isGoodMuted = { true }, feedbackStyleProvider = { FeedbackStyle.MARIMBA })
        assertNotNull(mutedMarimba.soundIdForRating(Rating.AGAIN, FeedbackStyle.MARIMBA))
        assertNotNull(mutedMarimba.soundIdForRating(Rating.HARD, FeedbackStyle.MARIMBA))
        assertNull(mutedMarimba.soundIdForRating(Rating.GOOD, FeedbackStyle.MARIMBA))
        assertNotNull(mutedMarimba.soundIdForRating(Rating.EASY, FeedbackStyle.MARIMBA))
        assertNull(mutedMarimba.soundIdForRating(Rating.UNRECOGNIZED, FeedbackStyle.MARIMBA))

        val silent = ReviewerSoundFeedback(context, isGoodMuted = { false }, feedbackStyleProvider = { FeedbackStyle.SILENT })
        assertNull(silent.soundIdForRating(Rating.AGAIN, FeedbackStyle.SILENT))
        assertNull(silent.soundIdForRating(Rating.GOOD, FeedbackStyle.SILENT))

        unmutedEar.release()
        mutedMarimba.release()
        silent.release()
    }

    @Test
    fun `playback and release are safe under robolectric`() {
        val feedback = ReviewerSoundFeedback(context)
        feedback.playAutoAdvanceModeChanged(AutoAdvanceMode.DEAD_MAN)
        feedback.playAutoAdvanceModeChanged(AutoAdvanceMode.NORMAL)
        feedback.playAutoAdvanceModeChanged(AutoAdvanceMode.OFF)
        feedback.playAutoAdvanceToggled(true)
        feedback.playAutoAdvanceToggled(false)
        feedback.playCardSideEarSign(isAnswer = false)
        feedback.playCardSideEarSign(isAnswer = true)
        feedback.playDeadManTriggered()
        feedback.playAnswerFeedback(Rating.AGAIN)
        feedback.playAnswerFeedback(Rating.HARD)
        feedback.playAnswerFeedback(Rating.GOOD)
        feedback.playAnswerFeedback(Rating.EASY)
        feedback.playAnswerFeedback(Rating.UNRECOGNIZED)
        feedback.release()
        feedback.playAnswerFeedback(Rating.GOOD)
        feedback.playDeadManTriggered()
    }
}
