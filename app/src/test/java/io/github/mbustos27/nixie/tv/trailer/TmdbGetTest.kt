// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.trailer

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * tv103 review: the request itself ([tmdbGet]) against a local HTTP server standing in for TMDB's API: the token goes
 * as a bearer header and never in the address, each answer means what it should, and cancelling the caller (Back)
 * cancels the call.
 */
class TmdbGetTest {

    private lateinit var server: HttpServer
    private val seen = Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
    private val slowStarted = CountDownLatch(1)
    private val slowReleased = CountDownLatch(1)

    @Volatile
    private var callsCancelled = 0
    private val client = OkHttpClient.Builder()
        .eventListener(
            object : EventListener() {
                override fun canceled(call: Call) {
                    callsCancelled++
                }
            },
        )
        .build()

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.createContext("/3/") { exchange ->
            seen += exchange.requestURI.toString() to exchange.requestHeaders.getFirst("Authorization")
            val path = exchange.requestURI.path
            val (code, body) = when {
                path.endsWith("/movie/603/videos") -> 200 to """{"results": []}"""

                path.endsWith("/movie/1/videos") -> 404 to """{"status_code": 34}"""

                path.endsWith("/movie/2/videos") -> 401 to """{"status_code": 7}"""

                path.endsWith("/movie/3/videos") -> 403 to "{}"

                path.endsWith("/movie/4/videos") -> {
                    exchange.responseHeaders.add("Retry-After", "7")
                    429 to "{}"
                }

                path.endsWith("/movie/5/videos") -> {
                    slowStarted.countDown()
                    slowReleased.await(10, TimeUnit.SECONDS)
                    200 to "{}"
                }

                else -> 500 to "{}"
            }
            val bytes = body.toByteArray()
            runCatching {
                exchange.sendResponseHeaders(code, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            exchange.close()
        }
        server.start()
    }

    @After
    fun tearDown() {
        slowReleased.countDown()
        server.stop(0)
    }

    private fun url(id: Int) =
        "http://127.0.0.1:${server.address.port}/3/movie/$id/videos?language=en&include_video_language=en,null"

    @Test
    fun `the token goes as a bearer header and never in the address`() = runBlocking {
        val answer = tmdbGet(url(603), TOKEN, client)
        assertEquals(TmdbAnswer.Body("""{"results": []}"""), answer)
        val (address, authorization) = seen.single()
        assertEquals("Bearer $TOKEN", authorization)
        assertFalse(TOKEN in address)
        assertFalse("api_key" in address)
    }

    @Test
    fun `each answer means what it should`() = runBlocking {
        assertEquals("404: TMDB doesn't know the title", TmdbAnswer.Unknown, tmdbGet(url(1), TOKEN, client))
        assertEquals(TmdbAnswer.Refused, tmdbGet(url(2), TOKEN, client))
        assertEquals(TmdbAnswer.Refused, tmdbGet(url(3), TOKEN, client))
        assertEquals(TmdbAnswer.Busy(7_000), tmdbGet(url(4), TOKEN, client))
        assertEquals(TmdbAnswer.Error(500), tmdbGet(url(6), TOKEN, client))
    }

    @Test
    fun `nothing listening is an IOException, for the lookup's no answer`() = runBlocking {
        val port = server.address.port
        server.stop(0)
        val failed = runCatching { tmdbGet("http://127.0.0.1:$port/3/movie/603/videos", TOKEN, client) }
        assertTrue(failed.exceptionOrNull() is IOException)
    }

    @Test
    fun `cancelling the caller cancels the call at once`() = runBlocking {
        val press = async(Dispatchers.IO) { tmdbGet(url(5), TOKEN, client) }
        assertTrue("the request reached the server", slowStarted.await(5, TimeUnit.SECONDS))
        delay(50)
        val began = System.nanoTime()
        withTimeout(2_000) {
            press.cancel()
            press.join()
        }
        val tookMs = (System.nanoTime() - began) / 1_000_000
        assertTrue(press.isCancelled)
        assertTrue("cancelled in $tookMs ms", tookMs < 1_000)
        assertEquals("the call itself was cancelled, not left running", 1, callsCancelled)
    }

    private companion object {
        /** Shaped like a TMDB API Read Access Token; not a real one. */
        const val TOKEN = "eyJhbGciOiJIUzI1NiJ9.eyJ0ZXN0Ijp0cnVlfQ.c2lnbmF0dXJlLW5vdC1yZWFs"
    }
}
