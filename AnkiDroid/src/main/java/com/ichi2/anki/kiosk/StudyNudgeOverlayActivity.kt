// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat.Type.displayCutout
import androidx.core.view.WindowInsetsCompat.Type.systemBars
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.commit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.DispatchKeyEventListener
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.libanki.DeckId
import com.ichi2.anki.snackbar.BaseSnackbarBuilderProvider
import com.ichi2.anki.snackbar.SnackbarBuilder
import com.ichi2.anki.startup.ensureStorageIsReady
import com.ichi2.anki.ui.windows.reviewer.ReviewerFragment
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Floating translucent overlay activity hosting [ReviewerFragment] directly on top of whatever app
 * or home screen the user was using. Once the user completes N cards (or taps Skip / Back), this
 * activity finishes immediately and reveals the underlying app right where they left off.
 */
class StudyNudgeOverlayActivity :
    AnkiActivity(),
    BaseSnackbarBuilderProvider {
    private lateinit var headerTitleText: TextView
    private lateinit var progressBar: LinearProgressIndicator
    private var completedCleanly = false
    private var attachedReviewer = false

    override val baseSnackbarBuilder: SnackbarBuilder
        get() = (supportFragmentManager.findFragmentByTag(FRAGMENT_TAG) as? BaseSnackbarBuilderProvider)?.baseSnackbarBuilder ?: {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ensureStorageIsReady()) {
            StudyNudgeManager.dismissActiveSession(this)
            finishWithoutAnimation()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setTranslucent(true)
        }
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        StudyNudgeManager.setOverlayVisible(true)

        val density = resources.displayMetrics.density

        fun dp(value: Int): Int = (value * density).toInt()

        val backdrop =
            FrameLayout(this).apply {
                setBackgroundColor(BACKDROP_COLOR)
                layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            }

        val card =
            MaterialCardView(this).apply {
                radius = dp(20).toFloat()
                cardElevation = dp(12).toFloat()
                preventCornerOverlap = true
                useCompatPadding = false
                layoutParams =
                    FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
                        leftMargin = dp(10)
                        rightMargin = dp(10)
                        topMargin = dp(20)
                        bottomMargin = dp(20)
                        gravity = Gravity.CENTER
                    }
            }

        val cardContent =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            }

        val headerRow =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(8), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

        headerTitleText =
            TextView(this).apply {
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            }

        val skipBtn =
            MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = getString(R.string.study_nudge_overlay_skip)
                minHeight = dp(36)
                minimumHeight = dp(36)
                setPadding(dp(12), dp(4), dp(12), dp(4))
                setOnClickListener {
                    dismissAndReturn(completedDueToDeckEmpty = false)
                }
            }

        headerRow.addView(headerTitleText)
        headerRow.addView(skipBtn)

        progressBar =
            LinearProgressIndicator(this).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

        val fragmentContainer =
            FragmentContainerView(this).apply {
                id = R.id.fragment_container
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            }

        cardContent.addView(headerRow)
        cardContent.addView(progressBar)
        cardContent.addView(fragmentContainer)
        card.addView(cardContent)
        backdrop.addView(card)
        setContentView(backdrop)

        ViewCompat.setOnApplyWindowInsetsListener(backdrop) { view, insets ->
            val bars = insets.getInsets(systemBars() or displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val requestedDeckId = intent.getLongExtra(EXTRA_DECK_ID, StudyNudgeManager.TARGET_DECK_LAST_STUDIED)
        val fromReminder = intent.getBooleanExtra(EXTRA_FROM_REMINDER, false)

        observeActiveSession()

        if (savedInstanceState == null) {
            prepareDeckAndAttachReviewer(requestedDeckId, fromReminder)
        } else {
            attachedReviewer = true
        }
    }

    override fun onDestroy() {
        StudyNudgeManager.setOverlayVisible(false)
        if (isFinishing && !completedCleanly && StudyNudgeManager.activeSessionFlow.value != null) {
            // ReviewerFragment finished early (deck ran out of due cards) or Back was pressed.
            StudyNudgeManager.dismissActiveSession(this, completedDueToDeckEmpty = true)
        }
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val fragment = supportFragmentManager.findFragmentByTag(FRAGMENT_TAG)
        return if (fragment is DispatchKeyEventListener) {
            fragment.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
        } else {
            super.dispatchKeyEvent(event)
        }
    }

    private fun observeActiveSession() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                StudyNudgeManager.activeSessionFlow.collect { session ->
                    if (session != null) {
                        headerTitleText.text =
                            getString(
                                R.string.study_nudge_overlay_header,
                                session.deckName,
                                session.remainingCards,
                                session.targetCards,
                            )
                        progressBar.max = session.targetCards
                        progressBar.progress = session.reviewedCards.coerceAtMost(session.targetCards)
                    } else if (attachedReviewer && !isFinishing) {
                        completedCleanly = true
                        showThemedToast(this@StudyNudgeOverlayActivity, R.string.study_nudge_overlay_completed_toast, false)
                        finishWithoutAnimation()
                    }
                }
            }
        }
    }

    private fun prepareDeckAndAttachReviewer(
        requestedDeckId: DeckId,
        fromReminder: Boolean,
    ) {
        lifecycleScope.launch {
            val status =
                runCatching {
                    withCol {
                        val targetId =
                            if (requestedDeckId > 0L && decks.getLegacy(requestedDeckId) != null) {
                                decks.select(requestedDeckId)
                                requestedDeckId
                            } else {
                                decks.selected()
                            }
                        val node = sched.deckDueTree(targetId)
                        val dueCount = if (node != null) node.newCount + node.learnCount + node.reviewCount else 0
                        StudyNudgeManager.TargetDeckStatus(
                            deckId = targetId,
                            deckName = decks.name(targetId),
                            dueCount = dueCount,
                        )
                    }
                }.onFailure { e ->
                    Timber.w(e, "Failed to prepare deck for StudyNudgeOverlayActivity")
                }.getOrNull()

            if (isFinishing || isDestroyed) return@launch
            if (status == null || status.dueCount <= 0) {
                StudyNudgeManager.dismissActiveSession(this@StudyNudgeOverlayActivity, completedDueToDeckEmpty = true)
                finishWithoutAnimation()
                return@launch
            }

            if (StudyNudgeManager.activeSessionFlow.value == null && fromReminder) {
                val settings = StudyNudgeManager.getSettings(this@StudyNudgeOverlayActivity)
                StudyNudgeManager.startManualSession(
                    trigger = StudyNudgeManager.TriggerType.IDLE_REMINDER,
                    targetCards = minOf(settings.unlockCards, status.dueCount).coerceAtLeast(1),
                    deckId = status.deckId,
                    deckName = status.deckName,
                )
            }

            attachedReviewer = true
            supportFragmentManager.commit {
                replace(R.id.fragment_container, ReviewerFragment(), FRAGMENT_TAG)
            }
        }
    }

    private fun dismissAndReturn(completedDueToDeckEmpty: Boolean) {
        completedCleanly = true
        StudyNudgeManager.dismissActiveSession(this, completedDueToDeckEmpty = completedDueToDeckEmpty)
        finishWithoutAnimation()
    }

    private fun finishWithoutAnimation() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val FRAGMENT_TAG = "study_nudge_reviewer"
        private const val BACKDROP_COLOR = 0x99000000.toInt()
        private const val EXTRA_DECK_ID = "com.ichi2.anki.kiosk.EXTRA_NUDGE_DECK_ID"
        private const val EXTRA_FROM_REMINDER = "com.ichi2.anki.kiosk.EXTRA_NUDGE_FROM_REMINDER"

        fun createIntent(
            context: Context,
            deckId: DeckId,
            fromReminder: Boolean = false,
        ): Intent =
            Intent(context, StudyNudgeOverlayActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION,
                )
                putExtra(EXTRA_DECK_ID, deckId)
                putExtra(EXTRA_FROM_REMINDER, fromReminder)
            }

        fun launch(
            context: Context,
            deckId: DeckId,
            fromReminder: Boolean = false,
        ) {
            runCatching {
                context.startActivity(createIntent(context, deckId, fromReminder))
            }.onFailure { e ->
                Timber.e(e, "Failed to launch StudyNudgeOverlayActivity")
                StudyNudgeManager.setOverlayVisible(false)
            }
        }
    }
}
