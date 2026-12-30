// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.mbustos27.nixie.tv.data.isGone
import java.io.FilterInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory
import kotlin.concurrent.thread
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** TV 1.1 (S0): Silo's own API over HTTP: headers, problem bodies, Retry-After, "update Nixie". */
class SiloClientTest {
    private val silo = FakeSilo()
    private val waited = CopyOnWriteArrayList<Long>()
    private var clock = 1_000_000L

    private fun client(pause: SiloPause = SiloPause { clock }) = SiloClient(
        SiloClient.http(),
        silo.address,
        SiloDevice("dev-1", "Living room TV"),
        pause,
        sleep = { ms ->
            waited += ms
            clock += ms
        },
        clock = { clock },
    )

    @Before
    fun setUp() = SiloUpgrade.clear()

    @After
    fun tearDown() {
        silo.close()
        SiloUpgrade.clear()
    }

    private fun failure(block: suspend () -> Unit): SiloError = runBlocking {
        try {
            block()
            fail("no SiloError")
            throw AssertionError()
        } catch (e: SiloError) {
            e
        }
    }

    @Test
    fun `every request carries the device, the token and the profile it acts as`() = runBlocking {
        silo.liveAccess += "tok"
        silo.routes["GET /api/v2/catalog"] = { FakeSilo.Answer(200) }
        client().send("GET", "/api/v2/catalog?limit=1", "tok", SiloActing("p-kids", "pt-kids"))
        val s = silo.seen.single()
        assertEquals("tok", s.bearer)
        assertEquals("p-kids", s.profileId)
        assertEquals("pt-kids", s.profileToken)
        assertEquals("dev-1", s.deviceId)
        assertEquals("Living room TV", s.deviceName)
        assertEquals("AndroidTV", s.platform)
        assertEquals("/api/v2/catalog", s.path)
    }

    @Test
    fun `a profile without a PIN sends no profile token, a sign-in no bearer`() = runBlocking {
        silo.liveAccess += "tok"
        client().send("GET", "/api/v2/catalog", "tok", SiloActing("p-main"))
        SiloAuth(client()).login("anna", "pw")
        assertNull(silo.seen[0].profileToken)
        assertEquals("p-main", silo.seen[0].profileId)
        assertNull(silo.seen[1].bearer)
        assertNull(silo.seen[1].profileId)
    }

