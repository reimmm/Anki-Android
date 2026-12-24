// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.content.ComponentName
import android.content.Intent
import android.view.KeyEvent
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import com.ichi2.anki.R
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.cardviewer.CardMediaPlayer
import com.ichi2.anki.cardviewer.SoundTagPlayer
import com.ichi2.anki.libanki.DeckConfig
import com.ichi2.anki.libanki.SoundOrVideoTag
import com.ichi2.anki.libanki.TtsPlayer
import com.ichi2.anki.preferences.reviewer.ViewerAction
import com.ichi2.anki.previewer.CardViewerViewModel
import com.ichi2.anki.previewer.stdHtml
import com.ichi2.anki.reviewer.CardSide
import com.ichi2.anki.settings.Prefs
import com.ichi2.anki.stealth.StealthStudyManager.AudioChannelMode
import com.ichi2.anki.stealth.StealthStudyManager.AutoAdvanceMode
import com.ichi2.anki.stealth.StealthStudyManager.BossKeyStyle
import com.ichi2.anki.stealth.StealthStudyManager.FeedbackStyle
import com.ichi2.anki.stealth.StealthStudyManager.StealthScreenMode
import com.ichi2.anki.stealth.StealthStudyManager.StealthSettings
import com.ichi2.anki.stealth.StealthStudyManager.VolumeButtonsMode
import com.ichi2.anki.stealth.StealthStudyManager.VolumeDownLongAction
import com.ichi2.anki.stealth.StealthVolumeKeyHandler.VolumeCommand
import com.ichi2.anki.ui.windows.reviewer.ReviewerViewModel
import com.ichi2.anki.ui.windows.reviewer.autoadvance.AnswerAction
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLooper
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class StealthStudyTest : RobolectricTest() {
    private val viewModelStore = ViewModelStore()

    override fun getCollectionStorageMode() = CollectionStorageMode.IN_MEMORY_WITH_MEDIA

    @Before
    fun setUpStealth() {
        StealthStudyManager.resetForTesting(targetContext)
        updateDeckConfig(col.decks.selected()) { autoplay = false }
    }

    @After
    fun tearDownStealth() {
        viewModelStore.clear()
        StealthStudyManager.resetForTesting(targetContext)
    }

    @Test
    fun `auto advance mode cycles cleanly with and without dead man switch`() {
        assertEquals(AutoAdvanceMode.DEAD_MAN, AutoAdvanceMode.OFF.next(deadManEnabled = true))
        assertEquals(AutoAdvanceMode.NORMAL, AutoAdvanceMode.DEAD_MAN.next(deadManEnabled = true))
        assertEquals(AutoAdvanceMode.OFF, AutoAdvanceMode.NORMAL.next(deadManEnabled = true))

        assertEquals(AutoAdvanceMode.NORMAL, AutoAdvanceMode.OFF.next(deadManEnabled = false))
        assertEquals(AutoAdvanceMode.OFF, AutoAdvanceMode.NORMAL.next(deadManEnabled = false))
    }

    @Test
    fun `settings persist round trip and clamp limits`() {
        val custom =
            StealthSettings(
                deadManEnabled = false,
                deadManLimitCards = 999,
                feedbackStyle = FeedbackStyle.MARIMBA,
                audioChannelMode = AudioChannelMode.LEFT_ONLY,
                btAudioOnlyEnabled = false,
                volumeCapEnabled = false,
                maxVolumePercent = 1,
                eyewearPauseOnRemoveEnabled = false,
                volumeButtonsMode = VolumeButtonsMode.STEALTH_ONLY,
                volumeDownLongAction = VolumeDownLongAction.REPLAY_MEDIA,
                faceDownStealthEnabled = false,
                bossKeyStyle = BossKeyStyle.CALCULATOR,
                lockScreenAodEnabled = false,
                lockScreenAodBrightnessPercent = 999,
            )
        StealthStudyManager.saveSettings(targetContext, custom)

        val loaded = StealthStudyManager.getSettings(targetContext)
        assertFalse(loaded.deadManEnabled)
        assertEquals(StealthStudyManager.MAX_DEAD_MAN_LIMIT_CARDS, loaded.deadManLimitCards)
        assertEquals(FeedbackStyle.MARIMBA, loaded.feedbackStyle)
        assertEquals(AudioChannelMode.LEFT_ONLY, loaded.audioChannelMode)
        assertFalse(loaded.btAudioOnlyEnabled)
        assertFalse(loaded.volumeCapEnabled)
        assertEquals(StealthStudyManager.MIN_MAX_VOLUME_PERCENT, loaded.maxVolumePercent)
        assertFalse(loaded.eyewearPauseOnRemoveEnabled)
        assertEquals(VolumeButtonsMode.STEALTH_ONLY, loaded.volumeButtonsMode)
        assertEquals(VolumeDownLongAction.REPLAY_MEDIA, loaded.volumeDownLongAction)
        assertFalse(loaded.faceDownStealthEnabled)
        assertEquals(BossKeyStyle.CALCULATOR, loaded.bossKeyStyle)
        assertFalse(loaded.lockScreenAodEnabled)
        assertEquals(StealthStudyManager.MAX_AOD_BRIGHTNESS_PERCENT, loaded.lockScreenAodBrightnessPercent)
    }

    @Test
    fun `stereo panning and single ear routing resolve expected channel volumes and TTS pan`() {
        StealthStudyManager.saveSettings(
            targetContext,
            StealthSettings(audioChannelMode = AudioChannelMode.STEREO_PANNING),
        )
        assertEquals(1.0f to 0.0f, StealthStudyManager.resolveFeedbackVolumes(targetContext, preferRightEar = false))
        assertEquals(0.0f to 1.0f, StealthStudyManager.resolveFeedbackVolumes(targetContext, preferRightEar = true))
        assertEquals(1.0f to 1.0f, StealthStudyManager.getCardMediaChannelVolumes(targetContext))
        assertEquals(0.0f, StealthStudyManager.getCardTtsPan(targetContext))

        StealthStudyManager.saveSettings(
            targetContext,
            StealthSettings(audioChannelMode = AudioChannelMode.LEFT_ONLY),
        )
        assertEquals(1.0f to 0.0f, StealthStudyManager.resolveFeedbackVolumes(targetContext, preferRightEar = true))
        assertEquals(1.0f to 0.0f, StealthStudyManager.getCardMediaChannelVolumes(targetContext))
        assertEquals(-1.0f, StealthStudyManager.getCardTtsPan(targetContext))

        StealthStudyManager.saveSettings(
            targetContext,
            StealthSettings(audioChannelMode = AudioChannelMode.RIGHT_ONLY),
        )
        assertEquals(0.0f to 1.0f, StealthStudyManager.resolveFeedbackVolumes(targetContext, preferRightEar = false))
        assertEquals(0.0f to 1.0f, StealthStudyManager.getCardMediaChannelVolumes(targetContext))
        assertEquals(1.0f, StealthStudyManager.getCardTtsPan(targetContext))

        StealthStudyManager.saveSettings(
            targetContext,
            StealthSettings(audioChannelMode = AudioChannelMode.BOTH_NORMAL),
        )
        assertEquals(1.0f to 1.0f, StealthStudyManager.resolveFeedbackVolumes(targetContext, preferRightEar = false))
        assertEquals(1.0f to 1.0f, StealthStudyManager.getCardMediaChannelVolumes(targetContext))
        assertEquals(0.0f, StealthStudyManager.getCardTtsPan(targetContext))
    }

    @Test
    fun `speaker audio block follows btAudioOnlyEnabled and external connection state`() {
        StealthStudyManager.saveSettings(targetContext, StealthSettings(btAudioOnlyEnabled = true))
        StealthStudyManager.externalAudioConnectedOverrideForTesting = false
        assertTrue(StealthStudyManager.shouldBlockSpeakerAudio(targetContext))

        StealthStudyManager.externalAudioConnectedOverrideForTesting = true
        assertFalse(StealthStudyManager.shouldBlockSpeakerAudio(targetContext))

        StealthStudyManager.saveSettings(targetContext, StealthSettings(btAudioOnlyEnabled = false))
        StealthStudyManager.externalAudioConnectedOverrideForTesting = false
        assertFalse(StealthStudyManager.shouldBlockSpeakerAudio(targetContext))
    }

    @Test
    fun `volume key handler distinguishes short presses, long presses, repeats, and modes`() {
        assertTrue(StealthVolumeKeyHandler.isVolumeMappingActive(VolumeButtonsMode.ALWAYS, StealthScreenMode.NONE))
        assertFalse(StealthVolumeKeyHandler.isVolumeMappingActive(VolumeButtonsMode.STEALTH_ONLY, StealthScreenMode.NONE))
        assertTrue(StealthVolumeKeyHandler.isVolumeMappingActive(VolumeButtonsMode.STEALTH_ONLY, StealthScreenMode.BLACKOUT_MANUAL))
        assertTrue(StealthVolumeKeyHandler.isVolumeMappingActive(VolumeButtonsMode.STEALTH_ONLY, StealthScreenMode.BOSS_KEY))
        assertFalse(StealthVolumeKeyHandler.isVolumeMappingActive(VolumeButtonsMode.OFF, StealthScreenMode.BLACKOUT_MANUAL))
        assertTrue(StealthVolumeKeyHandler.isBuiltInInputDevice(null))

        val commands = mutableListOf<VolumeCommand>()
        val handler = StealthVolumeKeyHandler(targetContext) { commands.add(it) }

        // Short Vol+ on front -> SHOW_ANSWER
        assertTrue(
            handler.onKeyEvent(
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP),
                isActive = true,
                isShowingAnswer = false,
                downLongAction = VolumeDownLongAction.UNDO,
            ),
        )
        assertTrue(
            handler.onKeyEvent(
                KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_UP),
                isActive = true,
                isShowingAnswer = false,
                downLongAction = VolumeDownLongAction.UNDO,
            ),
        )
        assertEquals(listOf(VolumeCommand.SHOW_ANSWER), commands)
        commands.clear()

        // Short Vol+ / Vol- on back -> ANSWER_GOOD / ANSWER_AGAIN
        handler.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP), true, true, VolumeDownLongAction.UNDO)
        handler.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_UP), true, true, VolumeDownLongAction.UNDO)
        handler.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN), true, true, VolumeDownLongAction.UNDO)
        handler.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN), true, true, VolumeDownLongAction.UNDO)
        assertEquals(listOf(VolumeCommand.ANSWER_GOOD, VolumeCommand.ANSWER_AGAIN), commands)
        commands.clear()

        // Long press Vol+ -> TOGGLE_AUTO_ADVANCE once, suppressing short press on UP and ignoring repeats
        handler.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP), true, true, VolumeDownLongAction.UNDO)
        handler.onKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 1), true, true, VolumeDownLongAction.UNDO)
        ShadowLooper.shadowMainLooper().idleFor(Duration.ofMillis(StealthVolumeKeyHandler.LONG_PRESS_MS + 50))
        handler.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_UP), true, true, VolumeDownLongAction.UNDO)
        assertEquals(listOf(VolumeCommand.TOGGLE_AUTO_ADVANCE), commands)
        commands.clear()

        // Long press Vol- with REPLAY_MEDIA
        handler.onKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN), true, true, VolumeDownLongAction.REPLAY_MEDIA)
        ShadowLooper.shadowMainLooper().idleFor(Duration.ofMillis(StealthVolumeKeyHandler.LONG_PRESS_MS + 50))
        handler.onKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN), true, true, VolumeDownLongAction.REPLAY_MEDIA)
        assertEquals(listOf(VolumeCommand.REPLAY_MEDIA), commands)
        handler.cancelPending()
    }

    @Test
    fun `face down monitor debounces face-down blackout and lift-to-lock`() {
        var enterCount = 0
        var liftCount = 0
        val monitor =
            StealthFaceDownMonitor(
                context = targetContext,
                onEnterFaceDown = { enterCount++ },
                onLiftToLock = { liftCount++ },
            )

        assertEquals(StealthFaceDownMonitor.State.IDLE, monitor.state)

        // Start facing down
        monitor.processSample(0f, 0f, -9.5f, 1_000L)
        assertEquals(0, enterCount)
        assertEquals(StealthFaceDownMonitor.State.IDLE, monitor.state)

        // Debounce exceeded -> enters FACE_DOWN
        monitor.processSample(0f, 0f, -9.5f, 1_000L + StealthFaceDownMonitor.ENTER_DEBOUNCE_MS)
        assertEquals(1, enterCount)
        assertEquals(StealthFaceDownMonitor.State.FACE_DOWN, monitor.state)

        // Lift up
        monitor.processSample(0f, 3f, 2.0f, 2_000L)
        assertEquals(0, liftCount)
        monitor.processSample(0f, 3f, 2.0f, 2_000L + StealthFaceDownMonitor.LIFT_DEBOUNCE_MS)
        assertEquals(1, liftCount)
        assertEquals(StealthFaceDownMonitor.State.LOCKED_UNTIL_RESET, monitor.state)

        // Further movement stays locked until stop/restart
        monitor.processSample(0f, 0f, 9.8f, 3_000L)
        assertEquals(1, liftCount)
        monitor.stop()
        assertEquals(StealthFaceDownMonitor.State.IDLE, monitor.state)
    }

    @Test
    fun `boss key calculator expression evaluates arithmetic and rejects divide by zero`() {
        assertEquals(15.0, StealthOverlayView.evaluateCalculatorExpression(7.0, '+', 8.0))
        assertEquals(4.5, StealthOverlayView.evaluateCalculatorExpression(10.0, '−', 5.5))
        assertEquals(42.0, StealthOverlayView.evaluateCalculatorExpression(6.0, '×', 7.0))
        assertEquals(2.5, StealthOverlayView.evaluateCalculatorExpression(5.0, '÷', 2.0))
        assertNull(StealthOverlayView.evaluateCalculatorExpression(5.0, '÷', 0.0))
    }

    @Test
    fun `dead man switch pauses auto advance and rewinds unanswered cards, while normal mode continues`() =
        runTest {
            val card1 = addBasicNote("q1", "a1").firstCard()
            addBasicNote("q2", "a2")
            addBasicNote("q3", "a3")

            updateDeckConfig(col.decks.selected()) {
                secondsToShowQuestion = 1.0
                secondsToShowAnswer = 1.0
                jsonObject.put(DeckConfig.ANSWER_ACTION, AnswerAction.ANSWER_GOOD.code)
            }
            StealthStudyManager.saveSettings(
                targetContext,
                StealthSettings(
                    deadManEnabled = true,
                    deadManLimitCards = 2,
                    btAudioOnlyEnabled = false,
                ),
            )

            val viewModel = ReviewerViewModel(SavedStateHandle()).also { viewModelStore.put("reviewer", it) }
            viewModel.onPageFinished(false)
            runCurrent()
            viewModel.awaitAutoAdvanceSettingsForTesting()
            assertEquals(card1.id, viewModel.getCardId())

            viewModel.deadManTriggeredFlow.test {
                // Stage 1: Dead-Man Auto Advance ON
                viewModel.executeAction(ViewerAction.TOGGLE_AUTO_ADVANCE)
                runCurrent()
                assertEquals(AutoAdvanceMode.DEAD_MAN, viewModel.autoAdvanceModeFlow.value)

                // Card 1: question 1s -> answer 1s -> auto-answer Good (count = 1)
                // Card 2: question 1s -> answer 1s -> auto-answer Good (count = 2 -> trigger undo 2!)
                repeat(4) {
                    advanceTimeBy(1.1.seconds)
                    runCurrent()
                    viewModel.awaitActionsForTesting()
                    viewModel.awaitAutoAdvanceSettingsForTesting()
                }
                advanceUntilIdle()

                assertEquals(2, awaitItem())
                assertEquals(AutoAdvanceMode.OFF, viewModel.autoAdvanceModeFlow.value)
                assertFalse(viewModel.isAutoAdvanceEnabledFlow.value)
                assertEquals(card1.id, viewModel.getCardId())

                // Cycle Stage 1 -> Stage 2 (NORMAL) -> verify it does NOT trigger Dead-Man after 2 cards
                viewModel.executeAction(ViewerAction.TOGGLE_AUTO_ADVANCE)
                runCurrent()
                viewModel.executeAction(ViewerAction.TOGGLE_AUTO_ADVANCE)
                runCurrent()
                assertEquals(AutoAdvanceMode.NORMAL, viewModel.autoAdvanceModeFlow.value)

                repeat(4) {
                    advanceTimeBy(1.1.seconds)
                    runCurrent()
                    viewModel.awaitActionsForTesting()
                    viewModel.awaitAutoAdvanceSettingsForTesting()
                }
                expectNoEvents()
                assertEquals(AutoAdvanceMode.NORMAL, viewModel.autoAdvanceModeFlow.value)
                assertTrue(viewModel.isAutoAdvanceEnabledFlow.value)
            }
        }

    @Test
    fun `reviewer remains visible across pause until stopped`() {
        assertFalse(StealthStudyManager.isReviewerInForeground())
        assertFalse(StealthStudyManager.isReviewerVisible())

        StealthStudyManager.onReviewerStarted()
        StealthStudyManager.onReviewerResumed()
        assertTrue(StealthStudyManager.isReviewerInForeground())
        assertTrue(StealthStudyManager.isReviewerVisible())

        // Translucent StealthAssistActivity pauses the reviewer without stopping it
        StealthStudyManager.onReviewerPaused()
        assertFalse(StealthStudyManager.isReviewerInForeground())
        assertTrue(StealthStudyManager.isReviewerVisible())

        StealthStudyManager.onReviewerStopped()
        assertFalse(StealthStudyManager.isReviewerInForeground())
        assertFalse(StealthStudyManager.isReviewerVisible())
    }

    @Test
    fun `card media player reports playback state changes on play and stop`() =
        runTest {
            addBasicNote("[sound:front.mp3]", "back").firstCard().also { card ->
                val playbackStarted = CompletableDeferred<Unit>()
                val playbackGate = CompletableDeferred<Unit>()
                val tagPlayer =
                    mockk<SoundTagPlayer> {
                        coEvery { play(SoundOrVideoTag("front.mp3"), any()) } coAnswers {
                            playbackStarted.complete(Unit)
                            playbackGate.await()
                        }
                        coEvery { release() } returns Unit
                    }
                val states = mutableListOf<Boolean>()
                val player =
                    CardMediaPlayer(
                        soundTagPlayer = tagPlayer,
                        ttsPlayer = CompletableDeferred(mockk<TtsPlayer>(relaxed = true)),
                        mediaErrorListener = mockk(relaxed = true),
                    )
                player.setOnPlaybackStateChangedListener { states.add(it) }
                try {
                    player.loadCardAvTags(card)
                    states.clear()

                    player.playAllForSide(CardSide.QUESTION)
                    playbackStarted.await()
                    assertTrue(states.contains(true))

                    playbackGate.complete(Unit)
                    player.playAvTagsJob?.join()
                    assertEquals(false, states.lastOrNull())

                    states.clear()
                    player.stop()
                    assertEquals(listOf(false), states)
                } finally {
                    player.setOnPlaybackStateChangedListener(null)
                    player.close()
                }
            }
        }

    @Test
    fun `replay media emits blocked feedback when bluetooth audio is required but disconnected`() =
        runTest {
            addBasicNote("[sound:front.mp3]", "back")
            StealthStudyManager.saveSettings(targetContext, StealthSettings(btAudioOnlyEnabled = true))
            StealthStudyManager.externalAudioConnectedOverrideForTesting = false

            val viewModel = ReviewerViewModel(SavedStateHandle()).also { viewModelStore.put("reviewer", it) }
            viewModel.onPageFinished(false)
            viewModel.awaitPageFinishedForTesting()
            runCurrent()

            viewModel.actionFeedbackFlow.test {
                viewModel.executeAction(ViewerAction.PLAY_MEDIA)
                viewModel.awaitActionsForTesting()
                runCurrent()
                assertEquals(targetContext.getString(R.string.stealth_bt_blocked_snackbar), awaitItem())
            }
        }

    @Test
    fun `boss key clock celestial icons trigger answer callbacks without exiting`() {
        val answers = mutableListOf<Boolean>()
        var exitCount = 0
        val overlay =
            StealthOverlayView(
                context = targetContext,
                onExitRequested = { exitCount++ },
                onClockAnswerRequested = { isGood -> answers.add(isGood) },
            )
        overlay.showMode(StealthScreenMode.BOSS_KEY, BossKeyStyle.CLOCK)

        val sun = overlay.findViewWithTag<android.view.View>(StealthOverlayView.TAG_CLOCK_SUN)
        val moon = overlay.findViewWithTag<android.view.View>(StealthOverlayView.TAG_CLOCK_MOON)
        sun.performClick()
        moon.performClick()

        assertEquals(listOf(true, false), answers)
        assertEquals(0, exitCount)
    }

    @Test
    fun `lock screen AOD defaults and low brightness clamping work as expected`() {
        val defaults = StealthStudyManager.getSettings(targetContext)
        assertTrue(defaults.lockScreenAodEnabled)
        assertEquals(StealthStudyManager.DEFAULT_AOD_BRIGHTNESS_PERCENT, defaults.lockScreenAodBrightnessPercent)

        StealthStudyManager.saveSettings(targetContext, StealthSettings(lockScreenAodBrightnessPercent = 0))
        assertEquals(
            StealthStudyManager.MIN_AOD_BRIGHTNESS_PERCENT,
            StealthStudyManager.getSettings(targetContext).lockScreenAodBrightnessPercent,
        )

        assertEquals(0.01f, LockScreenAodStudyActivity.brightnessFractionFromPercent(0))
        assertEquals(0.15f, LockScreenAodStudyActivity.brightnessFractionFromPercent(15))
        assertEquals(0.80f, LockScreenAodStudyActivity.brightnessFractionFromPercent(250))
    }

    @Test
    fun `stdHtml injects pure black monochrome CSS only when aodMode is enabled`() {
        val normalHtml = stdHtml(context = targetContext, nightMode = false, aodMode = false)
        assertFalse(normalHtml.contains("ankidroid-aod-root"))
        assertFalse(normalHtml.contains("aod-lock-screen"))

        val aodHtml = stdHtml(context = targetContext, nightMode = false, aodMode = true)
        assertTrue(aodHtml.contains("""id="ankidroid-aod-root""""))
        assertTrue(aodHtml.contains("aod-lock-screen"))
        assertTrue(aodHtml.contains("night-mode"))
        assertTrue(aodHtml.contains("background: #000000 !important;"))
        assertTrue(aodHtml.contains("grayscale(100%)"))
        assertTrue(aodHtml.contains("padding: 8px 6px !important;"))
        assertTrue(aodHtml.contains("display: none !important;"))
        assertFalse(aodHtml.contains("display: flex !important;"))
        assertFalse(aodHtml.contains("text-align: center !important;"))
        assertFalse(aodHtml.contains("hr#answer"))
        assertFalse(aodHtml.contains(".aod-empty-side"))
    }

    @Test
    fun `lock screen AOD launch intent and burn-in shift stay bounded`() {
        val intent = LockScreenAodStudyActivity.createLaunchIntent(targetContext)
        assertEquals(LockScreenAodStudyActivity::class.java.name, intent.component?.className)
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0)
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION) != 0)

        for (step in -10..20) {
            val (dx, dy) = LockScreenAodStudyActivity.computeBurnInShiftPx(step, density = 3f)
            assertTrue(dx in -12f..12f, "dx out of bounds: $dx")
            assertTrue(dy in -12f..12f, "dy out of bounds: $dy")
        }
    }

    @Test
    fun `lock screen AOD activity and quick settings tile are properly declared in manifest`() {
        val pm = targetContext.packageManager
        val activityInfo = pm.getActivityInfo(ComponentName(targetContext, LockScreenAodStudyActivity::class.java), 0)
        assertFalse(activityInfo.exported)

        val serviceInfo = pm.getServiceInfo(ComponentName(targetContext, LockScreenAodTileService::class.java), 0)
        assertTrue(serviceInfo.exported)
        assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", serviceInfo.permission)
    }

    @Test
    fun `shared celestial row supports optional planet click and stays non-focusable`() {
        val clicks = mutableListOf<String>()
        val row =
            StealthOverlayView.createCelestialRow(
                context = targetContext,
                onMoonClicked = { clicks.add("moon") },
                onSunClicked = { clicks.add("sun") },
                onPlanetClicked = { clicks.add("planet") },
            )
        assertFalse(row.isFocusable)
        assertFalse(row.isFocusableInTouchMode)
        val moon = row.findViewWithTag<android.view.View>(StealthOverlayView.TAG_CLOCK_MOON)
        val planet = row.findViewWithTag<android.view.View>(StealthOverlayView.TAG_CLOCK_PLANET)
        val sun = row.findViewWithTag<android.view.View>(StealthOverlayView.TAG_CLOCK_SUN)
        assertFalse(moon.isFocusable)
        assertFalse(planet.isFocusable)
        assertFalse(sun.isFocusable)
        moon.performClick()
        planet.performClick()
        sun.performClick()
        assertEquals(listOf("moon", "planet", "sun"), clicks)
    }

    @Test
    fun `AodCardFormatter strips all audio and video tags while preserving text cloze hr answer and images`() {
        val html =
            """
            <div class="front">Hello <span class="cloze">world</span>
            <hr id=answer>
            <div class="back">Back answer text</div>
            <a class="replay-button soundLink" href="playsound:q:0"><span><svg class="playImage"><circle/></svg></span></a>
            <a href="playsound:q:1">Play</a>
            <audio src="a.mp3" controls></audio>
            <video src="v.mp4" controls></video>
            [sound:voice.mp3] [anki:play:q:0]
            <img src="pic.png" />
            </div>
            """.trimIndent()
        val stripped = AodCardFormatter.stripAudioAndMediaMarkup(html)
        assertTrue(stripped.contains("Hello"))
        assertTrue(stripped.contains("""class="cloze""""))
        assertTrue(stripped.contains("<hr id=answer>"))
        assertTrue(stripped.contains("Back answer text"))
        assertTrue(stripped.contains("""<img src="pic.png" />"""))
        assertFalse(stripped.contains("replay-button"))
        assertFalse(stripped.contains("playsound:"))
        assertFalse(stripped.contains("<audio"))
        assertFalse(stripped.contains("<video"))
        assertFalse(stripped.contains("[sound:"))
        assertFalse(stripped.contains("[anki:play:"))
    }

    @Test
    fun `StealthSettings partial copy across Display Audio Controls groups and Prefs toggles persist independently`() {
        // Save Display fields
        StealthStudyManager.saveSettings(
            targetContext,
            StealthStudyManager.getSettings(targetContext).copy(
                lockScreenAodEnabled = false,
                lockScreenAodBrightnessPercent = 32,
                faceDownStealthEnabled = false,
                bossKeyStyle = BossKeyStyle.CALCULATOR,
            ),
        )
        // Save Audio fields (must preserve Display fields)
        StealthStudyManager.saveSettings(
            targetContext,
            StealthStudyManager.getSettings(targetContext).copy(
                feedbackStyle = FeedbackStyle.MARIMBA,
                audioChannelMode = AudioChannelMode.RIGHT_ONLY,
                btAudioOnlyEnabled = false,
                volumeCapEnabled = false,
                maxVolumePercent = 75,
                eyewearPauseOnRemoveEnabled = false,
            ),
        )
        // Save Controls fields (must preserve Display & Audio fields)
        StealthStudyManager.saveSettings(
            targetContext,
            StealthStudyManager.getSettings(targetContext).copy(
                deadManEnabled = false,
                deadManLimitCards = 12,
                volumeButtonsMode = VolumeButtonsMode.STEALTH_ONLY,
                volumeDownLongAction = VolumeDownLongAction.REPLAY_MEDIA,
            ),
        )

        val saved = StealthStudyManager.getSettings(targetContext)
        assertFalse(saved.lockScreenAodEnabled)
        assertEquals(32, saved.lockScreenAodBrightnessPercent)
        assertFalse(saved.faceDownStealthEnabled)
        assertEquals(BossKeyStyle.CALCULATOR, saved.bossKeyStyle)
        assertEquals(FeedbackStyle.MARIMBA, saved.feedbackStyle)
        assertEquals(AudioChannelMode.RIGHT_ONLY, saved.audioChannelMode)
        assertFalse(saved.btAudioOnlyEnabled)
        assertFalse(saved.volumeCapEnabled)
        assertEquals(75, saved.maxVolumePercent)
        assertFalse(saved.eyewearPauseOnRemoveEnabled)
        assertFalse(saved.deadManEnabled)
        assertEquals(12, saved.deadManLimitCards)
        assertEquals(VolumeButtonsMode.STEALTH_ONLY, saved.volumeButtonsMode)
        assertEquals(VolumeDownLongAction.REPLAY_MEDIA, saved.volumeDownLongAction)

        Prefs.soundFeedbackMuteGood = true
        Prefs.duckBackgroundAudio = false
        assertTrue(Prefs.soundFeedbackMuteGood)
        assertFalse(Prefs.duckBackgroundAudio)
        Prefs.soundFeedbackMuteGood = false
        Prefs.duckBackgroundAudio = true
    }

    @Test
    fun `AOD mode forces earphones-only audio blocking even when global btAudioOnlyEnabled is false`() =
        runTest {
            addBasicNote("[sound:front.mp3]", "back")
            StealthStudyManager.saveSettings(targetContext, StealthSettings(btAudioOnlyEnabled = false))
            StealthStudyManager.externalAudioConnectedOverrideForTesting = false

            assertFalse(StealthStudyManager.shouldBlockSpeakerAudio(targetContext, forceRequireExternalAudio = false))
            assertTrue(StealthStudyManager.shouldBlockSpeakerAudio(targetContext, forceRequireExternalAudio = true))

            val handle = SavedStateHandle(mapOf(CardViewerViewModel.ARG_AOD_LOCK_SCREEN_MODE to true))
            val viewModel = ReviewerViewModel(handle).also { viewModelStore.put("aod_reviewer", it) }
            assertTrue(viewModel.cardMediaPlayer.forceRequireExternalAudio)
            viewModel.onPageFinished(false)
            viewModel.awaitPageFinishedForTesting()
            runCurrent()

            viewModel.actionFeedbackFlow.test {
                viewModel.executeAction(ViewerAction.PLAY_MEDIA)
                viewModel.awaitActionsForTesting()
                runCurrent()
                assertEquals(targetContext.getString(R.string.stealth_bt_blocked_snackbar), awaitItem())
            }

            StealthStudyManager.externalAudioConnectedOverrideForTesting = true
            assertFalse(StealthStudyManager.shouldBlockSpeakerAudio(targetContext, forceRequireExternalAudio = true))
        }

    @Test
    fun `lock screen AOD selects lowest refresh rate mode matching current resolution`() {
        val current =
            LockScreenAodStudyActivity.DisplayModeCandidate(
                modeId = 1,
                physicalWidth = 1080,
                physicalHeight = 2400,
                refreshRate = 120f,
            )
        val candidates =
            listOf(
                current,
                LockScreenAodStudyActivity.DisplayModeCandidate(modeId = 2, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 60f),
                LockScreenAodStudyActivity.DisplayModeCandidate(modeId = 3, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 24f),
                LockScreenAodStudyActivity.DisplayModeCandidate(modeId = 4, physicalWidth = 720, physicalHeight = 1600, refreshRate = 10f),
                LockScreenAodStudyActivity.DisplayModeCandidate(modeId = 5, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 0f),
                LockScreenAodStudyActivity.DisplayModeCandidate(modeId = 6, physicalWidth = 1080, physicalHeight = 2400, refreshRate = -1f),
            )
        assertEquals(3, LockScreenAodStudyActivity.selectLowestRefreshRateModeId(current, candidates))

        assertEquals(
            current.modeId,
            LockScreenAodStudyActivity.selectLowestRefreshRateModeId(current, emptyList()),
        )
        assertEquals(
            current.modeId,
            LockScreenAodStudyActivity.selectLowestRefreshRateModeId(
                current,
                listOf(
                    LockScreenAodStudyActivity.DisplayModeCandidate(
                        modeId = 4,
                        physicalWidth = 720,
                        physicalHeight = 1600,
                        refreshRate = 10f,
                    ),
                    LockScreenAodStudyActivity.DisplayModeCandidate(
                        modeId = 5,
                        physicalWidth = 1080,
                        physicalHeight = 2400,
                        refreshRate = 0f,
                    ),
                ),
            ),
        )
    }
}
