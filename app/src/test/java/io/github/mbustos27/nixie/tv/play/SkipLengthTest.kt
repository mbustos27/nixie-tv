// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import org.junit.Assert.assertEquals
import org.junit.Test

class SkipLengthTest {

    @Test
    fun `a skip says its length in minutes and seconds`() {
        assertEquals("0:45", skipLength(45_000))
        assertEquals("1:05", skipLength(65_000))
        assertEquals("10:00", skipLength(600_000))
    }

    @Test
    fun `a part of a second counts as the next second, and never zero`() {
        assertEquals("0:46", skipLength(45_001))
        assertEquals("0:01", skipLength(0))
        assertEquals("0:01", skipLength(400))
    }
}
