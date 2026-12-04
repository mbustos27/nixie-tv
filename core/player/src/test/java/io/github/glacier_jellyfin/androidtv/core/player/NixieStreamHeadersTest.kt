// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.glacier_jellyfin.androidtv.core.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Nixie (TV 1.1, D): GlacierPlayback's credential refresh rests on the stream's data source factory sharing its
 * request headers with every data source it made: the player keeps its data sources for the next range and segment,
 * so a refresh must reach them, not only new ones. GlacierPlayer.create hands [GlacierPlayback.nixieRefreshHeaders]
 * exactly this factory's setter.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@OptIn(UnstableApi::class)
class NixieStreamHeadersTest {
    private val seen = CopyOnWriteArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            seen += x.requestHeaders.getFirst("X-Stream-Key").orEmpty()
            val bytes = ByteArray(16)
            x.sendResponseHeaders(200, bytes.size.toLong())
            x.responseBody.use { it.write(bytes) }
        }
        start()
    }

    @After
    fun tearDown() = server.stop(0)

    private fun read(source: DefaultHttpDataSource) {
        source.open(DataSpec(Uri.parse("http://127.0.0.1:${server.address.port}/stream")))
        source.read(ByteArray(16), 0, 16)
        source.close()
    }

    @Test
    fun `a refresh reaches the data sources the player already holds`() {
        val factory = DefaultHttpDataSource.Factory().setDefaultRequestProperties(mapOf("X-Stream-Key" to "old"))
        val held = factory.createDataSource()
        read(held)
        val playback = GlacierPlaybackHeaders(factory)
        playback.refresh(mapOf("X-Stream-Key" to "fresh"))
        read(held)
        read(factory.createDataSource())
        assertEquals(listOf("old", "fresh", "fresh"), seen.toList())
    }

    /** What GlacierPlayer.create gives GlacierPlayback as `nixieHeaders`. */
    private class GlacierPlaybackHeaders(private val factory: DefaultHttpDataSource.Factory) {
        fun refresh(headers: Map<String, String>) {
            factory.setDefaultRequestProperties(headers)
        }
    }
}
