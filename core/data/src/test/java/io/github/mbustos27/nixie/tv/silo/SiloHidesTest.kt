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
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.LiveTvRepository
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsState
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.mbustos27.nixie.tv.data.HideFailure
import io.github.mbustos27.nixie.tv.data.HideRow
import io.github.mbustos27.nixie.tv.data.HomeProgress
import io.github.mbustos27.nixie.tv.data.HomeStart
import io.github.mbustos27.nixie.tv.data.NixieHomeSettings
import io.github.mbustos27.nixie.tv.data.SavedHome
import io.github.mbustos27.nixie.tv.data.SavedHomePage
import io.github.mbustos27.nixie.tv.data.localNow
import java.io.File
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * TV 1.2 (B8): Hide show from Continue watching and Up next on Silo's own API (its home dismissals), against HomeSilo,
 * which answers as the contract does: Continue watching's hide carries the card's `progress_updated_at`, Up next's the
 * show's `series_id`; an episode's hides its whole show from both rows, and its Undo is the same card's `DELETE`. A
 * card Silo can't be asked about sends nothing; nothing reaches Glacier's Jellyfin client.
 */
class SiloHidesTest {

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

    private val silo = HomeSilo()
    private val folder: File = Files.createTempDirectory("nixie-silo-hides").toFile()
    private val store = Memory(AccountState())
    private val accounts = AccountRepository(store)
    private val siloSessions = SiloSessions(accounts, SiloClientFactory(SiloClient.http(), "Living room TV")) { folder }
    private val jellyfin = Jellyfin(
        JellyfinOptions(
            context = ContextWrapper(null),
            clientInfo = ClientInfo("Nixie for TV", "test"),
            deviceInfo = DeviceInfo(id = "install", name = "Living room TV"),
            apiClientFactory = NoClients,
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )
    private val manager = SessionManager(jellyfin, accounts, Authenticator(jellyfin), siloSessions)
    private val settings = SettingsRepository(Memory(SettingsState()), manager)
    private val ages = AgeFilter(manager, ParentalControl(accounts, manager))
    private val home = HomeRepository(manager, ages, LiveTvRepository(manager, settings), settings)
    private val server = SiloHideServer { manager.session.value?.silo }

    @Before
    fun setUp() = runBlocking {
        SiloHome.forget()
        SiloHides.forget()
        SiloTripwire.trips.clear()
        val user = siloSessions.signIn(
            ServerInfo("srv-1", "Home Silo", silo.address, null),
            SiloTokens("access-1", "refresh-1", 28_800),
            SiloAccount("acct-1", "anna", false),
            "dev-1",
            SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true),
            null,
        )
        check(manager.open("srv-1", user.userId))
        // The Wire: an episode under way and the next one; Severance up next; a film under way.
        silo.episode(73587, 1, 2, position = 300.0)
        silo.episode(73587, 1, 3)
        silo.episode(81189, 1, 3)
        silo.movie(1, position = 600.0)
        silo.nextUp += listOf("episode-tvdb-73587-1-3", "episode-tvdb-81189-1-3")
        // TV 1.2.1: a profile whose Next Up mode is "separate" (Silo's own Next Up row), as desktop 1.12.3's hide
        // tests; in the combined mode the next episodes are Continue watching's
        silo.separateNextUp = true
    }

    @After
    fun tearDown() {
        runCatching { silo.close() } // closed already by the test of a Silo gone
        folder.deleteRecursively()
        SiloHome.forget()
        SiloHides.forget()
        assertTrue("nothing reached Glacier's Jellyfin client: ${SiloTripwire.trips}", SiloTripwire.trips.isEmpty())
    }

    private fun load(): HomeProgress = runBlocking {
        HomeStart.rows(home, null, NixieHomeSettings(), localNow()).toList().last()
    }

    private fun id(content: String) = SiloIds.compat(SiloIdKind.Item, content)

    private fun dismissals() = silo.seen.filter { it.path.startsWith("/api/v2/home/dismissals") }

    private fun ids(items: List<MediaItem>) = items.map { it.id }

    @Test
    fun `a hide from Continue watching is one PUT with the card's progress_updated_at, and the show leaves both rows`() =
        runBlocking {
            val card = load().content.continueWatching.single { it.id == id("episode-tvdb-73587-1-2") }

            assertNull(server.hide(card, HideRow.ContinueWatching))

            val put = dismissals().single()
            assertEquals(
                "PUT /api/v2/home/dismissals/continue_watching/episode-tvdb-73587-1-2",
                "${put.method} ${put.path}",
            )
            val body = SiloJson.parseToJsonElement(put.body).jsonObject
            assertEquals(setOf("progress_updated_at"), body.keys)
            assertEquals(
                "the card's own, as the section gave it",
                HomeSilo.time(silo.titles.getValue("episode-tvdb-73587-1-2").updated),
                body.getValue("progress_updated_at").jsonPrimitive.content,
            )
            val after = load().content
            assertEquals(listOf(id("movie-tmdb-1")), ids(after.continueWatching))
            assertEquals(
                "Silo lists none of the show in either row; the other show stays",
                listOf(id("episode-tvdb-81189-1-3")),
                ids(after.upNext),
            )
        }

