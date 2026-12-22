// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonSkippableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.designsystem.FocusScale
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierCard
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.library.GridEntry
import io.github.glacier_jellyfin.androidtv.library.GridEntryRuns
import io.github.glacier_jellyfin.androidtv.library.GridEntryTargets
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import java.time.Duration
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * TV 1.4 (grid): the library grid's cards compose again only when something of their own changes. On the owner's
 * 2 GB box a page that came in composed all ~60 cards on and around the screen again, and each focus move re-checked
 * every card's "restore here?" (a frame over 50 ms at each page and a slow frame at each press).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class GridSpeedTest {
    @get:Rule
    val compose = createComposeRule()

    private val films = List(6) { film("Film $it") }
    private val art = GridArtSizes(poster = 200, posterHeight = 300, wide = 320, wideHeight = 180)
    private val onFocused: (String, Int) -> Unit = { _, _ -> }
    private val onItem: (MediaItem) -> Unit = {}
    private val before = GridEntryRuns.count

    private fun targets() = GridEntryTargets(
        FocusRequester(),
        FocusRequester(),
        FocusRequester(),
        FocusRequester(),
        mutableStateOf(null),
        NixieRestoreMark(null),
    )

    @Test
    fun `a page that comes in composes no card already there`() {
        val targets = targets()
        var page by mutableIntStateOf(1)
        compose.setContent {
            GlacierTheme {
                // As LibraryScreen's grid: the page (the list's state) is read where the cards are laid out.
                val listed = films.take(3 * page)
                Row {
                    listed.forEachIndexed { index, item -> entry(item, index, index == listed.lastIndex, targets) }
                }
            }
        }
        compose.waitForIdle()
        val first = GridEntryRuns.count
        assertEquals("each card composed once", 3, first - before)

        page = 2
        compose.waitForIdle()
        // The three new cards, and the old last card, now no longer the list's last; the others not at all.
        assertEquals(4, GridEntryRuns.count - first)
    }

    @Test
    fun `moving the restore mark composes only the two cards it moved between`() {
        val targets = targets()
        compose.setContent {
            GlacierTheme {
                Row { films.forEachIndexed { index, item -> entry(item, index, index == films.lastIndex, targets) } }
            }
        }
        compose.waitForIdle()
        val first = GridEntryRuns.count

        compose.runOnIdle { targets.restoreMark.mark(films[2].id.toString()) }
        compose.waitForIdle()
        assertEquals("the card that takes the mark", 1, GridEntryRuns.count - first)

        compose.runOnIdle { targets.restoreMark.mark(films[2].id.toString()) } // the focus left from the same card
        compose.waitForIdle()
        assertEquals("the same mark again changes nothing", 1, GridEntryRuns.count - first)

        compose.runOnIdle { targets.restoreMark.mark(films[4].id.toString()) }
        compose.waitForIdle()
        assertEquals("the card that lost it and the one that took it", 3, GridEntryRuns.count - first)
    }

    @Test
    fun `a focused card zooms to the focus scale and back`() {
        compose.setContent {
            GlacierTheme {
                Column {
                    GlacierCard(onClick = {}) {
                        // Inside the card's zoom: its bounds on screen grow with it.
                        Box(Modifier.size(100.dp).onGloballyPositioned { inside = it }) { Text("Card") }
                    }
                    GlacierCard(onClick = {}, modifier = Modifier.size(100.dp)) { Text("Other") }
                }
            }
        }
        compose.waitForIdle()
        val rest = width()
        val zoom = NixieTheme.tokens.focusZoom.takeIf { !it.isNaN() } ?: FocusScale // the theme's own (Cinematic 1.1)

        // The zoom runs on the window's frames (the element's own coroutine), as on the TV.
        compose.onNodeWithText("Card").requestFocus()
        compose.waitForIdle()
        frames(250)
        assertEquals(zoom, width() / rest, 0.002f)

        compose.onNodeWithText("Other").requestFocus()
        compose.waitForIdle()
        frames(250)
        assertEquals(1f, width() / rest, 0.002f)
    }

    private fun frames(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private var inside: LayoutCoordinates? = null

    private fun width() = compose.runOnUiThread { inside!!.boundsInRoot().width }

    // Always calls through, as the grid's item content does: GridEntry's own skipping is what is checked.
    @NonSkippableComposable
    @Composable
    private fun entry(
        item: MediaItem,
        index: Int,
        last: Boolean,
        targets: GridEntryTargets,
    ) = GridEntry(
        item = item,
        index = index,
        last = last,
        groupEnd = false,
        rail = true,
        rowEnd = false,
        sort = null,
        art = art,
        targets = targets,
        onFocused = onFocused,
        onOpen = onItem,
        onPlaySong = onItem,
        onSongOptions = onItem,
        onVideoOptions = onItem,
    )

    private fun film(title: String) = MediaItem(
        id = UUID.randomUUID(),
        kind = ItemKind.Movie,
        title = title,
        sortName = null,
        year = 2026,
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
        posterUrl = null,
        thumbUrl = null,
        backdropUrl = null,
    )
}
