// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.jellyfin

import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV 1.1 (S0, the review's Major 2): a TV whose name OkHttp can't put in a header still finds and signs in to Silo. */
class HeaderTextTest {

    @Test
    fun `a name becomes printable ASCII, accents dropped, nothing left is the fallback`() {
        assertEquals("Kuche", HeaderText.ascii("Küche"))
        assertEquals("Salon de Ines", HeaderText.ascii("Salón de Inés"))
        assertEquals("Living room", HeaderText.ascii("Living room"))
        assertEquals("Kuche", HeaderText.ascii("Küche 客厅"))
        assertEquals("Nixie for TV", HeaderText.ascii("客厅"))
        assertEquals("ab", HeaderText.ascii("a\tb\u0000"))
    }

    @Test
    fun `Silo's address is recognised from a TV named in another script`() = runBlocking {
        var seen: String? = null
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/api/v2/system/info") { x ->
                seen = x.requestHeaders.getFirst("X-Silo-Device-Name")
                val body = """{"api_major":2,"server_version":"x"}""".toByteArray()
                x.responseHeaders.add("Content-Type", "application/json")
                x.sendResponseHeaders(200, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            start()
        }
        try {
            val api = SiloApi(OkHttpClient(), "http://127.0.0.1:${server.address.port}", "dev-1", "Küche 客厅")
            assertTrue(api.detect())
            assertEquals("Kuche", seen)
        } finally {
            server.stop(0)
        }
    }
}
