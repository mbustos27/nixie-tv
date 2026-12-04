// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (S0): the UUID of a native Silo id is the very UUID Silo's Jellyfin layer gives it, by desktop Nixie 1.11's
 * codec (fluentfin-mpv `SiloIdsTests.cs`, ported test for test). [QA_SERVER] is desktop's fixture: the local QA
 * server's own answers of 2026-12-01, every native id (8290) beside the layer's UUID for it (8296), 42 of 42. Both apps
 * agree on all of them byte for byte.
 */
class SiloIdsTest {
    private val folder: File = Files.createTempDirectory("nixie-siloids").toFile()

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    @Test
    fun `a native id is the layer's UUID on the QA server, all 42`() {
        // 7 films, 2 series, 11 episodes, 5 seasons, 3 libraries, 6 people, 2 genres, 4 studios, 1 file: 41, and the user
        assertEquals(41, QA_SERVER.size)
        for ((kind, native, layer) in QA_SERVER) {
            assertEquals("$kind $native", UUID.fromString(dashed(layer)), SiloIds.compat(kind, native))
        }
        assertEquals(UUID.fromString(dashed(PROFILE_USER)), SiloIds.profileUser(PROFILE_ACCOUNT, PROFILE_ID))
    }

    @Test
    fun `the layer's UUID decodes to the native id unless it is name-based`() {
        for ((kind, native, layer) in QA_SERVER) {
            val decoded = SiloIds.decode(UUID.fromString(dashed(layer)))
            if (kind == SiloIdKind.Genre || kind == SiloIdKind.Studio) {
                assertNull("$native: a name, only the saved map knows it", decoded)
            } else {
                assertEquals(kind to native, decoded)
            }
        }
    }

    @Test
    fun `the other forms pack and come back`() {
        val cases = listOf(
            // an IMDb id keeps its leading zero (the digit count), and comes back with its "tt"
            Triple(SiloIdKind.Item, "movie-imdb-tt0944947", "02c00207-b3d6-3900-0000-000000000000"),
            // a local title: its 14 hash bytes as they are
            Triple(SiloIdKind.Item, "local-0123456789abcdef0123456789ab", "02c40123-4567-89ab-cdef-0123456789ab"),
            // an episode number over 127 takes two varint bytes
            Triple(SiloIdKind.Item, "episode-tvdb-81189-1-200", "02c30305-a5fa-0401-c801-000000000000"),
            // a TMDb season
            Triple(SiloIdKind.Season, "season-tmdb-1399-0", "04c20104-f70a-0000-0000-000000000000"),
            // a legacy numeric content id: the number form
            Triple(SiloIdKind.Item, "12345", "02000000-0000-0000-0000-000000003039"),
        )
        for ((kind, native, uuid) in cases) {
            assertEquals(native, UUID.fromString(uuid), SiloIds.compat(kind, native))
            assertEquals(kind to native, SiloIds.decode(UUID.fromString(uuid)))
        }
    }

    @Test
    fun `what does not pack is name-based and needs the map`() {
        // desktop's values, from a second, separate implementation of the rule (Silo never writes such ids)
        val cases = mapOf(
            "movie-tmdb-99999999999999999999" to "d1bc130e-36eb-5a79-b402-1955873ed02e",
            "episode-tvdb-1000000000000000000-300-300" to "447c4661-096f-5b9d-a5d7-4287441a8e56",
            "movie:heat-1995" to "7f8ad541-99ff-5684-87ca-7458b33157ac",
            "movie-TMDB-603" to "87c05431-fd93-5db2-8cd9-fc13906f0ae2",
        )
        for ((native, uuid) in cases) {
            val id = SiloIds.compat(SiloIdKind.Item, native)
            assertEquals(native, UUID.fromString(uuid), id)
            assertNull(SiloIds.decode(id))
        }
    }

    @Test
    fun `a collection is a number or a name, as Silo's codec takes every kind`() {
        val numbered = SiloIds.compat(SiloIdKind.Collection, "1")
        assertEquals(UUID.fromString("0a000000-0000-0000-0000-000000000001"), numbered)
        assertEquals(SiloIdKind.Collection to "1", SiloIds.decode(numbered))

        val ulid = SiloIds.compat(SiloIdKind.Collection, "01J9Z8C3W4R5T6Y7U8I9O0P1Q2")
        assertEquals(5, ulid.version())
        assertNull(SiloIds.decode(ulid))
        assertNotEquals(SiloIds.compat(SiloIdKind.Genre, "01J9Z8C3W4R5T6Y7U8I9O0P1Q2"), ulid) // each kind its own namespace
        val ids = SiloIdMap(folder, "server-a")
        assertEquals(ulid, ids.remember(SiloIdKind.Collection, "01J9Z8C3W4R5T6Y7U8I9O0P1Q2"))
        assertEquals("01J9Z8C3W4R5T6Y7U8I9O0P1Q2", ids.toNative(ulid, SiloIdKind.Collection))
    }

