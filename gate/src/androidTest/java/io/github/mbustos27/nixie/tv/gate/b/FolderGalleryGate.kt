// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.b

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mbustos27.nixie.tv.gate.kit.Fixture
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Home
import io.github.mbustos27.nixie.tv.gate.kit.Nixie
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.TopBar
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV 1.1.1, the review (Major): Back did nothing in the folder gallery. Photos & videos › Gallery › Down from the folders
 * into the row of pictures: the bar slides away, and Back asked the hidden bar for the focus and stopped there. Back goes
 * to the toolbar (the bar comes back with it), Back again to the bar, and Back there home, as from the grid (F4).
 * The fixture: the second server's "Home videos" library (tools\gate\Add-SecondHomeVideos.ps1), a folder "Summer" and
 * five pictures, its only home videos library, so its top is the top of the page.
 */
@RunWith(AndroidJUnit4::class)
class FolderGalleryGate {
    @get:Rule val gate = GateRule()

    @Test fun back_fromTheGallerysRow_goesToTheToolbar_thenTheBar_thenHome() {
        Nixie.signedIn(Fixture.secondUser)
        openPhotos()
        toGallery()
        // Down from the view's button to the folders, and on into the row of pictures: the bar slides away.
        var downs = 0
        while (Screen.shows(TopBar.SETTINGS)) {
            check(downs < MAX_DOWNS) {
                "Down x$MAX_DOWNS from the toolbar never brought the gallery's row to the front (the bar stayed); " +
                    "focus on ${focus()}"
            }
            Keys.go { Keys.down() }
            waitUntil(GLIDE_MS) { !Screen.shows(TopBar.SETTINGS) }
            downs++
        }
        val inRow = focus()
        Keys.back()
        check(waitUntil(BACK_MS) { focus().text.contains(GALLERY) }) {
            "Back from the gallery's row left the focus on ${focus()} (it was on $inRow), not the toolbar's '$GALLERY'"
        }
        check(waitUntil(BACK_MS) { Screen.shows(TopBar.SETTINGS) }) {
            "the bar did not come back with the toolbar: ${Screen.summary()}"
        }
        Keys.back()
        check(waitUntil(BACK_MS) { Bar.focused() }) { "Back from the toolbar left the focus on ${focus()}, not the bar" }
        check(focus().text == PHOTOS) { "Back from the toolbar put the focus on ${focus()}, not the bar's '$PHOTOS'" }
        Keys.back()
        check(waitUntil(BACK_MS) { Home.shown() }) { "Back on the bar did not go home: ${Screen.summary()}" }
    }

    /** The bar's Photos & videos entry, until its folder shows (a library just added may still be read: once more). */
    private fun openPhotos() {
        repeat(OPEN_TRIES) { attempt ->
            Bar.open(PHOTOS)
            if (waitUntil(PAGE_MS) { Screen.shows(FOLDER) }) return
            check(attempt < OPEN_TRIES - 1) {
                "the Photos & videos page never showed the folder '$FOLDER' (the second server's Home videos, " +
                    "Add-SecondHomeVideos.ps1): ${Screen.summary()}"
            }
            Bar.home()
        }
    }

    /** The view's dropdown on the toolbar: Gallery (a fresh profile starts on Grid). */
    private fun toGallery() {
        // The page takes the focus from the bar once its folders are in.
        waitUntil(PAGE_MS) { !Bar.focused() }
        if (Bar.focused()) Keys.go { Keys.down() }
        if (focus().text.contains(GALLERY)) return
        Rows.focusOn(GRID, max = MAX_KEYS, keyName = "Up") { Keys.up() }
        Rows.okOn(GRID)
        check(waitUntil(BACK_MS) { Screen.shows(GALLERY) }) { "the view's dropdown did not open: ${Screen.summary()}" }
        Rows.focusOn(GALLERY, max = MAX_KEYS, keyName = "Down") { Keys.down() }
        Rows.okOn(GALLERY)
        // The dropdown closes onto its button, which now names the view.
        check(waitUntil(BACK_MS) { focus().text.contains(GALLERY) && !Screen.shows(GRID) }) {
            "choosing Gallery left the focus on ${focus()}: ${Screen.summary()}"
        }
    }

    private companion object {
        const val PHOTOS = "Photos & videos"
        const val FOLDER = "Summer"
        const val GRID = "Grid"
        const val GALLERY = "Gallery"
        const val PAGE_MS = 30_000L
        const val BACK_MS = 6_000L
        const val GLIDE_MS = 2_000L
        const val OPEN_TRIES = 2
        const val MAX_DOWNS = 4
        const val MAX_KEYS = 4
    }
}
