// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// SwallowedException: the refusals caught are what the tests expect.
@file:Suppress("SwallowedException", "MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import androidx.datastore.core.DataStore
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.Session
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeContent
import io.github.mbustos27.nixie.tv.data.LiveUserData
import io.github.mbustos27.nixie.tv.data.SocketEvent
import io.github.mbustos27.nixie.tv.data.SocketLink
import io.github.mbustos27.nixie.tv.data.SocketRefused
import io.github.mbustos27.nixie.tv.data.UserDataChange
import io.github.mbustos27.nixie.tv.data.withUserData
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * TV 1.1 (E): Silo's events socket for a native sign-in. Capabilities once, the ticket after the account's pause, the
 * ticket only in the subprotocols, a subscription when Silo asks, `user_state` turned into the title's user data under
 * the id Nixie keys it by, at most 50 titles read in 5 minutes (then a quiet reload), a quiet reload for what can't be
 * read and after every reconnect, and the end when Silo refuses the session or live updates.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SiloEventsTest {

    private class MemoryStore(start: AccountState) : DataStore<AccountState> {
        override val data = MutableStateFlow(start)
        private val writing = Mutex()

        override suspend fun updateData(transform: suspend (t: AccountState) -> AccountState): AccountState =
            writing.withLock { transform(data.value).also { data.value = it } }
    }

    private class FakeSocket : SiloSocket {
        val sent = CopyOnWriteArrayList<String>()

        override fun send(text: String) = sent.add(text)

        override fun close(code: Int) = Unit
    }

    /** A websocket the test talks through: every connection says it opened, then hands on what [signals] get. */
    private class FakeTransport : SiloSocketTransport {
        val urls = CopyOnWriteArrayList<String>()
        val offered = CopyOnWriteArrayList<List<String>>()
        val socket = FakeSocket()
        val signals = Channel<SiloSocketSignal>(Channel.UNLIMITED)

        override fun connect(url: String, protocols: List<String>) = flow {
            urls += url
            offered += protocols
            emit(SiloSocketSignal.Opened(socket, SiloEventsLink.PROTOCOL))
            for (signal in signals) {
                emit(signal)
                if (signal is SiloSocketSignal.Closed || signal is SiloSocketSignal.Failed) break
            }
        }

        fun frame(text: String) = signals.trySend(SiloSocketSignal.Text(text))
    }

    private val silo = FakeSilo()
    private val folder: File = Files.createTempDirectory("nixie-silo-events").toFile()
    private val store = MemoryStore(AccountState())
    private val accounts = AccountRepository(store)
    private val factory = SiloClientFactory(SiloClient.http(), "Living room TV")
    private val sessions = SiloSessions(accounts, factory) { folder }
    private val transport = FakeTransport()
    private val link = SiloEventsLink(factory, transport, System::currentTimeMillis).apply {
        soonMs = 10
        progressQuietMs = 150
    }
    private val profileUser = SiloIds.profileUser("acct-1", "p-main")

    private val caps =
        """{"state":"available","allowed":true,"declared_channels":true,"subscribe_frame":true,"schema_version":1,""" +
            """"channels":["catalog","user_state"],"revision":"r","max_requested_channels":32,"subscribe_grace_period_seconds":5}"""

    init {
        silo.routes["GET /api/v2/events/capabilities"] = { FakeSilo.Answer(200, caps) }
        silo.routes["POST /api/v2/events/ws-ticket"] = {
            FakeSilo.Answer(
                200,
                """{"ticket":"tkt-1","expires_in":30,"max_connection_seconds":300,"protocol":"silo.events.v2"}""",
            )
        }
    }

    @After
    fun tearDown() {
        silo.close()
        folder.deleteRecursively()
    }

    private suspend fun session(): Session {
        sessions.signIn(
            io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo("srv-1", "Home", silo.address, null),
            SiloAuth(SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV"))).login("anna", "pw"),
            SiloAccount("acct-1", "anna", false),
            "dev-1",
            SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true),
            null,
        )
        val state = store.data.value
        val user = state.users.single()
        val handle = SiloSession("srv-1", silo.address, "acct-1", SiloActing("p-main"), sessions.ids("srv-1"), sessions)
        return Session(
            state.servers.single(),
            user,
            SiloTripwire(ClientInfo("Nixie", "t"), DeviceInfo("dev-1", "TV")),
            installDeviceId = "install",
            silo = handle,
        )
    }

    private fun card(
        id: String,
        played: Boolean = true,
        type: String = "movie",
    ) =
        """{"content_id":"$id","type":"$type","title":"T","user_state":{"is_favorite":false,"played":$played,"in_watchlist":false},""" +
            """"position_seconds":${if (played) 0 else 600},"duration_seconds":6000}"""

    private fun item(
        id: String,
        played: Boolean = true,
        type: String = "movie",
    ) {
        silo.routes["GET /api/v2/catalog/items/$id"] = { FakeSilo.Answer(200, card(id, played, type)) }
    }

    private fun userState(
        id: String,
        change: String = "watched",
        profile: String = "p-main",
        extra: String = "",
    ) = """{"type":"event","channel":"user_state","event":"user_state.changed","event_id":"e","timestamp":"t",""" +
        """"data":{"profile_id":"$profile","content_id":"$id","change":"$change"$extra}}"""

    private suspend fun waitFor(what: String, ok: () -> Boolean) {
        try {
            withTimeout(5_000) { while (!ok()) delay(10) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            fail("timed out waiting: $what")
        }
    }

    @Test
    fun `live updates that are off end the link, with no ticket`() = runBlocking {
        silo.routes["GET /api/v2/events/capabilities"] = {
            FakeSilo.Answer(200, caps.replace("\"available\",\"allowed\":true", "\"disabled\",\"allowed\":false"))
        }
        val s = session()
        try {
            link.open(s).toList()
            fail("a link with live updates off ended")
        } catch (e: SocketRefused) {
            assertEquals(0, silo.count("POST /api/v2/events/ws-ticket"))
            assertTrue(transport.urls.isEmpty())
        }
    }

    @Test
    fun `the ticket comes after the account's pause, and only in the subprotocols`() = runBlocking {
        val s = session()
        var ticketAt = 0L
        silo.routes["POST /api/v2/events/ws-ticket"] = {
            ticketAt = System.nanoTime()
            FakeSilo.Answer(
                200,
                """{"ticket":"tkt-1","expires_in":30,"max_connection_seconds":300,"protocol":"silo.events.v2"}""",
            )
        }
        val began = System.nanoTime()
        factory.pauseOf(s.silo!!.key).holdFor(500)
        val collecting = launch(Dispatchers.Default) { link.open(s).collect {} }
        waitFor("the socket") { transport.urls.isNotEmpty() }
        assertTrue("asked after the pause", (ticketAt - began) / 1_000_000 >= 450)
        assertEquals(listOf(SiloEventsLink.PROTOCOL, "silo.ticket.tkt-1"), transport.offered.single())
        val url = transport.urls.single()
        assertEquals(SiloEventsLink.socketUrl(silo.address, declared = true), url)
        assertTrue(url.startsWith("ws://") && url.endsWith("/api/v2/events/ws?channels=user_state"))
        assertFalse("never the ticket in the address", url.contains("tkt-1"))
        collecting.cancel()
    }

    @Test
    fun `a hello asking for a subscription gets one, and the link says it is open`() = runBlocking {
        val s = session()
        val seen = CopyOnWriteArrayList<SocketEvent>()
        val collecting = launch(Dispatchers.Default) { link.open(s).collect { seen += it } }
        waitFor("the socket") { transport.urls.isNotEmpty() }
        transport.frame("""{"type":"hello","schema_version":1,"connection_id":"c","required_action":"subscribe"}""")
        waitFor("open") { seen.contains(SocketEvent.Opened) }
        assertEquals("""{"type":"subscribe","channels":["user_state"]}""", transport.socket.sent.single())
        collecting.cancel()
    }

    @Test
    fun `a mark of this profile is read and handed on under the layer's id, another profile's is not`() = runBlocking {
        val s = session()
        item("movie-tmdb-603")
        item("season-tvdb-73587-1", type = "season")
        val seen = CopyOnWriteArrayList<SocketEvent>()
        val collecting = launch(Dispatchers.Default) { link.open(s).collect { seen += it } }
        waitFor("the socket") { transport.urls.isNotEmpty() }
        transport.frame(userState("movie-tmdb-603", profile = "p-other"))
        transport.frame(userState("movie-tmdb-603"))
        transport.frame(userState("season-tvdb-73587-1"))
        waitFor("two changes") { seen.filterIsInstance<SocketEvent.Changed>().size >= 2 }
        delay(100)
        val changes = seen.filterIsInstance<SocketEvent.Changed>()
        assertTrue(changes.all { it.userId == profileUser })
        val byId = changes.flatMap { it.changes }.associateBy { it.itemId }
        val movie = byId.getValue(SiloIds.compat(SiloIdKind.Item, "movie-tmdb-603"))
        assertTrue(movie.played && !movie.reload)
        assertTrue("a season's id is a season's", SiloIds.compat(SiloIdKind.Season, "season-tvdb-73587-1") in byId)
        assertEquals(
            "another profile's change is never read",
            1,
            silo.count("GET /api/v2/catalog/items/movie-tmdb-603"),
        )
        assertEquals("read as the profile", "p-main", silo.seen.last { it.path.contains("/catalog/items/") }.profileId)
        collecting.cancel()
    }

    @Test
    fun `progress is read once it has been quiet`() = runBlocking {
        val s = session()
        item("episode-tvdb-1-1-2", played = false)
        val seen = CopyOnWriteArrayList<SocketEvent>()
        val collecting = launch(Dispatchers.Default) { link.open(s).collect { seen += it } }
        waitFor("the socket") { transport.urls.isNotEmpty() }
        repeat(4) {
            transport.frame(userState("episode-tvdb-1-1-2", change = "progress"))
            delay(40)
        }
        waitFor("the change") { seen.any { it is SocketEvent.Changed } }
        delay(300)
        assertEquals(1, silo.count("GET /api/v2/catalog/items/episode-tvdb-1-1-2"))
        val change = seen.filterIsInstance<SocketEvent.Changed>().single().changes.single()
        assertEquals(600_000L * 10_000, change.positionTicks)
        collecting.cancel()
    }

    @Test
    fun `past 50 titles in 5 minutes the reads stop and a quiet reload comes instead`() = runBlocking {
        val s = session()
        val ids = (1..60).map { "movie-tmdb-$it" }
        ids.forEach { item(it) }
        val seen = CopyOnWriteArrayList<SocketEvent>()
        val collecting = launch(Dispatchers.Default) { link.open(s).collect { seen += it } }
        waitFor("the socket") { transport.urls.isNotEmpty() }
        fun reads() = silo.seen.count { it.path.contains("/catalog/items/") }
        // a burst of 30, then one title at a time, each read before the next: the cap counts the titles read in the
        // window, not only those waiting (never more than a few wait here)
        ids.take(30).forEach { transport.frame(userState(it)) }
        waitFor("the first burst") { reads() == 30 }
        ids.subList(30, 50).forEachIndexed { n, id ->
            transport.frame(userState(id))
            waitFor("title ${31 + n}") { reads() == 31 + n }
        }
        assertTrue(
            "no reload while under the cap",
            seen.none { e -> e is SocketEvent.Changed && e.changes.any { it.reload } },
        )
        ids.drop(50).forEach { transport.frame(userState(it)) }
        waitFor("a quiet reload") { seen.any { e -> e is SocketEvent.Changed && e.changes.any { it.reload } } }
        delay(300)
        assertEquals(50, reads())
        collecting.cancel()
    }

    @Test
    fun `a frame that can't be read is a quiet reload, at most one every 2 s`() = runBlocking {
        val s = session()
        val seen = CopyOnWriteArrayList<SocketEvent>()
        val collecting = launch(Dispatchers.Default) { link.open(s).collect { seen += it } }
        waitFor("the socket") { transport.urls.isNotEmpty() }
        transport.frame("not json")
        transport.frame(
            """{"type":"event","channel":"user_state","event":"user_state.changed","data":{"profile_id":"p-main","content_id":"bad id!"}}""",
        )
        waitFor("a reload") { seen.isNotEmpty() }
        delay(200)
        val reloads = seen.filterIsInstance<SocketEvent.Changed>().flatMap { it.changes }
        assertEquals(listOf(true), reloads.map { it.reload })
        collecting.cancel()
    }

    @Test
    fun `a refused ticket ends live updates for the sign-in`() = runBlocking {
        val s = session()
        silo.routes["POST /api/v2/events/ws-ticket"] = { FakeSilo.problem(403, "permission_denied") }
        try {
            link.open(s).toList()
            fail("a refused ticket ended the link")
        } catch (e: SocketRefused) {
            assertTrue(transport.urls.isEmpty())
        }
    }

    @Test
    fun `the connection's end completes the link, so it is dialled again`() = runBlocking {
        val s = session()
        val done = async(Dispatchers.Default) { link.open(s).toList() }
        waitFor("the socket") { transport.urls.isNotEmpty() }
        transport.signals.trySend(SiloSocketSignal.Closed(4003))
        withTimeout(5_000) { done.await() }
        assertEquals("capabilities read once per sign-in", 1, silo.count("GET /api/v2/events/capabilities"))
    }

    // ---- LiveUserData and Home's rows

    @Test
    fun `a Silo sign-in's reconnect is a quiet reload, its first hello and a Jellyfin reconnect are not`() = runTest {
        val silo = session()
        val jellyfin = silo.copy(silo = null)
        for ((session, reloads) in listOf(silo to 1, jellyfin to 0)) {
            var opens = 0
            val twice = CompletableDeferred<Unit>()
            val link = SocketLink {
                flow {
                    emit(SocketEvent.Opened)
                    if (++opens == 2) twice.complete(Unit) else delay(1)
                    if (opens >= 2) kotlinx.coroutines.awaitCancellation()
                }
            }
            val live = LiveUserData(backgroundScope, MutableStateFlow(session), link, { null }, log = {})
            val seen = mutableListOf<UserDataChange>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { live.changes.toList(seen) }
            live.start()
            twice.await()
            testScheduler.advanceUntilIdle()
            assertEquals(
                "reloads for ${if (session.silo != null) "Silo" else "Jellyfin"}",
                reloads,
                seen.count { it.reload },
            )
        }
    }

    @Test
    fun `a quiet reload changes no card and asks Home to read its rows again`() {
        val home = HomeContent(libraries = emptyList(), continueWatching = emptyList(), latest = emptyList())
        val patch = home.withUserData(UserDataChange.quietReload())
        assertTrue(patch.reload)
        assertEquals(home, patch.content)
    }
}
