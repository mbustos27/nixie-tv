// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryQuery
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryScope
import io.github.glacier_jellyfin.androidtv.core.data.media.LibrarySort
import io.github.glacier_jellyfin.androidtv.core.data.media.ListGroup
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (A): [SiloBrowse], a library screen's reads on Silo's own API: the catalog in Silo's order (one sort term,
 * `library_id`, `type`, `genre`, `groups`), never a whole list, the A–Z rail from `catalog/letters`, genres and
 * collections, a collection's or box set's titles, favourites, the libraries and their counts.
 */
class SiloBrowseTest {
    private val silo = FakeSiloCatalog()
    private val browse = SiloBrowse().also { it.now = { clock } }
    private var clock = 0L
    private val ids get() = silo.mapper.ids
    private val movies get() = ids.remember(SiloIdKind.Library, "1")
    private val shows get() = ids.remember(SiloIdKind.Library, "2")

    private fun movieQuery(
        sort: LibrarySort = LibrarySort.Title,
        descending: Boolean = false,
        unwatched: Boolean = false,
        favorites: Boolean = false,
        genre: UUID? = null,
        scope: LibraryScope = LibraryScope.All,
    ) = LibraryQuery(
        LibraryKind.Movies,
        libraryId = movies,
        genreId = genre,
        scope = scope,
        sort = sort,
        descending = descending,
        unwatchedOnly = unwatched,
        favoritesOnly = favorites,
    )

    private fun films(n: Int) {
        repeat(n) { i ->
            val letter = 'A' + (i % 26)
            silo.titles += FakeSiloCatalog.Title(
                "movie-tmdb-${i + 1}",
                "$letter film %05d".format(i),
                year = 1990 + i % 30,
            )
        }
    }

    private fun catalogReads() = silo.seen.filter { it.path == SiloCatalogQuery.CATALOG }

    @After
    fun tearDown() {
        silo.close()
        SiloBrowse.forgetAll()
    }

    // ---- the query

    @Test
    fun `a library's list is one sort term with its library, type, genre and groups`() {
        val genre = ids.remember(SiloIdKind.Genre, "Science Fiction")
        val path = SiloCatalogQuery.path(
            movieQuery(LibrarySort.DateAdded, descending = true, unwatched = true, genre = genre),
            ids,
        )!!
        val query = path.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        assertEquals("1", query["library_id"])
        assertEquals("movie", query["type"])
        assertEquals("Science%20Fiction", query["genre"])
        assertEquals("-added_at", query["sort"])
        val groups = java.net.URLDecoder.decode(query["groups"], "UTF-8")
        assertTrue(groups.contains("\"field\":\"watched\",\"op\":\"is\",\"value\":false"))
        assertNull(query["source"])
        assertEquals("medium", query["image_size"])
        assertEquals("rating_tmdb", SiloCatalogQuery.sort(movieQuery(LibrarySort.Rating)))
        assertEquals("-runtime", SiloCatalogQuery.sort(movieQuery(LibrarySort.Runtime, descending = true)))
        assertEquals("series", SiloCatalogQuery.type(LibraryKind.Shows))
        assertTrue(SiloCatalogQuery.path(movieQuery(favorites = true), ids)!!.contains("source=favorites"))
    }

    @Test
    fun `music, music videos, home videos and playlists ask nothing`() = runBlocking {
        for (kind in listOf(LibraryKind.Music, LibraryKind.MusicVideos, LibraryKind.HomeVideos)) {
            val page = browse.page(silo, LibraryQuery(kind), 0, 70, null)
            assertTrue(page.items.isEmpty())
            assertEquals(0, page.total)
            assertEquals(emptySet<Char>(), browse.knownLetters(silo, LibraryQuery(kind)))
            assertEquals(0, browse.count(silo, LibraryQuery(kind)))
        }
        assertTrue(browse.page(silo, movieQuery(scope = LibraryScope.Playlists), 0, 70, null).items.isEmpty())
        assertEquals(0, SiloBrowse.count(silo, movies, LibraryKind.Music))
        assertTrue(silo.seen.isEmpty())
    }

    // ---- pages

