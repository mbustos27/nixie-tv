// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.mbustos27.nixie.tv.data.trailers.TmdbTitle
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (C): a title's page, seasons and episodes, people and similar titles on Silo's own API, through
 * DetailRepository's hooks on a signed-in Silo profile. Every answer is shaped as the QA server's (2026-12-04); nothing
 * reaches the Jellyfin client ([SiloTripwire]).
 */
class SiloDetailsTest {
    private val bed = SiloDetailsBed()

    @After
    fun tearDown() = bed.close()

    @Test
    fun `a film's page - versions with their tracks, chapters, cast, trailers and TMDB's id - is one read`() =
        runBlocking {
            bed.answer("/api/v2/catalog/items/movie-tmdb-603", MATRIX)
            val details = bed.details.details(bed.id(SiloIdKind.Item, "movie-tmdb-603"))

            assertEquals(listOf("/api/v2/catalog/items/movie-tmdb-603?image_size=large"), bed.reads())
            assertEquals(ItemKind.Movie, details.item.kind)
            assertEquals("The Matrix", details.item.title)
            // desktop's stream indexes: video from 0, audio after it, a subtitle at its file index when past the audio and free
            val tracks = details.tracks!!
            assertEquals(listOf(1, 2), tracks.audio.map { it.index })
            assertEquals(listOf(4, 3), tracks.subtitles.map { it.index })
            assertEquals("effective_audio_track_index 1 is the second audio track", 2, tracks.defaultAudio)
            assertTrue(tracks.subtitles.first().forced)
            assertEquals(2, details.versions.size)
            assertEquals(listOf(1), details.versions[1].tracks!!.audio.map { it.index })
            assertEquals(listOf("Opening", "The Arrival"), details.chapters.map { it.name })
            assertEquals(30_000L, details.chapters[1].startMs)
            assertEquals(listOf("Keanu Reeves", "Carrie-Anne Moss"), details.cast.map { it.name })
            assertEquals(listOf("Lilly Wachowski"), details.directors)
            // trailers before teasers, the official one first, each video once; Vimeo isn't played
            val youTube = details.trailers.youTube.map { it.videoId }
            assertEquals(listOf("vKQi3bBA1y8", "m8e-FF8MsqU", "8SU3qsaYKyU"), youTube)
            assertEquals(1, details.trailers.localCount)
            assertEquals(TmdbTitle(TmdbTitle.Kind.Movie, 603), details.trailers.nixieTmdb)
            assertEquals(emptyList<String>(), bed.trips())
        }

    @Test
    fun `the trailer files are the page's extras, read again only after a while`() = runBlocking {
        bed.answer("/api/v2/catalog/items/movie-tmdb-603", MATRIX)
        val id = bed.id(SiloIdKind.Item, "movie-tmdb-603")
        bed.details.details(id)
        val trailers = bed.details.localTrailers(id)

        assertEquals(1, bed.reads().size)
        assertEquals("Trailer", trailers.single().name)
        assertEquals(bed.id(SiloIdKind.Item, "extra-movie-tmdb-603-trailer"), trailers.single().id)
        assertEquals(95_000L, trailers.single().durationMs)
    }