    @Test
    fun `a canonical id comes back as it is, a hand-made form as its canonical one`() {
        for ((kind, canonical) in listOf(
            SiloIdKind.Item to "movie-tmdb-007",
            SiloIdKind.Item to "series-imdb-tt0944947",
            SiloIdKind.Item to "episode-tvdb-73587-0-10",
            SiloIdKind.Season to "season-tvdb-73587-12",
            SiloIdKind.Item to "local-00ff00ff00ff00ff00ff00ff00ff",
        )) {
            assertEquals(kind to canonical, SiloIds.decode(SiloIds.compat(kind, canonical)))
        }
        for ((handMade, canonical) in listOf(
            "episode-tvdb-73587-01-02" to "episode-tvdb-73587-1-2",
            "movie-imdb-TT0944947" to "movie-imdb-tt0944947",
            "local-00FF00FF00FF00FF00FF00FF00FF" to "local-00ff00ff00ff00ff00ff00ff00ff",
        )) {
            assertEquals(SiloIds.compat(SiloIdKind.Item, canonical), SiloIds.compat(SiloIdKind.Item, handMade))
            assertEquals(SiloIdKind.Item to canonical, SiloIds.decode(SiloIds.compat(SiloIdKind.Item, handMade)))
        }
        // a provider id's leading zero is kept, so it is another id
        assertNotEquals(
            SiloIds.compat(SiloIdKind.Item, "movie-tmdb-007"),
            SiloIds.compat(SiloIdKind.Item, "movie-tmdb-7"),
        )
        assertEquals(
            SiloIds.compat(SiloIdKind.Item, "movie-tmdb-603"),
            SiloIds.compat(SiloIdKind.Item, " movie-tmdb-603 "),
        )
    }

    @Test
    fun `a UUID that is not Silo's decodes to nothing`() {
        assertNull(SiloIds.decode(UUID.fromString("aaaaaaaa-1111-0000-0000-000000000110")))
        assertNull(SiloIds.decode(UUID.randomUUID()))
        assertNull(SiloIds.decode(SiloIds.compat(SiloIdKind.Item, "movie:heat-1995")))
    }

    @Test
    fun `the name-based ids are saved per server and read back after a restart`() {
        val first = SiloIdMap(folder, "server-a")
        val action = first.remember(SiloIdKind.Genre, "Action")
        val studio = first.remember(SiloIdKind.Studio, "Silver Pictures")
        val film = first.remember(SiloIdKind.Item, "movie-tmdb-603") // decodes by itself: not kept
        assertEquals(2, first.count)
        first.flush()

        val again = SiloIdMap(folder, "server-a")
        assertEquals(2, again.count)
        assertEquals("Action", again.toNative(action, SiloIdKind.Genre))
        assertEquals("Silver Pictures", again.toNative(studio, SiloIdKind.Studio))
        assertEquals("movie-tmdb-603", again.toNative(film, SiloIdKind.Item))
        assertNull(again.toNative(action, SiloIdKind.Studio))

        val other = SiloIdMap(folder, "server-b")
        assertEquals(0, other.count)
        assertNull(other.toNative(action))
        assertEquals("movie-tmdb-603", other.toNative(film, SiloIdKind.Item))
    }

    @Test
    fun `the file names nothing about the server, and an entry that is not its own id is left out`() {
        val ids = SiloIdMap(folder, "https://silo.example:8090")
        val action = ids.remember(SiloIdKind.Genre, "Action")
        ids.remember(SiloIdKind.Genre, "Comedy")
        ids.flush()
        val file = folder.listFiles()!!.single()
        assertFalse(file.name.contains("silo", ignoreCase = true))
        assertFalse(file.readText().contains("example", ignoreCase = true))

        file.writeText(file.readText().replace("\"Action\"", "\"Drama\""))
        val read = SiloIdMap(folder, "https://silo.example:8090")
        assertEquals(1, read.count)
        assertNull(read.toNative(action))
    }

    @Test
    fun `desktop's file format reads here, so both apps' maps are one shape`() {
        val action = SiloIds.compat(SiloIdKind.Genre, "Action")
        SiloIdMap(folder, "server-a").run {
            remember(SiloIdKind.Genre, "Action")
            flush()
        }
        val text = folder.listFiles()!!.single().readText()
        assertEquals("""{"V":1,"Ids":{"${action.toString().replace("-", "")}":{"K":6,"V":"Action"}}}""", text)
    }

