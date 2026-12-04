// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.HdrFormat
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.mbustos27.nixie.tv.data.ContinueWatchingRules
import io.github.mbustos27.nixie.tv.data.NixieHomeSettings
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (S0): Silo's answers into Glacier's own models. The answers are shaped as the OpenAPI and the QA server give
 * them (signatures made up); ids are the layer's, pictures are Silo's own presigned URLs, never built.
 */
class SiloMapperTest {
    private val folder: File = Files.createTempDirectory("nixie-silo-mapper").toFile()
    private val ids = SiloIdMap(folder, "srv-1")
    private val mapper = SiloMapper("http://127.0.0.1:8290", ids)

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    private fun card(json: String): SiloCard = Json.parseToJsonElement(json).siloAs(SiloCard.serializer())

    @Test
    fun `a film card is a MediaItem with the layer's id, Silo's pictures and the profile's marks`() {
        val item = mapper.item(
            card(
                """{"content_id":"movie-tmdb-603","type":"movie","title":"The Matrix","sort_title":"matrix","year":1999,
                "genres":["Action","Science Fiction"],"content_rating":"R","rating_tmdb":8.2,"runtime":136,
                "duration_seconds":8160,"position_seconds":2040,"progress_updated_at":"2026-12-01T10:00:00.000Z",
                "overview":"<p>Neo &amp; Trinity</p>",
                "poster_url":"/api/v2/images/p/medium/abc.webp?exp=1&sig=z","backdrop_url":"https://cdn.invalid/b.webp?exp=1&sig=y",
                "overlay_summary":{"resolution":"2160p","hdr":"Dolby Vision"},
                "user_state":{"is_favorite":true,"played":false,"in_watchlist":false,"not_interested":false},
                "status":"matched","keywords":[],"cast":[],"crew":[],"subtitles":[],"versions":[],"ratings":[],"unknown_member":{"x":1}}""",
            ),
        )
        assertEquals(UUID.fromString("02c00103-db04-0000-0000-000000000000"), item.id)
        assertEquals(ItemKind.Movie, item.kind)
        assertEquals("matrix", item.sortName)
        assertEquals(136, item.runtimeMinutes)
        assertEquals(8_160_000L, item.runtimeMs)
        assertEquals(2_040_000L, item.resumePositionMs)
        assertEquals(0.25f, item.progress!!, 0.001f)
        assertEquals(102, item.remainingMinutes)
        assertTrue(item.isFavorite)
        assertFalse(item.played)
        assertEquals("Neo & Trinity", item.overview)
        assertEquals("http://127.0.0.1:8290/api/v2/images/p/medium/abc.webp?exp=1&sig=z", item.posterUrl)
        assertEquals("https://cdn.invalid/b.webp?exp=1&sig=y", item.backdropUrl)
        assertEquals(HdrFormat.DolbyVision, item.quality?.hdr)
        assertTrue(item.quality!!.uhd)
    }

    @Test
    fun `an episode card shows its own still and its show's poster, art and id`() {
        val item = mapper.item(
            card(
                """{"content_id":"episode-tvdb-73587-1-2","type":"episode","title":"Two","series_id":"series-tvdb-73587","series_title":"Show",
                "season_number":1,"episode_number":2,"poster_url":"/still.jpg?sig=1","poster_is_episode_still":true,
                "series_poster_url":"/show-poster.jpg?sig=2","series_backdrop_url":"/show-back.jpg?sig=3","item_source":"next_up"}""",
            ),
        )
        assertEquals(UUID.fromString("02c30305-f3be-0401-0200-000000000000"), item.id)
        assertEquals(UUID.fromString("02c10305-f3be-0400-0000-000000000000"), item.seriesId)
        assertEquals("Show", item.parentTitle)
        assertEquals("http://127.0.0.1:8290/show-poster.jpg?sig=2", item.posterUrl)
        assertEquals("http://127.0.0.1:8290/still.jpg?sig=1", item.thumbUrl)
        assertEquals("http://127.0.0.1:8290/show-back.jpg?sig=3", item.showThumbUrl)
        assertNull(item.progress)
    }

