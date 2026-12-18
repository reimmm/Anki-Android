// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import androidx.annotation.VisibleForTesting
import com.ichi2.anki.R
import java.util.Locale
import kotlin.math.abs

/**
 * Full-screen stealth overlay rendered above the study content while leaving hardware Volume
 * buttons and registered Bluetooth controller events active:
 * - [StealthStudyManager.StealthScreenMode.BLACKOUT_MANUAL] /
 *   [StealthStudyManager.StealthScreenMode.BLACKOUT_FACE_DOWN]: Pure OLED black screen with
 *   pocket-touch rejection (4 quick taps exit manual blackout).
 * - [StealthStudyManager.StealthScreenMode.BOSS_KEY]: Functional AOD-style digital clock or
 *   interactive dark calculator (4 quick taps on clock or long-press on Clear/Equals exits).
 */
@SuppressLint("ViewConstructor")
class StealthOverlayView(
    context: Context,
    private val onExitRequested: () -> Unit,
) : FrameLayout(context) {
    private var currentMode: StealthStudyManager.StealthScreenMode = StealthStudyManager.StealthScreenMode.NONE
    private var currentBossKeyStyle: StealthStudyManager.BossKeyStyle = StealthStudyManager.BossKeyStyle.CLOCK
    private var multiTapCount = 0
    private var firstMultiTapMs = 0L

    init {
        isClickable = true
        isFocusable = false
        visibility = GONE
        elevation = OVERLAY_ELEVATION
        translationZ = OVERLAY_ELEVATION
        setBackgroundColor(Color.BLACK)
        setOnTouchListener { v, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                v.performClick()
                if (currentMode == StealthStudyManager.StealthScreenMode.BLACKOUT_MANUAL) {
                    registerExitTap()
                }
            }
            true
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    fun showMode(
        mode: StealthStudyManager.StealthScreenMode,
        bossKeyStyle: StealthStudyManager.BossKeyStyle,
    ) {
        if (mode == StealthStudyManager.StealthScreenMode.NONE) {
            hide()
            return
        }
        val unchanged =
            mode == currentMode && (mode != StealthStudyManager.StealthScreenMode.BOSS_KEY || bossKeyStyle == currentBossKeyStyle)
        currentMode = mode
        currentBossKeyStyle = bossKeyStyle
        resetTapCounter()

        if (!unchanged || childCount == 0) {
            removeAllViews()
            when (mode) {
                StealthStudyManager.StealthScreenMode.BLACKOUT_MANUAL,
                StealthStudyManager.StealthScreenMode.BLACKOUT_FACE_DOWN,
                -> {
                    setBackgroundColor(Color.BLACK)
                }
                StealthStudyManager.StealthScreenMode.BOSS_KEY -> {
                    when (bossKeyStyle) {
                        StealthStudyManager.BossKeyStyle.CLOCK -> buildClockView()
                        StealthStudyManager.BossKeyStyle.CALCULATOR -> buildCalculatorView()
                    }
                }
                StealthStudyManager.StealthScreenMode.NONE -> Unit
            }
        }
        visibility = VISIBLE
        bringToFront()
    }

    fun hide() {
        currentMode = StealthStudyManager.StealthScreenMode.NONE
        resetTapCounter()
        removeAllViews()
        visibility = GONE
    }

    private fun resetTapCounter() {
        multiTapCount = 0
        firstMultiTapMs = 0L
    }

    private fun registerExitTap() {
        val now = SystemClock.elapsedRealtime()
        if (firstMultiTapMs == 0L || now - firstMultiTapMs > EXIT_TAP_WINDOW_MS) {
            firstMultiTapMs = now
            multiTapCount = 1
        } else {
            multiTapCount++
        }
        if (multiTapCount >= REQUIRED_EXIT_TAPS) {
            resetTapCounter()
            onExitRequested()
        }
    }

    private fun buildClockView() {
        setBackgroundColor(Color.BLACK)
        val container =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }

        val timeClock =
            TextClock(context).apply {
                format12Hour = "hh:mm"
                format24Hour = "HH:mm"
                setTextColor(0xFFC2C2C2.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 66f)
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                gravity = Gravity.CENTER
                setOnClickListener { registerExitTap() }
            }

        val datePattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "MMMdEEE")
        val dateClock =
            TextClock(context).apply {
                format12Hour = datePattern
                format24Hour = datePattern
                setTextColor(0xFF888888.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(16))
                setOnLongClickListener {
                    onExitRequested()
                    true
                }
            }

        container.addView(timeClock)
        container.addView(dateClock)

        val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val capacity = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        if (capacity in 0..100) {
            val batteryText =
                TextView(context).apply {
                    text = context.getString(R.string.stealth_boss_clock_battery, capacity)
                    setTextColor(0xFF6E6E6E.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    gravity = Gravity.CENTER
                }
            container.addView(batteryText)
        }

        addView(container)
    }

    private fun buildCalculatorView() {
        val bg = 0xFF111214.toInt()
        setBackgroundColor(bg)

        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(36), dp(16), dp(24))
                layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }

        var currentInput = "0"
        var pendingOperand: Double? = null
        var pendingOperator: Char? = null
        var replaceInputOnNextDigit = true

        val expressionView =
            TextView(context).apply {
                text = ""
                setTextColor(0xFF8A8F99.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                gravity = Gravity.END or Gravity.BOTTOM
                setPadding(dp(12), dp(8), dp(12), dp(4))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            }

        val displayView =
            TextView(context).apply {
                text = "0"
                setTextColor(0xFFEAECEF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 52f)
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                gravity = Gravity.END or Gravity.BOTTOM
                maxLines = 1
                setPadding(dp(12), dp(4), dp(12), dp(20))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }

        fun updateDisplay() {
            displayView.text = currentInput
            val opLabel = pendingOperator?.let { " $it" }.orEmpty()
            expressionView.text =
                pendingOperand?.let { formatNumber(it) + opLabel }.orEmpty()
        }

        fun onDigit(d: String) {
            if (replaceInputOnNextDigit) {
                currentInput = if (d == ".") "0." else d
                replaceInputOnNextDigit = false
            } else if (d == ".") {
                if (!currentInput.contains(".")) {
                    currentInput += "."
                }
            } else {
                currentInput = if (currentInput == "0") d else currentInput + d
            }
            updateDisplay()
        }

        fun onOperator(op: Char) {
            val value = currentInput.toDoubleOrNull() ?: 0.0
            val existing = pendingOperand
            val activeOp = pendingOperator
            if (existing != null && activeOp != null && !replaceInputOnNextDigit) {
                val evaluated = evaluateCalculatorExpression(existing, activeOp, value)
                if (evaluated == null) {
                    currentInput = "Error"
                    pendingOperand = null
                    pendingOperator = null
                    replaceInputOnNextDigit = true
                    updateDisplay()
                    return
                }
                pendingOperand = evaluated
                currentInput = formatNumber(evaluated)
            } else {
                pendingOperand = value
            }
            pendingOperator = op
            replaceInputOnNextDigit = true
            updateDisplay()
        }

        fun onEquals() {
            val lhs = pendingOperand ?: return
            val op = pendingOperator ?: return
            val rhs = currentInput.toDoubleOrNull() ?: return
            val result = evaluateCalculatorExpression(lhs, op, rhs)
            currentInput = if (result == null) "Error" else formatNumber(result)
            pendingOperand = null
            pendingOperator = null
            replaceInputOnNextDigit = true
            updateDisplay()
        }

        val grid =
            GridLayout(context).apply {
                columnCount = 4
                rowCount = 5
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }

        val keys =
            listOf(
                "C",
                "⌫",
                "±",
                "÷",
                "7",
                "8",
                "9",
                "×",
                "4",
                "5",
                "6",
                "−",
                "1",
                "2",
                "3",
                "+",
                "0",
                ".",
                "=",
            )

        keys.forEach { key ->
            val colSpan = if (key == "0") 2 else 1
            val isAction = key in setOf("÷", "×", "−", "+", "=")
            val isSecondary = key in setOf("C", "⌫", "±")
            val btnBg =
                when {
                    key == "=" -> 0xFF2B59C3.toInt()
                    isAction -> 0xFF28303D.toInt()
                    isSecondary -> 0xFF24262B.toInt()
                    else -> 0xFF1A1C20.toInt()
                }
            val btn =
                Button(context).apply {
                    text = key
                    setTextColor(0xFFECEFF4.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                    isAllCaps = false
                    setBackgroundColor(btnBg)
                    setOnClickListener {
                        when (key) {
                            "C" -> {
                                currentInput = "0"
                                pendingOperand = null
                                pendingOperator = null
                                replaceInputOnNextDigit = true
                                updateDisplay()
                            }
                            "⌫" -> {
                                if (!replaceInputOnNextDigit && currentInput.length > 1) {
                                    currentInput = currentInput.dropLast(1)
                                } else {
                                    currentInput = "0"
                                    replaceInputOnNextDigit = true
                                }
                                updateDisplay()
                            }
                            "±" -> {
                                val v = currentInput.toDoubleOrNull()
                                if (v != null && v != 0.0) {
                                    currentInput = formatNumber(-v)
                                    updateDisplay()
                                }
                            }
                            "÷", "×", "−", "+" -> onOperator(key[0])
                            "=" -> onEquals()
                            else -> onDigit(key)
                        }
                    }
                    if (key == "C" || key == "=") {
                        setOnLongClickListener {
                            onExitRequested()
                            true
                        }
                    }
                }
            val params =
                GridLayout
                    .LayoutParams(
                        GridLayout.spec(GridLayout.UNDEFINED, 1f),
                        GridLayout.spec(GridLayout.UNDEFINED, colSpan, colSpan.toFloat()),
                    ).apply {
                        width = 0
                        height = dp(64)
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    }
            grid.addView(btn, params)
        }

        root.addView(expressionView)
        root.addView(displayView)
        root.addView(grid)
        addView(root)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUIRED_EXIT_TAPS = 4
        private const val EXIT_TAP_WINDOW_MS = 1_500L
        private const val OVERLAY_ELEVATION = 1000f

        @VisibleForTesting
        internal fun evaluateCalculatorExpression(
            lhs: Double,
            op: Char,
            rhs: Double,
        ): Double? {
            val result =
                when (op) {
                    '+' -> lhs + rhs
                    '-', '−' -> lhs - rhs
                    '*', '×' -> lhs * rhs
                    '/', '÷' -> if (abs(rhs) < 1e-12) return null else lhs / rhs
                    else -> return null
                }
            return if (result.isFinite()) result else null
        }

        internal fun formatNumber(value: Double): String {
            if (!value.isFinite()) return "Error"
            val rounded = value.toLong()
            return if (abs(value - rounded.toDouble()) < 1e-9 && abs(value) < 1e15) {
                rounded.toString()
            } else {
                String.format(Locale.ROOT, "%.8f", value).trimEnd('0').trimEnd('.')
            }
        }
    }
}