    @Test
    fun `the first page of a big library is one request, counted, in Silo's order`() = runBlocking {
        films(10_000)
        val page = browse.page(silo, movieQuery(), 0, 70, null)
        assertEquals(70, page.items.size)
        assertEquals(10_000, page.total)
        assertTrue(page.serverOrder)
        assertEquals("one request: never the whole list", 1, silo.seen.size)
        assertEquals("100", catalogReads().single().query["limit"])
        assertEquals("A film 00000", page.items.first().title)
        assertEquals(ItemKind.Movie, page.items.first().kind)
        assertEquals(ids.remember(SiloIdKind.Item, "movie-tmdb-1"), page.items.first().id)
        assertEquals(
            "http://silo.test/api/v2/artwork/movie-tmdb-1/poster/w500.webp?exp=1&sig=abc",
            page.items.first().posterUrl,
        )
    }

    @Test
    fun `the next pages follow the cursors, and a read from the start drops them`() = runBlocking {
        films(500)
        val q = movieQuery()
        browse.page(silo, q, 0, 70, null)
        val second = browse.page(silo, q, 70, 70, null)
        assertEquals(70, second.items.size)
        assertEquals("the rest of the first page and its cursor", 2, catalogReads().size)
        assertEquals("c:", catalogReads()[1].query["cursor"]!!.take(2))

        silo.titles += FakeSiloCatalog.Title("movie-tmdb-9999", "0 first")
        val fresh = browse.page(silo, q, 0, 70, null)
        assertEquals("a fresh look sees the new title", "0 first", fresh.items.first().title)
        assertEquals(501, fresh.total)
        browse.page(silo, q, 300, 70, null)
        val jump = catalogReads().last()
        assertEquals("300", jump.query["seek"])
        assertEquals("the new read's window, not the old one's", "w:", jump.query["cursor"]!!.take(2))
    }

    @Test
    fun `an empty library is an empty first page with a total of 0, and empty letters`() = runBlocking {
        val page = browse.firstPage(silo, movieQuery(), 70)
        assertTrue(page.items.isEmpty())
        assertEquals(0, page.total)
        assertEquals(emptySet<Char>(), browse.knownLetters(silo, movieQuery()))
        assertEquals(0, browse.position(silo, movieQuery(), 'M'))
        assertEquals(0, browse.count(silo, movieQuery()))
        assertTrue(browse.ids(silo, movieQuery()).isEmpty())
    }

    @Test
    fun `a grouped sort gives each card its group`() = runBlocking {
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-1", "One", addedAt = "2026-11-28T12:08:12.903Z", year = 2001)
        val byDate = browse.page(silo, movieQuery(LibrarySort.DateAdded, descending = true), 0, 10, null)
        assertEquals(ListGroup.Month(2026, 11), byDate.items.single().group)
        val byYear = browse.page(silo, movieQuery(LibrarySort.Year, descending = true), 0, 10, null)
        assertEquals(ListGroup.Year(2001), byYear.items.single().group)
        val byTitle = browse.page(silo, movieQuery(), 0, 10, null)
        assertNull(byTitle.items.single().group)
        assertEquals(2026 * 12 + 10, SiloBrowse.monthOf("2026-11-28T12:08:12Z"))
        assertNull(SiloBrowse.monthOf("soon"))
    }

    @Test
    fun `unwatched and favourites are Silo's own filters`() = runBlocking {
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-1", "Seen", watched = true, favorite = true)
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-2", "Unseen")
        assertEquals(
            listOf("Unseen"),
            browse.page(silo, movieQuery(unwatched = true), 0, 10, null).items.map { it.title },
        )
        assertEquals(
            listOf("Seen"),
            browse.page(silo, movieQuery(favorites = true), 0, 10, null).items.map { it.title },
        )
    }

    // ---- the A–Z rail

