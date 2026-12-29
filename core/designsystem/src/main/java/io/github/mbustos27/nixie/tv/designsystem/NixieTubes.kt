// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.designsystem

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.glacier_jellyfin.androidtv.core.designsystem.LocalReduceMotion
import kotlin.math.max
import kotlin.math.round

/**
 * Nixie tubes, drawn at run time: each digit is a cathode of a few wire strokes in a 10 x 16 box (the same wires as
 * Nixie for Windows' Drive-in readout), drawn as a stroke stack (a wide faint halo, a glow, a bright core) with no
 * image and no blur, so a readout stays crisp at any size and costs no GPU effect. Any theme may use them; Drive-in
 * shows Quick Connect's code on them, and the brand mark is one tube.
 */
object NixieGlyphs {
    const val BOX_WIDTH = 10f
    const val BOX_HEIGHT = 16f

    private val wires: Map<Char, String> = mapOf(
        '0' to "M5,0.9 C8.3,0.9 9.1,3.9 9.1,8 C9.1,12.1 8.3,15.1 5,15.1 C1.7,15.1 0.9,12.1 0.9,8 " +
            "C0.9,3.9 1.7,0.9 5,0.9 Z",
        '1' to "M2.9,3.7 L5.7,0.9 L5.7,15.1",
        '2' to "M1.3,4.3 C1.4,2.2 3,0.9 5,0.9 C7.2,0.9 8.7,2.3 8.7,4.4 C8.7,6.5 7.4,7.8 5.6,9.5 L1.1,15.1 L9,15.1",
        '3' to "M1.4,0.9 L8.5,0.9 L4.4,6.3 C7.2,6.2 9,8.1 9,10.7 C9,13.4 7.1,15.1 4.9,15.1 C3,15.1 1.6,14.2 1,12.7",
        '4' to "M7,15.1 L7,0.9 L1,11 L9.2,11",
        '5' to "M8.4,0.9 L2.1,0.9 L1.5,7 C2.4,6.2 3.6,5.8 5,5.8 C7.4,5.8 9,7.7 9,10.4 C9,13.2 7.2,15.1 4.8,15.1 " +
            "C2.9,15.1 1.6,14.3 1,12.8",
        '6' to "M7.9,1.6 C7.1,1.1 6.2,0.9 5.3,0.9 C2.5,0.9 1,3.6 1,8.4 L1,10.6 C1,13.4 2.6,15.1 5,15.1 " +
            "C7.4,15.1 9,13.4 9,10.6 C9,7.9 7.4,6.2 5,6.2 C3,6.2 1.6,7.4 1,9",
        '7' to "M1,0.9 L9,0.9 L3.7,15.1",
        '8' to "M5,7.3 C3,7.3 1.6,6 1.6,4.1 C1.6,2.2 3,0.9 5,0.9 C7,0.9 8.4,2.2 8.4,4.1 C8.4,6 7,7.3 5,7.3 Z " +
            "M5,7.3 C2.6,7.3 1,8.8 1,11.2 C1,13.6 2.6,15.1 5,15.1 C7.4,15.1 9,13.6 9,11.2 C9,8.8 7.4,7.3 5,7.3 Z",
        '9' to "M2.1,14.4 C2.9,14.9 3.8,15.1 4.7,15.1 C7.5,15.1 9,12.4 9,7.6 L9,5.4 C9,2.6 7.4,0.9 5,0.9 " +
            "C2.6,0.9 1,2.6 1,5.4 C1,8.1 2.6,9.8 5,9.8 C7,9.8 8.4,8.6 9,7",
        '-' to "M3,8.4 L7,8.4",
        '−' to "M3,8.4 L7,8.4",
        // Separators as wire dots: a round-capped stub draws a dot at any size.
        ':' to "M5,5.3 L5,5.5 M5,11.3 L5,11.5",
        '.' to "M5,14.3 L5,14.5",
        // The brand's N: the same wire as the launcher icon's tube.
        'N' to "M2,15.1 L2,0.9 L8,15.1 L8,0.9",
    )

    private val paths = HashMap<Char, Path>()

    /** The wire for [c] in box units, or null for a character the tubes cannot show. */
    fun wire(c: Char): Path? {
        val key = c.uppercaseChar()
        val data = wires[key] ?: return null
        return paths.getOrPut(key) { PathParser().parsePathString(data).toPath() }
    }

    fun canShow(c: Char): Boolean = wires.containsKey(c.uppercaseChar())
}

