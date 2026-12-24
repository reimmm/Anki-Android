// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Shared Material 3 layout builder for the `AnkiDroid AA` hub and all 6 category dialogs so
 * typography, primary-tinted headers, subtle dividers, spacing, cards, switches, inputs, and
 * buttons stay visually uniform across every screen.
 */
class AaDialogUi(
    private val context: Context,
) {
    private val density: Float = context.resources.displayMetrics.density
    private val primaryColor: Int =
        MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, Color.GRAY)
    private val outlineVariantColor: Int =
        MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutlineVariant, 0x33888888)

    fun dp(value: Int): Int = (value * density).toInt()

    fun createScrollableContainer(paddingHorizontalDp: Int = 20): Pair<ScrollView, LinearLayout> {
        val container =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(paddingHorizontalDp), dp(8), dp(paddingHorizontalDp), dp(10))
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            }
        val scrollView = ScrollView(context).apply { addView(container) }
        return scrollView to container
    }

    fun addGroupHeader(
        container: LinearLayout,
        @StringRes titleResId: Int,
        isFirst: Boolean = false,
    ): TextView =
        TextView(context).apply {
            text = context.getString(titleResId)
            textSize = 12.5f
            setTextColor(primaryColor)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(4), if (isFirst) dp(4) else dp(16), dp(4), dp(4))
            container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

    fun addSectionHeader(
        container: LinearLayout,
        @StringRes titleResId: Int,
        isFirst: Boolean = false,
    ): TextView {
        if (!isFirst) {
            val divider =
                View(context).apply {
                    setBackgroundColor(outlineVariantColor)
                    alpha = 0.5f
                }
            container.addView(
                divider,
                LinearLayout.LayoutParams(MATCH_PARENT, dp(1).coerceAtLeast(1)).apply {
                    topMargin = dp(14)
                },
            )
        }
        return TextView(context).apply {
            text = context.getString(titleResId)
            textSize = 13.5f
            setTextColor(primaryColor)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, if (isFirst) dp(6) else dp(12), 0, dp(4))
            container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    fun addDescription(
        container: LinearLayout,
        @StringRes resId: Int,
    ): TextView = addDescription(container, context.getString(resId))

    fun addDescription(
        container: LinearLayout,
        text: String,
    ): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 12.5f
            alpha = 0.78f
            setPadding(0, dp(2), 0, dp(6))
            container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

    fun addStatusRow(
        container: LinearLayout,
        bold: Boolean = false,
        selectable: Boolean = false,
    ): TextView =
        TextView(context).apply {
            textSize = if (bold) 15.5f else 14f
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(3), 0, dp(3))
            if (selectable) setTextIsSelectable(true)
            container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

    fun addFieldLabel(
        container: LinearLayout,
        @StringRes resId: Int,
    ): TextView =
        TextView(context).apply {
            text = context.getString(resId)
            textSize = 13f
            alpha = 0.85f
            setPadding(0, dp(8), 0, dp(1))
            container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

    fun addSwitch(
        container: LinearLayout,
        @StringRes resId: Int,
        checked: Boolean,
    ): MaterialSwitch =
        MaterialSwitch(context).apply {
            text = context.getString(resId)
            isChecked = checked
            setPadding(0, dp(4), 0, dp(4))
            container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

    fun addNumberInput(
        container: LinearLayout,
        initial: Int,
    ): EditText =
        EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(initial.toString())
            setSelection(text.length)
            container.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

    fun addOutlinedButton(
        container: LinearLayout,
        text: String? = null,
        onClick: (() -> Unit)? = null,
    ): MaterialButton =
        MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            if (text != null) this.text = text
            if (onClick != null) setOnClickListener { onClick() }
            container.addView(
                this,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(6)
                },
            )
        }

    fun addPrimaryButton(
        container: LinearLayout,
        text: String? = null,
        onClick: (() -> Unit)? = null,
    ): MaterialButton =
        MaterialButton(context).apply {
            if (text != null) this.text = text
            if (onClick != null) setOnClickListener { onClick() }
            container.addView(
                this,
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(6)
                },
            )
        }

    fun addHubCard(
        container: LinearLayout,
        @StringRes titleResId: Int,
        subtitle: String,
        onClick: () -> Unit,
    ): MaterialCardView {
        val card =
            MaterialCardView(context).apply {
                radius = dp(12).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1).coerceAtLeast(1)
                strokeColor = outlineVariantColor
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            }
        val row =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(14), dp(12))
            }
        val textCol =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
        textCol.addView(
            TextView(context).apply {
                text = context.getString(titleResId)
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
            },
        )
        textCol.addView(
            TextView(context).apply {
                text = subtitle
                textSize = 12.5f
                alpha = 0.76f
                setPadding(0, dp(2), 0, 0)
            },
        )
        val chevron =
            TextView(context).apply {
                text = "›"
                textSize = 20f
                alpha = 0.45f
                setPadding(dp(10), 0, 0, 0)
            }
        row.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(chevron, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        card.addView(row)
        container.addView(
            card,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(6)
            },
        )
        return card
    }
}
