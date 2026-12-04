// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KioskSelfUpdaterTest {
    @Test
    fun `isNewerRelease compares aa suffix numbers accurately`() {
        assertTrue(KioskSelfUpdater.isNewerRelease("2.25.3-aa.8", "v2.25.3-aa.9"))
        assertTrue(KioskSelfUpdater.isNewerRelease("2.25.3-aa.9", "v2.25.3-aa.10"))
        assertTrue(KioskSelfUpdater.isNewerRelease("2.25.3", "v2.25.3-aa.8"))
        assertFalse(KioskSelfUpdater.isNewerRelease("2.25.3-aa.8", "v2.25.3-aa.8"))
        assertFalse(KioskSelfUpdater.isNewerRelease("2.25.3-aa.8", "v2.25.3-aa.7"))
        assertTrue(KioskSelfUpdater.isNewerRelease("2.25.3-aa.8", "v2.26.0-aa.1"))
    }

    @Test
    fun `parseReleaseJson falls back to apk-download branch URL when no apk asset attached`() {
        val json =
            """
            {
              "tag_name": "v2.25.3-aa.9",
              "name": "AnkiDroid AA v2.25.3-aa.9",
              "assets": []
            }
            """.trimIndent()
        val info = KioskSelfUpdater.parseReleaseJson(json)
        assertEquals("v2.25.3-aa.9", info.tagName)
        assertEquals("2.25.3-aa.9", info.versionName)
        assertEquals(KioskSelfUpdater.GITHUB_APK_DOWNLOAD_URL, info.apkUrl)
    }

    @Test
    fun `parseReleaseJson prefers attached apk asset URL when present`() {
        val json =
            """
            {
              "tag_name": "v2.25.3-aa.9",
              "name": "AnkiDroid AA v2.25.3-aa.9",
              "assets": [
                {
                  "name": "AnkiDroid-AA-arm64-v8a.apk",
                  "browser_download_url": "https://github.com/reimmm/Anki-Android/releases/download/v2.25.3-aa.9/AnkiDroid-AA-arm64-v8a.apk"
                }
              ]
            }
            """.trimIndent()
        val info = KioskSelfUpdater.parseReleaseJson(json)
        assertEquals(
            "https://github.com/reimmm/Anki-Android/releases/download/v2.25.3-aa.9/AnkiDroid-AA-arm64-v8a.apk",
            info.apkUrl,
        )
    }
}
