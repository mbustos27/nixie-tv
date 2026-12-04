// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.media.forVersion
import io.github.glacier_jellyfin.androidtv.core.data.playback.MediaSegment
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentKind
import io.github.glacier_jellyfin.androidtv.core.data.playback.SegmentPolicy
import io.github.mbustos27.nixie.tv.data.play.NixiePlaySettings
import io.github.mbustos27.nixie.tv.data.skips.HttpGet
import io.github.mbustos27.nixie.tv.data.skips.IntroOnline
import io.github.mbustos27.nixie.tv.data.skips.LearnedSkipStore
import io.github.mbustos27.nixie.tv.data.skips.SegmentSource
import io.github.mbustos27.nixie.tv.data.skips.SkipChain
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1 (C): Silo's own skip markers in SkipChain. On a Silo profile the played file's intro, credits, recap and
 * preview come from `watch/{id}` and count as the server's; the chapters and a learned skip still fill what they lack.
 */
class SiloSkipsTest {
    private val bed = SiloDetailsBed()

    @After
    fun tearDown() = bed.close()

    private fun chain() = SkipChain(
        playSettings = { NixiePlaySettings() },
        playSettingsNow = { NixiePlaySettings() },
        profile = { "srv-1" to "user" },
        showIds = { null },
        store = LearnedSkipStore(null),
        online = IntroOnline(HttpGet { _, _, _ -> error("nothing is asked online here") }, "NixieTV/test"),
        siloMarkers = SiloSkips.feed(bed.manager),
    )

    @Test
    fun `the played file's markers from watch are the server's skips, and a chapter fills the recap`() = runBlocking {
        bed.answer("/api/v2/catalog/items/episode-tvdb-73587-1-2", EPISODE)
        bed.answer(
            "/api/v2/watch/episode-tvdb-73587-1-2",
            """{"content_id":"episode-tvdb-73587-1-2","versions":[
                {"file_id":"9","duration_seconds":1400,"intro":{},"credits":{},"marker_segments":[]},
                {"file_id":"10","duration_seconds":1400,"intro":{"start":45,"end":90},"credits":{"start":1300},"recap":{},"marker_segments":[]}]}""",
        )
        val page = bed.details.details(bed.id(SiloIdKind.Item, "episode-tvdb-73587-1-2"))
        // the second version picked, as the page's version chips and the player pick one (the review's Major 1)
        val second = page.forVersion(page.versions[1].id)

        val skips = chain().withLocalSources(second, emptyList(), SegmentPolicy())

        assertEquals(
            listOf(
                MediaSegment(SegmentKind.Recap, 0, 40_000, SegmentSource.Chapters),
                MediaSegment(SegmentKind.Intro, 45_000, 90_000),
                MediaSegment(SegmentKind.Outro, 1_300_000, 1_400_000),
            ),
            skips,
        )
        assertTrue(bed.reads().contains("/api/v2/watch/episode-tvdb-73587-1-2"))
        assertEquals(emptyList<String>(), bed.trips())
    }

    @Test
    fun `every occurrence counts - two credits - and a file with none, or a failed read, skips nothing of Silo's`() =
        runBlocking {
            val two = SiloSkips.of(
                SiloVersionFacts(
                    fileId = "9",
                    durationSeconds = 1400.0,
                    intro = SiloSpan(start = 1.0, end = 2.0),
                    markerSegments = listOf(
                        SiloMarkerSegment("credits", 1200.0, 1250.0),
                        SiloMarkerSegment("credits", 1300.0, null),
                        SiloMarkerSegment("intro", 30.0, 80.0),
                    ),
                ),
            )
            assertEquals(
                listOf(SegmentKind.Intro to 30_000L, SegmentKind.Outro to 1_200_000L, SegmentKind.Outro to 1_300_000L),
                two.map { it.kind to it.startMs },
            )
            assertEquals(1_400_000L, two.last().endMs)

            bed.answer("/api/v2/catalog/items/episode-tvdb-73587-1-2", EPISODE)
            bed.silo.routes["GET /api/v2/watch/episode-tvdb-73587-1-2"] = { FakeSilo.problem(500, "internal") }
            val page = bed.details.details(bed.id(SiloIdKind.Item, "episode-tvdb-73587-1-2"))
            assertEquals(
                listOf(SegmentKind.Recap),
                chain().withLocalSources(page, emptyList(), SegmentPolicy()).map { it.kind },
            )
        }

    @Test
    fun `desktop's rules - an intro without a start starts at zero, credits without an end run to the end, an empty marker is none`() {
        val rules = SiloSkips.of(
            SiloVersionFacts(
                fileId = "9",
                duration = 600.0,
                intro = SiloSpan(end = 60.0),
                credits = SiloSpan(startSeconds = 550.0),
                recap = SiloSpan(),
                preview = SiloSpan(start = 590.0, end = 580.0),
            ),
        )
        assertEquals(
            listOf(MediaSegment(SegmentKind.Intro, 0, 60_000), MediaSegment(SegmentKind.Outro, 550_000, 600_000)),
            rules,
        )
        val noLength = SiloSkips.of(SiloVersionFacts(fileId = "9", credits = SiloSpan(start = 550.0)))
        assertTrue("credits with no end and no length are none", noLength.isEmpty())
    }

    companion object {
        val EPISODE = """
            {"content_id":"episode-tvdb-73587-1-2","type":"episode","title":"One for the Angels","series_id":"series-tvdb-73587",
             "season_number":1,"episode_number":2,"runtime":25,
             "versions":[{"file_id":"9","duration":1400,"chapters":[{"index":0,"title":"Recap","start_seconds":0},{"index":1,"title":"Story","start_seconds":40}]},
                         {"file_id":"10","duration":1400}]}
        """.trimIndent()
    }
}
