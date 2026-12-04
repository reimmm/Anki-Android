// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.kiosk

import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ichi2.anki.RobolectricTest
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
class KioskControllerUnlockManagerTest : RobolectricTest() {
    @Before
    fun setUpControllerUnlock() {
        KioskControllerUnlockManager.clearBinding(targetContext)
        KioskControllerUnlockManager.resetForegroundCountForTesting()
    }

    @After
    fun tearDownControllerUnlock() {
        KioskControllerUnlockManager.clearBinding(targetContext)
        KioskControllerUnlockManager.resetForegroundCountForTesting()
    }

    @Test
    fun `binding persists across reads and clears cleanly`() {
        assertNull(KioskControllerUnlockManager.getBinding(targetContext))
        val binding =
            KioskControllerUnlockManager.ControllerUnlockBinding(
                keyCode = KeyEvent.KEYCODE_BUTTON_X,
                vendorId = 0x2DC8,
                productId = 0x9018,
                deviceName = "8BitDo Zero 2 gamepad",
                deviceDescriptor = "abc123",
            )
        KioskControllerUnlockManager.saveBinding(targetContext, binding)
        val loaded = KioskControllerUnlockManager.getBinding(targetContext)
        assertNotNull(loaded)
        assertEquals(binding, loaded)
        val expectedKeyLabel = KeyEvent.keyCodeToString(KeyEvent.KEYCODE_BUTTON_X).removePrefix("KEYCODE_")
        assertEquals("8BitDo Zero 2 gamepad / $expectedKeyLabel", loaded.formatDisplayLabel())

        KioskControllerUnlockManager.clearBinding(targetContext)
        assertNull(KioskControllerUnlockManager.getBinding(targetContext))
    }

    @Test
    fun `matchesDevice requires exact registered controller and key and rejects virtual devices`() {
        val binding =
            KioskControllerUnlockManager.ControllerUnlockBinding(
                keyCode = KeyEvent.KEYCODE_BUTTON_X,
                vendorId = 0x2DC8,
                productId = 0x9018,
                deviceName = "8BitDo Zero 2 gamepad",
                deviceDescriptor = "desc-1",
            )

        assertTrue(
            KioskControllerUnlockManager.matchesDevice(
                binding = binding,
                keyCode = KeyEvent.KEYCODE_BUTTON_X,
                vendorId = 0x2DC8,
                productId = 0x9018,
                deviceName = "8BitDo Zero 2 gamepad",
                deviceDescriptor = "desc-new-after-reconnect",
                isVirtual = false,
            ),
        )
        // Wrong key on same controller
        assertFalse(
            KioskControllerUnlockManager.matchesDevice(
                binding = binding,
                keyCode = KeyEvent.KEYCODE_BUTTON_A,
                vendorId = 0x2DC8,
                productId = 0x9018,
                deviceName = "8BitDo Zero 2 gamepad",
                deviceDescriptor = "desc-1",
                isVirtual = false,
            ),
        )
        // Same key on a different controller
        assertFalse(
            KioskControllerUnlockManager.matchesDevice(
                binding = binding,
                keyCode = KeyEvent.KEYCODE_BUTTON_X,
                vendorId = 0x054C,
                productId = 0x0CE6,
                deviceName = "DualSense Wireless Controller",
                deviceDescriptor = "desc-2",
                isVirtual = false,
            ),
        )
        // Virtual device rejected
        assertFalse(
            KioskControllerUnlockManager.matchesDevice(
                binding = binding,
                keyCode = KeyEvent.KEYCODE_BUTTON_X,
                vendorId = 0x2DC8,
                productId = 0x9018,
                deviceName = "8BitDo Zero 2 gamepad",
                deviceDescriptor = "desc-1",
                isVirtual = true,
            ),
        )
    }

    @Test
    fun `matchesDevice falls back to device name when vendor and product IDs are zero`() {
        val binding =
            KioskControllerUnlockManager.ControllerUnlockBinding(
                keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                vendorId = 0,
                productId = 0,
                deviceName = "Generic BT Remote",
                deviceDescriptor = "",
            )
        assertTrue(
            KioskControllerUnlockManager.matchesDevice(
                binding = binding,
                keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                vendorId = 0,
                productId = 0,
                deviceName = "Generic BT Remote",
                deviceDescriptor = "",
                isVirtual = false,
            ),
        )
        assertFalse(
            KioskControllerUnlockManager.matchesDevice(
                binding = binding,
                keyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                vendorId = 0,
                productId = 0,
                deviceName = "Other BT Remote",
                deviceDescriptor = "",
                isVirtual = false,
            ),
        )
    }

    @Test
    fun `foreground counter never drops below zero`() {
        assertFalse(KioskControllerUnlockManager.isAnkiInForeground())
        KioskControllerUnlockManager.onAnkiActivityPaused()
        assertFalse(KioskControllerUnlockManager.isAnkiInForeground())
        KioskControllerUnlockManager.onAnkiActivityResumed()
        assertTrue(KioskControllerUnlockManager.isAnkiInForeground())
        KioskControllerUnlockManager.onAnkiActivityResumed()
        KioskControllerUnlockManager.onAnkiActivityPaused()
        assertTrue(KioskControllerUnlockManager.isAnkiInForeground())
        KioskControllerUnlockManager.onAnkiActivityPaused()
        assertFalse(KioskControllerUnlockManager.isAnkiInForeground())
    }
}