    @Test
    fun `a hide from Up next sends the show's series_id, and its Undo is the same card's DELETE`() = runBlocking {
        val card = load().content.upNext.single { it.id == id("episode-tvdb-81189-1-3") }

        assertNull(server.hide(card, HideRow.UpNext))
        val put = dismissals().single()
        assertEquals("PUT /api/v2/home/dismissals/next_up/episode-tvdb-81189-1-3", "${put.method} ${put.path}")
        assertEquals("""{"series_id":"series-tvdb-81189"}""", put.body)
        assertTrue(id("episode-tvdb-81189-1-3") !in ids(load().content.upNext))

        assertNull(server.show(card, HideRow.UpNext))
        val delete = dismissals().last()
        assertEquals("DELETE /api/v2/home/dismissals/next_up/episode-tvdb-81189-1-3", "${delete.method} ${delete.path}")
        assertEquals("no body", "", delete.body)
        assertTrue("the show is back", id("episode-tvdb-81189-1-3") in ids(load().content.upNext))
    }

    @Test
    fun `a next episode taken from Silo's Continue Watching row is hidden as Up next's, and its Undo names the same`() =
        runBlocking {
            // desktop 1.23.3: Silo's default Next Up mode lists the next episodes in Continue Watching; Home shows them
            // in Up next, and hides one as Silo's own page does: next_up's surface, with the show's id
            silo.separateNextUp = false
            val home = load().content
            assertEquals(listOf(id("movie-tmdb-1"), id("episode-tvdb-73587-1-2")), ids(home.continueWatching))
            val card = home.upNext.single()
            assertEquals("the show under way is in Continue watching only", id("episode-tvdb-81189-1-3"), card.id)

            assertNull(server.hide(card, HideRow.UpNext))
            val put = dismissals().single()
            assertEquals("PUT /api/v2/home/dismissals/next_up/episode-tvdb-81189-1-3", "${put.method} ${put.path}")
            assertEquals("""{"series_id":"series-tvdb-81189"}""", put.body)
            assertTrue(load().content.upNext.isEmpty())

            assertNull(server.show(card, HideRow.UpNext))
            val delete = dismissals().last()
            assertEquals(
                "DELETE /api/v2/home/dismissals/next_up/episode-tvdb-81189-1-3",
                "${delete.method} ${delete.path}",
            )
            assertEquals(listOf(card.id), ids(load().content.upNext))
        }

    @Test
    fun `with Silo's row split, an episode under way is still hidden as Continue watching's, with its own time`() =
        runBlocking {
            silo.separateNextUp = false
            val card = load().content.continueWatching.single { it.id == id("episode-tvdb-73587-1-2") }

            assertNull(server.hide(card, HideRow.ContinueWatching))
            val put = dismissals().single()
            assertEquals(
                "PUT /api/v2/home/dismissals/continue_watching/episode-tvdb-73587-1-2",
                "${put.method} ${put.path}",
            )
            assertEquals(
                HomeSilo.time(silo.titles.getValue("episode-tvdb-73587-1-2").updated),
                SiloJson.parseToJsonElement(put.body).jsonObject.getValue("progress_updated_at").jsonPrimitive.content,
            )
            val after = load().content
            assertEquals(listOf(id("movie-tmdb-1")), ids(after.continueWatching))
            assertEquals(
                "its show's next episode doesn't come up",
                listOf(id("episode-tvdb-81189-1-3")),
                ids(after.upNext),
            )
        }

    @Test
    fun `a next_up card with a resume point stays in Continue watching, and its hide is Continue watching's`() =
        runBlocking {
            silo.separateNextUp = false
            silo.titles.getValue("episode-tvdb-81189-1-3").position = 120.0 // Silo calls it next_up all the same
            val home = load().content
            val card = home.continueWatching.single { it.id == id("episode-tvdb-81189-1-3") }
            assertTrue(home.upNext.isEmpty())

            assertNull(server.hide(card, HideRow.ContinueWatching))
            val put = dismissals().single()
            assertEquals(
                "PUT /api/v2/home/dismissals/continue_watching/episode-tvdb-81189-1-3",
                "${put.method} ${put.path}",
            )
            assertEquals(setOf("progress_updated_at"), SiloJson.parseToJsonElement(put.body).jsonObject.keys)
        }