    @Test
    fun `a show's card counts its unwatched episodes and knows whether it still airs`() {
        val running = mapper.item(
            card(
                """{"content_id":"series-tvdb-405920","type":"series","title":"S","show_status":"Returning Series","season_count":2,"user_state":{"is_favorite":false,"played":false,"in_watchlist":false,"not_interested":false,"unplayed_count":5}}""",
            ),
        )
        assertEquals(ItemKind.Series, running.kind)
        assertTrue(running.ongoing)
        assertNull(running.endYear)
        assertEquals(5, running.unwatchedCount)
        assertEquals(2, running.childCount)
        val ended = mapper.item(
            card(
                """{"content_id":"series-tvdb-73587","type":"series","title":"E","show_status":"Ended","last_air_date":"2004-05-06"}""",
            ),
        )
        assertFalse(ended.ongoing)
        assertEquals(2004, ended.endYear)
    }

    @Test
    fun `a title's page is ItemDetails with cast, directors, versions, chapters and trailers`() {
        val details = mapper.details(
            card(
                """{"content_id":"movie-tmdb-603","type":"movie","title":"The Matrix","release_date":"1999-03-31","tagline":"Free your mind",
                "cast":[{"person_id":"154015671959792749","name":"B","character":"Trinity","order":1},{"person_id":"154015671959727213","name":"A","character":"Neo","order":0,"photo_url":"/p.jpg?sig=1"},{"name":"No id","character":"x","order":2}],
                "crew":[{"person_id":"9","name":"Lana","job":"Director"},{"person_id":"10","name":"Joel","job":"Producer"}],
                "studios":["Village Roadshow Pictures"],
                "versions":[{"file_id":"2","container":"mkv","codec_video":"hevc","codec_audio":"eac3","resolution":"2160p","hdr":true,"duration":8160,"file_size":100,"bitrate":1,"added_at":"2026-01-01T00:00:00Z","chapters":[{"index":0,"title":"Start","start_seconds":0,"end_seconds":60,"source":"file"},{"index":1,"title":"Two","start_seconds":60.5,"end_seconds":120,"source":"file"}]},
                            {"file_id":"3","container":"mp4","codec_video":"h264","codec_audio":"aac","resolution":"1080p","hdr":false,"duration":8160,"file_size":50,"bitrate":1,"edition_raw":"Director's Cut","added_at":"2026-01-01T00:00:00Z"}],
                "videos":[{"kind":"Clip","site":"YouTube","site_key":"aaaaaaaaaaa","is_official":true},{"kind":"Trailer","site":"YouTube","site_key":"vKQi3bBA1y8","name":"Official Trailer","is_official":true},{"kind":"Trailer","site":"Vimeo","site_key":"1","is_official":false}],
                "extras":[{"content_id":"x","kind":"trailer"}],"tmdb_id":"603"}""",
            ),
        )
        assertEquals(listOf("A", "B"), details.cast.map { it.name }) // in Silo's order, the one with no person left out
        assertEquals(UUID.fromString("08000000-0000-0000-0223-2c700900ac6d"), details.cast.first().id)
        assertEquals(listOf("Lana"), details.directors)
        assertEquals(LocalDate.of(1999, 3, 31), details.premiereDate)
        assertEquals("Free your mind", details.tagline)
        assertEquals(2, details.versions.size)
        assertEquals("03000000000000000000000000000002", details.versions[0].id) // the layer's media source id
        assertEquals("03000000000000000000000000000002", details.fileId)
        assertEquals("2", ids.toNative(UUID.fromString("03000000-0000-0000-0000-000000000002"), SiloIdKind.MediaSource))
        assertTrue(details.versions[0].quality!!.uhd)
        assertEquals("Director's Cut", details.versions[1].edition)
        assertEquals(listOf(0L, 60_500L), details.chapters.map { it.startMs })
        assertEquals(listOf("vKQi3bBA1y8"), details.trailers.youTube.map { it.videoId })
        assertEquals(1, details.trailers.localCount)
    }

    @Test
    fun `an episode's page names its season by the season's own id`() {
        val details = mapper.details(
            card(
                """{"content_id":"episode-tvdb-73587-2-1","type":"episode","title":"x","series_id":"series-tvdb-73587","season_number":2,"episode_number":1}""",
            ),
        )
        assertEquals(UUID.fromString("04c20305-f3be-0402-0000-000000000000"), details.seasonId)
        assertEquals(UUID.fromString("02c10305-f3be-0400-0000-000000000000"), details.seriesId)
    }