    @Test
    fun `episodes are listed by the season's id, never the show's, with the show's title`() = runBlocking {
        bed.answer("/api/v2/catalog/items/series-tvdb-73587", SHOW)
        bed.answer("/api/v2/catalog/series/series-tvdb-73587/seasons", SEASONS)
        bed.answer("/api/v2/catalog/items/season-tvdb-73587-1/episodes", SEASON_1)
        bed.answer("/api/v2/catalog/items/episode-tvdb-73587-1-2", EPISODE_1_2)
        val show = bed.id(SiloIdKind.Item, "series-tvdb-73587")

        val page = bed.details.details(show)
        val seasons = bed.details.seasons(show)
        val episodes = bed.details.episodes(show, seasons[1].id)

        assertEquals(5, page.seasonCount)
        assertEquals("the show's episodes as its roll-up counts them", 6, page.episodeCount)
        assertEquals(listOf(0, 1, 2), seasons.map { it.number })
        assertTrue("specials watched to the end", seasons[0].played)
        assertEquals(listOf("Where Is Everybody?", "One for the Angels"), episodes.map { it.title })
        assertEquals("The Twilight Zone", episodes[0].parentTitle)
        assertEquals(31_000L, episodes[0].resumePositionMs)
        assertTrue(bed.reads().none { it.startsWith("/api/v2/catalog/items/series-tvdb-73587/episodes") })
        // an episode's page names its season with the season list's own id
        val episode = bed.details.details(bed.id(SiloIdKind.Item, "episode-tvdb-73587-1-2"))
        assertEquals(seasons[1].id, episode.seasonId)
        assertEquals(show, episode.seriesId)
        assertNull("an episode is never looked up on TMDB", episode.trailers.nixieTmdb)
        assertEquals(emptyList<String>(), bed.trips())
    }

    @Test
    fun `the next episode is the show's play_content_id, and none once it was watched to the end`() = runBlocking {
        bed.answer("/api/v2/catalog/items/series-tvdb-73587", SHOW)
        bed.answer("/api/v2/catalog/items/episode-tvdb-73587-1-1", EPISODE_1_1)
        val show = bed.id(SiloIdKind.Item, "series-tvdb-73587")

        val next = bed.details.nextEpisode(show)!!
        assertEquals(bed.id(SiloIdKind.Item, "episode-tvdb-73587-1-1"), next.id)
        assertEquals(31_000L, next.resumePositionMs)

        val watched = SHOW.replace("\"played\":false", "\"played\":true")
        val ended = watched.replace("\"in_progress_count\":1", "\"in_progress_count\":0")
        bed.answer("/api/v2/catalog/items/series-tvdb-73587", ended)
        assertNull(bed.details.nextEpisode(show))
        assertEquals(emptyList<String>(), bed.trips())
    }

    @Test
    fun `an episode's neighbours come from the season lists, across a season's edge, specials apart`() = runBlocking {
        bed.answer("/api/v2/catalog/series/series-tvdb-73587/seasons", SEASONS)
        bed.answer("/api/v2/catalog/items/season-tvdb-73587-0/episodes", SPECIALS)
        bed.answer("/api/v2/catalog/items/season-tvdb-73587-1/episodes", SEASON_1)
        bed.answer("/api/v2/catalog/items/season-tvdb-73587-2/episodes", SEASON_2)
        val show = bed.id(SiloIdKind.Item, "series-tvdb-73587")
        fun ep(id: String) = bed.id(SiloIdKind.Item, id)

        val last = bed.details.neighbours(show, ep("episode-tvdb-73587-1-2"))
        assertEquals(ep("episode-tvdb-73587-1-1"), last.previous?.id)
        assertEquals(ep("episode-tvdb-73587-2-1"), last.next?.id)
        val first = bed.details.neighbours(show, ep("episode-tvdb-73587-1-1"))
        assertNull("the last special is not before episode 1", first.previous)
        val next = bed.details.neighbours(show, ep("episode-tvdb-73587-2-1"))
        assertEquals(ep("episode-tvdb-73587-1-2"), next.previous?.id)
        assertNull(next.next)
        val special = bed.details.neighbours(show, ep("episode-tvdb-73587-0-1"))
        assertNull(special.previous)
        assertNull(special.next)
        assertEquals(emptyList<String>(), bed.trips())
    }