/**
 * The tube's colors (the desktop's concept kit): lit #FFC9A8 over a #FF7A50 glow, the core near white. TV 1.3: the
 * tube as drawn, [NixieTubeInk.Own]; the brand's tube glows in the accent ([NixieTubeInk.glowingIn]).
 */
object NixieTubeColors {
    val Core: Color get() = NixieTubeInk.Own.core
    val Lit = Color(0xFFFFC9A8)
    val Glow: Color get() = NixieTubeInk.Own.glow
    val Halo: Color get() = NixieTubeInk.Own.halo
    val Rest: Color get() = NixieTubeInk.Own.rest
    val Ghost: Color get() = NixieTubeInk.Own.ghost
    val Glass: Color get() = NixieTubeInk.Own.glass
}

/**
 * TV 1.3 brand (desktop 1.13): the logo's plate, warm charcoal from its top to its foot (tools/icons/make_icons.py's
 * PLATE_TOP and PLATE_BOTTOM), holding almost no color, so the tube's glow is the logo's only color.
 */
object NixiePlate {
    val Top = Color(0xFF221B17)
    val Bottom = Color(0xFF17110E)

    /** A faint lit edge, so the plate shows on a page as dark as itself. */
    val Edge = Color(0x1FFFFFFF)

    /** How strongly the glow lights the plate round the tube (the launcher icon's background glow). */
    const val GLOW_ALPHA = 0.34f
}

/** Width of one tube for a tube [height]. */
fun nixieTubeWidth(height: Dp): Dp = height * 0.66f

/**
 * One tube showing [char]. [lit] false shows the digit at rest (no glow), as for a value not yet known. The other
 * cathodes stay faintly visible behind it, as in a real tube.
 */
@Composable
fun NixieTube(
    char: Char,
    height: Dp,
    modifier: Modifier = Modifier,
    lit: Boolean = true,
) {
    Canvas(modifier.size(nixieTubeWidth(height), height)) { drawNixieTube(char, lit) }
}

/** Several tubes in a row, read aloud as [text]. Characters the tubes cannot show are skipped. */
@Composable
fun NixieReadout(
    text: String,
    height: Dp,
    modifier: Modifier = Modifier,
    lit: Boolean = true,
    spokenAs: String = text,
) {
    Row(
        modifier.clearAndSetSemantics { contentDescription = spokenAs },
        horizontalArrangement = Arrangement.spacedBy(max(2f, round(height.value * 0.11f)).dp),
    ) {
        text.filter(NixieGlyphs::canShow).forEach { NixieTube(it, height, lit = lit) }
    }
}

/** A digit's share of a tube's width in a [NixieCounter]: its wires stand closer than tubes do, as one number. */
const val NIXIE_COUNTER_CELL = 0.8f

/** The width of a [NixieCounter] of [digits] digits, [height] tall. */
fun nixieCounterWidth(digits: Int, height: Dp): Dp =
    nixieTubeWidth(height) * (1f + NIXIE_COUNTER_CELL * (digits - 1).coerceAtLeast(0))

/**
 * TV 1.4.2: a number as one small tube, its digits side by side in one glass (an episode's number on its still). As a row
 * of tubes ([NixieReadout]) a two-digit number at badge size read as two numbers, "2 1", each in its own glass with
 * a rim between them. Read aloud as [spokenAs]; characters the tubes cannot show are skipped.
 */
@Composable
fun NixieCounter(
    text: String,
    height: Dp,
    modifier: Modifier = Modifier,
    lit: Boolean = true,
    spokenAs: String = text,
) {
    val shown = text.filter(NixieGlyphs::canShow)
    Canvas(
        modifier
            .size(nixieCounterWidth(shown.length, height), height)
            .clearAndSetSemantics { contentDescription = spokenAs },
    ) {
        drawNixieGlass(NixieTubeInk.Own)
        val cell = size.height * 0.66f
        shown.forEachIndexed { i, c ->
            drawNixieWires(c, lit, NixieTubeInk.Own, left = i * cell * NIXIE_COUNTER_CELL, width = cell)
        }
    }
}

/**
 * Draws a tube filling this scope: glass body, rim, anode mesh, the unlit cathodes, then [char]'s wire, in [ink]
 * (TV 1.3: the tube as drawn, or the brand's tube glowing in the accent, [NixieTubeInk.glowingIn]).
 */
fun DrawScope.drawNixieTube(
    char: Char,
    lit: Boolean,
    ink: NixieTubeInk = NixieTubeInk.Own,
) {
    drawNixieGlass(ink)
    drawNixieWires(char, lit, ink, left = 0f, width = size.width)
}

