// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.jellyfin

import android.content.ContextWrapper
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.QuickConnectState
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.glacier_jellyfin.androidtv.core.jellyfin.SignInResult
import java.util.Collections
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.JellyfinOptions
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.HttpMethod
import org.jellyfin.sdk.api.client.RawResponse
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.sockets.SocketApi
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.0.2 (Silo): a server that answers 429 or 503 with `Retry-After` is told in words, once, and waited for within a
 * bound; it is never asked again in a loop. From the contract, not yet a live Silo (jellycompat-api.md: sign-in 429 and
 * 503 with Retry-After, Quick Connect Connect 429).
 */
class ServerBusyTest {

    private val paths = Collections.synchronizedList(mutableListOf<String>())

    /** What each request gets, by path ending, in order; the last answer repeats. */
    private val script = mutableMapOf<String, MutableList<Triple<Int, String, Map<String, List<String>>>>>()

    @After
    fun tearDown() = NixieRetryAfter.clear()

    private fun answer(
        path: String,
        status: Int,
        body: String = "{}",
        retryAfter: String? = null,
    ) {
        val headers = retryAfter?.let { mapOf("Retry-After" to listOf(it)) } ?: emptyMap()
        script.getOrPut(path) { mutableListOf() } += Triple(status, body, headers)
    }

    private val jellyfin = Jellyfin(
        JellyfinOptions(
            context = ContextWrapper(null),
            clientInfo = ClientInfo("Nixie for TV", "test"),
            deviceInfo = DeviceInfo(id = "install", name = "Test TV"),
            apiClientFactory = NixieTimedApiClient.wrap(Factory()),
            socketConnectionFactory = SocketConnectionFactory { _, _ -> error("no sockets here") },
            minimumServerVersion = Jellyfin.minimumVersion,
        ),
    )

    private val server = ServerInfo(
        id = "0123456789abcdef0123456789abcdef",
        name = "T",
        address = "http://t.invalid",
        version = "12.1.0",
    )

    private fun authenticator() = Authenticator(jellyfin).also { it.pollInterval = 10.milliseconds }

    @Test
    fun `a 429 on sign-in says how long, from the Retry-After header`() = runBlocking {
        answer("/Users/AuthenticateByName", 429, """{"Error":"TooManyRequests"}""", retryAfter = "7")
        val result = authenticator().signIn(server, "anna", "pw")
        val busy = (result as SignInResult.Busy).busy
        assertEquals(429, busy.status)
        assertEquals(7, busy.seconds)
        assertEquals(1, paths.count { it.endsWith("AuthenticateByName") }) // asked once, not again
    }

    @Test
    fun `a 503 without the header is busy too, with no number`() = runBlocking {
        answer("/Users/AuthenticateByName", 503)
        val busy = (authenticator().signIn(server, "anna", "pw") as SignInResult.Busy).busy
        assertEquals(503, busy.status)
        assertNull(busy.seconds)
    }

    @Test
    fun `a 401 is still a wrong password and a 500 still a failure`() = runBlocking {
        answer("/Users/AuthenticateByName", 401)
        assertEquals(SignInResult.InvalidCredentials, authenticator().signIn(server, "anna", "pw"))
        script.clear()
        answer("/Users/AuthenticateByName", 500)
        assertTrue(authenticator().signIn(server, "anna", "pw") is SignInResult.Failed)
    }

    @Test
    fun `Quick Connect waits out one 429 on a poll and goes on`() = runBlocking {
        quickConnectStart()
        answer("/QuickConnect/Connect", 429, retryAfter = "1")
        answer("/QuickConnect/Connect", 200, QUICK_CONNECT)
        answer("/Users/AuthenticateWithQuickConnect", 200, AUTHENTICATED)
        val begun = System.nanoTime()
        val states = authenticator().quickConnect(server).toList()
        assertTrue("signed in: $states", states.last() is QuickConnectState.Authorized)
        assertEquals(2, paths.count { it.endsWith("/Connect") })
        assertTrue("it waited the second it was told", System.nanoTime() - begun >= 900_000_000L)
    }

    @Test
    fun `Quick Connect gives up with the busy word after a few 429s, not a storm`() = runBlocking {
        quickConnectStart()
        answer("/QuickConnect/Connect", 429, retryAfter = "0")
        val failed = authenticator().quickConnect(server).toList().last() as QuickConnectState.Failed
        assertTrue(failed.cause is ServerBusyException)
        assertEquals(NixieRetryAfter.MAX_BUSY_POLLS + 1, paths.count { it.endsWith("/Connect") })
    }

