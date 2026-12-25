// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import androidx.compose.ui.unit.dp
import io.github.glacier_jellyfin.androidtv.detail.nixieChipWidths
import io.github.mbustos27.nixie.tv.designsystem.nixieCounterWidth
import io.github.mbustos27.nixie.tv.designsystem.nixieTubeWidth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.5, from a walk on a TV: nothing is drawn too small to read or with nothing in it. A page's track chips are drawn
 * with room for their words or not at all (two stood as empty boxes after the quality chip); an episode's number is
 * one tube however many digits it has ("21" read as "2 1"); and the episode trail is as large as the season chips.
 */
class ReadableFromTheCouchTest {

    private fun widths(
        natural: List<Int>,
        room: Int,
        version: Boolean = false,
    ) = nixieChipWidths(natural, hasVersion = version, versionMax = 360, maxWidth = room, gap = GAP, least = LEAST)

    @Test
    fun `chips that fit keep their widths`() {
        assertEquals(listOf(200, 180, 220), widths(listOf(200, 180, 220), room = 700))
    }

    @Test
    fun `too wide together, the wider chips share what is left, as before`() {
        // Room for the three and their gaps, 500 for the chips: the small one keeps its 100, the others get 200 each.
        assertEquals(listOf(100, 200, 200), widths(listOf(100, 400, 400), room = 500 + 2 * GAP))
    }

    @Test
    fun `no chip is drawn narrower than its words need or the least width`() {
        for (room in 0..900 step 7) {
            val natural = listOf(260, 300, 240)
            val drawn = widths(natural, room)
            assertTrue(
                "room $room: $drawn is wider than the row",
                drawn.sum() + GAP * (drawn.size - 1).coerceAtLeast(0) <= room,
            )
            drawn.forEachIndexed { i, width ->
                assertTrue("room $room: chip $i is $width wide", width >= minOf(LEAST, natural[i]))
            }
        }
    }

    @Test
    fun `with no room left no chip is drawn, where two stood empty`() {
        assertEquals(emptyList<Int>(), widths(listOf(260, 300, 240), room = 0))
        assertEquals(emptyList<Int>(), widths(listOf(260, 300), room = LEAST - 1))
    }

    @Test
    fun `the last chips give way first, the version chip stays`() {
        val drawn = widths(listOf(150, 300, 240), room = 150 + GAP + LEAST, version = true)
        assertEquals(listOf(150, LEAST), drawn)
    }

    @Test
    fun `a number of two or three digits is one tube, narrower than a tube for each digit`() {
        val height = 34.dp
        val tube = nixieTubeWidth(height)
        assertEquals(tube, nixieCounterWidth(1, height))
        for (digits in 2..3) {
            val one = nixieCounterWidth(digits, height)
            assertTrue("$digits digits: $one", one > tube && one < tube * digits.toFloat())
        }
    }

    @Test
    fun `the trail is as large as the page's season chips`() {
        assertTrue("the crumbs' words are $CRUMB_FONT sp", CRUMB_FONT >= SEASON_CHIP_FONT)
        assertTrue("the crumbs are $CRUMB_HEIGHT dp tall", CRUMB_HEIGHT >= SEASON_CHIP_HEIGHT)
        assertTrue("the separator is $SEPARATOR_FONT sp", SEPARATOR_FONT > CRUMB_FONT)
    }

    private companion object {
        const val GAP = 14
        const val LEAST = 120

        /** DetailScreen's SeasonChips. */
        const val SEASON_CHIP_FONT = 18
        const val SEASON_CHIP_HEIGHT = 50
    }
}
