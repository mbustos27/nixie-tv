// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** TV 1.4 (speed): the pictures' memory cache is sized by the device's RAM and let go when the system asks. */
class NixieImageMemoryTest {
    private val mb = 1024L * 1024L

    @Test
    fun `a 2 GB box gets a tenth of its large heap, at most 32 MB`() {
        // The onn 4K Plus: large heap 384 MB, about 1.9 GB of RAM. Coil's own fifth would be about 77 MB.
        assertEquals(32 * mb, NixieImageMemory.cacheBytes(384, 1_946 * mb, lowRam = false))
        assertEquals((256 * mb * 0.10).toLong(), NixieImageMemory.cacheBytes(256, 1_946 * mb, lowRam = false))
    }

    @Test
    fun `a low-RAM box gets less, a big one keeps Coil's fifth up to a ceiling, and none gets under a screen's worth`() {
        assertEquals(16 * mb, NixieImageMemory.cacheBytes(384, 1_000 * mb, lowRam = true))
        assertEquals((256 * mb * 0.20).toLong(), NixieImageMemory.cacheBytes(256, 4_096 * mb, lowRam = false))
        assertEquals(96 * mb, NixieImageMemory.cacheBytes(1_024, 8_192 * mb, lowRam = false))
        assertEquals((256 * mb * 0.20).toLong(), NixieImageMemory.cacheBytes(256, 0, lowRam = false)) // RAM unknown
        assertEquals(8 * mb, NixieImageMemory.cacheBytes(48, 1_946 * mb, lowRam = false))
        assertEquals(8 * mb, NixieImageMemory.cacheBytes(0, 0, lowRam = false))
    }

    @Suppress("DEPRECATION")
    @Test
    fun `hidden keeps a quarter, the background list and critical let all go, a level below moderate keeps all`() {
        val max = 32 * mb
        assertEquals(8 * mb, NixieImageMemory.trimTo(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, max))
        assertEquals(0L, NixieImageMemory.trimTo(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, max))
        assertEquals(0L, NixieImageMemory.trimTo(ComponentCallbacks2.TRIM_MEMORY_COMPLETE, max))
        assertEquals(0L, NixieImageMemory.trimTo(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, max))
        assertEquals(8 * mb, NixieImageMemory.trimTo(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, max))
        assertEquals(16 * mb, NixieImageMemory.trimTo(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, max))
        assertNull(NixieImageMemory.trimTo(0, max))
    }
}