    @Test
    fun `a person's page lists their titles newest first, read to the end by cursor`() = runBlocking {
        bed.answer("/api/v2/catalog/people/154015671959727213", KEANU)
        bed.silo.routes["GET /api/v2/catalog"] = { s ->
            if (s.query.orEmpty().contains("cursor=c2")) {
                FakeSilo.Answer(200, """{"items":[$RELOADED],"page":{"has_more":false}}""")
            } else {
                FakeSilo.Answer(200, """{"items":[$JOHN_WICK],"page":{"has_more":true,"next_cursor":"c2"}}""")
            }
        }
        val person = bed.details.person(bed.id(SiloIdKind.Person, "154015671959727213"))

        assertEquals("Keanu Reeves", person.name)
        assertEquals(6384, person.tmdbId)
        assertEquals("Beirut, Lebanon", person.birthplace)
        assertEquals(listOf("John Wick", "The Matrix Reloaded"), person.credits.map { it.item.title })
        val catalog = bed.reads().filter { it.startsWith("/api/v2/catalog?") }
        assertEquals(2, catalog.size)
        assertTrue(catalog[0].contains("source=person&person_id=154015671959727213&type=video&sort=-year"))
        assertTrue(catalog[1].endsWith("&cursor=c2"))
        assertEquals(emptyList<String>(), bed.trips())
    }

    @Test
    fun `a TMDB cast member is found by their TMDB id, else by an only name`() = runBlocking {
        bed.answer("/api/v2/catalog/people", """{"items":[$KEANU,{"id":"77","name":"Keanu Reeves Jr"}]}""")
        assertEquals(bed.id(SiloIdKind.Person, "154015671959727213"), bed.details.findPerson(6384, "Keanu Reeves"))
        assertEquals(bed.id(SiloIdKind.Person, "77"), bed.details.findPerson(1, "keanu reeves jr"))
        assertTrue(bed.reads().first().contains("q=Keanu%20Reeves"))
        assertEquals(emptyList<String>(), bed.trips())
    }

    @Test
    fun `similar titles come from Silo's recommendations, and none when it has none for the title`() = runBlocking {
        bed.answer("/api/v2/recommendations/similar/movie-tmdb-603", """{"items":[$RELOADED]}""")
        assertEquals(
            listOf("The Matrix Reloaded"),
            bed.details.similar(bed.id(SiloIdKind.Item, "movie-tmdb-603")).map { it.title },
        )

        bed.silo.routes["GET /api/v2/recommendations/similar/movie-tmdb-604"] = { FakeSilo.problem(404, "not_found") }
        assertTrue(bed.details.similar(bed.id(SiloIdKind.Item, "movie-tmdb-604")).isEmpty())
        assertEquals(emptyList<String>(), bed.trips())
    }

    @Test
    fun `the TMDB lookup's title is a film's or show's own tmdb_id, never a number in its content id`() = runBlocking {
        assertEquals(TmdbTitle(TmdbTitle.Kind.Tv, 6357), TmdbTitle.ofSilo("series", "6357"))
        assertNull(TmdbTitle.ofSilo("episode", "374336"))
        // the fake's content ids carry made-up TMDB numbers: a page without tmdb_id looks nothing up (the review's Minor 6)
        bed.answer("/api/v2/catalog/items/movie-tmdb-603", MATRIX.replace("\"tmdb_id\":\"603\",", ""))
        assertNull(bed.details.details(bed.id(SiloIdKind.Item, "movie-tmdb-603")).trailers.nixieTmdb)
        assertFalse(SiloSearch.on(SiloSearch.Capabilities(state = "available", allowed = false)))
    }