    @Test
    fun `seasons, episodes, people and libraries map with their own ids`() {
        val season = mapper.season(
            Json.parseToJsonElement(
                """{"content_id":"season-tvdb-73587-1","season_number":1,"title":"Season 1","episode_count":3,"user_data":{"played":false,"in_progress_count":0,"unplayed_count":2,"watched_count":1}}""",
            ).siloAs(SiloSeason.serializer()),
        )
        assertEquals(UUID.fromString("04c20305-f3be-0401-0000-000000000000"), season.id)
        assertEquals(2, season.unwatchedCount)
        assertFalse(season.played)

        val episode = mapper.episode(
            Json.parseToJsonElement(
                """{"content_id":"episode-tvdb-73587-1-3","season_number":1,"episode_number":3,"title":"Three","runtime":30,"still_url":"/s.jpg?exp=2&sig=a","user_data":{"played":true,"in_progress_count":0,"unplayed_count":0,"watched_count":1,"position_seconds":0}}""",
            ).siloAs(SiloEpisode.serializer()),
            seriesId = "series-tvdb-73587",
            seriesTitle = "Show",
        )
        assertEquals(UUID.fromString("02c30305-f3be-0401-0300-000000000000"), episode.id)
        assertTrue(episode.played)
        assertEquals("http://127.0.0.1:8290/s.jpg?exp=2&sig=a", episode.thumbUrl)

        val person = mapper.person(
            Json.parseToJsonElement(
                """{"id":"154015671959727213","name":"A","bio":"b","birth_date":"1964-09-02","tmdb_id":"6384"}""",
            ).siloAs(SiloPerson.serializer()),
        )
        assertEquals(UUID.fromString("08000000-0000-0000-0223-2c700900ac6d"), person.id)
        assertEquals(LocalDate.of(1964, 9, 2), person.born)
        assertEquals(6384, person.tmdbId)

        val libraries = Json.parseToJsonElement(
            """[{"id":"1","name":"Movies","type":"movies","sort_order":0,"box_sets_enabled":false},{"id":"2","name":"Shows","type":"series","sort_order":1,"box_sets_enabled":false},{"id":"9","name":"Books","type":"books","sort_order":2,"box_sets_enabled":false}]""",
        )
            .siloAs(ListSerializer(SiloLibrary.serializer())).mapNotNull(mapper::library)
        assertEquals(listOf(LibraryKind.Movies, LibraryKind.Shows), libraries.map { it.kind })
        assertEquals(UUID.fromString("01000000-0000-0000-0000-000000000001"), libraries.first().id)
    }

    @Test
    fun `a page keeps Silo's order, and a total only when Silo says it exactly`() {
        val json = """{"items":[{"content_id":"movie-tmdb-604","type":"movie","title":"B"},{"content_id":"movie-tmdb-603","type":"movie","title":"A"}],"total":2,"total_exact":true,"window_cursor":"w","page":{"has_more":false}}"""
        val page = Json.parseToJsonElement(json).siloAs(SiloPage.serializer(SiloCard.serializer()))
        val mapped = mapper.page(page)
        assertEquals(listOf("B", "A"), mapped.items.map { it.title })
        assertEquals(2, mapped.total)
        assertTrue(mapped.serverOrder)
        assertNull(mapper.page(page.copy(totalExact = false)).total)
    }

    @Test
    fun `collections and box sets take the collection kind, as desktop keys them`() {
        val numbered = mapper.idOf(card("""{"content_id":"1","type":"collection","title":"Mine"}"""))
        assertEquals(UUID.fromString("0a000000-0000-0000-0000-000000000001"), numbered)
        assertEquals(SiloIdKind.Collection to "1", ids.toNative(numbered))
        val json = """{"id":"86311","title":"Avengers","movie_count":4,"played_count":4,"poster_url":"/p.jpg?sig=1"}"""
        val set = Json.parseToJsonElement(json).siloAs(SiloBoxSet.serializer())
        val boxSet = mapper.boxSet(set)
        assertEquals(SiloIds.compat(SiloIdKind.Collection, "boxset:86311"), boxSet.id)
        assertEquals("boxset:86311", ids.toNative(boxSet.id, SiloIdKind.Collection))
        assertEquals(ItemKind.Collection, boxSet.kind)
        assertTrue(boxSet.played)
        assertEquals(4, boxSet.childCount)
        assertEquals("http://127.0.0.1:8290/p.jpg?sig=1", boxSet.posterUrl)
    }

    @Test
    fun `a genre or an opaque library id is name-based and kept in the map`() {
        val library = mapper.library(SiloLibrary("lib-movies", "Movies", "movies"))!!
        assertNull(SiloIds.decode(library.id))
        assertEquals("lib-movies", ids.toNative(library.id, SiloIdKind.Library))
    }

