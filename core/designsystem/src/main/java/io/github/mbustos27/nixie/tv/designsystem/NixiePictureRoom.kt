// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp

/*
 * TV 1.4.2 (text and pictures): a picture a theme sets apart from the text (Drive-in's outdoor screen, Editorial's
 * plate) is whole or not there. On Home it stood 414 to 432 dp tall from the top bar down, and the first row's cards
 * began some 240 dp under the bar: they covered its lower half. Home now says how much room its top block has
 * ([LocalNixieHeroRoom]) and the theme fits its picture into it.
 */

/**
 * The room Home's top block has for a picture set apart, in dp from the screen's top: down to [bottom], where the rows
 * begin. [bottom] is null until the page has measured its rows: the theme then draws its scene without the picture
 * (one frame), never a picture the rows would cover.
 */
@Immutable
data class NixieHeroRoom(val bottom: Int?) {
    /**
     * The height in dp of a 16:9 picture that starts at [top] and keeps [gap] clear above the rows, at most [most];
     * null while the room is not known, or when it holds no picture worth drawing (under [least]).
     */
    fun pictureHeight(
        top: Int,
        gap: Int,
        most: Int,
        least: Int = LEAST,
    ): Int? = bottom?.let { (it - gap - top).coerceAtMost(most) }?.takeIf { it >= least }

    private companion object {
        const val LEAST = 120
    }
}

/** Home's room for a theme's picture set apart; null elsewhere (the theme's own full size). */
val LocalNixieHeroRoom = compositionLocalOf<NixieHeroRoom?> { null }

/**
 * The test tag of an episode still's length ("42 min"), the one text every theme lays over a thumbnail: its contrast
 * is measured over a white and a black picture in every palette (TextOverPicturesTest).
 */
const val NIXIE_STILL_RUNTIME_TAG = "nixie-still-runtime"

/** Where a theme's picture set apart stands on a page, in dp from the page's top left. */
@Immutable
data class NixiePictureAt(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

/**
 * The test tag of [NixiePictureMark]: the place of a picture set apart, for a page whose list lies over its backdrop.
 * The device leaves a node covered by a later one out of what it reports, so the gate could not see a show page's
 * picture; the mark is a node with this tag alone, over the list, at the picture's place.
 */
const val NIXIE_SET_APART_PICTURE_MARK_TAG = "nixie-set-apart-picture-mark"

/**
 * The mark of the picture the theme stands on an item page with a [height] dp backdrop (`ItemSlots.pictureAt`), to be
 * laid after the page's list in the page's box, with the backdrop's own scroll in [modifier]. It draws nothing, takes
 * no key and no touch, and says nothing to a screen reader.
 */
@OptIn(ExperimentalComposeUiApi::class) // testTagsAsResourceId
@Composable
fun NixiePictureMark(height: Int, modifier: Modifier = Modifier) {
    val at = NixieTheme.slots.item.pictureAt?.invoke(height) ?: return
    Box(
        modifier
            .offset(at.left.dp, at.top.dp)
            .size(at.width.dp, at.height.dp)
            .semantics { testTagsAsResourceId = true }
            .testTag(NIXIE_SET_APART_PICTURE_MARK_TAG),
    )
}