    @Test
    fun `a collection opens - a box set, a personal one, and a library's found in its library`() = runBlocking {
        val box = """{"id":"2344","title":"The Matrix Collection","movie_count":4,"played_count":1}"""
        val personal = """{"id":"1da14938","name":"Nixie QA Personal Pair","description":"Two.","item_count":2}"""
        val libraries = """{"items":[{"id":"1","name":"Movies","type":"movies"},{"id":"2","name":"Shows","type":"series"}]}"""
        val pair = """{"id":"154570040216177306","title":"Nixie QA Matrix Pair","item_count":2}"""
        bed.answer("/api/v2/catalog/box-sets/2344", box)
        bed.answer("/api/v2/collections/1da14938", personal)
        bed.silo.routes["GET /api/v2/collections/154570040216177306"] = { FakeSilo.problem(404, "not_found") }
        bed.answer("/api/v2/user/libraries", libraries)
        bed.answer("/api/v2/library/1/collections", """{"library_id":"1","collections":[{"id":"9","title":"Other"}]}""")
        bed.answer("/api/v2/library/2/collections", """{"library_id":"2","collections":[$pair]}""")

        val set = bed.details.details(bed.id(SiloIdKind.Collection, "boxset:2344")).item
        assertEquals(ItemKind.Collection, set.kind)
        assertEquals("The Matrix", set.title)
        assertEquals(4, set.childCount)
        val own = bed.details.details(bed.id(SiloIdKind.Collection, "1da14938")).item
        assertEquals("Nixie QA Personal Pair", own.title)
        assertEquals("Two.", own.overview)
        val library = bed.details.details(bed.id(SiloIdKind.Collection, "154570040216177306")).item
        assertEquals("Nixie QA Matrix Pair", library.title)
        assertEquals(bed.id(SiloIdKind.Collection, "154570040216177306"), library.id)
        assertEquals(2, library.childCount)
        assertEquals(emptyList<String>(), bed.trips())
    }

