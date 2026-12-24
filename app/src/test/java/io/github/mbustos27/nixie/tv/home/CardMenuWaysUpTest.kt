// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.media.ItemKind
import io.github.glacier_jellyfin.androidtv.core.data.media.MediaItem
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
import io.github.glacier_jellyfin.androidtv.navigation.DetailRoute
import io.github.mbustos27.nixie.tv.detail.EpisodeTrail
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The episode trail in the card's menu (Home's Continue watching and Up next, See all): an episode's card has "Go to
 * season" and "Go to show", one Up from Cancel, where the menu still opens; each is there only when the card says where
 * that is. The menu's own buttons stay in their order. The two entries fit, whole, in every language the app has.
 */
@RunWith(RobolectricTestRunner::class)
// Real text measurement (Robolectric's native graphics), so the words are as wide as on a TV.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class CardMenuWaysUpTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val showId = UUID(4, 0)
    private val gone = mutableListOf<DetailRoute>()
    private var details = 0

    private fun card(
        kind: ItemKind = ItemKind.Episode,
        show: UUID? = showId,
        season: Int? = 2,
    ) = MediaItem(
        id = UUID(4, 25), kind = kind, title = "The Lamp Room", sortName = null, year = null,
        communityRating = null, officialRating = null, runtimeMinutes = 40, genres = emptyList(), overview = null,
        parentTitle = "Harbor Lights", seriesId = show, seasonNumber = season, episodeNumber = 5,
        progress = 0.4f, remainingMinutes = 20, unwatchedCount = null, isFavorite = false, played = false,
        childCount = null, quality = null, posterUrl = null, thumbUrl = null, backdropUrl = null,
    )

    /** The menu of [item] as Home opens it; [ways]: whether the page offers the trail's entries at all. */
    private fun menu(
        item: MediaItem,
        ways: Boolean = true,
        hideable: Boolean = false,
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalInputModeManager provides DpadMode) {
                GlacierTheme {
                    NixieRemoveSheetHost(
                        item,
                        onRemove = {},
                        onCancel = {},
                        returnTo = { null },
                        onDetails = { details++ },
                        hideable = { hideable },
                        onGo = if (ways) ({ route -> gone += route }) else null,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun press(code: Int) {
        compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        compose.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        compose.waitForIdle()
    }

    private fun words(id: Int): String = compose.activity.getString(id)

    private fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `an episode's menu opens on Cancel, with Go to season one Up away and Go to show beside it`() {
        val episode = card()
        val trail = EpisodeTrail.of(episode)
        menu(episode)

        compose.onNodeWithText(words(R.string.action_cancel)).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithTag(NixieCardMenuTags.GO_SEASON).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("three presses from the card: hold OK, Up, OK", listOf(trail.season!!.route), gone)

        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag(NixieCardMenuTags.GO_SHOW).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(listOf(trail.season!!.route, trail.show!!.route), gone)

        // Down is the menu's own row again, and its order is as it was: Cancel, then Details.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithText(words(R.string.action_cancel)).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithText(words(R.string.nixie_card_details)).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, details)
    }

    @Test
    fun `a film's menu has neither entry, and Up from Cancel stays on Cancel`() {
        menu(card(kind = ItemKind.Movie, show = null, season = null))

        assertFalse(exists(NixieCardMenuTags.GO_SEASON) || exists(NixieCardMenuTags.GO_SHOW))
        press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithText(words(R.string.action_cancel)).assertIsFocused()
    }

    @Test
    fun `an episode that names no season has Go to show only, one Up from Cancel`() {
        menu(card(season = null))

        assertFalse("no dead Go to season", exists(NixieCardMenuTags.GO_SEASON))
        press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithTag(NixieCardMenuTags.GO_SHOW).assertIsFocused()
    }

    @Test
    fun `an episode that does not say its show has neither entry`() {
        menu(card(show = null))
        assertFalse(exists(NixieCardMenuTags.GO_SEASON) || exists(NixieCardMenuTags.GO_SHOW))
    }

    @Test
    fun `a menu opened by a page that offers no ways up has neither entry`() {
        menu(card(), ways = false)
        assertFalse(exists(NixieCardMenuTags.GO_SEASON) || exists(NixieCardMenuTags.GO_SHOW))
    }

    private fun layoutOf(text: String): TextLayoutResult {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.single()
    }

    @Test
    fun `the season's entry names the season as the page's crumb does, and season 0 as Specials`() {
        menu(card(season = 2))
        compose.onNodeWithTag(NixieCardMenuTags.GO_SEASON).assertTextEquals("Go to Season 2")
    }

    @Test
    fun `a special's entry says Specials`() {
        menu(card(season = 0))
        compose.onNodeWithTag(NixieCardMenuTags.GO_SEASON).assertTextEquals("Go to Specials")
    }

    @Test
    fun `a menu given no season number keeps the plain Go to season`() {
        compose.setContent {
            GlacierTheme {
                NixieRemoveSheet("Harbor Lights", onRemove = {}, onCancel = {}, onDetails = {}, onGoSeason = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(NixieCardMenuTags.GO_SEASON).assertTextEquals("Go to season")
    }

    @Test
    @Config(qualifiers = "+es")
    fun `Spanish names the season in its natural form`() {
        menu(card(season = 2))
        compose.onNodeWithTag(NixieCardMenuTags.GO_SEASON).assertTextEquals("Ir a la temporada 2")
    }

    /** With a two-figure season, the widest the entry gets. */
    private fun assertEntriesFit(hideable: Boolean) {
        menu(card(season = WIDE_SEASON), hideable = hideable)
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        var lastRight = Float.NEGATIVE_INFINITY
        val season = compose.activity.getString(R.string.nixie_go_to_season_n, WIDE_SEASON)
        for (label in listOf(season, words(R.string.nixie_go_to_show))) {
            val layout = layoutOf(label)
            assertEquals("'$label' is on one line", 1, layout.lineCount)
            assertFalse("'$label' is cut", layout.isLineEllipsized(0) || layout.hasVisualOverflow)
            val bounds = compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("'$label' is on the screen", bounds.left >= screen.left && bounds.right <= screen.right)
            assertTrue("'$label' is drawn after the entry before it", bounds.left > lastRight)
            lastRight = bounds.right
        }
        // The menu's own buttons are whole too, in the sheet the entries made wider.
        for (id in listOf(R.string.action_cancel, R.string.nixie_card_details, R.string.nixie_cw_remove)) {
            val layout = layoutOf(words(id))
            assertFalse("'${words(id)}' is cut", layout.lineCount != 1 || layout.hasVisualOverflow)
        }
    }

    @Test
    fun `the two entries fit, none cut`() = assertEntriesFit(hideable = false)

    @Test
    @Config(qualifiers = "+de")
    fun `the two entries fit in German`() = assertEntriesFit(hideable = false)

    @Test
    @Config(qualifiers = "+es")
    fun `the two entries fit in Spanish`() = assertEntriesFit(hideable = false)

    @Test
    @Config(qualifiers = "+es")
    fun `the two entries fit in Spanish beside Hide show's wider menu`() = assertEntriesFit(hideable = true)

    private companion object {
        const val WIDE_SEASON = 12
    }

    private object DpadMode : InputModeManager {
        override val inputMode: InputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode): Boolean = inputMode == InputMode.Keyboard
    }
}
