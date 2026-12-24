// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.UserManager
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsCompat.Type.displayCutout
import androidx.core.view.WindowInsetsCompat.Type.systemBars
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.DispatchKeyEventListener
import com.ichi2.anki.R
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.common.storage.StorageDecision
import com.ichi2.anki.snackbar.BaseSnackbarBuilderProvider
import com.ichi2.anki.snackbar.SnackbarBuilder
import com.ichi2.anki.ui.windows.reviewer.ReviewerFragment
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-black OLED Always-On Display (AOD) style study screen displayed directly over the
 * Android lock screen without unlocking the device or exposing DeckPicker / other apps.
 *
 * Hosts [ReviewerFragment] in AOD mode with all hardware Bluetooth controller bindings (8BitDo)
 * and built-in phone Volume +/- mappings intact, subtle monochrome Moon/Planet/Sun footer controls,
 * and periodic ±4dp pixel shifting to reduce OLED burn-in.
 */
class LockScreenAodStudyActivity :
    AnkiActivity(),
    BaseSnackbarBuilderProvider,
    ReviewerFragment.AodStudyHost {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var screenOffReceiverRegistered = false
    private var hasResumedOnce = false
    private var isAutoAdvanceActive = false
    private var currentBatteryPercent = -1
    private var currentDueCount = 0
    private var burnInStep = 0

    private var rootContentView: View? = null
    private lateinit var shiftContainer: LinearLayout
    private lateinit var metaTextView: TextView
    private lateinit var fragmentContainer: FragmentContainerView
    private lateinit var statusTextView: TextView

    override val baseSnackbarBuilder: SnackbarBuilder
        get() = (supportFragmentManager.findFragmentByTag(FRAGMENT_TAG) as? BaseSnackbarBuilderProvider)?.baseSnackbarBuilder ?: {}

    private val screenOffReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent?,
            ) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF && hasResumedOnce && !isFinishing) {
                    Timber.i("ACTION_SCREEN_OFF in LockScreenAodStudyActivity -> finishing cleanly")
                    finishWithoutAnimation()
                }
            }
        }

    private val idleReleaseRunnable =
        Runnable {
            if (!isAutoAdvanceActive && !isFinishing && !isDestroyed) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

    private val burnInShiftRunnable =
        object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                burnInStep = (burnInStep + 1) % BURN_IN_PATTERN.size
                val (dx, dy) = computeBurnInShiftPx(burnInStep, resources.displayMetrics.density)
                shiftContainer.translationX = dx
                shiftContainer.translationY = dy
                updateBatteryAndMeta()
                mainHandler.postDelayed(this, BURN_IN_SHIFT_INTERVAL_MS)
            }
        }

    override fun applyActivityTheme(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_AnkiDroid_LockScreenAod)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        noteUserActivity()
        val fragment = supportFragmentManager.findFragmentByTag(FRAGMENT_TAG)
        return if (fragment is DispatchKeyEventListener) {
            fragment.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
        } else {
            super.dispatchKeyEvent(event)
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        noteUserActivity()
        return super.dispatchTouchEvent(ev)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableShowWhenLockedAndTurnOn()
        acquireBriefWakeLock()
        registerScreenOffReceiver()

        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        applyAodBrightness()
        hideSystemBars()

        buildContentView()

        val userManager = getSystemService(USER_SERVICE) as? UserManager
        if (userManager?.isUserUnlocked == false ||
            CollectionHelper.storageDecision(sharedPrefs()) == StorageDecision.Undecided
        ) {
            showStatusMessage(getString(R.string.aod_lock_screen_unlock_required))
            return
        }

        if (savedInstanceState == null) {
            attachReviewerIfDueCardsExist()
        } else {
            updateBatteryAndMeta()
        }
    }

    override fun onStart() {
        super.onStart()
        visibleCount.incrementAndGet()
    }

    override fun onStop() {
        visibleCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        hasResumedOnce = true
        applyAodBrightness()
        applyAodLowRefreshRate()
        hideSystemBars()
        updateBatteryAndMeta()
        noteUserActivity()
        mainHandler.removeCallbacks(burnInShiftRunnable)
        mainHandler.postDelayed(burnInShiftRunnable, BURN_IN_SHIFT_INTERVAL_MS)
    }

    override fun onPause() {
        mainHandler.removeCallbacks(burnInShiftRunnable)
        mainHandler.removeCallbacks(idleReleaseRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(burnInShiftRunnable)
        mainHandler.removeCallbacks(idleReleaseRunnable)
        unregisterScreenOffReceiver()
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onAodCountsUpdated(
        newCount: Int,
        learnCount: Int,
        reviewCount: Int,
    ) {
        currentDueCount = (newCount + learnCount + reviewCount).coerceAtLeast(0)
        updateMetaText()
    }

    override fun onAodShowingAnswerChanged(showingAnswer: Boolean) {
        noteUserActivity()
    }

    override fun onAodAutoAdvanceChanged(enabled: Boolean) {
        isAutoAdvanceActive = enabled
        updateMetaText()
        if (enabled) {
            mainHandler.removeCallbacks(idleReleaseRunnable)
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            noteUserActivity()
        }
    }

    override fun onAodOverlayModeChanged(mode: StealthStudyManager.StealthScreenMode) {
        if (mode == StealthStudyManager.StealthScreenMode.NONE) {
            applyAodBrightness()
            applyAodLowRefreshRate()
            hideSystemBars()
            noteUserActivity()
        }
    }

    private fun buildContentView() {
        val density = resources.displayMetrics.density

        fun dp(value: Int): Int = (value * density).toInt()

        val root =
            FrameLayout(this).apply {
                setBackgroundColor(Color.BLACK)
                layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            }

        shiftContainer =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.BLACK)
                layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            }

        // Compact AOD header row (clock + date + battery + due count + subtle close button).
        val headerRow =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20), dp(12), dp(8), dp(8))
                isFocusable = false
                isFocusableInTouchMode = false
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }

        val clockCol =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                isFocusable = false
                isFocusableInTouchMode = false
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            }

        val timeClock =
            TextClock(this).apply {
                format12Hour = "hh:mm"
                format24Hour = "HH:mm"
                setTextColor(0xFF8C8C8C.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                isFocusable = false
                isFocusableInTouchMode = false
            }

        val subLine =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = false
                isFocusableInTouchMode = false
                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
            }

        val datePattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMdEEE")
        val dateClock =
            TextClock(this).apply {
                format12Hour = datePattern
                format24Hour = datePattern
                setTextColor(0xFF5C5C5C.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                isFocusable = false
                isFocusableInTouchMode = false
            }

        metaTextView =
            TextView(this).apply {
                setTextColor(0xFF5C5C5C.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(8), 0, 0, 0)
                isFocusable = false
                isFocusableInTouchMode = false
            }

        subLine.addView(dateClock)
        subLine.addView(metaTextView)
        clockCol.addView(timeClock)
        clockCol.addView(subLine)

        val closeButton =
            TextView(this).apply {
                text = "×"
                setTextColor(0xFF4A4A4A.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                gravity = Gravity.CENTER
                contentDescription = getString(R.string.aod_lock_screen_close_desc)
                isClickable = true
                isFocusable = false
                isFocusableInTouchMode = false
                setOnClickListener {
                    finishWithoutAnimation()
                }
            }

        headerRow.addView(clockCol)
        headerRow.addView(closeButton, LinearLayout.LayoutParams(dp(48), dp(48)))

        val centerFrame =
            FrameLayout(this).apply {
                setBackgroundColor(Color.BLACK)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            }

        fragmentContainer =
            FragmentContainerView(this).apply {
                id = R.id.fragment_container
                setBackgroundColor(Color.BLACK)
                layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
            }

        statusTextView =
            TextView(this).apply {
                setTextColor(0xFF6E6E6E.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                gravity = Gravity.CENTER
                setPadding(dp(32), dp(24), dp(32), dp(24))
                visibility = View.GONE
                isFocusable = false
                isFocusableInTouchMode = false
                layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER)
            }

        centerFrame.addView(fragmentContainer)
        centerFrame.addView(statusTextView)

        val celestialFooter =
            StealthOverlayView
                .createCelestialRow(
                    context = this,
                    onMoonClicked = {
                        currentReviewerFragment()?.triggerAodClockAnswer(isGood = false)
                    },
                    onSunClicked = {
                        currentReviewerFragment()?.triggerAodClockAnswer(isGood = true)
                    },
                    onPlanetClicked = {
                        currentReviewerFragment()?.triggerAodBossKeyToggle()
                    },
                ).apply {
                    layoutParams =
                        LinearLayout
                            .LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
                            .apply {
                                gravity = Gravity.CENTER_HORIZONTAL
                                topMargin = dp(4)
                                bottomMargin = dp(16)
                            }
                }

        shiftContainer.addView(headerRow)
        shiftContainer.addView(centerFrame)
        shiftContainer.addView(celestialFooter)
        root.addView(shiftContainer)
        rootContentView = root
        setContentView(root)
        applyAodLowRefreshRate()

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(systemBars() or displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun attachReviewerIfDueCardsExist() {
        lifecycleScope.launch {
            val dueCount =
                runCatching {
                    withCol { sched.counts().count() }
                }.onFailure { e ->
                    Timber.w(e, "Failed to read due card count for LockScreenAodStudyActivity")
                }.getOrDefault(0)

            if (isFinishing || isDestroyed) return@launch
            currentDueCount = dueCount.coerceAtLeast(0)
            updateBatteryAndMeta()

            if (dueCount <= 0) {
                showStatusMessage(getString(R.string.aod_lock_screen_no_due_cards))
                return@launch
            }

            statusTextView.visibility = View.GONE
            fragmentContainer.visibility = View.VISIBLE
            supportFragmentManager.commit {
                replace(R.id.fragment_container, ReviewerFragment.newAodLockScreenInstance(), FRAGMENT_TAG)
            }
        }
    }

    private fun showStatusMessage(message: String) {
        fragmentContainer.visibility = View.GONE
        statusTextView.text = message
        statusTextView.visibility = View.VISIBLE
    }

    private fun currentReviewerFragment(): ReviewerFragment? = supportFragmentManager.findFragmentByTag(FRAGMENT_TAG) as? ReviewerFragment

    private fun updateBatteryAndMeta() {
        val batteryManager = getSystemService(BATTERY_SERVICE) as? BatteryManager
        currentBatteryPercent = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        updateMetaText()
    }

    private fun updateMetaText() {
        val battery = if (currentBatteryPercent in 0..100) currentBatteryPercent else 0
        val resId =
            if (isAutoAdvanceActive) {
                R.string.aod_lock_screen_battery_due_aa
            } else {
                R.string.aod_lock_screen_battery_due
            }
        metaTextView.text =
            if (currentBatteryPercent in 0..100) {
                getString(resId, battery, currentDueCount)
            } else if (isAutoAdvanceActive) {
                "· $currentDueCount · AA"
            } else {
                "· $currentDueCount"
            }
    }

    private fun noteUserActivity() {
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        mainHandler.removeCallbacks(idleReleaseRunnable)
        if (!isAutoAdvanceActive) {
            mainHandler.postDelayed(idleReleaseRunnable, IDLE_KEEP_SCREEN_ON_MS)
        }
    }

    private fun applyAodBrightness() {
        val settings = StealthStudyManager.getSettings(this)
        val attrs = window.attributes
        attrs.screenBrightness = brightnessFractionFromPercent(settings.lockScreenAodBrightnessPercent)
        window.attributes = attrs
    }

    private fun applyAodLowRefreshRate() {
        runCatching {
            val activeDisplay =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    display
                } else {
                    @Suppress("DEPRECATION")
                    windowManager.defaultDisplay
                }
            val currentMode = activeDisplay?.mode
            val supportedModes = activeDisplay?.supportedModes
            if (currentMode != null && supportedModes != null) {
                val targetModeId =
                    selectLowestRefreshRateModeId(
                        currentMode =
                            DisplayModeCandidate(
                                modeId = currentMode.modeId,
                                physicalWidth = currentMode.physicalWidth,
                                physicalHeight = currentMode.physicalHeight,
                                refreshRate = currentMode.refreshRate,
                            ),
                        supportedModes =
                            supportedModes.map { mode ->
                                DisplayModeCandidate(
                                    modeId = mode.modeId,
                                    physicalWidth = mode.physicalWidth,
                                    physicalHeight = mode.physicalHeight,
                                    refreshRate = mode.refreshRate,
                                )
                            },
                    )
                val attrs = window.attributes
                if (attrs.preferredDisplayModeId != targetModeId) {
                    attrs.preferredDisplayModeId = targetModeId
                    window.attributes = attrs
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                window.setFrameRateBoostOnTouchEnabled(false)
                window.setFrameRatePowerSavingsBalanced(true)
                window.decorView.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_LOW)
                rootContentView?.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_LOW)
            }
        }.onFailure { e ->
            Timber.w(e, "Failed to apply low refresh rate for lock-screen AOD study")
        }
    }

    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun enableShowWhenLockedAndTurnOn() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
    }

    private fun acquireBriefWakeLock() {
        runCatching {
            val pm = getSystemService(POWER_SERVICE) as? PowerManager ?: return

            @Suppress("DEPRECATION")
            val wl =
                pm.newWakeLock(
                    PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "$packageName:lock_screen_aod",
                )
            wl.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLock = wl
        }.onFailure { e ->
            Timber.w(e, "Failed to acquire brief wake lock for lock-screen AOD study")
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let {
                if (it.isHeld) it.release()
            }
        }
        wakeLock = null
    }

    private fun registerScreenOffReceiver() {
        if (screenOffReceiverRegistered) return
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenOffReceiver,
                IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            screenOffReceiverRegistered = true
        }.onFailure { e ->
            Timber.w(e, "Failed to register ACTION_SCREEN_OFF receiver in LockScreenAodStudyActivity")
        }
    }

    private fun unregisterScreenOffReceiver() {
        if (!screenOffReceiverRegistered) return
        runCatching {
            unregisterReceiver(screenOffReceiver)
        }
        screenOffReceiverRegistered = false
    }

    private fun finishWithoutAnimation() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    @VisibleForTesting
    internal data class DisplayModeCandidate(
        val modeId: Int,
        val physicalWidth: Int,
        val physicalHeight: Int,
        val refreshRate: Float,
    )

    companion object {
        private const val FRAGMENT_TAG = "lock_screen_aod_reviewer"
        private const val WAKE_LOCK_TIMEOUT_MS = 3_000L
        private const val IDLE_KEEP_SCREEN_ON_MS = 120_000L
        private const val BURN_IN_SHIFT_INTERVAL_MS = 60_000L

        private val BURN_IN_PATTERN =
            arrayOf(
                0f to 0f,
                2f to -2f,
                4f to 0f,
                2f to 2f,
                0f to 4f,
                -2f to 2f,
                -4f to 0f,
                -2f to -2f,
                0f to -4f,
            )

        private val visibleCount = AtomicInteger(0)

        fun isVisible(): Boolean = visibleCount.get() > 0

        fun createLaunchIntent(context: Context): Intent =
            Intent(context, LockScreenAodStudyActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION,
                )
            }

        fun launch(context: Context) {
            runCatching {
                context.startActivity(createLaunchIntent(context))
            }.onFailure { e ->
                Timber.e(e, "Failed to launch LockScreenAodStudyActivity")
            }
        }

        @VisibleForTesting
        internal fun brightnessFractionFromPercent(percent: Int): Float =
            percent.coerceIn(
                StealthStudyManager.MIN_AOD_BRIGHTNESS_PERCENT,
                StealthStudyManager.MAX_AOD_BRIGHTNESS_PERCENT,
            ) / 100f

        @VisibleForTesting
        internal fun computeBurnInShiftPx(
            step: Int,
            density: Float,
        ): Pair<Float, Float> {
            val normalizedIndex = Math.floorMod(step, BURN_IN_PATTERN.size)
            val (dxDp, dyDp) = BURN_IN_PATTERN[normalizedIndex]
            return (dxDp * density) to (dyDp * density)
        }

        @VisibleForTesting
        internal fun selectLowestRefreshRateModeId(
            currentMode: DisplayModeCandidate,
            supportedModes: List<DisplayModeCandidate>,
        ): Int =
            supportedModes
                .filter { mode ->
                    mode.physicalWidth == currentMode.physicalWidth &&
                        mode.physicalHeight == currentMode.physicalHeight &&
                        mode.refreshRate > 0f
                }.minByOrNull { it.refreshRate }
                ?.modeId
                ?: currentMode.modeId
    }
}