    companion object {
        private const val PIC = "/api/v2/artwork/x.jpg?w=300&exp=1&sig=abc"

        val MATRIX = """
            {"content_id":"movie-tmdb-603","type":"movie","title":"The Matrix","year":1999,"runtime":136,"tmdb_id":"603",
             "poster_url":"$PIC","release_date":"1999-03-31",
             "user_state":{"played":false,"is_favorite":false},
             "cast":[{"name":"Carrie-Anne Moss","character":"Trinity","order":1,"person_id":"2"},
                     {"name":"Keanu Reeves","character":"Neo","order":0,"person_id":"154015671959727213","photo_url":"$PIC"},
                     {"name":"No Id","character":"Agent"}],
             "crew":[{"name":"Lilly Wachowski","job":"Director","person_id":"3"},{"name":"Joel Silver","job":"Producer","person_id":"4"}],
             "versions":[
               {"file_id":"2","resolution":"1080p","duration":8160,"effective_audio_track_index":1,
                "video_tracks":[{"codec":"h264","width":1920,"height":1080}],
                "audio_tracks":[{"title":"English","language":"en","codec":"aac","channels":2,"default":true},
                                {"title":"Deutsch","language":"de","codec":"ac3","channels":6}],
                "subtitle_tracks":[{"index":4,"title":"English Forced","language":"en","codec":"subrip","forced":true},
                                   {"index":2,"title":"Español","language":"es","codec":"subrip"}],
                "chapters":[{"index":0,"title":"Opening","start_seconds":0,"end_seconds":30},{"index":1,"title":"The Arrival","start_seconds":30,"end_seconds":60}]},
               {"file_id":"5","resolution":"2160p","hdr":true,"edition_raw":"4K",
                "video_tracks":[{"codec":"hevc"}],"audio_tracks":[{"title":"English","language":"en","codec":"eac3","channels":6}]}],
             "videos":[{"kind":"teaser","site":"youtube","site_key":"8SU3qsaYKyU","name":"Teaser","is_official":true},
                       {"kind":"trailer","site":"youtube","site_key":"m8e-FF8MsqU","name":"Fan cut","is_official":false},
                       {"kind":"trailer","site":"YouTube","site_key":"vKQi3bBA1y8","name":"Official Trailer","is_official":true},
                       {"kind":"trailer","site":"youtube","site_key":"vKQi3bBA1y8","name":"Official Trailer again","is_official":true},
                       {"kind":"trailer","site":"vimeo","site_key":"123456","name":"On Vimeo","is_official":true},
                       {"kind":"featurette","site":"youtube","site_key":"aaaaaaaaaaa","name":"Making of"}],
             "extras":[{"content_id":"extra-movie-tmdb-603-trailer","kind":"trailer","title":"Trailer","duration_seconds":95,"still_url":"$PIC"},
                       {"content_id":"extra-movie-tmdb-603-bts","kind":"behind_the_scenes","title":"Making of"}]}
        """.trimIndent()

        val SHOW = """
            {"content_id":"series-tvdb-73587","play_content_id":"episode-tvdb-73587-1-1","type":"series","title":"The Twilight Zone",
             "show_status":"ended","tmdb_id":"6357","season_count":5,"poster_url":"$PIC","first_air_date":"1959-10-02","last_air_date":"1964-06-19",
             "user_state":{"played":false,"is_favorite":false},
             "user_data":{"watched_count":1,"unplayed_count":5,"in_progress_count":1,"played":false},
             "videos":[{"kind":"trailer","site":"youtube","site_key":"vKQi3bBA1y8","is_official":true}]}
        """.trimIndent()

        val SEASONS = """
            {"items":[
              {"content_id":"season-tvdb-73587-1","play_content_id":"episode-tvdb-73587-1-1","season_number":1,"title":"Season 1","episode_count":2,
               "user_data":{"watched_count":0,"unplayed_count":2,"in_progress_count":1,"played":false}},
              {"content_id":"season-tvdb-73587-0","season_number":0,"is_specials":true,"title":"Specials","episode_count":1,
               "user_data":{"watched_count":1,"unplayed_count":0,"in_progress_count":0,"played":true}},
              {"content_id":"season-tvdb-73587-2","season_number":2,"title":"Season 2","episode_count":1}]}
        """.trimIndent()

        private fun episode(
            season: Int,
            number: Int,
            title: String,
            extra: String = "",
        ) =
            """{"content_id":"episode-tvdb-73587-$season-$number","season_number":$season,"episode_number":$number,"title":"$title","runtime":25,"still_url":"$PIC"$extra}"""

        private const val RESUMED = ""","user_data":{"position_seconds":31,"duration_seconds":60,"is_in_progress":true,"played":false}"""
        private val ONE_ONE = episode(1, 1, "Where Is Everybody?", RESUMED)
        val SEASON_1 = """{"items":[${episode(1, 2, "One for the Angels")},$ONE_ONE]}"""
        val SEASON_2 = """{"items":[${episode(2, 1, "King Nine Will Not Return")}]}"""
        val SPECIALS = """{"items":[${episode(0, 1, "The Time Element")}]}"""

        val EPISODE_1_2 = """
            {"content_id":"episode-tvdb-73587-1-2","type":"episode","title":"One for the Angels","series_id":"series-tvdb-73587",
             "series_title":"The Twilight Zone","season_number":1,"episode_number":2,"tmdb_id":"374336",
             "versions":[{"file_id":"9","duration":60}]}
        """.trimIndent()

        val EPISODE_1_1 = """
            {"content_id":"episode-tvdb-73587-1-1","type":"episode","title":"Where Is Everybody?","series_id":"series-tvdb-73587",
             "series_title":"The Twilight Zone","season_number":1,"episode_number":1,
             "user_data":{"position_seconds":31,"duration_seconds":60,"is_in_progress":true,"played":false}}
        """.trimIndent()

        val KEANU = """{"id":"154015671959727213","name":"Keanu Reeves","bio":"An actor.","birth_date":"1964-09-02","birthplace":"Beirut, Lebanon","tmdb_id":"6384","photo_url":"$PIC"}"""
        const val RELOADED = """{"content_id":"movie-tmdb-604","type":"movie","title":"The Matrix Reloaded","year":2003}"""
        const val JOHN_WICK = """{"content_id":"movie-tmdb-245891","type":"movie","title":"John Wick","year":2014}"""
    }
}
