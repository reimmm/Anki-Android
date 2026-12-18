// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.ui.windows.reviewer

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.annotation.RawRes
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.isRobolectric
import com.ichi2.anki.settings.Prefs
import com.ichi2.anki.stealth.StealthStudyManager
import com.ichi2.anki.stealth.StealthStudyManager.AutoAdvanceMode
import com.ichi2.anki.stealth.StealthStudyManager.FeedbackStyle
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

class ReviewerSoundFeedback(
    context: Context,
    private val isGoodMuted: () -> Boolean = { Prefs.soundFeedbackMuteGood },
    private val feedbackStyleProvider: () -> FeedbackStyle = {
        StealthStudyManager.getSettings(context.applicationContext).feedbackStyle
    },
    private val shouldBlockAudio: () -> Boolean = {
        StealthStudyManager.shouldBlockSpeakerAudio(context.applicationContext)
    },
    private val volumeResolver: (Boolean?) -> Pair<Float, Float> = { preferRight ->
        StealthStudyManager.resolveFeedbackVolumes(context.applicationContext, preferRight)
    },
) {
    @Volatile
    private var isReleased = false

    private val loadedSoundIds = ConcurrentHashMap.newKeySet<Int>()

    private var soundPool: SoundPool? =
        if (isRobolectric) {
            null
        } else {
            SoundPool
                .Builder()
                .setMaxStreams(MAX_STREAMS)
                .setAudioAttributes(feedbackAudioAttributes)
                .build()
                .apply {
                    setOnLoadCompleteListener { _, sampleId, status ->
                        if (status == 0) {
                            loadedSoundIds.add(sampleId)
                        } else {
                            Timber.w("Failed to load feedback sound sample %d (status=%d)", sampleId, status)
                        }
                    }
                }
        }

    // Legacy Marimba chimes
    private val autoAdvanceOnSoundId: Int = loadSound(context, R.raw.sound_feedback_aa_on)
    private val autoAdvanceOffSoundId: Int = loadSound(context, R.raw.sound_feedback_aa_off)
    private val againSoundId: Int = loadSound(context, R.raw.sound_feedback_again)
    private val hardSoundId: Int = loadSound(context, R.raw.sound_feedback_hard)
    private val goodSoundId: Int = loadSound(context, R.raw.sound_feedback_good)
    private val easySoundId: Int = loadSound(context, R.raw.sound_feedback_easy)

    // Stealth open-ear stereo ear-signs
    private val earsignQuestionId: Int = loadSound(context, R.raw.sound_earsign_question)
    private val earsignAnswerId: Int = loadSound(context, R.raw.sound_earsign_answer)
    private val earsignAgainId: Int = loadSound(context, R.raw.sound_earsign_again)
    private val earsignGoodId: Int = loadSound(context, R.raw.sound_earsign_good)
    private val earsignAaDeadManId: Int = loadSound(context, R.raw.sound_earsign_aa_deadman)
    private val earsignAaNormalId: Int = loadSound(context, R.raw.sound_earsign_aa_normal)
    private val earsignAaOffId: Int = loadSound(context, R.raw.sound_earsign_aa_off)
    private val earsignDeadmanStopId: Int = loadSound(context, R.raw.sound_earsign_deadman_stop)

    fun playAutoAdvanceToggled(isEnabled: Boolean) {
        playAutoAdvanceModeChanged(if (isEnabled) AutoAdvanceMode.DEAD_MAN else AutoAdvanceMode.OFF)
    }

    fun playAutoAdvanceModeChanged(mode: AutoAdvanceMode) {
        val style = feedbackStyleProvider()
        if (style == FeedbackStyle.SILENT || shouldBlockAudio()) return
        val preferRight = mode != AutoAdvanceMode.OFF
        val (soundId, rateOverride) =
            when (style) {
                FeedbackStyle.EAR_SIGN ->
                    when (mode) {
                        AutoAdvanceMode.DEAD_MAN -> earsignAaDeadManId to null
                        AutoAdvanceMode.NORMAL -> earsignAaNormalId to null
                        AutoAdvanceMode.OFF -> earsignAaOffId to null
                    }
                FeedbackStyle.MARIMBA ->
                    when (mode) {
                        AutoAdvanceMode.DEAD_MAN -> autoAdvanceOnSoundId to 1.0f
                        AutoAdvanceMode.NORMAL -> autoAdvanceOnSoundId to 1.12f
                        AutoAdvanceMode.OFF -> autoAdvanceOffSoundId to null
                    }
                FeedbackStyle.SILENT -> return
            }
        playSound(soundId, preferRightEar = preferRight, fixedRate = rateOverride)
    }

    fun playAnswerFeedback(rating: Rating) {
        val style = feedbackStyleProvider()
        if (style == FeedbackStyle.SILENT || shouldBlockAudio()) return
        val soundId = soundIdForRating(rating, style) ?: return
        val preferRight =
            when (rating) {
                Rating.GOOD, Rating.EASY -> true
                Rating.AGAIN, Rating.HARD -> false
                Rating.UNRECOGNIZED -> return
            }
        playSound(soundId, preferRightEar = preferRight)
    }

    fun playCardSideEarSign(isAnswer: Boolean) {
        if (feedbackStyleProvider() != FeedbackStyle.EAR_SIGN || shouldBlockAudio()) return
        val soundId = if (isAnswer) earsignAnswerId else earsignQuestionId
        playSound(soundId, preferRightEar = isAnswer)
    }

    fun playDeadManTriggered() {
        val style = feedbackStyleProvider()
        if (style == FeedbackStyle.SILENT || shouldBlockAudio()) return
        playSound(earsignDeadmanStopId, preferRightEar = null)
    }

    internal fun soundIdForRating(
        rating: Rating,
        style: FeedbackStyle = feedbackStyleProvider(),
    ): Int? {
        if (style == FeedbackStyle.SILENT) return null
        return when (style) {
            FeedbackStyle.EAR_SIGN ->
                when (rating) {
                    Rating.AGAIN, Rating.HARD -> earsignAgainId
                    Rating.GOOD -> if (isGoodMuted()) null else earsignGoodId
                    Rating.EASY -> earsignGoodId
                    Rating.UNRECOGNIZED -> null
                }
            FeedbackStyle.MARIMBA ->
                when (rating) {
                    Rating.AGAIN -> againSoundId
                    Rating.HARD -> hardSoundId
                    Rating.GOOD -> if (isGoodMuted()) null else goodSoundId
                    Rating.EASY -> easySoundId
                    Rating.UNRECOGNIZED -> null
                }
            FeedbackStyle.SILENT -> null
        }
    }

    fun release() {
        isReleased = true
        loadedSoundIds.clear()
        runCatching { soundPool?.release() }
        soundPool = null
    }

    private fun loadSound(
        context: Context,
        @RawRes resId: Int,
    ): Int =
        if (isRobolectric || isReleased) {
            0
        } else {
            soundPool?.load(context, resId, 1) ?: 0
        }

    private fun playSound(
        soundId: Int,
        preferRightEar: Boolean?,
        fixedRate: Float? = null,
    ) {
        if (isRobolectric || isReleased || soundId == 0 || !loadedSoundIds.contains(soundId)) return
        val (leftVol, rightVol) = volumeResolver(preferRightEar)
        val rate = fixedRate ?: (MIN_RATE + Random.nextFloat() * (MAX_RATE - MIN_RATE))
        soundPool?.play(soundId, leftVol, rightVol, 1, 0, rate)
    }

    companion object {
        private const val MAX_STREAMS = 3
        private const val MIN_RATE = 0.994f
        private const val MAX_RATE = 1.006f

        internal val feedbackAudioAttributes: AudioAttributes =
            AudioAttributes
                .Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
    }
}