    @Test
    fun `the rail's letters, a jump's place and its page come from catalog letters`() = runBlocking {
        films(2600) // 100 titles a letter
        val q = movieQuery()
        val letters = browse.knownLetters(silo, q)!!
        assertEquals(('A'..'Z').toSet(), letters)
        val body = silo.seen.single { it.path == SiloCatalogQuery.LETTERS }
        assertEquals("POST", body.method)
        assertEquals("""{"type":"movie","library_id":"1","order":"asc"}""", body.body)

        assertEquals(1200, browse.position(silo, q, 'M'))
        val jump = browse.page(silo, q, 0, 70, 'M')
        assertEquals("M film 00012", jump.items.first().title)
        assertNull("a jump's page is uncounted: its place is asked apart", jump.total)
        assertEquals("1200", catalogReads().last().query["seek"])
        val next = browse.page(silo, q, 70, 70, 'M')
        assertEquals("M film 01832", next.items.first().title)
        assertEquals("the letters were asked once", 1, silo.count(SiloCatalogQuery.LETTERS))
        assertEquals(2600, browse.count(silo, q))
        assertEquals("the count came from the letters", 1, silo.count(SiloCatalogQuery.LETTERS))
    }

    @Test
    fun `Z to A asks the letters in that order, and a letter with no title lands on the next`() = runBlocking {
        listOf("Alpha", "Bravo", "Delta", "Echo").forEachIndexed { i, t ->
            silo.titles += FakeSiloCatalog.Title("movie-tmdb-${i + 1}", t)
        }
        val down = movieQuery(descending = true)
        assertEquals(0, browse.position(silo, down, 'E'))
        assertEquals("B's first", 2, browse.position(silo, down, 'B'))
        assertEquals("C going down lands on B", 2, browse.position(silo, down, 'C'))
        assertTrue(silo.seen.last { it.path == SiloCatalogQuery.LETTERS }.body!!.contains("\"order\":\"desc\""))
        val up = movieQuery()
        assertEquals("C going up lands on D", 2, browse.position(silo, up, 'C'))
        assertEquals("past every title: the last", 3, browse.position(silo, up, 'Z'))
    }

    @Test
    fun `a favourites list has its letters (favorited as a rule), jumps by them, and # lands on #`() = runBlocking {
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-1", "1917", favorite = true)
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-2", "Alpha", favorite = true)
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-3", "Mango", favorite = true)
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-4", "Mike", favorite = true)
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-5", "Zulu", favorite = true)
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-6", "Not one")
        val q = movieQuery(favorites = true)
        assertEquals(setOf('#', 'A', 'M', 'Z'), browse.knownLetters(silo, q))
        val body = silo.seen.last { it.path == SiloCatalogQuery.LETTERS }.body!!
        assertTrue(body.contains("\"field\":\"favorited\",\"op\":\"is\",\"value\":true"))
        val jump = browse.page(silo, q, 0, 70, 'M')
        assertEquals("from M on, past it", listOf("Mango", "Mike", "Zulu"), jump.items.map { it.title })
        val read = catalogReads().last()
        assertEquals("favorites", read.query["source"])
        assertEquals("2", read.query["seek"])
        assertNull(read.query["name_prefix"])
        assertEquals(2, browse.position(silo, q, 'M'))

        val down = movieQuery(favorites = true, descending = true)
        assertEquals("Z to A, # is last", 4, browse.position(silo, down, '#'))
        assertEquals(listOf("1917"), browse.page(silo, down, 0, 70, '#').items.map { it.title })
    }

    @Test
    fun `rail letters outside A to Z fold as railLetter folds them, and # lands on #`() = runBlocking {
        silo.rawLetters = true // a server that folds nothing
        listOf("1984", "Émile", "Echo", "Zed").forEachIndexed { i, t ->
            silo.titles += FakeSiloCatalog.Title("movie-tmdb-${i + 1}", t, sortTitle = t)
        }
        val q = movieQuery()
        assertEquals(setOf('#', 'E', 'Z'), browse.knownLetters(silo, q))
        assertEquals(0, browse.position(silo, q, '#'))
        assertEquals("the first E, accented or not", 1, browse.position(silo, q, 'E'))
        assertEquals(listOf("Zed"), browse.page(silo, q, 0, 70, 'Z').items.map { it.title })
    }