/** The tube's glass filling this scope: its body, its rim and, on a tall one, the anode's mesh. */
private fun DrawScope.drawNixieGlass(ink: NixieTubeInk) {
    val h = size.height
    val w = size.width
    val radius = when {
        h < 30.dp.toPx() -> 4.dp.toPx()
        h < 48.dp.toPx() -> 6.dp.toPx()
        else -> 8.dp.toPx()
    }
    drawRoundRect(
        Brush.radialGradient(
            0f to ink.glassCentre,
            0.7f to ink.glassMiddle,
            1f to ink.glass,
            center = Offset(w / 2, h * 0.3f),
            radius = max(w, h) * 0.8f,
        ),
        cornerRadius = CornerRadius(radius),
    )
    drawRoundRect(
        Brush.verticalGradient(listOf(ink.rimTop, ink.rimMiddle, ink.rimFoot)),
        cornerRadius = CornerRadius(radius),
        style = Stroke(1.dp.toPx()),
    )
    if (h >= 48.dp.toPx()) drawMesh(w, h, ink.mesh)
}

/** The unlit cathodes and [char]'s wire, centred in the [width] wide part of the glass that starts at [left]. */
private fun DrawScope.drawNixieWires(
    char: Char,
    lit: Boolean,
    ink: NixieTubeInk,
    left: Float,
    width: Float,
) {
    val h = size.height
    val glyphHeight = h * 0.58f
    val k = glyphHeight / NixieGlyphs.BOX_HEIGHT
    val x = left + (width - NixieGlyphs.BOX_WIDTH * k) / 2
    val y = (h - glyphHeight) / 2
    val core = h * 0.07f
    val ghost = ink.ghost.copy(alpha = if (lit) 0.11f else 0.05f)
    NixieGlyphs.wire('8')?.let { drawWire(it, x, y, k, ghost, core) }
    val wire = NixieGlyphs.wire(char) ?: return
    if (!lit) {
        drawWire(wire, x, y, k, ink.rest, core)
        return
    }
    drawWire(wire, x, y, k, ink.halo.copy(alpha = 0.12f), core * 3.8f)
    drawWire(wire, x, y, k, ink.glow.copy(alpha = 0.42f), core * 2.4f)
    drawWire(wire, x, y, k, ink.core, core)
}