    @Test
    fun `an unreadable map is an empty one and is made again`() {
        val ids = SiloIdMap(folder, "server-a")
        ids.remember(SiloIdKind.Genre, "Action")
        ids.flush()
        folder.listFiles()!!.single().writeText("{ not json")
        val read = SiloIdMap(folder, "server-a")
        assertEquals(0, read.count)
        val action = read.remember(SiloIdKind.Genre, "Action")
        read.flush()
        assertEquals("Action", SiloIdMap(folder, "server-a").toNative(action, SiloIdKind.Genre))
    }

    @Test
    fun `a damaged entry is left out and the rest of the map reads`() {
        for (damaged in listOf("null", """{"K":6}""", """{"K":99,"V":"Drama"}""", """{"V":"Drama"}""")) {
            folder.listFiles()?.forEach { it.delete() }
            val ids = SiloIdMap(folder, "server-a")
            val action = ids.remember(SiloIdKind.Genre, "Action")
            ids.flush()
            val file = folder.listFiles()!!.single()
            file.writeText(
                file.readText().replace("\"Ids\":{", "\"Ids\":{\"00000000000000000000000000000001\":$damaged,"),
            )
            val read = SiloIdMap(folder, "server-a")
            assertEquals(damaged, 1, read.count)
            assertEquals("Action", read.toNative(action, SiloIdKind.Genre))
        }
    }

