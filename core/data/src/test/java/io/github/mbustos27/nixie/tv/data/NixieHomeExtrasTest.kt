// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data

import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeContent
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.2 (rows): Nixie's holiday windows on the TV's own date, Home's extras landing over what it showed (a failed part
 * keeps its row), the saved page keeping them (a holiday's row not past its window), and a Jellyfin Home never asking.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NixieHomeExtrasTest {

    private val folder = Files.createTempDirectory("nixie-extras").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
        folder.deleteRecursively()
    }

    private fun day(
        month: Int,
        date: Int,
        year: Int = 2026,
    ) = LocalDate.of(year, month, date)

    private fun item(title: String) = MediaItem(
        id = UUID.nameUUIDFromBytes(title.toByteArray()),
        kind = ItemKind.Movie,
        title = title,
        sortName = null,
        year = 2026,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = 90,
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
        posterUrl = "http://home.invalid/p",
        thumbUrl = null,
        backdropUrl = null,
    )

    private fun content(extras: NixieHomeExtras = NixieHomeExtras()) = HomeContent(
        libraries = emptyList(),
        continueWatching = listOf(item("Begun")),
        latest = emptyList(),
        nixieExtras = extras,
    )

    @Test
    fun `the holidays open on Nixie's own dates`() {
        // Halloween: October.
        assertFalse(NixieHoliday.Halloween.open(day(9, 30)))
        assertTrue(NixieHoliday.Halloween.open(day(10, 1)))
        assertTrue(NixieHoliday.Halloween.open(day(10, 31)))
        assertFalse(NixieHoliday.Halloween.open(day(11, 1)))
        // Thanksgiving: 1 November to Thanksgiving Day, the fourth Thursday.
        assertEquals(day(11, 26), NixieHoliday.thanksgivingDay(2026))
        assertEquals(day(11, 27, 2025), NixieHoliday.thanksgivingDay(2025))
        assertEquals(day(11, 25, 2027), NixieHoliday.thanksgivingDay(2027))
        assertFalse(NixieHoliday.Thanksgiving.open(day(10, 31)))
        assertTrue(NixieHoliday.Thanksgiving.open(day(11, 1)))
        assertTrue(NixieHoliday.Thanksgiving.open(day(11, 26)))
        assertFalse(NixieHoliday.Thanksgiving.open(day(11, 27)))
        // Christmas: 20 November to the end of December.
        assertFalse(NixieHoliday.Christmas.open(day(11, 19)))
        assertTrue(NixieHoliday.Christmas.open(day(11, 20)))
        assertTrue(NixieHoliday.Christmas.open(day(12, 31)))
        assertFalse(NixieHoliday.Christmas.open(day(1, 1, 2027)))
        // Beside each other, Thanksgiving first; none the rest of the year.
        assertEquals(listOf(NixieHoliday.Thanksgiving, NixieHoliday.Christmas), NixieHoliday.inSeason(day(11, 24)))
        assertEquals(listOf(NixieHoliday.Christmas), NixieHoliday.inSeason(day(12, 8)))
        assertEquals(emptyList<NixieHoliday>(), NixieHoliday.inSeason(day(6, 1)))
        assertNull("Nixie has no New Year row", NixieHoliday.ofKey("new_year"))
    }

    @Test
    fun `row ids name each row, and a seasonal id its holiday`() {
        assertEquals("seasonal-christmas", NixieRowIds.seasonal(NixieHoliday.Christmas))
        assertEquals(NixieHoliday.Christmas, NixieRowIds.holidayOf("seasonal-christmas"))
        assertNull(NixieRowIds.holidayOf(NixieRowIds.WATCHLIST))
        assertNull(NixieRowIds.holidayOf(NixieRowIds.CONTINUE))
        assertNull(NixieRowIds.holidayOf("seasonal-new_year"))
    }

    @Test
    fun `the extras land over what Home showed, and a failed part keeps its row`() {
        val christmas = NixieSeasonalRow(NixieHoliday.Christmas, listOf(item("Snow")), listOf("s1"), more = true)
        val shown = content(
            NixieHomeExtras(
                watchlist = listOf(item("Old pick")),
                seasonal = listOf(christmas),
                more = setOf(NixieRowIds.CONTINUE, NixieRowIds.WATCHLIST, NixieRowIds.seasonal(NixieHoliday.Christmas)),
            ),
        )

        // The watchlist answered (all of it shown), the seasonal rows failed: they stay as shown, with See all.
        val watchlistOnly = shown.withExtras(
            NixieExtrasAnswer(NixieWatchlistRow(listOf(item("New pick")), more = false), null),
        )
        assertEquals(listOf("New pick"), watchlistOnly.nixieExtras.watchlist.map { it.title })
        assertEquals(listOf(christmas), watchlistOnly.nixieExtras.seasonal)
        assertEquals(
            setOf(NixieRowIds.CONTINUE, NixieRowIds.seasonal(NixieHoliday.Christmas)),
            watchlistOnly.nixieExtras.more,
        )

        // The seasonal rows answered, the watchlist failed: the watchlist stays, the seasonal See all follows the answer.
        val thanksgiving = NixieSeasonalRow(NixieHoliday.Thanksgiving, listOf(item("Pie")), listOf("s2"), more = true)
        val seasonalOnly = shown.withExtras(NixieExtrasAnswer(null, listOf(thanksgiving)))
        assertEquals(listOf("Old pick"), seasonalOnly.nixieExtras.watchlist.map { it.title })
        assertEquals(listOf(thanksgiving), seasonalOnly.nixieExtras.seasonal)
        assertEquals(
            setOf(NixieRowIds.CONTINUE, NixieRowIds.WATCHLIST, NixieRowIds.seasonal(NixieHoliday.Thanksgiving)),
            seasonalOnly.nixieExtras.more,
        )

        // Both answered empty: no rows, no See all past Continue watching's.
        val none = shown.withExtras(NixieExtrasAnswer(NixieWatchlistRow(emptyList(), more = false), emptyList()))
        assertEquals(NixieHomeExtras(more = setOf(NixieRowIds.CONTINUE)), none.nixieExtras)
        assertEquals("the two rows untouched", shown.continueWatching, none.continueWatching)
    }

    @Test
    fun `a For you answer replaces the rows and their See all, and no other row's`() {
        fun row(name: String, more: Boolean) = NixieForYouRow(name, name, listOf(item(name)), more)
        val shown = content(NixieHomeExtras(more = setOf(NixieRowIds.WATCHLIST)))
            .withExtras(NixieExtrasAnswer(null, null, listOf(row("a", true), row("b", false), row("c", true))))
        assertEquals(
            setOf(NixieRowIds.WATCHLIST, NixieRowIds.forYou("a"), NixieRowIds.forYou("c")),
            shown.nixieExtras.more,
        )
        assertEquals("a failed read keeps them", shown, shown.withExtras(NixieExtrasAnswer(null, null, null)))

        // Fewer rows now: the ones gone take their See all with them.
        val fewer = shown.withExtras(NixieExtrasAnswer(null, null, listOf(row("b", false))))
        assertEquals(listOf("b"), fewer.nixieExtras.forYou.map { it.key })
        assertEquals(setOf(NixieRowIds.WATCHLIST), fewer.nixieExtras.more)
    }

    @Test
    fun `See all comes and goes with its row's answer only`() {
        val shown = content()
        val more = shown.nixieMore(NixieRowIds.UP_NEXT, true)
        assertEquals(setOf(NixieRowIds.UP_NEXT), more.nixieExtras.more)
        assertTrue("no change, the same page", more === more.nixieMore(NixieRowIds.UP_NEXT, true))
        assertEquals(emptySet<String>(), more.nixieMore(NixieRowIds.UP_NEXT, false).nixieExtras.more)
    }

    private val server = StoredServer("s1", "Home", "http://home.invalid", "12.4.0", lastUsedAt = 0)
    private val anna = StoredUser("s1", "a1", "anna", null, "token-a", lastUsedAt = 0)

    private fun saved(today: LocalDate) = SavedHome(
        folder,
        MutableStateFlow(AccountState(servers = listOf(server), users = listOf(anna))),
        scope,
    ) { today }

    @Test
    fun `the saved Home keeps the watchlist and seasonal rows, a holiday's row only in its window`() {
        val extras = NixieHomeExtras(
            watchlist = listOf(item("Saved pick")),
            seasonal = listOf(
                NixieSeasonalRow(NixieHoliday.Christmas, listOf(item("Snow")), listOf("s1", "s9"), more = true),
            ),
            forYou = listOf(
                NixieForYouRow("k1", "Because you enjoy Drama", listOf(item("Quiet"), item("Loud")), more = true),
                NixieForYouRow("k2", "Because you enjoy Crime", listOf(item("Dark"))),
            ),
            more = setOf(
                NixieRowIds.CONTINUE,
                NixieRowIds.WATCHLIST,
                NixieRowIds.forYou("Because you enjoy Drama"),
                NixieRowIds.seasonal(NixieHoliday.Christmas),
            ),
        )
        saved(day(12, 8)).write(SavedHome.key(anna), SavedHomePage(content(extras), liveTv = false))

        // A new process in the window: all of it back.
        val page = saved(day(12, 9)).read(SavedHome.key(anna))!!
        assertEquals(extras, page.content.nixieExtras)
        assertEquals(listOf("Begun"), page.content.continueWatching.map { it.title })

        // A new process after New Year's Day: Christmas's row and its See all stay out, the rest is back.
        val later = saved(day(1, 2, 2027)).read(SavedHome.key(anna))!!
        assertEquals(listOf("Saved pick"), later.content.nixieExtras.watchlist.map { it.title })
        assertEquals(emptyList<NixieSeasonalRow>(), later.content.nixieExtras.seasonal)
        assertEquals(extras.forYou, later.content.nixieExtras.forYou)
        assertEquals(
            setOf(NixieRowIds.CONTINUE, NixieRowIds.WATCHLIST, NixieRowIds.forYou("Because you enjoy Drama")),
            later.content.nixieExtras.more,
        )
    }

    /** A Jellyfin server's Home (not on Silo), counting what it is asked. */
    private class JellyfinParts : HomeParts {
        val calls = mutableListOf<String>()

        override suspend fun views(): HomeViews {
            calls += "views"
            return HomeViews(emptyList(), liveTv = false)
        }

        override suspend fun resume(): List<BaseItemDto> {
            calls += "resume"
            return listOf(
                BaseItemDto(id = UUID.nameUUIDFromBytes("r".toByteArray()), type = BaseItemKind.MOVIE, name = "R"),
            )
        }

        override suspend fun nextUp(): List<BaseItemDto> {
            calls += "next up"
            return emptyList()
        }

        override suspend fun items(dtos: List<BaseItemDto>) = dtos.map { titled(it.name!!) }

        override suspend fun nixieExtras(now: LocalDateTime): NixieExtrasAnswer? {
            calls += "extras"
            return NixieExtrasAnswer(NixieWatchlistRow(emptyList(), more = true), emptyList())
        }

        override suspend fun nixieForYou(now: LocalDateTime): List<NixieForYouRow>? {
            calls += "for you"
            return emptyList()
        }

        private fun titled(title: String) = MediaItem(
            id = UUID.nameUUIDFromBytes(title.toByteArray()),
            kind = ItemKind.Movie,
            title = title,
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
    }

    @Test
    fun `a Jellyfin Home never asks for the watchlist or seasonal rows, and has no See all`() = runTest {
        val parts = JellyfinParts()
        val seen = mutableListOf<HomeProgress>()
        val job = launch {
            HomeStart.rows(parts, null, NixieHomeSettings(), LocalDateTime.of(2026, 12, 8, 20, 0), clock = { 0L })
                .collect { seen += it }
        }
        runCurrent()
        assertEquals(listOf("next up", "resume", "views"), parts.calls.sorted())
        assertEquals(NixieHomeExtras(), seen.last().content.nixieExtras)
        job.cancel()
    }
}