    @Test
    fun `a server without catalog letters still jumps, by name_prefix, and a busy one fails the jump`() = runBlocking {
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-1", "Alpha")
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-2", "Mike")
        silo.routes["POST ${SiloCatalogQuery.LETTERS}"] = {
            throw SiloError(SiloFailure.Other, 404, FakeSiloCatalog.problem("not_found"))
        }
        val jump = browse.page(silo, movieQuery(), 0, 70, 'M')
        assertEquals(listOf("Mike"), jump.items.map { it.title })
        assertEquals("m", catalogReads().last().query["name_prefix"])

        val busy = SiloError(SiloFailure.Busy, 429, retryAfterMs = 60_000)
        silo.routes["POST ${SiloCatalogQuery.LETTERS}"] = { throw busy }
        assertTrue(runCatching { browse.page(silo, movieQuery(descending = true), 0, 70, 'M') }.isFailure)
    }

    @Test
    fun `the letters of an unwatched genre carry both as rules, as the list does`() = runBlocking {
        val genre = ids.remember(SiloIdKind.Genre, "Comedy")
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-1", "Alpha", genres = listOf("Comedy"))
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-2", "Bravo", genres = listOf("Comedy"), watched = true)
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-3", "Charlie", genres = listOf("Drama"))
        val q = movieQuery(unwatched = true, genre = genre)
        assertEquals(setOf('A'), browse.knownLetters(silo, q))
        val rules = SiloJson.parseToJsonElement(silo.seen.last().body!!).jsonObject["groups"]!!.jsonArray[0]
            .jsonObject["rules"]!!.jsonArray.map { it.jsonObject["field"]!!.jsonPrimitive.content }
        assertEquals(listOf("watched", "genre"), rules)
        assertEquals(listOf("Alpha"), browse.page(silo, q, 0, 10, null).items.map { it.title })
        assertEquals("Comedy", catalogReads().last().query["genre"])
    }

    @Test
    fun `the count is the pager's exact total, else a one-title read`() = runBlocking {
        films(300)
        val q = movieQuery(LibrarySort.Year)
        assertEquals(300, browse.count(silo, q))
        assertEquals("1", catalogReads().single().query["limit"])
        browse.page(silo, q, 0, 70, null)
        val before = silo.seen.size
        assertEquals(300, browse.count(silo, q))
        assertEquals("known from the first page", before, silo.seen.size)
    }

    @Test
    fun `ids are capped and leave the grid's cursors alone`() = runBlocking {
        films(1500)
        val q = movieQuery()
        browse.page(silo, q, 0, 70, null)
        val all = browse.ids(silo, q)
        assertEquals(SiloBrowse.IDS_MOST, all.size)
        browse.page(silo, q, 70, 70, null)
        assertEquals(
            "the grid goes on from its own page's rest",
            "200",
            catalogReads()[catalogReads().size - 2].query["limit"],
        )
        assertNull(catalogReads().last().query["seek"])
    }

    // ---- genres and collections

    @Test
    fun `genres come from catalog filters, A to Z, and open as the catalog's genre`() = runBlocking {
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-1", "Alpha", genres = listOf("Thriller", "Action"))
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-2", "Bravo", genres = listOf("Comedy"))
        val q = movieQuery(scope = LibraryScope.Genres)
        val page = browse.firstPage(silo, q, 70)
        assertEquals(listOf("Action", "Comedy", "Thriller"), page.items.map { it.title })
        assertTrue(page.items.all { it.kind == ItemKind.Genre })
        assertEquals(3, page.total)
        val filters = silo.seen.single { it.path == "/api/v2/catalog/filters" }
        assertEquals("1", filters.query["library_id"])
        assertEquals("true", filters.query["skip_technical"])
        assertEquals(setOf('A', 'C', 'T'), browse.knownLetters(silo, q))
        assertEquals(2, browse.position(silo, q, 'T'))
        assertEquals("the list was read once", 1, silo.count("/api/v2/catalog/filters"))

        val comedy = browse.page(silo, movieQuery(genre = page.items[1].id), 0, 10, null)
        assertEquals(listOf("Bravo"), comedy.items.map { it.title })
    }