    @Test
    fun `Silo's user data is one shape for the rows and the live updates`() {
        val card = card(
            """{"content_id":"episode-tvdb-73587-1-1","type":"episode","title":"x","series_id":"series-tvdb-73587","duration_seconds":1000,"position_seconds":250,"progress_updated_at":"2026-12-01T10:00:00Z","user_state":{"is_favorite":true,"played":false,"in_watchlist":false,"not_interested":false}}""",
        )
        val data = SiloUserData.of(card)
        val id = mapper.idOf(card)
        val change = data.toChange(id)
        assertEquals(2_500_000_000L, change.positionTicks)
        assertEquals(25.0, change.playedPercentage!!, 0.01)
        assertTrue(change.isFavorite)
        assertEquals(
            LocalDateTime.of(2026, 12, 1, 10, 0),
            SiloUserData.localTime("2026-12-01T10:00:00Z", ZoneOffset.UTC),
        )
        assertNull(SiloUserData.localTime("yesterday"))
        val facts = data.rowFacts(id, mapper.item(card).seriesId)
        assertEquals(2_500_000_000L, facts.positionTicks)
        assertEquals(UUID.fromString("02c10305-f3be-0400-0000-000000000000"), facts.seriesId)
    }

    @Test
    fun `Silo cards go through Home's rules as Jellyfin's do`() {
        fun c(
            id: String,
            series: String?,
            played: Boolean = false,
            position: Double = 10.0,
        ) = card(
            """{"content_id":"$id","type":"episode","title":"$id"${series?.let {
                ",\"series_id\":\"$it\""
            } ?: ""},"duration_seconds":100,"position_seconds":$position,"user_state":{"is_favorite":false,"played":$played,"in_watchlist":false,"not_interested":false}}""",
        )
        val resume = listOf(
            c("episode-tvdb-1-1-1", "series-tvdb-1"),
            c("episode-tvdb-1-1-2", "series-tvdb-1"),
            c("movie-tmdb-5", null, played = true, position = 0.0),
        )
        val next = listOf(c("episode-tvdb-1-1-3", "series-tvdb-1"), c("episode-tvdb-2-1-1", "series-tvdb-2"))
        val rows = ContinueWatchingRules.rowsOf(
            resume,
            next,
            NixieHomeSettings(),
            LocalDateTime.now(),
        ) { facts(it) }
        // one per show, the watched film left out
        assertEquals(listOf("episode-tvdb-1-1-1"), rows.continueWatching.map { it.contentId })
        assertEquals(listOf("episode-tvdb-2-1-1"), rows.upNext.map { it.contentId }) // the show already under way left out
    }

    private fun facts(card: SiloCard) =
        SiloUserData.of(card).rowFacts(mapper.idOf(card), card.seriesId?.let { SiloIds.compat(SiloIdKind.Item, it) })

    @Test
    fun `pictures resolve against Silo's address and key without their signature`() {
        assertEquals("http://127.0.0.1:8290/a.jpg?sig=1", SiloImages.resolve("http://127.0.0.1:8290/", "/a.jpg?sig=1"))
        assertEquals("https://x.invalid/a.jpg", SiloImages.resolve("http://127.0.0.1:8290", "https://x.invalid/a.jpg"))
        assertNull(SiloImages.resolve("http://127.0.0.1:8290", " "))
        assertNull(SiloImages.resolve("http://127.0.0.1:8290", "javascript:alert(1)"))

        val one = SiloImages.cacheKey("http://h.invalid/api/v2/images/p/medium/abc.webp?w=480&exp=100&sig=AAA")
        val two = SiloImages.cacheKey("http://h.invalid/api/v2/images/p/medium/abc.webp?w=480&exp=200&sig=BBB")
        assertEquals("http://h.invalid/api/v2/images/p/medium/abc.webp?w=480", one)
        assertEquals(one, two)
        assertTrue(one != SiloImages.cacheKey("http://h.invalid/api/v2/images/p/large/abc.webp?w=480&exp=100&sig=AAA"))
        assertTrue(one != SiloImages.cacheKey("http://h.invalid/api/v2/images/p/medium/abc.webp?w=960&exp=100&sig=AAA"))
        assertNull(
            "a Jellyfin picture keeps Coil's own key",
            SiloImages.cacheKey("http://jf.invalid/Items/1/Images/Primary?tag=x&maxWidth=480"),
        )
    }
}
