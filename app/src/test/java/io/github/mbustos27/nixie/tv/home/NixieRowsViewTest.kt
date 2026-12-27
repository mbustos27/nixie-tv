// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.2 (rows): which part of Home's rows shows. A row the focus goes to comes wholly into the place (title and all),
 * moving as little as it takes; the rows never move past their last row's foot, and go back to the top on [toTop].
 */
class NixieRowsViewTest {

    /** Four rows of 400 px under each other, the place as tall as the first two (800 px). */
    private fun view() = NixieRowsView().apply {
        laidOut(intArrayOf(0, 400, 800, 1_200), intArrayOf(400, 800, 1_200, 1_600), viewport = 800)
    }

    @Test
    fun `the first two rows need no move`() {
        val view = view()
        view.focusRow(0)
        view.focusRow(1)
        assertEquals(0, view.offset)
    }

    @Test
    fun `a row below comes up just far enough to show wholly, a row at a time`() {
        val view = view()
        view.focusRow(2)
        assertEquals("the third row's foot at the place's foot", 400, view.offset)
        view.focusRow(3)
        assertEquals(800, view.offset)
    }

    @Test
    fun `going up, a row above comes down to the place's top`() {
        val view = view()
        view.focusRow(3)
        view.focusRow(2)
        assertEquals("the third row shows already: no move", 800, view.offset)
        view.focusRow(1)
        assertEquals(400, view.offset)
        view.focusRow(0)
        assertEquals(0, view.offset)
    }

    @Test
    fun `a jump to the last row, and back to the top`() {
        val view = view()
        view.focusRow(3)
        assertEquals(800, view.offset)
        view.toTop()
        assertEquals(0, view.offset)
    }

    @Test
    fun `a row taller than the place shows from its top, and never past the rows' foot`() {
        val view = NixieRowsView().apply {
            laidOut(intArrayOf(0, 300, 600), intArrayOf(300, 600, 1_600), viewport = 900)
        }
        view.focusRow(2)
        assertEquals("its top at the place's top (its foot below)", 600, view.offset)
        val short = NixieRowsView().apply { laidOut(intArrayOf(0, 300, 600), intArrayOf(300, 600, 1_000), 900) }
        short.focusRow(2)
        assertEquals(100, short.offset)
    }

    @Test
    fun `a row the layout does not know moves nothing`() {
        val view = view()
        view.focusRow(7)
        view.focusRow(-1)
        assertEquals(0, view.offset)
        val unlaid = NixieRowsView()
        unlaid.focusRow(2)
        assertEquals(0, unlaid.offset)
    }

    @Test
    fun `rows that come in above the focused one keep it in the place`() {
        val view = NixieRowsView().apply { laidOut(intArrayOf(0, 400, 800), intArrayOf(400, 800, 1_200), 800) }
        view.focusRow(2)
        assertEquals(400, view.offset)

        view.moved(2, 4)
        view.laidOut(intArrayOf(0, 400, 800, 1_200, 1_600), intArrayOf(400, 800, 1_200, 1_600, 2_000), 800)
        assertEquals(1_200, view.offset)
        assertTrue("no slide", view.follows)

        // The focus gone to the top bar: rows that come move nothing.
        view.toTop()
        view.laidOut(intArrayOf(0, 400, 800), intArrayOf(400, 800, 1_200), 800)
        assertEquals(0, view.offset)
    }
}