private fun DrawScope.drawWire(
    wire: Path,
    x: Float,
    y: Float,
    k: Float,
    color: Color,
    width: Float,
) {
    withTransform({
        translate(x, y)
        scale(k, k, pivot = Offset.Zero)
    }) {
        drawPath(wire, color, style = Stroke(width / k, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** The anode's honeycomb: two sets of fine diagonals at 60 degrees, faint, inside the glass. */
private fun DrawScope.drawMesh(
    w: Float,
    h: Float,
    color: Color,
) {
    val inset = 3.dp.toPx()
    val step = max(3.5f, h / 11f)
    val run = h * 0.577f
    clipRect(inset, inset, w - inset, h - inset) {
        var start = -h
        while (start < w + h) {
            drawLine(color, Offset(start, 0f), Offset(start + run, h), strokeWidth = 0.6f)
            drawLine(color, Offset(start, h), Offset(start + run, 0f), strokeWidth = 0.6f)
            start += step
        }
    }
}

/** The tube's share of the plate's height in Nixie's mark (the launcher icon's tube in its tile). */
private const val MARK_TUBE = 0.8f

/** The plate's corner radius, as a share of its side. */
private const val MARK_CORNER = 0.2f

/**
 * Nixie's mark: one tube with a glowing N on the logo's warm charcoal plate ([NixiePlate]), the glow lighting the plate
 * round it, as the launcher icon. It replaces Glacier's diamond in the setup screens. TV 1.3 (desktop 1.13's brand):
 * the tube glows in the accent worn ([NixieTheme.tubeGlow]: Nixie by default; its own Nixie glow for "Theme's own").
 */
@Composable
fun NixieMark(size: Int, modifier: Modifier = Modifier) {
    val ink = NixieTubeInk.glowingIn(NixieTheme.tubeGlow)
    Canvas(modifier.size(size.dp)) { drawNixieMark(ink) }
}

/** The mark filling this scope: the plate, the glow on it, the tube centred. */
fun DrawScope.drawNixieMark(ink: NixieTubeInk) {
    val side = size.minDimension
    val corner = CornerRadius(side * MARK_CORNER)
    drawRoundRect(Brush.verticalGradient(listOf(NixiePlate.Top, NixiePlate.Bottom)), cornerRadius = corner)
    drawRoundRect(
        Brush.radialGradient(
            0f to ink.glow.copy(alpha = NixiePlate.GLOW_ALPHA),
            1f to Color.Transparent,
            center = Offset(size.width / 2, size.height / 2),
            radius = side * 0.55f,
        ),
        cornerRadius = corner,
    )
    drawRoundRect(NixiePlate.Edge, cornerRadius = corner, style = Stroke(1.dp.toPx()))
    val tubeH = side * MARK_TUBE
    val tubeW = tubeH * 0.66f
    val dx = (size.width - tubeW) / 2
    val dy = (size.height - tubeH) / 2
    inset(dx, dy, dx, dy) { drawNixieTube('N', lit = true, ink = ink) }
}

/** TV 1.5.3: how long the loading tube shows a digit. 200 ms looked hurried ("0 to 9 really quick in a loop"). */
const val NIXIE_SPINNER_DIGIT_MS = 600

/** The loading tube's whole count, 0 to 9. */
const val NIXIE_SPINNER_LOOP_MS = 10 * NIXIE_SPINNER_DIGIT_MS

/** The end of a digit's time, over which it fades down and the next one up. */
const val NIXIE_SPINNER_FADE_MS = 150

/** What the loading tube shows at one moment: [digit], and [next] coming up by [fade] (0: [digit] alone). */
internal data class NixieSpinnerFrame(
    val digit: Int,
    val next: Int,
    val fade: Float,
)

/** The loading tube [elapsedMs] into its count (any time: the count goes round). */
internal fun nixieSpinnerFrame(elapsedMs: Float): NixieSpinnerFrame {
    val at = ((elapsedMs % NIXIE_SPINNER_LOOP_MS) + NIXIE_SPINNER_LOOP_MS) % NIXIE_SPINNER_LOOP_MS
    val digit = (at / NIXIE_SPINNER_DIGIT_MS).toInt().coerceIn(0, 9)
    val into = at - digit * NIXIE_SPINNER_DIGIT_MS
    val fade = ((into - (NIXIE_SPINNER_DIGIT_MS - NIXIE_SPINNER_FADE_MS)) / NIXIE_SPINNER_FADE_MS).coerceIn(0f, 1f)
    return NixieSpinnerFrame(digit, (digit + 1) % 10, fade)
}

/**
 * The loading mark: a tube counting through its cathodes, in place of Glacier's turning diamond. TV 1.3: it glows in
 * the accent worn, as the mark. TV 1.5.3: a calm count ([NIXIE_SPINNER_DIGIT_MS] a digit), each digit fading into the
 * next; with motion reduced (the theme's [LocalReduceMotion]) a steady lit tube.
 */
@Composable
fun NixieSpinner(size: Int, modifier: Modifier = Modifier) {
    val ink = NixieTubeInk.glowingIn(NixieTheme.tubeGlow)
    val shape = modifier.size((size * 0.66f).dp, size.dp)
    if (LocalReduceMotion.current) {
        Canvas(shape) { drawNixieTube('0', lit = true, ink = ink) }
        return
    }
    val transition = rememberInfiniteTransition(label = "nixieSpinner")
    val elapsed by transition.animateFloat(
        initialValue = 0f,
        targetValue = NIXIE_SPINNER_LOOP_MS.toFloat(),
        animationSpec = infiniteRepeatable(tween(NIXIE_SPINNER_LOOP_MS, easing = LinearEasing)),
        label = "count",
    )
    Canvas(shape) {
        val frame = nixieSpinnerFrame(elapsed)
        if (frame.fade <= 0f) {
            drawNixieTube('0' + frame.digit, lit = true, ink = ink)
        } else {
            val width = this.size.width
            drawNixieGlass(ink)
            drawFaded(1f - frame.fade) { drawNixieWires('0' + frame.digit, true, ink, left = 0f, width = width) }
            drawFaded(frame.fade) { drawNixieWires('0' + frame.next, true, ink, left = 0f, width = width) }
        }
    }
}

/** Draws [block] as one layer at [alpha]. */
private fun DrawScope.drawFaded(alpha: Float, block: DrawScope.() -> Unit) {
    val canvas = drawContext.canvas
    canvas.saveLayer(Rect(0f, 0f, size.width, size.height), Paint().apply { this.alpha = alpha })
    block()
    canvas.restore()
}
