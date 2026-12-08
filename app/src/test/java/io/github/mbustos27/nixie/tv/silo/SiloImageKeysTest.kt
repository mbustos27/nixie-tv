// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import android.app.Application
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.sun.net.httpserver.HttpServer
import io.github.glacier_jellyfin.androidtv.GlacierApplication
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TV 1.1 (S0): the app's own image loader (GlacierApplication's) against a local server. A Silo picture signed again
 * (a new `exp` and `sig`) is the same picture: found in the memory cache, and by a new loader in the disk cache, with no
 * second request. A Jellyfin picture keeps Coil's own keys: another query is another picture.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SiloImageKeysTest {
    private lateinit var server: HttpServer
    private lateinit var serving: ExecutorService
    private lateinit var main: ExecutorCoroutineDispatcher
    private val asked = CopyOnWriteArrayList<String>()

    @Before
    fun setUp() {
        main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(main)
        serving = Executors.newCachedThreadPool()
        server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            executor = serving
            createContext("/") { exchange ->
                asked += exchange.requestURI.toString()
                exchange.responseHeaders.add("Content-Type", "image/png")
                exchange.sendResponseHeaders(200, PNG.size.toLong())
                exchange.responseBody.use { it.write(PNG) }
            }
            start()
        }
    }

    @After
    fun tearDown() {
        server.stop(0)
        serving.shutdownNow()
        Dispatchers.resetMain()
        main.close()
    }

    private val base get() = "http://127.0.0.1:${server.address.port}"

    @Test
    fun `a picture signed again is one entry in memory and on disk`() = runBlocking(Dispatchers.IO) {
        val context = RuntimeEnvironment.getApplication()
        val picture = "$base/api/v2/images/p/medium/${UUID.randomUUID()}.png?w=480"
        val first = GlacierApplication().newImageLoader(context)
        val one = first.execute(ImageRequest.Builder(context).data("$picture&exp=100&sig=AAA").size(200, 300).build())
        val two = first.execute(ImageRequest.Builder(context).data("$picture&exp=200&sig=BBB").size(200, 300).build())
        assertTrue(one is SuccessResult && two is SuccessResult)
        assertEquals((one as SuccessResult).memoryCacheKey, (two as SuccessResult).memoryCacheKey)
        assertEquals("asked once: $asked", 1, asked.size)

        // a new start: memory is empty, the disk keeps the picture under its stable address
        val again = GlacierApplication().newImageLoader(context)
        val three = again.execute(ImageRequest.Builder(context).data("$picture&exp=300&sig=CCC").size(200, 300).build())
        assertTrue(three is SuccessResult)
        assertEquals("still asked once: $asked", 1, asked.size)
    }

    @Test
    fun `the disk cache these checks read is this build's own, not one every test run on the PC shares`() {
        // TV 1.2 (checks): Coil's one disk cache per JVM sits under java.io.tmpdir. In the user's temp folder every
        // worktree's test run shared it, and one run could wipe or lock it under another (the integration's failures
        // of the test above and PosterOnceTest). app/build.gradle.kts gives the test JVM its own temp folder.
        val loader = GlacierApplication().newImageLoader(RuntimeEnvironment.getApplication())
        val cache = checkNotNull(loader.diskCache).directory.toFile().canonicalFile
        val build = File("build").canonicalFile
        assertTrue("the disk cache is under $build: $cache", cache.startsWith(build))
    }

    @Test
    fun `a Jellyfin picture keeps Coil's own keys`() = runBlocking(Dispatchers.IO) {
        val context = RuntimeEnvironment.getApplication()
        val item = UUID.randomUUID()
        val loader = GlacierApplication().newImageLoader(context)
        for (tag in listOf("a", "b")) {
            val url = "$base/Items/$item/Images/Primary?tag=$tag&maxWidth=480"
            loader.execute(ImageRequest.Builder(context).data(url).size(200, 300).build())
        }
        assertEquals("another tag is another picture: $asked", 2, asked.size)
    }

    @Test
    fun `an unsigned picture on another host loads as Silo gave it, with no Authorization header`() =
        runBlocking(Dispatchers.IO) {
            // TV 1.2 (checks, queue 5; desktop 1.12.1's blank posters): Silo may give a picture's absolute address on
            // another host, unsigned. It reaches the loader as it is and loads with no credential, and Silo isn't asked.
            val artHeaders = CopyOnWriteArrayList<Set<String>>()
            val art = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
                executor = serving
                createContext("/") { exchange ->
                    artHeaders += exchange.requestHeaders.keys.map { it.lowercase() }.toSet()
                    exchange.responseHeaders.add("Content-Type", "image/png")
                    exchange.sendResponseHeaders(200, PNG.size.toLong())
                    exchange.responseBody.use { it.write(PNG) }
                }
                start()
            }
            val folder = Files.createTempDirectory("nixie-image-host").toFile()
            try {
                val elsewhere = "http://localhost:${art.address.port}/t/p/w500/${UUID.randomUUID()}.png"
                val card = SiloCard(contentId = "movie-tmdb-603", type = "movie", title = "Film", posterUrl = elsewhere)
                val item = SiloMapper(base, SiloIdMap(folder, "srv-1")).item(card)
                assertEquals("as Silo gave it", elsewhere, item.posterUrl)

                val context = RuntimeEnvironment.getApplication()
                val loader = GlacierApplication().newImageLoader(context)
                val result = loader.execute(ImageRequest.Builder(context).data(item.posterUrl).size(200, 300).build())
                assertTrue("loaded: $result", result is SuccessResult)
                assertEquals("the other host asked once", 1, artHeaders.size)
                assertFalse("no Authorization header", "authorization" in artHeaders.single())
                assertTrue("nothing asked of Silo: $asked", asked.isEmpty())
            } finally {
                art.stop(0)
                folder.deleteRecursively()
            }
        }

    private companion object {
        /** A 1 x 1 PNG. */
        val PNG: ByteArray = Base64.getDecoder()
            .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=")
    }
}
