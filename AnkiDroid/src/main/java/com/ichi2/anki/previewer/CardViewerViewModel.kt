// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.previewer

import androidx.annotation.CallSuper
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.OnErrorListener
import com.ichi2.anki.cardviewer.CardMediaPlayer
import com.ichi2.anki.cardviewer.MediaErrorHandler
import com.ichi2.anki.common.android.appContext
import com.ichi2.anki.launchCatchingIO
import com.ichi2.anki.libanki.Card
import com.ichi2.anki.libanki.TtsPlayer
import com.ichi2.anki.multimedia.getAvTag
import com.ichi2.anki.multimedia.replaceAvRefsWithPlayButtons
import com.ichi2.anki.pages.AnkiServer
import com.ichi2.anki.pages.PostRequestHandler
import com.ichi2.anki.pages.PostRequestUri
import com.ichi2.anki.stealth.AodCardFormatter
import com.ichi2.anki.stealth.StealthStudyManager
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import timber.log.Timber

abstract class CardViewerViewModel(
    val savedStateHandle: SavedStateHandle,
) : ViewModel(),
    OnErrorListener,
    PostRequestHandler {
    override val onError = MutableSharedFlow<String>()
    val onMediaError = MutableSharedFlow<String>()
    val onTtsError = MutableSharedFlow<TtsPlayer.TtsError>()
    val mediaErrorHandler =
        MediaErrorHandler(
            onMediaError = { viewModelScope.launch { onMediaError.emit(it) } },
            onTtsError = { viewModelScope.launch { onTtsError.emit(it) } },
        )

    val eval = MutableSharedFlow<String>()

    val showingAnswer = savedStateHandle.getMutableStateFlow(KEY_SHOWING_ANSWER, false)

    protected val isAodLockScreenMode: Boolean
        get() = savedStateHandle.get<Boolean>(ARG_AOD_LOCK_SCREEN_MODE) == true

    @VisibleForTesting
    internal var cardMediaPlayer =
        CardMediaPlayer(
            javascriptEvaluator = { launchCatchingIO { eval.emit(it) } },
            mediaErrorListener = mediaErrorHandler,
        ).also {
            it.forceRequireExternalAudio = isAodLockScreenMode
            addCloseable(it)
        }
    abstract var currentCard: Deferred<Card>

    abstract val server: AnkiServer

    @CallSuper
    override fun onCleared() {
        server.stop()
        super.onCleared()
    }

    /* *********************************************************************************************
     ************************ Public methods: meant to be used by the View **************************
     ********************************************************************************************* */

    /**
     * Call this after the webView has finished loading the page
     *
     * @param isAfterRecreation whether this is being called after an `Activity` recreation
     */
    abstract fun onPageFinished(isAfterRecreation: Boolean)

    fun baseUrl(): String = server.baseUrl()

    fun setSoundPlayerEnabled(isEnabled: Boolean) {
        viewModelScope.launch {
            cardMediaPlayer.setEnabled(isEnabled)
        }
    }

    fun playSoundFromUrl(url: String) {
        launchCatchingIO {
            getAvTag(currentCard.await(), url)?.let {
                cardMediaPlayer.playOne(it)
            }
        }
    }

    fun onVideoFinished() = cardMediaPlayer.onVideoFinished()

    // A coroutine in the cardMediaPlayer waits for the video to complete
    // This cancels it
    fun onVideoPaused() = cardMediaPlayer.onVideoPaused()

    /* *********************************************************************************************
     *************************************** Internal methods ***************************************
     ********************************************************************************************* */

    protected abstract suspend fun typeAnsFilter(text: String): String

    private suspend fun bodyClass() = bodyClassForCardOrd(currentCard.await().ord)

    /** From the [desktop code](https://github.com/ankitects/anki/blob/1ff55475b93ac43748d513794bcaabd5d7df6d9d/qt/aqt/reviewer.py#L358) */
    private suspend fun mungeQA(text: String) = typeAnsFilter(prepareCardTextForDisplay(text))

    @VisibleForTesting
    suspend fun prepareCardTextForDisplay(text: String): String =
        replaceAvRefsWithPlayButtons(
            text = withCol { media.escapeMediaFilenames(text) },
            renderOutput = currentCard.await().let { card -> withCol { card.renderOutput(this) } },
            forceHidePlayButtons = isAodLockScreenMode,
        )

    protected open suspend fun showQuestion() {
        Timber.v("showQuestion")
        showingAnswer.emit(false)

        val card = currentCard.await()
        val questionData = withCol { card.question(this) }
        val rawQuestion = mungeQA(questionData)
        val rawAnswer =
            withCol { media.escapeMediaFilenames(card.answer(this)) }
        val (question, answer) =
            if (isAodLockScreenMode) {
                val mode = StealthStudyManager.getSettings(appContext).aodCardDisplayMode
                AodCardFormatter.formatQuestionForAod(rawQuestion, mode) to
                    AodCardFormatter.stripAudioAndMediaMarkup(rawAnswer)
            } else {
                rawQuestion to rawAnswer
            }

        eval.emit("_showQuestion(${Json.encodeToString(question)}, ${Json.encodeToString(answer)}, '${bodyClass()}');")
    }

    /**
     * Parses the card answer and sends a [eval] request to load it into the `qa` HTML div
     *
     * * [Anki reference](https://github.com/ankitects/anki/blob/c985acb9fe36d3651eb83cf4cfe44d046ec7458f/qt/aqt/reviewer.py#L460)
     * * [Typescript reference](https://github.com/ankitects/anki/blob/c985acb9fe36d3651eb83cf4cfe44d046ec7458f/ts/reviewer/index.ts#L193)
     *
     * @see [stdHtml]
     */
    protected open suspend fun showAnswer() {
        Timber.v("showAnswer()")
        showingAnswer.emit(true)
        mediaErrorHandler.onCardSideChange()

        val card = currentCard.await()
        val answerData = withCol { card.answer(this) }
        val rawAnswer = mungeQA(answerData)
        val answer =
            if (isAodLockScreenMode) {
                val mode = StealthStudyManager.getSettings(appContext).aodCardDisplayMode
                val rawQuestion = mungeQA(withCol { card.question(this) })
                AodCardFormatter.formatAnswerForAod(rawAnswer, rawQuestion, mode)
            } else {
                rawAnswer
            }

        eval.emit("_showAnswer(${Json.encodeToString(answer)}, '${bodyClass()}');")
    }

    override suspend fun handlePostRequest(
        uri: PostRequestUri,
        bytes: ByteArray,
    ): ByteArray =
        when (uri.backendMethodName) {
            null -> throw IllegalArgumentException("Unhandled POST request: $uri")
            "i18nResources" -> withCol { i18nResourcesRaw(bytes) }
            else -> throw IllegalArgumentException("Unhandled Anki request: $uri")
        }

    companion object {
        private const val KEY_SHOWING_ANSWER = "showingAnswer"
        const val ARG_AOD_LOCK_SCREEN_MODE = "aod_lock_screen_mode"
    }
}