    @Test
    fun `a next episode still shown in Continue watching by a saved Home is hidden as Up next's`() = runBlocking {
        // a Home saved before the rows were split shows the next episode in Continue watching until Silo answers
        silo.separateNextUp = false
        val next = load().content.upNext.single()
        val before = load().content.let { it.copy(continueWatching = it.continueWatching + next, upNext = emptyList()) }
        val pages = Files.createTempDirectory("nixie-saved-hide").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val card = try {
            SavedHome(pages, null, scope).write("s/u|limits", SavedHomePage(before, liveTv = false))
            // a new process: the page read from the device
            SavedHome(pages, null, scope).read("s/u|limits")!!.content.continueWatching.single { it.id == next.id }
        } finally {
            scope.cancel()
            pages.deleteRecursively()
        }

        assertNull(server.hide(card, HideRow.ContinueWatching))
        val put = dismissals().single()
        assertEquals("PUT /api/v2/home/dismissals/next_up/episode-tvdb-81189-1-3", "${put.method} ${put.path}")
        assertEquals("""{"series_id":"series-tvdb-81189"}""", put.body)
    }

    @Test
    fun `a card read before the rows were noted carries now, a non-zero RFC 3339 instant`() = runBlocking {
        val card = load().content.continueWatching.single { it.id == id("episode-tvdb-73587-1-2") }
        SiloHides.forget() // as after a restart with Home from what was saved
        assertNull(server.hide(card, HideRow.ContinueWatching))
        val sent = SiloJson.parseToJsonElement(dismissals().single().body).jsonObject
            .getValue("progress_updated_at").jsonPrimitive.content
        assertTrue(Duration.between(Instant.parse(sent), Instant.now()).abs() < Duration.ofMinutes(1))
    }

    @Test
    fun `a card Silo can't be asked about, a film, or no Silo profile sends nothing, and says so`() = runBlocking {
        val episode = load().content.continueWatching.single { it.id == id("episode-tvdb-73587-1-2") }
        val unknown = episode.copy(id = UUID.randomUUID())
        assertEquals(HideFailure.NotSent, server.hide(unknown, HideRow.ContinueWatching))
        val noShow = episode.copy(seriesId = null)
        assertEquals("Up next's hide names the show", HideFailure.NotSent, server.hide(noShow, HideRow.UpNext))
        val film = load().content.continueWatching.single { it.kind == ItemKind.Movie }
        assertEquals(
            "the TV hides an episode's show only",
            HideFailure.NotSent,
            server.hide(film, HideRow.ContinueWatching),
        )
        assertEquals(HideFailure.NotSent, SiloHideServer { null }.hide(episode, HideRow.ContinueWatching))
        assertEquals(emptyList<HomeSilo.Req>(), dismissals())
        // Rule 11: what Silo never saw is never "Silo refused it" (a session gone, a request that couldn't be made).
        assertEquals(
            HideFailure.NotSent,
            SiloHides.failureOf(SiloError(SiloFailure.Refused, 0, code = "no_session")),
        )
        assertEquals(
            HideFailure.NotSent,
            SiloHides.failureOf(SiloError(SiloFailure.Other, code = "request_not_made")),
        )
        assertEquals(HideFailure.NotSent, SiloHides.failureOf(IllegalStateException("not a Silo answer")))
    }

    @Test
    fun `what Silo answers is said in Home's terms - a refusal, a fault of its own, no answer`() = runBlocking {
        val card = load().content.continueWatching.single { it.id == id("episode-tvdb-73587-1-2") }
        val route = "PUT /api/v2/home/dismissals/continue_watching/episode-tvdb-73587-1-2"
        silo.routes[route] = { HomeSilo.problem(403, "forbidden") }
        assertEquals(HideFailure.Refused, server.hide(card, HideRow.ContinueWatching))
        silo.routes[route] = { HomeSilo.problem(500, "internal") }
        assertEquals(HideFailure.Problem, server.hide(card, HideRow.ContinueWatching))
        silo.routes[route] = { HomeSilo.problem(404, "not_found") }
        assertEquals("gone, not refused", HideFailure.Gone, server.hide(card, HideRow.ContinueWatching))
        assertEquals("each sent once", 3, silo.seen.count { "${it.method} ${it.path}" == route })
        assertEquals(HideFailure.Busy, SiloHides.failureOf(SiloError(SiloFailure.Busy, 429, retryAfterMs = 60_000)))
        assertEquals(HideFailure.Unreachable, SiloHides.failureOf(SiloError(SiloFailure.Unreachable)))
        assertEquals(HideFailure.Refused, SiloHides.failureOf(SiloError(SiloFailure.UpgradeRequired, 426)))
        silo.close() // Silo gone
        assertEquals(HideFailure.Unreachable, server.hide(card, HideRow.ContinueWatching))
    }
}