    @Test
    fun `a TV named with accents or another script signs in, the full name in the body only`() = runBlocking {
        val started = """{"device_code":"dc","user_code":"U","verification_uri":"v","expires_in":900,"interval":5}"""
        silo.routes["POST /api/v2/auth/device/start"] = { FakeSilo.Answer(200, started) }
        val kitchen = SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "Küche 客厅"))
        SiloAuth(kitchen).startDevice(kitchen.device.name)
        val start = silo.seen.single()
        assertEquals("Kuche", start.deviceName)
        assertTrue(start.body.contains("Küche 客厅"))
        SiloAuth(kitchen).login("anna", "pw")
        assertEquals("Kuche", silo.seen.last().deviceName)
        val far = SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "客厅"))
        SiloAuth(far).login("anna", "pw")
        assertEquals("Nixie for TV", silo.seen.last().deviceName)
    }

    @Test
    fun `the device id takes only Silo's characters`() {
        assertEquals("abc-1.2_3:4", SiloDevice.cleanId("abc-1.2_3:4"))
        assertEquals("abcd", SiloDevice.cleanId("a b/céd"))
        assertNull(SiloDevice.cleanId("///"))
        assertEquals(128, SiloDevice.cleanId("x".repeat(300))!!.length)
        assertTrue(runCatching { SiloDevice("a b", "x") }.isFailure)
    }

    @Test
    fun `a refusal is its RFC 9457 problem, its code the last segment of the type`() {
        silo.routes["GET /api/v2/catalog/items/x"] = { FakeSilo.problem(404, "not_found") }
        silo.liveAccess += "tok"
        val e = failure { client().send("GET", "/api/v2/catalog/items/x", "tok") }
        assertEquals(SiloFailure.Other, e.failure)
        assertEquals(404, e.status)
        assertEquals("not_found", e.code)
        assertEquals("urn:silo:request:1", e.problem?.instance)
        assertFalse("no body in the message", e.message!!.contains("\"d\""))
        assertEquals("x", SiloProblem.codeOf("urn:silo:problem:x"))
        assertNull(SiloProblem.codeOf("about:blank"))
    }

    @Test
    fun `TV 1_5_5 - a 404 that is a proxy's web page is told from Silo's own`() {
        silo.routes["GET /api/v2/x"] = { FakeSilo.problem(404, "not_found") }
        val own = failure { client().send("GET", "/api/v2/x", "t") }
        assertFalse(own.webPage)
        assertTrue(isGone(own))
        silo.routes["GET /api/v2/x"] =
            { FakeSilo.Answer(404, "<html>nothing here</html>", mapOf("Content-Type" to "text/html")) }
        val page = failure { client().send("GET", "/api/v2/x", "t") }
        assertTrue(page.webPage)
        assertFalse(isGone(page))
    }

    @Test
    fun `a 401 is Refused with its code`() {
        val e = failure { client().send("GET", "/api/v2/account/me", "dead") }
        assertEquals(SiloFailure.Refused, e.failure)
        assertEquals("token_expired", e.code)
    }

    @Test
    fun `a short 429 is waited out, at most three times, then fails`() {
        silo.liveAccess += "tok"
        silo.routes["GET /api/v2/catalog"] = { FakeSilo.Answer(429, "{}", mapOf("Retry-After" to "2")) }
        val e = failure { client().send("GET", "/api/v2/catalog", "tok") }
        assertEquals(SiloFailure.Busy, e.failure)
        assertEquals(listOf(2_000L, 2_000L, 2_000L), waited)
        assertEquals(4, silo.count("GET /api/v2/catalog"))
    }

    @Test
    fun `a 429 then an answer is the answer`() = runBlocking {
        silo.liveAccess += "tok"
        var n = 0
        silo.routes["GET /api/v2/catalog"] = {
            if (n++ == 0) {
                FakeSilo.Answer(429, "{}", mapOf("Retry-After" to "1"))
            } else {
                null
            }
        }
        client().send("GET", "/api/v2/catalog", "tok")
        assertEquals(listOf(1_000L), waited)
    }

    @Test
    fun `a long Retry-After fails at once, and holds the account's next read with no request`() {
        silo.liveAccess += "tok"
        silo.routes["GET /api/v2/catalog"] = { FakeSilo.Answer(503, "{}", mapOf("Retry-After" to "120")) }
        val pause = SiloPause { clock }
        val e = failure { client(pause).send("GET", "/api/v2/catalog", "tok") }
        assertEquals(SiloFailure.Busy, e.failure)
        assertEquals(120_000L, e.retryAfterMs)
        assertTrue(waited.isEmpty())
        val held = failure { client(pause).send("GET", "/api/v2/home/sections", "tok") }
        assertEquals("paused", held.code)
        assertEquals(1, silo.seen.size)
    }

    @Test
    fun `a write is never repeated on a 429, nor held by the account's pause`() {
        silo.liveAccess += "tok"
        silo.routes["POST /api/v2/watched/x"] = { FakeSilo.Answer(429, "{}", mapOf("Retry-After" to "1")) }
        val pause = SiloPause { clock }
        pause.holdFor(60_000)
        val e = failure { client(pause).send("POST", "/api/v2/watched/x", "tok") }
        assertEquals(SiloFailure.Busy, e.failure)
        assertEquals(1, silo.count("POST /api/v2/watched/x"))
        assertTrue(waited.isEmpty())
    }

    @Test
    fun `a wrong PIN's lock holds nothing else`() {
        silo.liveAccess += "tok"
        silo.routes["POST /api/v2/profiles/p-kids/verify-pin"] = {
            FakeSilo.Answer(429, """{"type":"x/profile_locked"}""", mapOf("Retry-After" to "300"))
        }
        val pause = SiloPause { clock }
        failure { SiloAuth(client(pause)).verifyPin("tok", "p-kids", "0000") }
        assertEquals(0L, pause.remaining())
        assertEquals(1, silo.count("POST /api/v2/profiles/p-kids/verify-pin"))
    }

    @Test
    fun `Retry-After reads seconds and an HTTP date`() {
        val now = 1_700_000_000_000L
        assertEquals(5_000L, SiloClient.retryAfterMs("5", now))
        assertNull(SiloClient.retryAfterMs("-1", now))
        assertNull(SiloClient.retryAfterMs("soon", now))
        val at = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now + 30_000), ZoneOffset.UTC)
        assertEquals(30_000L, SiloClient.retryAfterMs(DateTimeFormatter.RFC_1123_DATE_TIME.format(at), now))
        assertEquals(86_400_000L, SiloClient.retryAfterMs("99999999999", now))
    }

    @Test
    fun `426, or 410 client_upgrade_required, is update Nixie, another 410 is not`() {
        silo.liveAccess += "tok"
        silo.routes["GET /api/v2/a"] = { FakeSilo.problem(410, "playback_session_ended") }
        assertEquals(SiloFailure.Other, failure { client().send("GET", "/api/v2/a", "tok") }.failure)
        assertFalse(SiloUpgrade.required.value)
        silo.routes["GET /api/v2/b"] = { FakeSilo.problem(410, "client_upgrade_required") }
        assertEquals(SiloFailure.UpgradeRequired, failure { client().send("GET", "/api/v2/b", "tok") }.failure)
        assertTrue(SiloUpgrade.required.value)
        SiloUpgrade.clear()
        silo.routes["GET /api/v2/c"] = { FakeSilo.Answer(426, "") }
        assertEquals(SiloFailure.UpgradeRequired, failure { client().send("GET", "/api/v2/c", "tok") }.failure)
        assertTrue(SiloUpgrade.required.value)
    }

    @Test
    fun `an answer that is not JSON is Malformed, an array is an answer, nothing is an empty object`() = runBlocking {
        silo.liveAccess += "tok"
        silo.routes["GET /api/v2/x"] = { FakeSilo.Answer(200, "<html>") }
        assertEquals(SiloFailure.Malformed, failure { client().send("GET", "/api/v2/x", "tok") }.failure)
        silo.routes["GET /api/v2/y"] = { FakeSilo.Answer(200, "[1]") }
        assertTrue(client().send("GET", "/api/v2/y", "tok") is JsonArray)
        silo.routes["GET /api/v2/z"] = { FakeSilo.Answer(200, "") }
        assertEquals("{}", client().send("GET", "/api/v2/z", "tok").toString())
    }

    @Test
    fun `OkHttp never repeats a request by itself`() {
        val http = SiloClient.http()
        assertFalse("a refresh or a PIN check is never sent twice", http.retryOnConnectionFailure)
        assertFalse(http.followRedirects)
    }

    /**
     * A server that drops its first [drops] connections as soon as a request arrives (as Silo closing a kept-alive
     * connection: the request finds it gone), then answers `{"ok":true}`. Its count is the connections it took.
     */
    private class DroppingServer(private val drops: Int) : AutoCloseable {
        private val socket = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        val taken = AtomicInteger()
        val address = "http://127.0.0.1:${socket.localPort}"
        private val thread = thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = acceptOrNull() ?: break
                val n = taken.incrementAndGet()
                client.use { c ->
                    val reader = c.getInputStream().bufferedReader()
                    val head = generateSequence { reader.readLine()?.takeIf { it.isNotEmpty() } }.toList()
                    val length = head.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                        ?.substringAfter(':')?.trim()?.toInt() ?: 0
                    repeat(length) { reader.read() }
                    if (n > drops) {
                        val body = """{"ok":true}"""
                        c.getOutputStream().write(
                            (
                                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                                    "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                                ).toByteArray(),
                        )
                    }
                }
            }
        }

        // the socket closed (the test is over): no more connections
        @Suppress("SwallowedException")
        private fun acceptOrNull(): Socket? = try {
            socket.accept()
        } catch (e: SocketException) {
            null
        }

        override fun close() {
            socket.close()
            thread.join(2_000)
        }
    }

    @Test
    fun `a read whose connection drops is asked once more, a write never`() = runBlocking {
        DroppingServer(drops = 1).use { server ->
            val read = SiloClient(SiloClient.http(), server.address, SiloDevice("d", "n"))
            assertEquals("""{"ok":true}""", read.send("GET", "/api/v2/catalog", "tok").toString())
            assertEquals("the read went again on a new connection", 2, server.taken.get())
        }
        DroppingServer(drops = 1).use { server ->
            val write = SiloClient(SiloClient.http(), server.address, SiloDevice("d", "n"))
            val e = failure { write.send("POST", "/api/v2/auth/refresh", body = buildJsonObject { put("x", 1) }) }
            assertEquals(SiloFailure.Unreachable, e.failure)
            assertEquals("a write is never sent twice", 1, server.taken.get())
        }
        DroppingServer(drops = 2).use { server ->
            val read = SiloClient(SiloClient.http(), server.address, SiloDevice("d", "n"))
            assertEquals(SiloFailure.Unreachable, failure { read.send("GET", "/api/v2/catalog", "tok") }.failure)
            assertEquals("once more, not again and again", 2, server.taken.get())
        }
    }

    /** Sockets that note which thread reads from them. */
    private class ReadingThreads : SocketFactory() {
        val names = CopyOnWriteArrayList<String>()

        override fun createSocket(): Socket = object : Socket() {
            override fun getInputStream(): InputStream = object : FilterInputStream(super.getInputStream()) {
                override fun read(): Int {
                    names += Thread.currentThread().name
                    return super.read()
                }

                override fun read(
                    b: ByteArray,
                    off: Int,
                    len: Int,
                ): Int {
                    names += Thread.currentThread().name
                    return super.read(b, off, len)
                }
            }
        }

        override fun createSocket(host: String?, port: Int): Socket = throw UnsupportedOperationException()

        override fun createSocket(
            host: String?,
            port: Int,
            local: InetAddress?,
            localPort: Int,
        ): Socket = throw UnsupportedOperationException()

        override fun createSocket(host: InetAddress?, port: Int): Socket = throw UnsupportedOperationException()

        override fun createSocket(
            host: InetAddress?,
            port: Int,
            local: InetAddress?,
            localPort: Int,
        ): Socket = throw UnsupportedOperationException()
    }

    @Test
    fun `an answer is read on the IO threads, never on the thread that asked (the main thread on a screen)`() {
        // a server whose body comes a moment after its headers (as the TV's fake did): the body is a read of its own
        val server = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        val serving = thread(isDaemon = true) {
            server.accept().use { c ->
                val reader = c.getInputStream().bufferedReader()
                generateSequence { reader.readLine()?.takeIf { it.isNotEmpty() } }.count() // the request's head
                val out = c.getOutputStream()
                val body = """{"ok":true}"""
                val head = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n"
                out.write(head.toByteArray())
                out.flush()
                Thread.sleep(300)
                out.write(body.toByteArray())
                out.flush()
            }
        }
        val sockets = ReadingThreads()
        val http = SiloClient.http().newBuilder().socketFactory(sockets).build()
        val client = SiloClient(http, "http://127.0.0.1:${server.localPort}", SiloDevice("dev-1", "Living room TV"))
        val caller = Executors.newSingleThreadExecutor { Thread(it, "the-screen") }.asCoroutineDispatcher()
        try {
            val answer = caller.use { screen -> runBlocking(screen) { client.send("GET", "/api/v2/catalog", "tok") } }
            assertEquals("""{"ok":true}""", answer.toString())
            assertTrue("the socket was read", sockets.names.isNotEmpty())
            val asker = sockets.names.filter { it.startsWith("the-screen") }
            assertTrue("nothing read on the asking thread: ${sockets.names}", asker.isEmpty())
        } finally {
            server.close()
            serving.join(2_000)
        }
    }

    @Test
    @Suppress("SwallowedException") // the server socket closed: the test is over
    fun `a read that timed out is never sent again`() {
        // F (the review's Minor 6): a server that takes the request and never answers
        val server = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        val taken = AtomicInteger()
        val serving = thread(isDaemon = true) {
            while (!server.isClosed) {
                val c = try {
                    server.accept()
                } catch (e: SocketException) {
                    null
                } ?: break
                taken.incrementAndGet()
                thread(isDaemon = true) { c.use { Thread.sleep(3_000) } }
            }
        }
        val http = SiloClient.http().newBuilder().readTimeout(300, TimeUnit.MILLISECONDS).build()
        val client = SiloClient(http, "http://127.0.0.1:${server.localPort}", SiloDevice("dev-1", "Living room TV"))
        try {
            assertEquals(SiloFailure.Unreachable, failure { client.send("GET", "/api/v2/catalog", "tok") }.failure)
            Thread.sleep(500)
            assertEquals("asked once: a timeout is no dropped connection", 1, taken.get())
        } finally {
            server.close()
            serving.join(2_000)
        }
    }

    @Test
    fun `nothing at the address is Unreachable`() {
        val dead = SiloClient(SiloClient.http(), "http://127.0.0.1:9", SiloDevice("d", "n"))
        assertEquals(SiloFailure.Unreachable, failure { dead.send("GET", "/api/v2/system/info") }.failure)
    }

    @Test
    fun `a body goes as JSON, and the contract is checked by api_major only`() = runBlocking {
        silo.liveAccess += "tok"
        client().send("PATCH", "/api/v2/profiles/p", "tok", body = buildJsonObject { put("language", "en") })
        assertEquals("""{"language":"en"}""", silo.seen.last().body)
        val info = SiloAuth(client()).systemInfo()
        assertEquals(SiloContract.Verdict.Usable, SiloContract.check(info))
        assertEquals(SiloContract.Verdict.Usable, SiloContract.check(info.copy(contractDigest = "other")))
        assertEquals(SiloContract.Verdict.UpdateNixie, SiloContract.check(info.copy(apiMajor = 3)))
        assertEquals(SiloContract.Verdict.ServerTooOld, SiloContract.check(info.copy(apiMajor = 1)))
    }
}
