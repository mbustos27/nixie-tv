package io.github.glacier_jellyfin.androidtv.core.designsystem

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay

private const val MARQUEE_PAUSE_MS = 1200L
private const val MARQUEE_DP_PER_SECOND = 45f

/**
 * One line of text that ends in "…" when it does not fit; while [active] (the card is
 * focused) a cut-off text instead slides to its end and back again, pausing at each end.
 */
@Composable
fun MarqueeText(
    text: String,
    style: TextStyle,
    color: Color,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    var overflows by remember(text) { mutableStateOf(false) }
    if (active && overflows) {
        val scroll = rememberScrollState()
        val density = LocalDensity.current
        LaunchedEffect(text, scroll.maxValue) {
            val distance = scroll.maxValue
            if (distance <= 0) return@LaunchedEffect
            val durationMs = (with(density) { distance.toDp().value } / MARQUEE_DP_PER_SECOND * 1000).toInt()
            while (true) {
                delay(MARQUEE_PAUSE_MS)
                scroll.animateScrollTo(distance, tween(durationMs, easing = LinearEasing))
                delay(MARQUEE_PAUSE_MS)
                scroll.animateScrollTo(0, tween(durationMs, easing = LinearEasing))
            }
        }
        PlainText(
            text,
            style = style,
            color = color,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier = modifier.horizontalScroll(scroll, enabled = false),
        )
    } else {
        PlainText(
            text,
            style = style,
            color = color,
            // Nixie (TV 1.4, grid): only the focused line asks whether it is cut off (the marquee's question); a card
            // at rest lays its line out on the plain-text path, with no layout callback.
            onTextLayout = if (active) ({ overflows = it.hasVisualOverflow }) else null,
            modifier = modifier,
        )
    }
}

/**
 * Nixie (TV 1.4, grid): one line of plain text as androidx.tv.material3's `Text` draws it ([style] in [color]), on
 * Compose's plain-string path: that `Text` always hands `BasicText` a layout callback, which takes the slower
 * annotated-text path for every card's title and caption a 2 GB box lays out as a row scrolls in. [onTextLayout] only
 * where the layout is wanted.
 */
@Composable
fun PlainText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    softWrap: Boolean = true,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    BasicText(
        text,
        modifier,
        style.merge(color = color),
        onTextLayout = onTextLayout,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
    )
}
