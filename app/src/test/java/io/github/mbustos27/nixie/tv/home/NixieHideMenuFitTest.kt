// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierTheme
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
 * TV 1.2 (B8): the card's menu with Hide show (a Silo episode's card: Cancel, Details, Remove, Hide show on Continue
 * watching; no Remove on Up next) shows each word whole, inside the menu, in every language the app has ("Remove from
 * Continue watching" was cut to "Remov…" beside two buttons in 1.1.1).
 */
@RunWith(RobolectricTestRunner::class)
// Real text measurement (Robolectric's native graphics), so the words are as wide as on a TV.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-television-xhdpi", application = Application::class)
class NixieHideMenuFitTest {
    @get:Rule
    val compose = createComposeRule()

    private fun words(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun layoutOf(text: String): TextLayoutResult {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.single()
    }

    private fun assertButtonsFit(removable: Boolean = true) {
        compose.setContent {
            GlacierTheme {
                NixieRemoveSheet(
                    title = "Harbour Lights",
                    onRemove = {},
                    onCancel = {},
                    onDetails = {},
                    removable = removable,
                    hideable = true,
                    onHide = {},
                )
            }
        }
        compose.waitForIdle()
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val sheet = compose.onNodeWithTag(NIXIE_CARD_MENU_TAG).fetchSemanticsNode().boundsInRoot
        var lastRight = Float.NEGATIVE_INFINITY
        val buttons = listOfNotNull(
            R.string.action_cancel,
            R.string.nixie_card_details,
            R.string.nixie_cw_remove.takeIf { removable },
            R.string.nixie_hide_show,
        )
        for (id in buttons) {
            val label = words(id)
            val layout = layoutOf(label)
            assertEquals("'$label' is on one line", 1, layout.lineCount)
            assertFalse("'$label' is cut", layout.isLineEllipsized(0) || layout.hasVisualOverflow)
            val bounds = compose.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue("'$label' is on the screen", bounds.left >= screen.left && bounds.right <= screen.right)
            assertTrue("'$label' is drawn after the button before it", bounds.left > lastRight)
            // The menu is centred: its buttons stay within the width its widest line of words could take.
            val half = maxOf(sheet.width / 2f, WIDEST_HALF)
            assertTrue(
                "'$label' is inside the menu",
                bounds.left >= sheet.center.x - half && bounds.right <= sheet.center.x + half,
            )
            lastRight = bounds.right
        }
    }

    @Test
    fun `Continue watching's four buttons fit, none cut`() = assertButtonsFit()

    @Test
    @Config(qualifiers = "+de")
    fun `Continue watching's four buttons fit in German`() = assertButtonsFit()

    @Test
    @Config(qualifiers = "+es")
    fun `Continue watching's four buttons fit in Spanish`() = assertButtonsFit()

    @Test
    fun `Up next's three buttons fit, none cut`() = assertButtonsFit(removable = false)

    @Test
    @Config(qualifiers = "+de")
    fun `Up next's three buttons fit in German`() = assertButtonsFit(removable = false)

    @Test
    @Config(qualifiers = "+es")
    fun `Up next's three buttons fit in Spanish`() = assertButtonsFit(removable = false)

    private companion object {
        /** Half the Hide show menu's inside: 920 design pixels less 44 on each side (Glacier's ModalSheet). */
        const val WIDEST_HALF = (920f - 2 * 44f) / 2f
    }
}
