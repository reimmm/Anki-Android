// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.previewer

import android.content.Context
import android.view.ViewGroup.MarginLayoutParams
import androidx.appcompat.widget.ThemeUtils
import androidx.core.view.updateLayoutParams
import com.google.android.material.card.MaterialCardView
import com.google.android.material.shape.ShapeAppearanceModel
import com.ichi2.anki.LanguageUtils
import com.ichi2.anki.common.android.appContext
import com.ichi2.anki.libanki.CardOrdinal
import com.ichi2.anki.settings.Prefs
import com.ichi2.anki.settings.enums.FrameStyle
import com.ichi2.themes.Themes
import com.ichi2.utils.toRGBHex
import org.intellij.lang.annotations.Language

/**
 * Not exactly equal to anki's stdHtml. Some differences:
 * * `ankidroid.css` and `ankidroid-cardviewer.js` are added
 *
 * Aimed to be used only for reviewing/previewing cards
 *
 * @param extraJsAssets paths of additional Javascript assets
 * in the `android_assets` folder to be included
 */
@Language("HTML")
fun stdHtml(
    context: Context = appContext,
    extraJsAssets: List<String> = emptyList(),
    nightMode: Boolean = false,
    aodMode: Boolean = false,
): String {
    val languageDirectionality = if (LanguageUtils.appLanguageIsRTL()) "rtl" else "ltr"
    val effectiveNightMode = nightMode || aodMode
    val baseTheme = if (effectiveNightMode) "dark" else "light"
    val docClasses =
        buildList {
            if (effectiveNightMode) add("night-mode")
            if (aodMode) add("aod-lock-screen")
        }.joinToString(" ")
    val rootAttr = if (aodMode) """ id="ankidroid-aod-root"""" else ""
    val rootNightMode = if (effectiveNightMode) "[class*=night-mode]" else ""

    val canvasColor = if (aodMode) "#000000" else ThemeUtils.getThemeAttrColor(context, android.R.attr.colorBackground).toRGBHex()
    val fgColor = if (aodMode) "#A8A8A8" else ThemeUtils.getThemeAttrColor(context, android.R.attr.textColor).toRGBHex()
    val colors = ":root$rootNightMode { --canvas: $canvasColor; --fg: $fgColor; }"
    // Preserve the system font size while scaling text and em-based layout together.
    val fontScale = context.resources.configuration.fontScale
    val fontScaleCss = if (fontScale != 1f) "html { zoom: $fontScale }" else ""
    val aodCss =
        if (aodMode) {
            """
            html#ankidroid-aod-root.aod-lock-screen,
            html#ankidroid-aod-root.aod-lock-screen body,
            html#ankidroid-aod-root.aod-lock-screen #qa,
            html#ankidroid-aod-root.aod-lock-screen .card {
                background: #000000 !important;
                background-color: #000000 !important;
                color: #A8A8A8 !important;
            }
            html#ankidroid-aod-root.aod-lock-screen body {
                min-height: 100vh !important;
                margin: 0 !important;
                display: flex !important;
                flex-direction: column !important;
            }
            html#ankidroid-aod-root.aod-lock-screen #qa,
            html#ankidroid-aod-root.aod-lock-screen #qa * {
                background-color: transparent !important;
                color: #A8A8A8 !important;
                border-color: #262626 !important;
                box-shadow: none !important;
                text-shadow: none !important;
            }
            html#ankidroid-aod-root.aod-lock-screen #qa {
                margin: auto 0 !important;
                width: 100% !important;
                box-sizing: border-box !important;
                text-align: center !important;
                padding: 16px 20px !important;
                font-weight: 300 !important;
                line-height: 1.55 !important;
                letter-spacing: 0.02em !important;
            }
            html#ankidroid-aod-root.aod-lock-screen #qa .cloze {
                color: #D8D8D8 !important;
                font-weight: 600 !important;
            }
            html#ankidroid-aod-root.aod-lock-screen #qa a,
            html#ankidroid-aod-root.aod-lock-screen #qa button {
                color: #BDBDBD !important;
                background: #101010 !important;
            }
            html#ankidroid-aod-root.aod-lock-screen #qa a.replay-button,
            html#ankidroid-aod-root.aod-lock-screen #qa a.soundLink,
            html#ankidroid-aod-root.aod-lock-screen #qa a[href^="playsound:"],
            html#ankidroid-aod-root.aod-lock-screen #qa a[href^="play:"],
            html#ankidroid-aod-root.aod-lock-screen #qa .replay-button,
            html#ankidroid-aod-root.aod-lock-screen #qa .soundLink,
            html#ankidroid-aod-root.aod-lock-screen #qa audio,
            html#ankidroid-aod-root.aod-lock-screen #qa video,
            html#ankidroid-aod-root.aod-lock-screen #qa hr#answer {
                display: none !important;
            }
            html#ankidroid-aod-root.aod-lock-screen #qa .aod-empty-side {
                color: #3D3D3D !important;
                letter-spacing: 0.35em !important;
                font-size: 20px !important;
            }
            html#ankidroid-aod-root.aod-lock-screen #qa img,
            html#ankidroid-aod-root.aod-lock-screen #qa svg,
            html#ankidroid-aod-root.aod-lock-screen #qa canvas {
                filter: grayscale(100%) brightness(0.52) contrast(1.05) !important;
                opacity: 0.88 !important;
            }
            html#ankidroid-aod-root.aod-lock-screen #qa hr {
                border-color: #262626 !important;
                background-color: #262626 !important;
            }
            """.trimIndent()
        } else {
            ""
        }

    val jsAssets: List<String> =
        listOf(
            "backend/js/jquery.min.js",
            "backend/js/mathjax.js",
            "backend/js/vendor/mathjax/tex-chtml-full.js",
            "backend/js/reviewer.js",
            "scripts/ankidroid-cardviewer.js",
        ) + extraJsAssets
    val jsTxt =
        jsAssets.joinToString("\n") {
            """<script src="file:///android_asset/$it"></script>"""
        }

    return """
        <!DOCTYPE html>
        <html$rootAttr class="$docClasses" dir="$languageDirectionality" data-bs-theme="$baseTheme">
        <head>
            <title>AnkiDroid</title>
                <link rel="stylesheet" type="text/css" href="file:///android_asset/backend/css/root-vars.css">
                <link rel="stylesheet" type="text/css" href="file:///android_asset/backend/css/reviewer.css">
                <link rel="stylesheet" type="text/css" href="file:///android_asset/ankidroid.css">
            <style>
                .night-mode button { --canvas: #606060; --fg: #eee; }
                $colors
                $fontScaleCss
                $aodCss
            </style>
        </head>
        <body class="${bodyClass()}">
            <div id="qa" dir="auto"></div>
            $jsTxt
        </body>
        </html>
        """.trimIndent()
}

/**
 * "mathjax-rendered" is a legacy class kept only to support old note types.
 *
 * @return body classes used when showing a card
 */
fun bodyClassForCardOrd(
    cardOrd: CardOrdinal,
    nightMode: Boolean = Themes.isNightTheme,
): String = "card card${cardOrd + 1} ${bodyClass(nightMode)} mathjax-rendered"

private fun bodyClass(nightMode: Boolean = Themes.isNightTheme): String = if (nightMode) "nightMode night_mode" else ""

fun MaterialCardView.setFrameStyle() {
    if (Prefs.frameStyle == FrameStyle.BOX && Prefs.isNewStudyScreenEnabled) {
        updateLayoutParams<MarginLayoutParams> {
            leftMargin = 0
            rightMargin = 0
        }
        cardElevation = 0F
        shapeAppearanceModel = ShapeAppearanceModel() // Remove corners
        strokeWidth = 0
    }
}