    @Test
    fun `two flushes at once never lose a name on disk`() {
        val ids = SiloIdMap(folder, "server-a")
        ids.remember(SiloIdKind.Genre, "Action")
        val copied = CountDownLatch(1)
        val release = CountDownLatch(1)
        ids.beforeWrite = {
            ids.beforeWrite = null // only the first flush waits
            copied.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        val first = thread { ids.flush() } // copies {Action}, then waits before writing
        assertTrue(copied.await(10, TimeUnit.SECONDS))
        val comedy = ids.remember(SiloIdKind.Genre, "Comedy")
        val second = thread { ids.flush() } // with no lock it would write first, then the first flush over it
        Thread.sleep(300)
        release.countDown()
        first.join()
        second.join()
        assertEquals("Comedy", SiloIdMap(folder, "server-a").toNative(comedy, SiloIdKind.Genre))
    }

    @Test
    fun `a map made to save itself does so a moment after a new name`() {
        val ids = SiloIdMap(folder, "server-a", autoFlushMs = 50)
        val action = ids.remember(SiloIdKind.Genre, "Action")
        val end = System.currentTimeMillis() + 5_000
        fun saved() = folder.listFiles().orEmpty().any { it.name.endsWith(".json") }
        while (!saved() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals("Action", SiloIdMap(folder, "server-a").toNative(action, SiloIdKind.Genre))
    }

    @Test
    fun `a map that saves itself tries a failed save again by itself`() {
        val ids = SiloIdMap(folder, "server-a", autoFlushMs = 20).apply { retryMs = 50 }
        var failures = 0
        ids.beforeWrite = {
            ids.beforeWrite = null // only the first write fails
            failures++
            throw java.io.IOException("disk full")
        }
        val action = ids.remember(SiloIdKind.Genre, "Action") // no new name comes after it
        val end = System.currentTimeMillis() + 5_000
        fun saved() = folder.listFiles().orEmpty().any { it.name.endsWith(".json") }
        while (!saved() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals(1, failures)
        assertEquals("Action", SiloIdMap(folder, "server-a").toNative(action, SiloIdKind.Genre))
    }

    @Test
    fun `a flush with nothing new writes nothing`() {
        val ids = SiloIdMap(folder, "server-a")
        ids.remember(SiloIdKind.Item, "movie-tmdb-603")
        ids.flush()
        assertTrue(folder.listFiles().isNullOrEmpty())
    }

    private fun dashed(text: String): String = if (text.length == 32) {
        "${text.substring(
            0,
            8,
        )}-${text.substring(8, 12)}-${text.substring(12, 16)}-${text.substring(16, 20)}-${text.substring(20)}"
    } else {
        text
    }

    private companion object {
        /** Desktop's `SiloIdsTests.QaServer`, row for row. */
        val QA_SERVER = listOf(
            Triple(SiloIdKind.Item, "movie-tmdb-194", "02c00103-c201-0000-0000-000000000000"),
            Triple(SiloIdKind.Item, "movie-tmdb-10378", "02c00105-8a51-0000-0000-000000000000"),
            Triple(SiloIdKind.Item, "movie-tmdb-604", "02c00103-dc04-0000-0000-000000000000"),
            Triple(SiloIdKind.Item, "movie-tmdb-603", "02c00103-db04-0000-0000-000000000000"),
            Triple(SiloIdKind.Item, "movie-tmdb-10331", "02c00105-db50-0000-0000-000000000000"),
            Triple(SiloIdKind.Item, "movie-tmdb-45745", "02c00105-b1e5-0200-0000-000000000000"),
            Triple(SiloIdKind.Item, "movie-tmdb-133701", "02c00106-c594-0800-0000-000000000000"),
            Triple(SiloIdKind.Item, "series-tvdb-73587", "02c10305-f3be-0400-0000-000000000000"),
            Triple(SiloIdKind.Item, "series-tvdb-405920", "02c10306-a0e3-1800-0000-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-73587-0-1", "02c30305-f3be-0400-0100-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-73587-1-1", "02c30305-f3be-0401-0100-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-73587-1-2", "02c30305-f3be-0401-0200-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-73587-1-3", "02c30305-f3be-0401-0300-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-73587-2-1", "02c30305-f3be-0402-0100-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-73587-2-2", "02c30305-f3be-0402-0200-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-405920-1-1", "02c30306-a0e3-1801-0100-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-405920-1-2", "02c30306-a0e3-1801-0200-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-405920-1-13", "02c30306-a0e3-1801-0d00-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-405920-1-14", "02c30306-a0e3-1801-0e00-000000000000"),
            Triple(SiloIdKind.Item, "episode-tvdb-405920-2-1", "02c30306-a0e3-1802-0100-000000000000"),
            Triple(SiloIdKind.Season, "season-tvdb-73587-0", "04c20305-f3be-0400-0000-000000000000"),
            Triple(SiloIdKind.Season, "season-tvdb-73587-1", "04c20305-f3be-0401-0000-000000000000"),
            Triple(SiloIdKind.Season, "season-tvdb-73587-2", "04c20305-f3be-0402-0000-000000000000"),
            Triple(SiloIdKind.Season, "season-tvdb-405920-1", "04c20306-a0e3-1801-0000-000000000000"),
            Triple(SiloIdKind.Season, "season-tvdb-405920-2", "04c20306-a0e3-1802-0000-000000000000"),
            Triple(SiloIdKind.Library, "1", "01000000-0000-0000-0000-000000000001"),
            Triple(SiloIdKind.Library, "2", "01000000-0000-0000-0000-000000000002"),
            Triple(SiloIdKind.Library, "3", "01000000-0000-0000-0000-000000000003"),
            Triple(SiloIdKind.Person, "154015671959727213", "08000000-0000-0000-0223-2c700900ac6d"),
            Triple(SiloIdKind.Person, "154015671959792749", "08000000-0000-0000-0223-2c700901ac6d"),
            Triple(SiloIdKind.Person, "154015671959858285", "08000000-0000-0000-0223-2c700902ac6d"),
            Triple(SiloIdKind.Person, "154015671959923821", "08000000-0000-0000-0223-2c700903ac6d"),
            Triple(SiloIdKind.Person, "154015671960054893", "08000000-0000-0000-0223-2c700905ac6d"),
            Triple(SiloIdKind.Person, "154015672248740973", "08000000-0000-0000-0223-2c701a3aac6d"),
            Triple(SiloIdKind.Genre, "Action", "9e69c42d-b5b1-5dfe-813a-cf37c162c200"),
            Triple(SiloIdKind.Genre, "Science Fiction", "24e573e1-abb8-5da1-8816-768ffeca4a76"),
            Triple(SiloIdKind.Studio, "Village Roadshow Pictures", "484235c0-6f89-5677-80e4-82a37f2bcc49"),
            Triple(SiloIdKind.Studio, "Groucho II Film Partnership", "ed9bc71b-65db-5d3c-a3c0-e255751d25a3"),
            Triple(SiloIdKind.Studio, "Silver Pictures", "c0390c82-d758-5496-8265-0f248a91ebc9"),
            Triple(SiloIdKind.Studio, "Warner Bros. Pictures", "4d2b32d2-1813-544b-bf96-46e786571d08"),
            // a version's media source: the layer sends it in the 32-digit form
            Triple(SiloIdKind.MediaSource, "2", "03000000000000000000000000000002"),
        )

        /** The 42nd: the profile's user (desktop's `AProfilesUser_IsTheLayersUserId`). */
        const val PROFILE_ACCOUNT = "2"
        const val PROFILE_ID = "564f6caf-9315-4506-b50c-17f78cfd7ffb"
        const val PROFILE_USER = "1ae3c117f47c56338adcca34dccff020"
    }
}
