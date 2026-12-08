// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.libanki.DeckId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates gentle, non-coercive study nudges:
 * 1. Device unlock nudge: shows a dismissible overlay reviewer for N cards (with configurable cooldown).
 * 2. Target app launch nudge: shows the same overlay reviewer for N cards before using chosen apps,
 *    then grants M minutes of uninterrupted access and returns immediately to the underlying app.
 * 3. Idle reminder notification: notifies X minutes after the last review if the target deck still has
 *    due cards; stays silent when the target deck is finished.
 */
object StudyNudgeManager {
    private const val PREFS_NAME = "kiosk_state"

    const val TARGET_DECK_LAST_STUDIED: DeckId = -1L

    private const val KEY_TARGET_DECK_ID = "nudge_target_deck_id"
    private const val KEY_TARGET_DECK_NAME = "nudge_target_deck_name"
    private const val KEY_LAST_STUDIED_DECK_ID = "nudge_last_studied_deck_id"
    private const val KEY_LAST_STUDIED_EPOCH_MS = "nudge_last_studied_epoch_ms"

    private const val KEY_UNLOCK_ENABLED = "nudge_unlock_enabled"
    private const val KEY_UNLOCK_CARDS = "nudge_unlock_cards"
    private const val KEY_UNLOCK_COOLDOWN_MINUTES = "nudge_unlock_cooldown_minutes"
    private const val KEY_LAST_UNLOCK_NUDGE_END_MS = "nudge_last_unlock_end_ms"

    private const val KEY_APP_ENABLED = "nudge_app_enabled"
    private const val KEY_APP_CARDS = "nudge_app_cards"
    private const val KEY_APP_ALLOW_MINUTES = "nudge_app_allow_minutes"
    private const val KEY_APP_PACKAGES = "nudge_app_packages"

    private const val KEY_REMINDER_ENABLED = "nudge_reminder_enabled"
    private const val KEY_REMINDER_MINUTES = "nudge_reminder_minutes"

    private const val DEFAULT_UNLOCK_CARDS = 5
    private const val DEFAULT_UNLOCK_COOLDOWN_MINUTES = 10
    private const val DEFAULT_APP_CARDS = 5
    private const val DEFAULT_APP_ALLOW_MINUTES = 15
    private const val DEFAULT_SKIP_GRACE_MINUTES = 3
    private const val DEFAULT_REMINDER_MINUTES = 60
    private const val REMINDER_ALARM_REQUEST_CODE = 29488
    private const val TRIGGER_DEBOUNCE_MS = 2_000L

    enum class TriggerType {
        DEVICE_UNLOCK,
        APP_LAUNCH,
        IDLE_REMINDER,
    }

    data class NudgeSettings(
        val targetDeckId: DeckId,
        val targetDeckName: String,
        val unlockEnabled: Boolean,
        val unlockCards: Int,
        val unlockCooldownMinutes: Int,
        val appEnabled: Boolean,
        val appCards: Int,
        val appAllowMinutes: Int,
        val appPackages: Set<String>,
        val reminderEnabled: Boolean,
        val reminderMinutes: Int,
    )

    data class TargetDeckStatus(
        val deckId: DeckId,
        val deckName: String,
        val dueCount: Int,
    )

