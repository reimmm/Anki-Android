// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.stealth

/**
 * Strips audio/video replay buttons, `<audio>`, `<video>`, and raw `[sound:...]` / `[anki:play:...]`
 * markers from card HTML exclusively for the lock-screen Always-On Display (AOD) study screen.
 *
 * Underlying AV tags in `CardMediaPlayer` remain intact so audio still plays when earphones are connected.
 */
object AodCardFormatter {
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

    fun stripAudioAndMediaMarkup(html: String): String =
        html
            .replace(REPLAY_CLASS_ANCHOR_REGEX, "")
            .replace(PLAY_HREF_ANCHOR_REGEX, "")
            .replace(AUDIO_TAG_REGEX, "")
            .replace(VIDEO_TAG_REGEX, "")
            .replace(SOUND_BRACKET_REGEX, "")
            .replace(ANKI_PLAY_BRACKET_REGEX, "")
}
