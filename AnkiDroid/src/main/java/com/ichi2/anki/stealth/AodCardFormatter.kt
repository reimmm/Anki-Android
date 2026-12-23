// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

import androidx.annotation.VisibleForTesting
import com.ichi2.anki.stealth.StealthStudyManager.AodCardDisplayMode

/**
 * Formats card HTML exclusively for the lock-screen Always-On Display (AOD) study screen:
 * - Strips audio/video replay buttons, `<audio>`, `<video>`, and raw `[sound:...]` / `[anki:play:...]` markers
 *   (underlying AV tags in `CardMediaPlayer` remain intact for earphones playback).
 * - Renders only a single clean side (`SINGLE_SIDE` = Front on question / Back on answer,
 *   `FRONT_ONLY`, or `BACK_ONLY`).
 */
object AodCardFormatter {
    const val EMPTY_SIDE_PLACEHOLDER = """<div class="aod-empty-side">• • •</div>"""

    private val REPLAY_CLASS_ANCHOR_REGEX =
        Regex(
            """<a\b[^>]*\bclass\s*=\s*(?:"[^"]*\b(?:replay-button|soundLink)\b[^"]*"|'[^']*\b(?:replay-button|soundLink)\b[^']*'|[^\s>]*\b(?:replay-button|soundLink)\b[^\s>]*)[^>]*>[\s\S]*?</a>""",
            setOf(RegexOption.IGNORE_CASE),
        )
    private val PLAY_HREF_ANCHOR_REGEX =
        Regex(
            """<a\b[^>]*\bhref\s*=\s*["']?(?:playsound|play):[^"'\s>]*["']?[^>]*>[\s\S]*?</a>""",
            setOf(RegexOption.IGNORE_CASE),
        )
    private val AUDIO_TAG_REGEX =
        Regex("""<audio\b[^>]*>[\s\S]*?</audio>|<audio\b[^>]*/?>""", setOf(RegexOption.IGNORE_CASE))
    private val VIDEO_TAG_REGEX =
        Regex("""<video\b[^>]*>[\s\S]*?</video>|<video\b[^>]*/?>""", setOf(RegexOption.IGNORE_CASE))
    private val SOUND_BRACKET_REGEX = Regex("""\[sound:[^\]]*]""", RegexOption.IGNORE_CASE)
    private val ANKI_PLAY_BRACKET_REGEX = Regex("""\[anki:play:[^\]]*]""", RegexOption.IGNORE_CASE)

    private val HR_ANSWER_REGEX =
        Regex("""<hr\b[^>]*\bid\s*=\s*["']?answer["']?[^>]*>""", RegexOption.IGNORE_CASE)
    private val STYLE_BLOCK_REGEX =
        Regex("""<style\b[^>]*>[\s\S]*?</style>""", RegexOption.IGNORE_CASE)
    private val SCRIPT_BLOCK_REGEX =
        Regex("""<script\b[^>]*>[\s\S]*?</script>""", RegexOption.IGNORE_CASE)
    private val COMMENT_REGEX = Regex("""<!--[\s\S]*?-->""")
    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
    private val LEADING_BR_REGEX = Regex("""^(?:\s|<br\s*/?>)+""", RegexOption.IGNORE_CASE)
    private val VISUAL_MEDIA_REGEX =
        Regex("""<(?:img|svg|canvas|mjx-)\b""", RegexOption.IGNORE_CASE)

    fun stripAudioAndMediaMarkup(html: String): String =
        html
            .replace(REPLAY_CLASS_ANCHOR_REGEX, "")
            .replace(PLAY_HREF_ANCHOR_REGEX, "")
            .replace(AUDIO_TAG_REGEX, "")
            .replace(VIDEO_TAG_REGEX, "")
            .replace(SOUND_BRACKET_REGEX, "")
            .replace(ANKI_PLAY_BRACKET_REGEX, "")

    fun extractBackOnly(
        answerHtml: String,
        questionHtml: String? = null,
    ): String {
        val hrMatch = HR_ANSWER_REGEX.find(answerHtml)
        if (hrMatch != null) {
            val beforeHr = answerHtml.substring(0, hrMatch.range.first)
            val afterHr = answerHtml.substring(hrMatch.range.last + 1)
            val prefixStyles = STYLE_BLOCK_REGEX.findAll(beforeHr).joinToString("\n") { it.value }
            if (hasVisibleContent(afterHr)) {
                return listOf(prefixStyles, afterHr.trim())
                    .filter { it.isNotEmpty() }
                    .joinToString("\n")
                    .trim()
            }
            // Fallback for Cloze or templates with an empty back extra after <hr id=answer>.
            return answerHtml.replaceFirst(hrMatch.value, "").trim()
        }

        if (questionHtml != null) {
            val answerStyles = STYLE_BLOCK_REGEX.findAll(answerHtml).joinToString("\n") { it.value }
            val answerBody = answerHtml.replace(STYLE_BLOCK_REGEX, "").trim()
            val questionBody = questionHtml.replace(STYLE_BLOCK_REGEX, "").trim()
            if (questionBody.isNotEmpty() && answerBody.startsWith(questionBody)) {
                val remainder = answerBody.removePrefix(questionBody).replaceFirst(LEADING_BR_REGEX, "").trim()
                if (hasVisibleContent(remainder)) {
                    return listOf(answerStyles, remainder)
                        .filter { it.isNotEmpty() }
                        .joinToString("\n")
                        .trim()
                }
            }
        }

        return answerHtml.trim()
    }

    fun formatQuestionForAod(
        questionHtml: String,
        mode: AodCardDisplayMode,
    ): String {
        val cleanedQ = stripAudioAndMediaMarkup(questionHtml).trim()
        return when (mode) {
            AodCardDisplayMode.SINGLE_SIDE,
            AodCardDisplayMode.FRONT_ONLY,
            -> if (hasVisibleContent(cleanedQ)) cleanedQ else EMPTY_SIDE_PLACEHOLDER
            AodCardDisplayMode.BACK_ONLY -> EMPTY_SIDE_PLACEHOLDER
        }
    }

    fun formatAnswerForAod(
        answerHtml: String,
        questionHtml: String,
        mode: AodCardDisplayMode,
    ): String {
        val cleanedQ = stripAudioAndMediaMarkup(questionHtml).trim()
        val cleanedA = stripAudioAndMediaMarkup(answerHtml).trim()
        return when (mode) {
            AodCardDisplayMode.SINGLE_SIDE,
            AodCardDisplayMode.BACK_ONLY,
            -> {
                val backOnly = extractBackOnly(cleanedA, cleanedQ)
                if (hasVisibleContent(backOnly)) backOnly else EMPTY_SIDE_PLACEHOLDER
            }
            AodCardDisplayMode.FRONT_ONLY ->
                if (hasVisibleContent(cleanedQ)) cleanedQ else EMPTY_SIDE_PLACEHOLDER
        }
    }

    @VisibleForTesting
    internal fun hasVisibleContent(html: String): Boolean {
        if (VISUAL_MEDIA_REGEX.containsMatchIn(html)) return true
        val plain =
            html
                .replace(STYLE_BLOCK_REGEX, "")
                .replace(SCRIPT_BLOCK_REGEX, "")
                .replace(COMMENT_REGEX, "")
                .replace(HTML_TAG_REGEX, "")
                .replace("&nbsp;", " ")
                .replace("&#160;", " ")
                .trim()
        return plain.isNotEmpty()
    }
}
