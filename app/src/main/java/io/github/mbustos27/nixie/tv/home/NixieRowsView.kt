// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.home

import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.Constraints
import kotlin.math.max

/**
 * TV 1.2 (rows): which part of Home's rows shows. The rows' place is as tall as Continue watching and Up next (or the
 * tallest row, if that is more); a row below them comes up into it as the focus goes down to it, a whole row at a time
 * (its title too), and the rows go back to the top once the focus leaves them (Back to the top bar, the top bar's
 * Home), each back to its first card ([rowsToStart]). No row past the first two: nothing moves.
 */
@Stable
class NixieRowsView {
    /** How far the rows are moved up, in px (where the animation goes). */
    var offset by mutableIntStateOf(0)
        private set

    /** The last move followed the rows (one came or went above the focus): no slide, so the focused card stays put. */
    internal var follows by mutableStateOf(false)
        private set

    // the row that has the focus, by its place; none when the focus is elsewhere
    private var focused = NO_ROW

    // The last layout's rows (in the rows' own coordinates) and the place's height.
    private var tops = IntArray(0)
    private var bottoms = IntArray(0)
    private var viewport = 0

    /** Back to Continue watching and Up next. */
    fun toTop() {
        focused = NO_ROW
        follows = false
        offset = 0
    }

    // the rows past the first two, by NixieRowIds: Back and the top bar's Home bring them back to their first card
    private val rowStates = mutableMapOf<String, LazyListState>()

    /** Row [row]'s scroll ([NixieExtraRows]), or none once the row is gone. */
    internal fun register(row: String, state: LazyListState?) {
        if (state == null) rowStates.remove(row) else rowStates[row] = state
    }

    /** Every row past the first two back to its first card (Back to the top bar, the top bar's Home). */
    suspend fun rowsToStart() {
        rowStates.values.toList().forEach { it.scrollToItem(0) }
    }

    internal fun laidOut(
        tops: IntArray,
        bottoms: IntArray,
        viewport: Int,
    ) {
        this.tops = tops
        this.bottoms = bottoms
        this.viewport = viewport
        val before = offset
        bring(focused)
        if (offset != before) follows = true
    }

    /** Row [from], which has the focus, is now row [to]: its place follows once the rows are laid out. */
    internal fun moved(from: Int, to: Int) {
        if (focused == from) focused = to
    }

    /** The focus left row [row]. */
    internal fun leftRow(row: Int) {
        if (focused == row) focused = NO_ROW
    }

    private fun most() = max(0, (bottoms.lastOrNull() ?: 0) - viewport)

    /** The focus came into row [row] (from 0, the page's order): it comes wholly into the place, title and all. */
    fun focusRow(row: Int) {
        focused = row
        follows = false
        bring(row)
    }

    private fun bring(row: Int) {
        if (row !in tops.indices) return
        val top = tops[row]
        val bottom = bottoms[row]
        offset = when {
            top < offset -> top
            bottom > offset + viewport -> if (bottom - top > viewport) top else bottom - viewport
            else -> offset
        }.coerceIn(0, most())
    }
}

/**
 * On Home's row [index] (from 0, the page's order): the focus coming into it brings it into [view]'s place, and a row
 * that comes or goes above it while it has the focus keeps it there.
 */
fun Modifier.nixieRowAt(view: NixieRowsView, index: Int): Modifier = this then RowPlace(view, index)

private data class RowPlace(val view: NixieRowsView, val index: Int) : ModifierNodeElement<RowPlaceNode>() {
    override fun create() = RowPlaceNode(view, index)

    override fun update(node: RowPlaceNode) {
        if (node.hasFocus && node.index != index) view.moved(node.index, index)
        node.view = view
        node.index = index
    }
}

private class RowPlaceNode(var view: NixieRowsView, var index: Int) :
    Modifier.Node(),
    FocusEventModifierNode {
    var hasFocus = false

    override fun onFocusEvent(focusState: FocusState) {
        if (focusState.hasFocus == hasFocus) return
        hasFocus = focusState.hasFocus
        if (hasFocus) view.focusRow(index) else view.leftRow(index)
    }
}

private const val NO_ROW = -1

/** How many of Home's rows its place is as tall as: Continue watching and Up next. */
private const val ROWS_SHOWN = 2

/** How long the rows take to move a row up or down. */
private const val MOVE_MS = 220

/**
 * Home's rows in [view]'s place: each row as tall as it is, the place as tall as the first [ROWS_SHOWN] rows (or the
 * tallest row), and the rows moved up by [NixieRowsView.offset] as the focus goes down. With no more rows than that
 * ([more] false), this is a plain column, drawn as before.
 */
@Composable
fun NixieRowsViewport(
    view: NixieRowsView,
    more: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val moved by animateIntAsState(view.offset, if (view.follows) snap() else tween(MOVE_MS), label = "rows")
    Layout(
        content = content,
        modifier = modifier
            .onFocusChanged { if (!it.hasFocus) view.toTop() }
            // the rows moved up are not drawn over the hero
            .then(if (more) Modifier.clipToBounds() else Modifier)
            // One focus group for the rows, so Home's focus restorer on [modifier] is the group's own: with none, each
            // row took it as its own, and Down into a third row came back to Continue watching's first card.
            .focusGroup(),
    ) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val placeables = measurables.map { it.measure(loose) }
        val tops = IntArray(placeables.size)
        val bottoms = IntArray(placeables.size)
        var y = 0
        placeables.forEachIndexed { i, p ->
            tops[i] = y
            y += p.height
            bottoms[i] = y
        }
        val tallest = placeables.maxOfOrNull { it.height } ?: 0
        val firstRows = bottoms.getOrElse(minOf(ROWS_SHOWN, placeables.size) - 1) { 0 }
        val viewport = if (placeables.size > ROWS_SHOWN) max(firstRows, tallest) else y
        view.laidOut(tops, bottoms, viewport)
        val width = (placeables.maxOfOrNull { it.width } ?: 0).coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = viewport.coerceIn(constraints.minHeight, constraints.maxHeight)
        // a move that follows the rows is taken as they are laid out: [moved] has it a frame later
        val shift = (if (view.follows) view.offset else moved).coerceIn(0, max(0, y - viewport))
        layout(width, height) {
            placeables.forEachIndexed { i, p -> p.place(0, tops[i] - shift) }
        }
    }
}
