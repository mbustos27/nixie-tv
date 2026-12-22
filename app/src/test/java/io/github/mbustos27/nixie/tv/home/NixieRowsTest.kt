// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import io.github.glacier_jellyfin.androidtv.core.data.media.HomeContent
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.mbustos27.nixie.tv.data.NixieForYouRow
import io.github.mbustos27.nixie.tv.data.NixieHoliday
import io.github.mbustos27.nixie.tv.data.NixieHomeExtras
import io.github.mbustos27.nixie.tv.data.NixieRowIds
import io.github.mbustos27.nixie.tv.data.NixieSeasonalRow
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nixie: every row Home builds from its own lists is kept by the one keep-focus hook; TV 1.2 (rows): the watchlist's
 * and every holiday's row too, See all's card last, and a row left with no card hands the focus to another row.
 */
class NixieRowsTest {

    private fun item(n: Long) = MediaItem(
        id = UUID(4, n),
        kind = ItemKind.Episode,
        title = "e$n",
        sortName = null,
        year = null,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = null,
        genres = emptyList(),
        overview = null,
        parentTitle = null,
        seasonNumber = null,
        episodeNumber = null,
        progress = null,
        remainingMinutes = null,
        unwatchedCount = null,
        isFavorite = false,
        played = false,
        childCount = null,
        quality = null,
        posterUrl = null,
        thumbUrl = null,
        backdropUrl = null,
    )

    @Test
    fun `Continue Watching and Up next both pass their cards' keys to the keep-focus hook`() {
        val content = HomeContent(
            libraries = emptyList(),
            continueWatching = listOf(item(1), item(2)),
            upNext = listOf(item(3)),
            latest = emptyList(),
        )
        assertEquals(
            mapOf(
                NixieRow.ContinueWatching to listOf("continue-${UUID(4, 1)}", "continue-${UUID(4, 2)}"),
                NixieRow.UpNext to listOf("nixie-up-next-${UUID(4, 3)}"),
            ),
            nixieRows(content),
        )
    }

    @Test
    fun `the watchlist's and every holiday's rows are kept too, with See all's card last`() {
        val content = HomeContent(
            libraries = emptyList(),
            continueWatching = listOf(item(1)),
            upNext = emptyList(),
            latest = emptyList(),
            nixieExtras = NixieHomeExtras(
                watchlist = listOf(item(5), item(6)),
                seasonal = listOf(NixieSeasonalRow(NixieHoliday.Christmas, listOf(item(7)))),
                more = setOf(NixieRowIds.CONTINUE, NixieRowIds.WATCHLIST),
            ),
        )
        assertEquals(
            listOf("continue-${UUID(4, 1)}", "nixie-see-all-continue"),
            nixieRows(content)[NixieRow.ContinueWatching],
        )
        assertEquals(
            mapOf(
                NixieRowIds.WATCHLIST to listOf(
                    "nixie-watchlist-${UUID(4, 5)}",
                    "nixie-watchlist-${UUID(4, 6)}",
                    "nixie-see-all-watchlist",
                ),
                "seasonal-thanksgiving" to emptyList(),
                "seasonal-christmas" to listOf("nixie-seasonal-christmas-${UUID(4, 7)}"),
                "seasonal-halloween" to emptyList(),
            ),
            nixieExtraRows(content),
        )
        assertEquals("before the content, none", setOf(null), nixieExtraRows(null).values.toSet())
    }

    @Test
    fun `Silo's For you rows are kept by their words, each with its cards' keys, a gone one in its place`() {
        val content = HomeContent(
            libraries = emptyList(),
            continueWatching = listOf(item(1)),
            upNext = emptyList(),
            latest = emptyList(),
            nixieExtras = NixieHomeExtras(
                forYou = listOf(
                    NixieForYouRow("a", "Because you watched X", listOf(item(8), item(9))),
                    NixieForYouRow("b", "Slow dramas", listOf(item(10))),
                ),
            ),
        )
        val rows = nixieExtraRows(content)
        assertEquals(
            listOf("nixie-for-you-Slow dramas-${UUID(4, 10)}"),
            rows[NixieRowIds.forYou("Slow dramas")],
        )
        assertEquals(2, rows[NixieRowIds.forYou("Because you watched X")]?.size)
        val shown = rows.keys.filter(NixieRowIds::isForYou)
        val before = listOf(NixieRowIds.forYou("Gone"), shown[1], NixieRowIds.forYou("Gone too"), shown[0])
        val kept = nixieExtraRows(content, before)
        assertEquals(
            listOf(before[0], shown[0], shown[1], before[2]),
            kept.keys.filter(NixieRowIds::isForYou),
        )
        assertEquals("a gone row has no card", emptyList<String>(), kept[before[0]])
        assertEquals(
            "two rows of the same words",
            listOf("for-you-Crime", "for-you-Crime#1"),
            NixieRowIds.forYou(listOf("Crime", "Crime")),
        )
        assertTrue("Home has cards to focus", nixieHasCards(content))
    }

    @Test
    fun `a row left with no card hands the focus to the next row's first card, else the one before's`() {
        val rows = listOf(listOf("cw1"), emptyList(), listOf("w1", "w2"), null, listOf("x1"))
        assertEquals("w1", focusOnRowGone(rows, 0))
        assertEquals("x1", focusOnRowGone(rows, 2))
        assertEquals("the last row: the one before", "w1", focusOnRowGone(rows, 4))
        assertEquals(null, focusOnRowGone(listOf(emptyList(), null), 0))
    }
}