    @Test
    fun `a library's Collections tab is its curated collections, and they open by their source`() = runBlocking {
        films(5)
        silo.collections["154570040216177306"] = Triple("Matrix Pair", "1", listOf("movie-tmdb-4", "movie-tmdb-2"))
        silo.collections["777"] = Triple("Other library", "2", emptyList())
        val q = movieQuery(scope = LibraryScope.Collections)
        val page = browse.firstPage(silo, q, 24)
        val pair = page.items.single()
        assertEquals("Matrix Pair", pair.title)
        assertEquals(ItemKind.Collection, pair.kind)
        assertEquals(2, pair.childCount)
        assertEquals(SiloIds.compat(SiloIdKind.Collection, "154570040216177306"), pair.id)
        assertEquals(1, silo.count("/api/v2/library/1/collections"))

        val members = SiloBrowse.collectionItems(silo, pair.id)
        assertEquals(
            "release order",
            listOf("movie-tmdb-2", "movie-tmdb-4"),
            members.map { ids.toNative(it.id, SiloIdKind.Item) },
        )
        val read = catalogReads().last()
        assertEquals("library_collection", read.query["source"])
        assertEquals("154570040216177306", read.query["collection_id"])
        assertEquals("release_date", read.query["sort"])
    }

    @Test
    fun `the top bar's Collections page is every library's and the profile's own, A to Z`() = runBlocking {
        silo.collections["11"] = Triple("Zed", "1", emptyList())
        silo.collections["12"] = Triple("Anime picks", "3", emptyList())
        silo.collections["13"] = Triple("Best of shows", "2", emptyList())
        silo.collections["0b1e-own"] = Triple("My rainy days", null, emptyList())
        silo.shelfMost = 0 // every shelf shows fewer than it holds: each library's tab is read
        val page = browse.firstPage(silo, LibraryQuery.nixieCollections(), 24)
        assertEquals(listOf("Anime picks", "Best of shows", "My rainy days", "Zed"), page.items.map { it.title })
        assertEquals(1, silo.count("/api/v2/collections/server"))
        assertEquals(1, silo.count("/api/v2/collections"))
        assertEquals(3, silo.seen.count { it.path.startsWith("/api/v2/library/") })
        val own = page.items[2]
        assertEquals(SiloBrowse.USER, SiloBrowse.seenCollection(own.id)!!.source)

        val zToA = browse.page(silo, LibraryQuery.nixieCollections().copy(descending = true), 0, 24, null)
        assertEquals("Zed", zToA.items.first().title)
    }

    @Test
    fun `a kind's Collections tab without a library lists only that kind's libraries`() = runBlocking {
        silo.collections["11"] = Triple("Films", "1", emptyList())
        silo.collections["13"] = Triple("Shows", "2", emptyList())
        val page = browse.firstPage(silo, LibraryQuery(LibraryKind.Shows, scope = LibraryScope.Collections), 24)
        assertEquals(listOf("Shows"), page.items.map { it.title })
        assertEquals(0, silo.count("/api/v2/collections"))
    }

    @Test
    fun `collections can't be favourites on Silo, so the heart lists none, with no request`() = runBlocking {
        silo.collections["11"] = Triple("Films", "1", emptyList())
        assertTrue(
            browse.firstPage(silo, movieQuery(scope = LibraryScope.Collections, favorites = true), 24).items.isEmpty(),
        )
        assertTrue(silo.seen.isEmpty())
    }

    @Test
    fun `a collection of unknown source is asked as the library's, then as the profile's`() = runBlocking {
        films(3)
        silo.collections["0b1e-own"] = Triple("Mine", null, listOf("movie-tmdb-1"))
        val notHere = SiloError(SiloFailure.Other, 404, FakeSiloCatalog.problem("not_found"))
        silo.routes["GET /api/v2/catalog"] =
            { s -> if (s.query["source"] == "library_collection") throw notHere else null }
        val id = ids.remember(SiloIdKind.Collection, "0b1e-own")
        assertEquals(1, SiloBrowse.collectionItems(silo, id).size)
        assertEquals(listOf("library_collection", "user_collection"), catalogReads().map { it.query["source"] })
    }

