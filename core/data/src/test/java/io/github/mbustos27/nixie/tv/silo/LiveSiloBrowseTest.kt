// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.ParentalControl
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.media.AgeFilter
import io.github.glacier_jellyfin.androidtv.core.data.media.FavoritesRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryQuery
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.LibraryScope
import io.github.glacier_jellyfin.androidtv.core.data.media.LibrarySort
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.media.NameIndexStore
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.JellyfinOptions
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * TV 1.1 (A): browsing against the local Silo QA server, from the PC, through the hooks in Glacier's LibraryRepository
 * and FavoritesRepository and SiloBrowse itself. Opt-in: `NIXIE_LIVE_SILO=1` (one sign-in of the QA account, ended at
 * the end). Native API only (127.0.0.1:8290). The accounts file is read, never printed; no token is printed. It checks
 * that what desktop learned holds for TV's reads: the cursor pages and the window sent back as `cursor=` with `seek=`
 * agree with one read of the whole small list, the letters' places land on their letters both ways, a genre and the
 * unwatched rule count the same as a list and as letters, every sort term is one Silo takes, and the collections open.
 */
class LiveSiloBrowseTest {
    private val folder: File = Files.createTempDirectory("nixie-live-browse").toFile()
    private val factory = SiloClientFactory(SiloClient.http(), "Nixie for TV live check")
    private val deviceId = "nixie-tv-a-live-" + UUID.randomUUID().toString().take(8)
    private val auth = SiloAuth(factory.create(NATIVE, deviceId))
    private val accounts = AccountRepository(Memory(AccountState()))
    private val sessions = SiloSessions(accounts, factory) { folder }

    private class Memory<T>(start: T) : DataStore<T> {
        override val data = MutableStateFlow(start)
        private val writing = Mutex()

        override suspend fun updateData(transform: suspend (t: T) -> T): T =
            writing.withLock { transform(data.value).also { data.value = it } }
    }

    private object NoClients : ApiClientFactory {
        override fun create(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
            httpClientOptions: HttpClientOptions,
            socketConnectionFactory: SocketConnectionFactory,
        ): ApiClient = error("no Jellyfin client on a Silo session")
    }

