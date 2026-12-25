// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.detail

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemDetails
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.Season
import io.github.glacier_jellyfin.androidtv.core.data.media.Trailers
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.mbustos27.nixie.tv.silo.SiloCard
import io.github.mbustos27.nixie.tv.silo.SiloIdMap
import io.github.mbustos27.nixie.tv.silo.SiloMapper
import io.github.mbustos27.nixie.tv.silo.SiloSeason
import io.github.mbustos27.nixie.tv.silo.siloAs
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The episode trail (desktop 1.7's ItemTrail): an episode's way up to its season and its show, from what the episode
 * carries. A Jellyfin episode as Glacier's mapper gives it (the show's and the season's ids from the server); a native
 * Silo episode through Silo's real mapper (the season's id made from the show's, or none). A step the episode cannot
 * point at is left out.
 */
class EpisodeTrailTest {
    private val folder: File = Files.createTempDirectory("nixie-trail").toFile()
    private val silo = SiloMapper("http://127.0.0.1:8290", SiloIdMap(folder, "srv-1"))

    private val showId = UUID(7, 0)
    private val seasonId = UUID(7, 2)
    private val episodeId = UUID(7, 25)

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    /** An episode as Glacier's mapper gives a Jellyfin one: SeriesId, SeriesName, ParentIndexNumber, IndexNumber. */
    private fun jellyfinEpisode(
        seriesId: UUID? = showId,
        season: Int? = 2,
        number: Int? = 5,
        show: String? = "Harbor Lights",
        kind: ItemKind = ItemKind.Episode,
    ) = MediaItem(
        id = episodeId, kind = kind, title = "The Lamp Room", sortName = null, year = null,
        communityRating = null, officialRating = null, runtimeMinutes = 40, genres = emptyList(), overview = null,
        parentTitle = show, seriesId = seriesId, seasonNumber = season, episodeNumber = number,
        progress = null, remainingMinutes = null, unwatchedCount = null, isFavorite = false, played = false,
        childCount = null, quality = null, posterUrl = null, thumbUrl = null, backdropUrl = null,
    )

    /** The episode's page as DetailRepository builds a Jellyfin one: the dto's SeriesId and SeasonId. */
    private fun jellyfinPage(item: MediaItem, season: UUID? = seasonId) = ItemDetails(
        item = item, cast = emptyList(), tracks = null, trailers = Trailers(localCount = 0, youTube = emptyList()),
        seriesId = item.seriesId, seasonId = season, premiereDate = null, seasonCount = null, episodeCount = null,
    )

    private fun siloCard(json: String): SiloCard = Json.parseToJsonElement(json).siloAs(SiloCard.serializer())

    private fun siloEpisode(seriesId: String? = "series-tvdb-4411", season: Int? = 2) = siloCard(
        """{"content_id":"episode-tvdb-4411-2-5","type":"episode","title":"The Lamp Room",""" +
            (seriesId?.let { """"series_id":"$it",""" } ?: "") +
            """"series_title":"Harbor Lights",""" +
            (season?.let { """"season_number":$it,""" } ?: "") +
            """"episode_number":5}""",
    )

    // ---- Jellyfin

    @Test
    fun `a Jellyfin episode's page has its show and its season, each with the page it opens`() {
        val trail = EpisodeTrail.of(jellyfinPage(jellyfinEpisode()))

        assertEquals("Harbor Lights", trail.show?.title)
        assertEquals(
            "the show, on the episode's season (the page puts the focus on that season's chip)",
            DetailRoute(
                showId.toString(),
                themeArea = showId.toString(),
                seasonId = seasonId.toString(),
                nixieSeason = 2,
            ),
            trail.show?.route,
        )
        assertEquals(2, trail.season?.number)
        assertEquals(
            "the season: the show's page on that season, landing on this episode's card",
            DetailRoute(
                showId.toString(),
                themeArea = showId.toString(),
                seasonId = seasonId.toString(),
                nixieSeason = 2,
                nixieEpisodeId = episodeId.toString(),
            ),
            trail.season?.route,
        )
        assertEquals(5, trail.episodeNumber)
    }

    @Test
    fun `an episode's card has both steps from its show's id and its season's number alone`() {
        // A card (Home, See all, a list) carries no season id on either server.
        val trail = EpisodeTrail.of(jellyfinEpisode())

        assertEquals(showId.toString(), trail.show?.route?.itemId)
        assertNull(trail.season?.route?.seasonId)
        assertEquals(2, trail.season?.route?.nixieSeason)
        assertEquals(episodeId.toString(), trail.season?.route?.nixieEpisodeId)
        assertNull("the show's entry lands on the page's own first focus", trail.show?.route?.nixieEpisodeId)
    }

    // ---- native Silo

    @Test
    fun `a native Silo episode's page has its show and its season, the season's id as Silo's seasons carry it`() {
        val page = silo.details(siloEpisode())
        val season2 = silo.season(SiloSeason(contentId = "season-tvdb-4411-2", seasonNumber = 2, title = "Season 2"))
        val show = silo.item(siloCard("""{"content_id":"series-tvdb-4411","type":"series","title":"Harbor Lights"}"""))

        val trail = EpisodeTrail.of(page)

        assertEquals("Harbor Lights", trail.show?.title)
        assertEquals("the show's own id", show.id.toString(), trail.show?.route?.itemId)
        assertEquals(
            "the id the show's season list gives season 2",
            season2.id.toString(),
            trail.season?.route?.seasonId,
        )
        assertEquals(2, trail.season?.route?.nixieSeason)
        assertEquals(page.item.id.toString(), trail.season?.route?.nixieEpisodeId)
    }

    @Test
    fun `a Silo episode whose show's id makes no season id still has its season, by its number`() {
        // Silo writes a season's id from a "series-..." id only; any other show id gives the page no season id.
        val page = silo.details(siloEpisode(seriesId = "show-local-88"))
        assertNull(page.seasonId)

        val trail = EpisodeTrail.of(page)

        assertNotNull(trail.show)
        assertNull(trail.season?.route?.seasonId)
        assertEquals(2, trail.season?.route?.nixieSeason)
        assertEquals(page.item.id.toString(), trail.season?.route?.nixieEpisodeId)
    }

    @Test
    fun `a Silo episode's card (a row's, a season list's) has both steps`() {
        val card = EpisodeTrail.of(silo.item(siloEpisode()))
        assertNotNull(card.show)
        assertEquals(2, card.season?.route?.nixieSeason)
    }

    // ---- what is missing

    @Test
    fun `without a season id and a season number there is the show only`() {
        // A show whose episodes sit in no season: Jellyfin sends neither SeasonId nor ParentIndexNumber.
        val jellyfin = EpisodeTrail.of(jellyfinPage(jellyfinEpisode(season = null), season = null))
        assertNotNull(jellyfin.show)
        assertNull(jellyfin.season)
        assertNull(jellyfin.show?.route?.seasonId)
        assertNull(jellyfin.show?.route?.nixieSeason)

        val siloTrail = EpisodeTrail.of(silo.details(siloEpisode(season = null)))
        assertNotNull(siloTrail.show)
        assertNull(siloTrail.season)
    }

    @Test
    fun `without its show's id an episode has no step at all`() {
        val jellyfin = EpisodeTrail.of(jellyfinPage(jellyfinEpisode(seriesId = null)))
        assertTrue(jellyfin.isEmpty)
        assertNull("no season either: it opens on the show's page", jellyfin.season)

        assertTrue(EpisodeTrail.of(silo.details(siloEpisode(seriesId = null))).isEmpty)
        assertTrue(EpisodeTrail.of(silo.item(siloEpisode(seriesId = null))).isEmpty)
    }

    @Test
    fun `a film, a show and a season have no trail, even one that names a show`() {
        for (kind in listOf(ItemKind.Movie, ItemKind.Series, ItemKind.Season, ItemKind.Collection)) {
            assertTrue("$kind", EpisodeTrail.of(jellyfinEpisode(kind = kind)).isEmpty)
        }
    }

    @Test
    fun `a special's season is season 0`() {
        val trail = EpisodeTrail.of(jellyfinEpisode(season = 0))
        assertEquals(0, trail.season?.number)
        assertEquals(0, trail.season?.route?.nixieSeason)
    }

    @Test
    fun `a show without a name still has its step, and an episode without a number ends the trail at its season`() {
        val trail = EpisodeTrail.of(jellyfinEpisode(show = "  ", number = null))
        assertNotNull(trail.show)
        assertNull("the line says 'Show'", trail.show?.title)
        assertNull(trail.episodeNumber)
    }

    @Test
    fun `the show opens on the season looked at, the season stays the episode's own`() {
        // A season chip picked on the episode's page lists another season's episodes.
        val other = Season(UUID(7, 4), 4, "Season 4", null)
        val trail = EpisodeTrail.of(jellyfinPage(jellyfinEpisode()), lookedAt = other)

        assertEquals(other.id.toString(), trail.show?.route?.seasonId)
        assertEquals(4, trail.show?.route?.nixieSeason)
        assertEquals(seasonId.toString(), trail.season?.route?.seasonId)
        assertEquals(2, trail.season?.number)
    }

    @Test
    fun `a long show name is cut on the crumb and kept whole for TalkBack`() {
        val name = "The Remarkably Long Chronicle of the Harbor Lights Keepers"
        val trail = EpisodeTrail.of(jellyfinEpisode(show = "  $name "))

        assertEquals("whole, trimmed", name, trail.show?.title)
        val short = EpisodeTrail.short(name)
        assertEquals(EpisodeTrail.TITLE_MAX, short.length)
        assertTrue(short.endsWith("…"))
        assertEquals("a short one stays whole", "Harbor Lights", EpisodeTrail.short("Harbor Lights"))
    }

    // ---- where the show's page lands

    @Test
    fun `the landing finds the season by its number, a single season too, and none the show does not have`() {
        val seasons = listOf(
            Season(UUID(1, 0), 0, "Specials", 0),
            Season(UUID(1, 1), 1, "", 0),
            Season(UUID(1, 2), 2, "", 3),
        )
        val single = listOf(seasons[1])
        fun landing(season: Int?) = TrailLanding.of(
            DetailRoute("x", nixieSeason = season, nixieEpisodeId = episodeId.toString()),
        )

        assertEquals(seasons[2], landing(2).seasonOf(seasons))
        assertEquals("specials", seasons[0], landing(0).seasonOf(seasons))
        assertEquals("a show with one season", single[0], landing(1).seasonOf(single))
        assertNull("a season the show does not list", landing(7).seasonOf(seasons))
        assertNull("no number on the route", landing(null).seasonOf(seasons))
        assertEquals(episodeId, landing(2).episodeId)
    }

    @Test
    fun `a route with no episode, or one that is no id, lands on nothing`() {
        assertNull(TrailLanding.of(DetailRoute("x")).episodeId)
        assertNull(TrailLanding.of(DetailRoute("x", nixieEpisodeId = "not-an-id")).episodeId)
    }
}
