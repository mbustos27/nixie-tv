// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.home.continueSubtitle
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.2.1 (desktop 1.12.3): a Continue watching card's second line. Silo's Continue Watching row holds next episodes
 * too (its Next Up mode "combined"): one says "Next episode" where a title under way says its time left.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContinueSubtitleTest {

    @get:Rule
    val compose = createComposeRule()

    private fun episode(
        season: Int,
        number: Int,
        positionMs: Long = 0,
        left: Int? = null,
        played: Boolean = false,
    ) = MediaItem(
        id = UUID(7, number.toLong()),
        kind = ItemKind.Episode,
        title = "Thaw",
        sortName = null,
        year = 2024,
        communityRating = null,
        officialRating = null,
        runtimeMinutes = 45,
        genres = emptyList(),
        overview = null,
        parentTitle = "Harbor Lights",
        seasonNumber = season,
        episodeNumber = number,
        progress = if (positionMs > 0) 0.3f else null,
        remainingMinutes = left,
        resumePositionMs = positionMs,
        unwatchedCount = null,
        isFavorite = false,
        played = played,
        childCount = null,
        quality = null,
        posterUrl = null,
        thumbUrl = null,
        backdropUrl = null,
    )

    @Test
    fun aNextEpisodeSaysNextEpisode_whereATitleUnderWaySaysItsTimeLeft() {
        val lines = mutableListOf<String>()
        compose.setContent {
            lines += continueSubtitle(episode(3, 4, positionMs = 600_000, left = 31))
            lines += continueSubtitle(episode(2, 1))
            lines += continueSubtitle(episode(1, 5, positionMs = 60_000, left = 40, played = true)) // watched again
        }
        compose.waitForIdle()
        assertEquals(
            listOf("S3 E4 · 31 min left", "S2 E1 · Next episode", "S1 E5 · 40 min left"),
            lines.take(3),
        )
    }
}