    private val jellyfin = Jellyfin(
        JellyfinOptions(
            context = ContextWrapper(null),
            clientInfo = ClientInfo("Nixie for TV", "live"),
            deviceInfo = DeviceInfo(id = "install", name = "PC"),
            apiClientFactory = NoClients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )
    private val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), sessions)
    private val ages = AgeFilter(manager, ParentalControl(accounts, manager))
    private val context = object : ContextWrapper(null) {
        override fun getCacheDir(): File = folder
    }

    @After
    fun tearDown() {
        folder.deleteRecursively()
        SiloTripwire.trips.clear()
        SiloBrowse.forgetAll()
    }

    @Suppress("LongMethod") // one sign-in for the whole walk
    @Test
    fun `browsing on the QA server - pages, the window jump, letters, filters, sorts and collections`() = runBlocking {
        assumeTrue("set NIXIE_LIVE_SILO=1 to run against the local QA Silo", System.getenv("NIXIE_LIVE_SILO") == "1")
        val (username, password) = credentials()
        signIn(username, password)
        val silo = manager.session.value!!.silo!!
        val reader = SiloCatalogReader.of(silo)
        val library = LibraryRepository(manager, ages, NameIndexStore(context))
        try {
            val libraries = SiloBrowse.libraries(silo)
            say("libraries: ${libraries.size} (${libraries.joinToString { it.kind.name }})")
            val movies = libraries.first { it.kind == LibraryKind.Movies }
            val shows = libraries.first { it.kind == LibraryKind.Shows }

            // the grid's first page, the letters and the count agree
            val byTitle = LibraryQuery(LibraryKind.Movies, libraryId = movies.id)
            val first = library.firstPage(byTitle, 70)
            val count = library.serverPosition(byTitle)
            val letters = library.knownLetters(byTitle)!!
            val shown = letters.sorted().joinToString("")
            say("Movies by title: ${first.items.size} titles, total ${first.total}, count $count, letters $shown")
            assertEquals(first.total, count)
            assertEquals(first.items.size, count)
            assertTrue(letters.isNotEmpty())
            assertEquals(count, SiloBrowse.count(silo, movies.id, LibraryKind.Movies))

            // pages of 2 by cursor, and jumps by the window, give the list one read gives
            pagesAgree(reader, SiloCatalogQuery.path(byTitle, silo.ids)!!, count)

            // each letter's place and page, both ways: the page from a letter is the list from its place on
            for (descending in listOf(false, true)) {
                val q = byTitle.copy(descending = descending)
                val whole = library.firstPage(q, 70).items
                val places = letters.sorted().let { if (descending) it.reversed() else it }.map { letter ->
                    val at = library.serverPosition(q, letter)
                    assertEquals(library.indexOfLetter(q, letter), at)
                    val jump = library.page(q, 0, 70, fromLetter = letter)
                    assertEquals("$letter ($descending)", whole.drop(at).map { it.id }, jump.items.map { it.id })
                    at
                }
                assertEquals("the letters' places go with the list ($descending)", places.sorted(), places)
            }
            say("letters: every place and jump page matches, A to Z and Z to A")

            // a genre (catalog's genre parameter, the letters' genre rule) and unwatched (a rule in both) count alike
            val comedy = byTitle.copy(genreId = silo.ids.remember(SiloIdKind.Genre, "Comedy"))
            val unwatched = byTitle.copy(unwatchedOnly = true)
            for (q in listOf(comedy, unwatched)) {
                val listed = SiloBrowse(null).firstPage(silo, q, 70).total
                val other = SiloBrowse(null)
                other.knownLetters(silo, q) // the letters first: the count is then theirs
                val lettered = other.serverPosition(silo, q, null)
                assertEquals(listed, lettered)
            }
            val comedies = library.firstPage(comedy, 70).total
            val unseen = library.firstPage(unwatched, 70).total
            say("filters: Comedy $comedies, unwatched $unseen (list and letters agree)")

            // every sort term is one Silo takes, both ways
            for (sort in LibrarySort.entries.filter { it in byTitle.sorts }) {
                for (descending in listOf(false, true)) {
                    val page = library.firstPage(byTitle.copy(sort = sort, descending = descending), 70)
                    assertEquals("$sort $descending", count, page.items.size)
                }
            }
            say("sorts: ${byTitle.sorts.joinToString()} both ways")

            // genres, shows, the collections and favourites
            val genres = library.firstPage(byTitle.copy(scope = LibraryScope.Genres), 70).items.map { it.title }
            assertTrue("Comedy" in genres)
            val series = library.firstPage(LibraryQuery(LibraryKind.Shows, libraryId = shows.id), 70)
            say("genres: ${genres.size}; Shows: ${series.total}")

            val tab = library.firstPage(byTitle.copy(scope = LibraryScope.Collections), 24).items
            val all = library.firstPage(LibraryQuery.nixieCollections(), 24).items
            say("collections: ${tab.size} in the Movies tab, ${all.size} on the Collections page")
            for (collection in all) {
                val titles = SiloBrowse.collectionItems(silo, collection.id, null)
                val source = SiloBrowse.seenCollection(collection.id)?.source
                say("  a collection of ${collection.childCount}: ${titles.size} titles ($source)")
                assertEquals(collection.childCount, titles.size)
            }
            assertTrue(tab.all { t -> all.any { it.id == t.id } })

            val favorites = FavoritesRepository(manager, ages).load()
            say(
                "favourites: ${favorites.movies.size} films, ${favorites.shows.size} shows, ${favorites.episodes.size} episodes",
            )
            val boxSets = SiloBrowse.boxSets(silo, "matrix")
            say("box sets for \"matrix\": ${boxSets.size}")
            assertEquals(count, library.ids(byTitle).size)

            ageLimitAndFavourites(silo, byTitle)

            assertEquals("the tripwire stayed quiet", emptyList<String>(), SiloTripwire.trips)
        } finally {
            manager.signOut() // the account's session ends on Silo
        }
    }

    @Test
    fun `Made by Nixie on the QA server - every category's rules are taken, the lineup is made and opens`() =
        runBlocking {
            val live = System.getenv("NIXIE_LIVE_SILO") == "1"
            assumeTrue("set NIXIE_LIVE_SILO=1 to run against the local QA Silo", live)
            val (username, password) = credentials()
            signIn(username, password)
            try {
                val silo = manager.session.value!!.silo!!
                val reader = SiloCatalogReader.of(silo)
                val refused = NixieMadeCatalog.categories.filter { category ->
                    val native = SiloMade.Key(NixieMadeKind.Category, category.id).native
                    val path = SiloPager.param(
                        "${SiloCatalogQuery.CATALOG}?limit=1",
                        "groups",
                        category.groups().toString(),
                    )
                    runCatching { reader.get(path) }.isFailure || SiloMade.members(reader, native) { it } == null
                }
                assertEquals("categories Silo refuses", emptyList<String>(), refused.map { it.id })
                val began = System.nanoTime()
                val made = SiloMade.lineup(reader, { null }) { it }
                val took = (System.nanoTime() - began) / 1_000_000
                say("made: ${made.size} (${made.map { it.childCount }} titles) in $took ms")
                made.forEach { tile ->
                    val native = silo.ids.toNative(tile.id, SiloIdKind.Collection)!!
                    assertEquals(tile.childCount, SiloMade.members(reader, native) { it }!!.size)
                    assertEquals(tile.title, SiloDetails.collection(silo, native).title)
                }
                assertEquals("the tripwire stayed quiet", emptyList<String>(), SiloTripwire.trips)
            } finally {
                manager.signOut()
                SiloMade.forget()
            }
        }

    // review fixes: a TV age limit of 12 goes to Silo as rules (list, letters and count agree, nothing over it shown),
    // and a favourites list's letters (the favorited rule) count what source=favorites lists
    private suspend fun ageLimitAndFavourites(silo: SiloSession, byTitle: LibraryQuery) {
        val twelve = object : SiloAgeLimit {
            override suspend fun hidden() = SiloAgeLimit.Hidden(12, blockUnrated = true)

            override suspend fun screen(items: List<MediaItem>) = items
        }
        val limited = SiloBrowse().also { it.age = twelve }
        val shown = limited.firstPage(silo, byTitle, 70)
        val letters = limited.knownLetters(silo, byTitle)
        val counted = limited.serverPosition(silo, byTitle, null)
        say(
            "age 12: ${shown.items.size} titles (${shown.items.map {
                it.officialRating
            }.distinct()}), letters $letters, count $counted",
        )
        assertEquals(shown.total, counted)
        assertEquals(shown.items.size, counted)
        assertTrue(shown.items.none { SiloAgeFilter.over(it.officialRating, 12, true) })

        val favourites = byTitle.copy(favoritesOnly = true)
        val plain = SiloBrowse()
        val listed = plain.firstPage(silo, favourites, 70).total
        plain.knownLetters(silo, favourites)
        val lettered = plain.serverPosition(silo, favourites, null)
        say("favourites: listed $listed, lettered $lettered")
        assertEquals(listed, lettered)
    }

    // the list read as pages of 2 (cursors), with jumps (the window as cursor= with seek=), against one read of it
    private suspend fun pagesAgree(
        reader: SiloCatalogReader,
        path: String,
        count: Int,
    ) {
        val id = { e: JsonElement -> (e as JsonObject)["content_id"]!!.jsonPrimitive.content }
        val whole = SiloPager(reader::get, path, SiloPager.BULK_PAGE).read(0, count, withTotal = true, id).items
        val small = SiloPager(reader::get, path, 2)
        val inOrder = small.read(0, count, withTotal = true, id)
        assertEquals(whole, inOrder.items)
        assertEquals(count, inOrder.total)
        val asked = mutableListOf<String>()
        val recorded: suspend (String) -> JsonElement = { p ->
            asked += p
            reader.get(p)
        }
        val jumper = SiloPager(recorded, path, 2)
        jumper.read(0, 1, withTotal = true, id)
        val from = (count / 2).coerceAtLeast(3) // past the first page's cursor
        val jumped = jumper.read(from, count, withTotal = true, id)
        assertEquals(whole.drop(from), jumped.items)
        val jump = asked[1]
        assertTrue("the jump seeks", "seek=$from" in jump)
        assertTrue("with the window as cursor=", "&cursor=" in jump)
        assertTrue(asked.none { "window_cursor" in it })
        say("pager: $count titles in pages of 2 (${small.requests} requests), a jump to $from by the window agrees")
    }

    private fun credentials(): Pair<String, String> {
        val file = File(System.getenv("NIXIE_LIVE_SILO_CREDENTIALS") ?: "F:\\Dev\\silo-qa\\qa-credentials.json")
        val root = runCatching { Json.parseToJsonElement(file.readText().removePrefix("\uFEFF")).jsonObject }
            .getOrElse { throw IllegalStateException("the QA accounts file couldn't be read as JSON") }
        val user = root.getValue("user").jsonObject
        return user.getValue("username").jsonPrimitive.content to user.getValue("password").jsonPrimitive.content
    }

    private suspend fun signIn(username: String, password: String) {
        val serverId = auth.serverId()
        val tokens = auth.login(username, password)
        val account = auth.account(tokens.accessToken)
        val profiles = auth.profiles(tokens.accessToken)
        val profile = profiles.firstOrNull { it.isPrimary && !it.hasPin } ?: profiles.first { !it.hasPin }
        val stored = sessions.signIn(ServerInfo(serverId, "QA", NATIVE, null), tokens, account, deviceId, profile, null)
        assertTrue(manager.open(serverId, stored.userId))
        say("signed in: ${profiles.size} profile(s)")
    }

    private fun say(line: String) = println("[live silo browse] $line")

    private companion object {
        const val NATIVE = "http://127.0.0.1:8290"
    }
}
