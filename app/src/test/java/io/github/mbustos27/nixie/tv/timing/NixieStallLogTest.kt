// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.timing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * TV 1.4 (speed): the stall log's sums: each screen's frames over 33, 50 and 200 ms and its worst, the screen named by
 * its route's kind only, and a slow frame's line.
 */
class NixieStallLogTest {

    @Test
    fun `the summary counts each frame in every band it passes, and keeps the worst`() {
        val tally = FrameTally()
        listOf(16L, 33, 34, 50, 51, 120, 200, 201, 640, 17).forEach(tally::add)

        assertEquals(10, tally.frames)
        assertEquals(7, tally.over33) // 34, 50, 51, 120, 200, 201, 640 (33 itself is not over)
        assertEquals(5, tally.over50) // 51, 120, 200, 201, 640
        assertEquals(2, tally.over200) // 201, 640
        assertEquals(640L, tally.worstMs)
        assertEquals(
            "Frames on Home: 10 in 12 s, 7 over 33 ms, 5 over 50 ms, 2 over 200 ms, worst 640 ms",
            tally.summary("Home", 12_400),
        )
    }

    @Test
    fun `a screen that drew nothing logs nothing, and slow frames past the line limit are counted`() {
        val tally = FrameTally()
        assertNull(tally.summary("Library", 5_000))

        tally.add(150)
        tally.skipped()
        tally.skipped()
        assertEquals(
            "Frames on Library: 1 in 0 s, 1 over 33 ms, 1 over 50 ms, 0 over 200 ms, worst 150 ms, " +
                "2 slow frames not listed",
            tally.summary("Library", 900),
        )
    }

    @Test
    fun `a screen is named by its route's kind, never its arguments`() {
        assertEquals(
            "Library",
            NixieStallLog.screenName(
                "io.github.glacier_jellyfin.androidtv.navigation.LibraryRoute/{kind}?libraryId={libraryId}" +
                    "&title={title}",
            ),
        )
        assertEquals("Home", NixieStallLog.screenName("io.github.glacier_jellyfin.androidtv.navigation.HomeRoute"))
        assertEquals("Search", NixieStallLog.screenName("io.github.x.SearchRoute?query=lighthouse"))
        assertEquals(
            "NixieLibraries",
            NixieStallLog.screenName("io.github.mbustos27.nixie.tv.library.NixieLibrariesRoute"),
        )
        assertEquals("Unknown", NixieStallLog.screenName(null))
        assertEquals("Unknown", NixieStallLog.screenName("  "))
    }

    @Test
    fun `a slow frame's line says where its time went`() {
        assertEquals(
            "Slow frame on Detail: 240 ms (waiting 120, layout 80, draw 30)",
            NixieStallLog.slowLine("Detail", 240, listOf("waiting" to 120L, "layout" to 80L, "draw" to 30L)),
        )
    }
}
