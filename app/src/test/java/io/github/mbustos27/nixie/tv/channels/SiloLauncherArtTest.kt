// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.channels

import io.github.glacier_jellyfin.androidtv.core.data.media.HomeScreenContent
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeScreenTitle
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * TV 1.1 (B): the launcher keeps the picture addresses it was given, and Silo's expire; the rows are written again a
 * little before the first of them does. A Jellyfin server's pictures carry no signature: nothing is scheduled.
 */
class SiloLauncherArtTest {
    private val now = 1_900_000_000_000L

    private fun title(poster: String?, thumb: String? = null) = HomeScreenTitle(
        MediaItem(
            id = UUID.randomUUID(),
            kind = ItemKind.Movie,
            title = "Film",
            sortName = null,
            year = null,
            communityRating = null,
            officialRating = null,
            runtimeMinutes = null,
            genres = emptyList(),
            overview = null,
            parentTitle = null,
            seasonNumber = null,
            episodeNumber = null,
            progress = null,
            remainingMinutes = null,
            unwatchedCount = null,
            isFavorite = false,
            played = false,
            childCount = null,
            quality = null,
            posterUrl = poster,
            thumbUrl = thumb,
            backdropUrl = null,
        ),
        durationMs = null,
        lastPlayedAt = null,
    )

    private fun content(vararg titles: HomeScreenTitle) =
        HomeScreenContent("s1", "u1", titles.take(1), titles.drop(1), emptyList())

    private fun signed(endsInMs: Long) =
        "http://127.0.0.1:8290/api/v2/artwork/a/w500.png?exp=${(now + endsInMs) / 1000}&sig=abc"

    @Test
    fun `the rows are written again before the first signed picture expires`() {
        val hour = 3_600_000L
        val content = content(title(signed(5 * hour)), title(signed(24 * hour), thumb = signed(2 * hour)))
        assertEquals(2 * hour - SiloLauncherArt.MARGIN_MS, SiloLauncherArt.refreshInMs(content, now))
    }

    @Test
    fun `never sooner than a while, even for a picture about to expire`() {
        val content = content(title(signed(60_000)))
        assertEquals(SiloLauncherArt.SOONEST_MS, SiloLauncherArt.refreshInMs(content, now))
    }

    @Test
    fun `a Jellyfin server's pictures schedule nothing`() {
        val jellyfin = "http://192.0.2.1:8096/Items/abc/Images/Primary?tag=xyz&maxWidth=500"
        assertNull(SiloLauncherArt.refreshInMs(content(title(jellyfin), title(null)), now))
        assertNull(SiloLauncherArt.endsAtMs("not a url"))
    }
}