    data class ActiveSession(
        val trigger: TriggerType,
        val targetCards: Int,
        val reviewedCards: Int,
        val deckId: DeckId,
        val deckName: String,
        val triggerPackage: String? = null,
    ) {
        val remainingCards: Int
            get() = (targetCards - reviewedCards).coerceAtLeast(0)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val appAllowedUntilMs = ConcurrentHashMap<String, Long>()
    private val overlayVisible = AtomicBoolean(false)
    private val launchInProgress = AtomicBoolean(false)

    @Volatile
    private var lastTriggerDispatchMs: Long = 0L

    private val _activeSessionFlow = MutableStateFlow<ActiveSession?>(null)
    val activeSessionFlow: StateFlow<ActiveSession?> = _activeSessionFlow.asStateFlow()

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSettings(context: Context): NudgeSettings {
        val p = prefs(context)
        return NudgeSettings(
            targetDeckId = p.getLong(KEY_TARGET_DECK_ID, TARGET_DECK_LAST_STUDIED),
            targetDeckName = p.getString(KEY_TARGET_DECK_NAME, "").orEmpty(),
            unlockEnabled = p.getBoolean(KEY_UNLOCK_ENABLED, false),
            unlockCards = p.getInt(KEY_UNLOCK_CARDS, DEFAULT_UNLOCK_CARDS).coerceAtLeast(1),
            unlockCooldownMinutes = p.getInt(KEY_UNLOCK_COOLDOWN_MINUTES, DEFAULT_UNLOCK_COOLDOWN_MINUTES).coerceAtLeast(0),
            appEnabled = p.getBoolean(KEY_APP_ENABLED, false),
            appCards = p.getInt(KEY_APP_CARDS, DEFAULT_APP_CARDS).coerceAtLeast(1),
            appAllowMinutes = p.getInt(KEY_APP_ALLOW_MINUTES, DEFAULT_APP_ALLOW_MINUTES).coerceAtLeast(1),
            appPackages = p.getStringSet(KEY_APP_PACKAGES, emptySet())?.toSet().orEmpty(),
            reminderEnabled = p.getBoolean(KEY_REMINDER_ENABLED, false),
            reminderMinutes = p.getInt(KEY_REMINDER_MINUTES, DEFAULT_REMINDER_MINUTES).coerceAtLeast(1),
        )
    }

    fun saveSettings(
        context: Context,
        settings: NudgeSettings,
    ) {
        val appCtx = context.applicationContext
        prefs(appCtx).edit {
            putLong(KEY_TARGET_DECK_ID, settings.targetDeckId)
            putString(KEY_TARGET_DECK_NAME, settings.targetDeckName)
            putBoolean(KEY_UNLOCK_ENABLED, settings.unlockEnabled)
            putInt(KEY_UNLOCK_CARDS, settings.unlockCards.coerceAtLeast(1))
            putInt(KEY_UNLOCK_COOLDOWN_MINUTES, settings.unlockCooldownMinutes.coerceAtLeast(0))
            putBoolean(KEY_APP_ENABLED, settings.appEnabled)
            putInt(KEY_APP_CARDS, settings.appCards.coerceAtLeast(1))
            putInt(KEY_APP_ALLOW_MINUTES, settings.appAllowMinutes.coerceAtLeast(1))
            putStringSet(KEY_APP_PACKAGES, settings.appPackages.toSet())
            putBoolean(KEY_REMINDER_ENABLED, settings.reminderEnabled)
            putInt(KEY_REMINDER_MINUTES, settings.reminderMinutes.coerceAtLeast(1))
        }
        if (settings.reminderEnabled) {
            scheduleIdleReminder(appCtx)
        } else {
            cancelIdleReminder(appCtx)
        }
    }

    fun isOverlayVisible(): Boolean = overlayVisible.get()

    fun setOverlayVisible(visible: Boolean) {
        overlayVisible.set(visible)
        if (!visible) {
            launchInProgress.set(false)
        }
    }

    fun getLastStudiedEpochMs(context: Context): Long = prefs(context).getLong(KEY_LAST_STUDIED_EPOCH_MS, 0L)

    /**
     * Resolves the effective target deck (specific configured deck or last studied / selected deck)
     * and returns its total due card count (new + learning + review, including subdecks) without
     * mutating the currently selected deck.
     */
    suspend fun resolveTargetDeckStatus(context: Context): TargetDeckStatus? {
        val settings = getSettings(context)
        val savedLastDeckId = prefs(context).getLong(KEY_LAST_STUDIED_DECK_ID, TARGET_DECK_LAST_STUDIED)
        return runCatching {
            withCol {
                val desiredId =
                    when {
                        settings.targetDeckId != TARGET_DECK_LAST_STUDIED -> settings.targetDeckId
                        savedLastDeckId != TARGET_DECK_LAST_STUDIED && decks.getLegacy(savedLastDeckId) != null -> savedLastDeckId
                        else -> decks.selected()
                    }
                val resolvedId =
                    if (decks.getLegacy(desiredId) != null) {
                        desiredId
                    } else {
                        decks.selected()
                    }
                val node = sched.deckDueTree(resolvedId)
                val dueCount =
                    if (node != null) {
                        node.newCount + node.learnCount + node.reviewCount
                    } else {
                        0
                    }
                val deckName = decks.name(resolvedId)
                TargetDeckStatus(
                    deckId = resolvedId,
                    deckName = deckName,
                    dueCount = dueCount,
                )
            }
        }.onFailure { e ->
            Timber.w(e, "Failed to resolve target deck status for study nudge")
        }.getOrNull()
    }

    /**
     * Records card review activity for the idle reminder timer, remembers the last studied deck,
     * and advances any active nudge overlay session.
     *
     * @return `true` if an active nudge session just reached its target card count.
     */
    fun onCardReviewed(
        context: Context,
        count: Int = 1,
        deckId: DeckId? = null,
    ): Boolean {
        if (count <= 0) return false
        val appCtx = context.applicationContext
        val now = TimeManager.time.intTimeMS()
        prefs(appCtx).edit {
            putLong(KEY_LAST_STUDIED_EPOCH_MS, now)
            if (deckId != null && deckId > 0L) {
                putLong(KEY_LAST_STUDIED_DECK_ID, deckId)
            }
        }
        val settings = getSettings(appCtx)
        if (settings.reminderEnabled) {
            scheduleIdleReminder(appCtx, baseEpochMs = now)
        }

        val current = _activeSessionFlow.value ?: return false
        val updatedCount = current.reviewedCards + count
        if (updatedCount >= current.targetCards) {
            completeSession(appCtx, current, completedAllCards = true)
            return true
        }
        _activeSessionFlow.value = current.copy(reviewedCards = updatedCount)
        return false
    }

    fun startManualSession(
        trigger: TriggerType,
        targetCards: Int,
        deckId: DeckId,
        deckName: String,
        triggerPackage: String? = null,
    ) {
        _activeSessionFlow.value =
            ActiveSession(
                trigger = trigger,
                targetCards = targetCards.coerceAtLeast(1),
                reviewedCards = 0,
                deckId = deckId,
                deckName = deckName,
                triggerPackage = triggerPackage,
            )
    }

    /**
     * Dismisses the active nudge overlay without force (skip/back or deck finished early).
     */
    fun dismissActiveSession(
        context: Context,
        completedDueToDeckEmpty: Boolean = false,
    ) {
        val current = _activeSessionFlow.value ?: return
        completeSession(context.applicationContext, current, completedAllCards = completedDueToDeckEmpty)
    }

    private fun completeSession(
        context: Context,
        session: ActiveSession,
        completedAllCards: Boolean,
    ) {
        val now = TimeManager.time.intTimeMS()
        val settings = getSettings(context)
        when (session.trigger) {
            TriggerType.DEVICE_UNLOCK -> {
                prefs(context).edit {
                    putLong(KEY_LAST_UNLOCK_NUDGE_END_MS, now)
                }
            }
            TriggerType.APP_LAUNCH -> {
                val pkg = session.triggerPackage
                if (!pkg.isNullOrEmpty()) {
                    val minutes =
                        if (completedAllCards) {
                            settings.appAllowMinutes
                        } else {
                            minOf(settings.appAllowMinutes, DEFAULT_SKIP_GRACE_MINUTES)
                        }
                    appAllowedUntilMs[pkg] = now + minutes.toLong() * 60_000L
                }
            }
            TriggerType.IDLE_REMINDER -> {
                // Reminder session completion needs no extra cooldown beyond the idle timer.
            }
        }
        _activeSessionFlow.value = null
    }

    fun shouldTriggerUnlockNudge(
        context: Context,
        nowMs: Long = TimeManager.time.intTimeMS(),
    ): Boolean {
        if (KioskManager.shouldEnforceLockTask(context)) return false
        if (overlayVisible.get() || _activeSessionFlow.value != null) return false
        if (KioskControllerUnlockManager.isAnkiInForeground()) return false
        val settings = getSettings(context)
        if (!settings.unlockEnabled) return false
        val cooldownMs = settings.unlockCooldownMinutes.toLong() * 60_000L
        val lastEnded = prefs(context).getLong(KEY_LAST_UNLOCK_NUDGE_END_MS, 0L)
        if (cooldownMs > 0L && lastEnded > 0L && nowMs - lastEnded < cooldownMs) {
            return false
        }
        return true
    }

    fun shouldTriggerAppNudge(
        context: Context,
        packageName: String,
        nowMs: Long = TimeManager.time.intTimeMS(),
    ): Boolean {
        if (packageName.isBlank() || packageName == context.packageName) return false
        if (KioskManager.shouldEnforceLockTask(context)) return false
        if (overlayVisible.get() || _activeSessionFlow.value != null) return false
        val settings = getSettings(context)
        if (!settings.appEnabled || packageName !in settings.appPackages) return false
        val allowedUntil = appAllowedUntilMs[packageName] ?: 0L
        if (nowMs < allowedUntil) return false
        return true
    }

    fun onDeviceUnlocked(context: Context) {
        val appCtx = context.applicationContext
        val now = TimeManager.time.intTimeMS()
        if (!shouldTriggerUnlockNudge(appCtx, now)) return
        if (now - lastTriggerDispatchMs < TRIGGER_DEBOUNCE_MS) return
        if (!launchInProgress.compareAndSet(false, true)) return
        lastTriggerDispatchMs = now

        val settings = getSettings(appCtx)
        scope.launch {
            try {
                val status = resolveTargetDeckStatus(appCtx)
                if (status == null || status.dueCount <= 0) {
                    launchInProgress.set(false)
                    return@launch
                }
                val targetCards = minOf(settings.unlockCards, status.dueCount).coerceAtLeast(1)
                startManualSession(
                    trigger = TriggerType.DEVICE_UNLOCK,
                    targetCards = targetCards,
                    deckId = status.deckId,
                    deckName = status.deckName,
                )
                StudyNudgeOverlayActivity.launch(appCtx, status.deckId)
            } catch (e: Exception) {
                Timber.w(e, "Failed to launch unlock study nudge overlay")
                _activeSessionFlow.value = null
                launchInProgress.set(false)
            }
        }
    }

    fun onForegroundPackageChanged(
        context: Context,
        packageName: String,
    ) {
        val appCtx = context.applicationContext
        val now = TimeManager.time.intTimeMS()
        if (!shouldTriggerAppNudge(appCtx, packageName, now)) return
        if (now - lastTriggerDispatchMs < TRIGGER_DEBOUNCE_MS) return
        if (!launchInProgress.compareAndSet(false, true)) return
        lastTriggerDispatchMs = now

        val settings = getSettings(appCtx)
        scope.launch {
            try {
                val status = resolveTargetDeckStatus(appCtx)
                if (status == null || status.dueCount <= 0) {
                    launchInProgress.set(false)
                    return@launch
                }
                val targetCards = minOf(settings.appCards, status.dueCount).coerceAtLeast(1)
                startManualSession(
                    trigger = TriggerType.APP_LAUNCH,
                    targetCards = targetCards,
                    deckId = status.deckId,
                    deckName = status.deckName,
                    triggerPackage = packageName,
                )
                StudyNudgeOverlayActivity.launch(appCtx, status.deckId)
            } catch (e: Exception) {
                Timber.w(e, "Failed to launch app-launch study nudge overlay for %s", packageName)
                _activeSessionFlow.value = null
                launchInProgress.set(false)
            }
        }
    }

    fun scheduleIdleReminder(
        context: Context,
        baseEpochMs: Long = TimeManager.time.intTimeMS(),
    ) {
        val appCtx = context.applicationContext
        val settings = getSettings(appCtx)
        if (!settings.reminderEnabled) {
            cancelIdleReminder(appCtx)
            return
        }
        val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildReminderPendingIntent(appCtx)
        val triggerAtMs = baseEpochMs + settings.reminderMinutes.toLong() * 60_000L
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMs,
                pendingIntent,
            )
            Timber.d("Scheduled study nudge idle reminder in %d min", settings.reminderMinutes)
        }.onFailure { e ->
            Timber.w(e, "Failed to schedule study nudge idle reminder")
        }
    }

    fun cancelIdleReminder(context: Context) {
        val appCtx = context.applicationContext
        val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            alarmManager.cancel(buildReminderPendingIntent(appCtx))
        }
    }

    fun onBootOrPackageReplaced(context: Context) {
        val appCtx = context.applicationContext
        if (getSettings(appCtx).reminderEnabled) {
            val lastStudied = getLastStudiedEpochMs(appCtx)
            val now = TimeManager.time.intTimeMS()
            val base = if (lastStudied in 1L..now) lastStudied else now
            val triggerAt = base + getSettings(appCtx).reminderMinutes.toLong() * 60_000L
            scheduleIdleReminder(appCtx, baseEpochMs = if (triggerAt <= now) now else base)
        }
    }

    private fun buildReminderPendingIntent(context: Context): PendingIntent {
        val intent =
            Intent(context, StudyNudgeReminderReceiver::class.java).apply {
                action = StudyNudgeReminderReceiver.ACTION_IDLE_REMINDER
            }
        return PendingIntent.getBroadcast(
            context,
            REMINDER_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    @VisibleForTesting
    internal fun getAppAllowedUntilForTesting(packageName: String): Long = appAllowedUntilMs[packageName] ?: 0L

    @VisibleForTesting
    internal fun resetForTesting(context: Context) {
        _activeSessionFlow.value = null
        appAllowedUntilMs.clear()
        overlayVisible.set(false)
        launchInProgress.set(false)
        lastTriggerDispatchMs = 0L
        prefs(context).edit {
            remove(KEY_TARGET_DECK_ID)
            remove(KEY_TARGET_DECK_NAME)
            remove(KEY_LAST_STUDIED_DECK_ID)
            remove(KEY_LAST_STUDIED_EPOCH_MS)
            remove(KEY_UNLOCK_ENABLED)
            remove(KEY_UNLOCK_CARDS)
            remove(KEY_UNLOCK_COOLDOWN_MINUTES)
            remove(KEY_LAST_UNLOCK_NUDGE_END_MS)
            remove(KEY_APP_ENABLED)
            remove(KEY_APP_CARDS)
            remove(KEY_APP_ALLOW_MINUTES)
            remove(KEY_APP_PACKAGES)
            remove(KEY_REMINDER_ENABLED)
            remove(KEY_REMINDER_MINUTES)
        }
    }
}
