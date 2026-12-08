// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
import com.ichi2.anki.common.time.MockTime
import com.ichi2.anki.common.time.TimeManager
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class StudyNudgeManagerTest : RobolectricTest() {
    @Before
    fun setUpNudge() {
        TimeManager.resetWith(MockTime(1_750_000_000_000L))
        StudyNudgeManager.resetForTesting(targetContext)
        KioskManager.resetForTesting(targetContext)
        KioskControllerUnlockManager.resetForegroundCountForTesting()
    }

    @After
    fun tearDownNudge() {
        StudyNudgeManager.resetForTesting(targetContext)
        KioskManager.resetForTesting(targetContext)
        KioskControllerUnlockManager.resetForegroundCountForTesting()
        TimeManager.reset()
    }

    @Test
    fun `settings persist and default target deck is last studied`() {
        val defaults = StudyNudgeManager.getSettings(targetContext)
        assertEquals(StudyNudgeManager.TARGET_DECK_LAST_STUDIED, defaults.targetDeckId)
        assertFalse(defaults.unlockEnabled)
        assertFalse(defaults.appEnabled)
        assertFalse(defaults.reminderEnabled)

        val custom =
            StudyNudgeManager.NudgeSettings(
                targetDeckId = 12345L,
                targetDeckName = "Medical",
                unlockEnabled = true,
                unlockCards = 7,
                unlockCooldownMinutes = 15,
                appEnabled = true,
                appCards = 10,
                appAllowMinutes = 20,
                appPackages = setOf("com.google.android.youtube", "com.twitter.android"),
                reminderEnabled = true,
                reminderMinutes = 45,
            )
        StudyNudgeManager.saveSettings(targetContext, custom)
        assertEquals(custom, StudyNudgeManager.getSettings(targetContext))
    }

    @Test
    fun `unlock nudge respects cooldown after completion or skip`() {
        val baseTime = 1_750_000_000_000L
        TimeManager.resetWith(MockTime(baseTime))
        StudyNudgeManager.saveSettings(
            targetContext,
            StudyNudgeManager.getSettings(targetContext).copy(
                unlockEnabled = true,
                unlockCards = 3,
                unlockCooldownMinutes = 10,
            ),
        )
        assertTrue(StudyNudgeManager.shouldTriggerUnlockNudge(targetContext, baseTime))

        StudyNudgeManager.startManualSession(
            trigger = StudyNudgeManager.TriggerType.DEVICE_UNLOCK,
            targetCards = 3,
            deckId = 1L,
            deckName = "Default",
        )
        assertFalse(StudyNudgeManager.onCardReviewed(targetContext))
        assertFalse(StudyNudgeManager.onCardReviewed(targetContext))
        assertTrue(StudyNudgeManager.onCardReviewed(targetContext))
        assertNull(StudyNudgeManager.activeSessionFlow.value)

        // Within 10-minute cooldown -> suppressed
        assertFalse(StudyNudgeManager.shouldTriggerUnlockNudge(targetContext, baseTime + 5 * 60_000L))
        // After 10-minute cooldown -> allowed again
        assertTrue(StudyNudgeManager.shouldTriggerUnlockNudge(targetContext, baseTime + 10 * 60_000L))
    }

    @Test
    fun `app launch nudge grants M minutes allowance after N cards and shorter grace on skip`() {
        val baseTime = 1_750_000_000_000L
        TimeManager.resetWith(MockTime(baseTime))
        val ytPkg = "com.google.android.youtube"
        StudyNudgeManager.saveSettings(
            targetContext,
            StudyNudgeManager.getSettings(targetContext).copy(
                appEnabled = true,
                appCards = 2,
                appAllowMinutes = 15,
                appPackages = setOf(ytPkg),
            ),
        )
        assertTrue(StudyNudgeManager.shouldTriggerAppNudge(targetContext, ytPkg, baseTime))
        assertFalse(StudyNudgeManager.shouldTriggerAppNudge(targetContext, "com.other.app", baseTime))

        // Complete all 2 cards -> granted 15 minutes
        StudyNudgeManager.startManualSession(
            trigger = StudyNudgeManager.TriggerType.APP_LAUNCH,
            targetCards = 2,
            deckId = 1L,
            deckName = "Default",
            triggerPackage = ytPkg,
        )
        assertFalse(StudyNudgeManager.onCardReviewed(targetContext))
        assertTrue(StudyNudgeManager.onCardReviewed(targetContext))
        assertFalse(StudyNudgeManager.shouldTriggerAppNudge(targetContext, ytPkg, baseTime + 14 * 60_000L))
        assertTrue(StudyNudgeManager.shouldTriggerAppNudge(targetContext, ytPkg, baseTime + 15 * 60_000L))

        // Skip -> short 3-minute grace period so overlay does not immediately re-pop
        val t2 = baseTime + 20 * 60_000L
        TimeManager.resetWith(MockTime(t2))
        StudyNudgeManager.startManualSession(
            trigger = StudyNudgeManager.TriggerType.APP_LAUNCH,
            targetCards = 2,
            deckId = 1L,
            deckName = "Default",
            triggerPackage = ytPkg,
        )
        StudyNudgeManager.dismissActiveSession(targetContext, completedDueToDeckEmpty = false)
        assertFalse(StudyNudgeManager.shouldTriggerAppNudge(targetContext, ytPkg, t2 + 2 * 60_000L))
        assertTrue(StudyNudgeManager.shouldTriggerAppNudge(targetContext, ytPkg, t2 + 3 * 60_000L))
    }

    @Test
    fun `resolveTargetDeckStatus reports zero due cards on empty deck and positive count when cards exist`() =
        runTest {
            val emptyStatus = StudyNudgeManager.resolveTargetDeckStatus(targetContext)
            assertNotNull(emptyStatus)
            assertEquals(0, emptyStatus.dueCount)

            addBasicNote("Front", "Back")
            val dueStatus = StudyNudgeManager.resolveTargetDeckStatus(targetContext)
            assertNotNull(dueStatus)
            assertTrue(dueStatus.dueCount > 0)
        }
}