    @Test
    fun `the interceptor notes the header of a 429 as OkHttp brings it in`() {
        val client = okhttp3.OkHttpClient.Builder()
            .addInterceptor(NixieRetryAfterInterceptor)
            .addInterceptor { chain ->
                okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(429)
                    .message("Too Many Requests").header("retry-after", "9").build()
            }
            .build()
        client.newCall(okhttp3.Request.Builder().url("http://t.invalid/").build()).execute().close()
        assertEquals(9, NixieRetryAfter.of(InvalidStatusException(429))?.seconds)
        assertNull("another status is not the one noted", NixieRetryAfter.of(InvalidStatusException(503))?.seconds)
    }

    /** TV 1.5.5: a 404 a proxy wrote (a web page) says nothing about a title; the server's own does. */
    @Test
    fun `a title's 404 is the server's word, unless it came as a web page`() {
        val gone = InvalidStatusException(404)
        assertTrue(NixieRetryAfter.saysGone(gone))
        assertTrue(NixieRetryAfter.saysGone(InvalidStatusException(410)))
        assertFalse(NixieRetryAfter.saysGone(InvalidStatusException(403)))
        NixieRetryAfter.note(404, mapOf("content-type" to listOf("text/html; charset=utf-8")))
        assertFalse(NixieRetryAfter.saysGone(gone))
        assertTrue("not noted for this one", NixieRetryAfter.saysGone(InvalidStatusException(410)))
        assertTrue("long after", NixieRetryAfter.saysGone(gone, now = System.currentTimeMillis() + 60_000))
        NixieRetryAfter.note(404, mapOf("Content-Type" to listOf("application/json")))
        assertTrue(NixieRetryAfter.saysGone(gone))
    }

    @Test
    fun `the wait is bounded, and a header that is not seconds is no number`() {
        val busy = ServerBusyException(429, 100_000)
        assertEquals(NixieRetryAfter.MOST_SECONDS, NixieRetryAfter.waitSeconds(busy))
        assertEquals(5, NixieRetryAfter.waitSeconds(ServerBusyException(503, null), floorSeconds = 5))
        assertNull(NixieRetryAfter.parse("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertEquals(3, NixieRetryAfter.parse(" 3 "))
    }

    private fun quickConnectStart() {
        answer("/QuickConnect/Enabled", 200, "true")
        answer("/QuickConnect/Initiate", 200, QUICK_CONNECT.replace("true", "false"))
    }

    private inner class Factory : ApiClientFactory {
        override fun create(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
            httpClientOptions: HttpClientOptions,
            socketConnectionFactory: SocketConnectionFactory,
        ): ApiClient = Client(baseUrl, accessToken, clientInfo, deviceInfo, httpClientOptions)
    }

    private inner class Client(
        override var baseUrl: String?,
        override var accessToken: String?,
        override var clientInfo: ClientInfo,
        override var deviceInfo: DeviceInfo,
        override val httpClientOptions: HttpClientOptions,
    ) : ApiClient() {
        override val webSocket: SocketApi get() = error("no sockets here")

        override fun update(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
        ) = Unit

        override suspend fun request(
            method: HttpMethod,
            pathTemplate: String,
            pathParameters: Map<String, Any?>,
            queryParameters: Map<String, Any?>,
            requestBody: Any?,
        ): RawResponse {
            paths += pathTemplate
            val answers = checkNotNull(script[pathTemplate]) { "unexpected $pathTemplate" }
            val (status, body, headers) = if (answers.size > 1) answers.removeAt(0) else answers.first()
            if (status !in 200..299) {
                // As the SDK's OkHttp client: the interceptor sees the answer, then the client throws, headers lost.
                NixieRetryAfter.note(status, headers)
                throw InvalidStatusException(status)
            }
            return RawResponse(body.toByteArray(), status, headers + ("Content-Type" to listOf("application/json")))
        }
    }

    private companion object {
        const val USER = """{"Name":"Someone","Id":"38a5a5bb-dc30-49a2-b175-1de0d1488c43","HasPassword":true,
            "HasConfiguredPassword":true,"HasConfiguredEasyPassword":false,"EnableAutoLogin":false}"""
        const val QUICK_CONNECT = """{"Authenticated":true,"Secret":"s","Code":"123456","DeviceId":"d",
            "DeviceName":"Test TV","AppName":"Nixie for TV","AppVersion":"test","DateAdded":"2026-11-21T10:00:00"}"""
        const val AUTHENTICATED =
            """{"User":$USER,"AccessToken":"token","ServerId":"0123456789abcdef0123456789abcdef"}"""
    }
}