    @Test
    fun `a box set opens by catalog box-sets with its library, else each movie library with box sets on`() =
        runBlocking {
            films(4)
            silo.boxSets["1241"] = Triple("Film Box Set", "1", listOf("movie-tmdb-3", "movie-tmdb-1"))
            val found = SiloBrowse.boxSets(silo, "box", null, 5)
            val set = found.single()
            assertEquals(ItemKind.Collection, set.kind)
            assertEquals("1", SiloBrowse.seenCollection(set.id)!!.libraryId)
            assertEquals(
                listOf("movie-tmdb-3", "movie-tmdb-1"),
                SiloBrowse.collectionItems(silo, set.id).map { ids.toNative(it.id, SiloIdKind.Item) },
            )
            assertEquals("1", silo.seen.last().query["library_id"])
            assertEquals("/api/v2/catalog/box-sets/1241", silo.seen.last().path)

            SiloBrowse.forgetAll() // not seen this run: the movie libraries with box sets on are tried
            assertEquals(2, SiloBrowse.collectionItems(silo, set.id).size)
            assertEquals(1, silo.count("/api/v2/user/libraries"))
            assertTrue(SiloBrowse.boxSets(silo, "  ", null, 5).isEmpty())
        }

    // ---- favourites, libraries, counts

    @Test
    fun `favourites are films and shows, and episodes, from source favorites`() = runBlocking {
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-1", "Film", favorite = true)
        silo.titles += FakeSiloCatalog.Title("series-tvdb-2", "Show", type = "series", library = "2", favorite = true)
        silo.titles += FakeSiloCatalog.Title(
            "episode-tvdb-2-1-1",
            "Pilot",
            type = "episode",
            library = "2",
            favorite = true,
        )
        silo.titles += FakeSiloCatalog.Title("movie-tmdb-3", "Not a favourite")
        val favorites = SiloBrowse.favorites(silo, null)
        assertEquals(listOf("Film"), favorites.movies.map { it.title })
        assertEquals(listOf("Show"), favorites.shows.map { it.title })
        assertEquals(listOf("Pilot"), favorites.episodes.map { it.title })
        assertTrue(favorites.songs.isEmpty() && favorites.albums.isEmpty() && favorites.artists.isEmpty())
        assertEquals(listOf("video", "episode"), catalogReads().map { it.query["type"] })
        assertTrue(catalogReads().all { it.query["source"] == "favorites" && it.query["limit"] == "200" })
    }

    @Test
    fun `the libraries are Silo's in its order, books left out, kept a while`() = runBlocking {
        val libraries = SiloBrowse.libraries(silo).map { it.first }
        assertEquals(listOf("Movies", "Shows"), libraries.map { it.name })
        assertEquals(listOf(LibraryKind.Movies, LibraryKind.Shows), libraries.map { it.kind })
        assertEquals(movies, libraries.first().id)
        SiloBrowse.libraries(silo)
        assertEquals(1, silo.count("/api/v2/user/libraries"))
    }

    @Test
    fun `a library's count is the catalog's total of a one-title read`() = runBlocking {
        films(42)
        silo.titles += FakeSiloCatalog.Title("series-tvdb-1", "A show", type = "series", library = "2")
        assertEquals(42, SiloBrowse.count(silo, movies, LibraryKind.Movies))
        assertEquals(1, SiloBrowse.count(silo, shows, LibraryKind.Shows))
        assertEquals(listOf("1", "1"), catalogReads().map { it.query["limit"] })
        assertEquals(listOf("movie", "series"), catalogReads().map { it.query["type"] })
    }

    @Test
    fun `an unknown library id asks nothing`() = runBlocking {
        val lost = UUID(0L, 1L)
        assertTrue(browse.page(silo, LibraryQuery(LibraryKind.Movies, libraryId = lost), 0, 70, null).items.isEmpty())
        assertEquals(0, SiloBrowse.count(silo, lost, LibraryKind.Movies))
        assertFalse(silo.seen.any())
        assertNotNull(SiloCatalogQuery.path(LibraryQuery(LibraryKind.Movies), ids))
    }
}
