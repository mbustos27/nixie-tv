package io.github.glacier_jellyfin.androidtv.core.designsystem

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import io.github.mbustos27.nixie.tv.designsystem.NixieTheme
import io.github.mbustos27.nixie.tv.designsystem.NixieVisuals
import io.github.mbustos27.nixie.tv.designsystem.themedFocusFrame
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Focus scale from the design (`focusScale` 1.07). */
const val FocusScale = 1.07f

/**
 * The design's focus treatment (`fx()` in the prototype): scale up, accent
 * border, a soft 4px accent ring and a drop shadow. With "reduce motion" the
 * scale is dropped and only border and ring remain.
 *
 * [content] receives the focus state so labels can switch to the accent colour.
 * Text fields pass [scaleOnFocus] = false: the design only rings them. Wide rows pass
 * [maxWidthGrowth], so they grow sideways by about as much as a card.
 * [onLongClick] (holding OK, or the remote's menu key) opens options.
 */
@Composable
fun GlacierClickable(
    onClick: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    unfocusedBorder: Color = Color.Transparent,
    borderWidth: Int = 2,
    contentAlignment: Alignment = Alignment.TopStart,
    scaleOnFocus: Boolean = true,
    maxWidthGrowth: Dp = Dp.Unspecified,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    // Nixie (TV 1.4, grid): the focus read from the focus system, not collected from an interaction source (one
    // coroutine per card fewer, composing a row on a 2 GB box).
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .focusScale(focused && scaleOnFocus, maxWidthGrowth)
            .focusFrame(focused, shape, unfocusedBorder, borderWidth)
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (onLongClick == null) {
                    Modifier.clickable(
                        interactionSource = null,
                        indication = null,
                        enabled = enabled,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                        .onMenuKey(onLongClick)
                        .combinedClickable(
                            interactionSource = null,
                            indication = null,
                            enabled = enabled,
                            onLongClick = onLongClick,
                            onClick = onClick,
                        )
                },
            ),
        contentAlignment = contentAlignment,
    ) {
        content(focused)
    }
}

/**
 * A media card: the whole card (image and captions) scales on focus, while
 * [focusFrame] is applied by the content to the image only, as in the design.
 */
@Composable
fun GlacierCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Holding OK or the menu key: the card's options. */
    onLongClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.(focused: Boolean) -> Unit,
) {
    // Nixie (TV 1.4, grid): as GlacierClickable, the focus from the focus system (no collector per card).
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = modifier
            .focusScale(focused)
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (onLongClick == null) {
                    Modifier.clickable(interactionSource = null, indication = null, onClick = onClick)
                } else {
                    Modifier
                        .onMenuKey(onLongClick)
                        .combinedClickable(
                            interactionSource = null,
                            indication = null,
                            onLongClick = onLongClick,
                            onClick = onClick,
                        )
                },
            ),
    ) {
        content(focused)
    }
}

/**
 * Scales up while focused, unless "reduce motion" is on. With [maxWidthGrowth] it gets at most
 * that much wider, however wide it is; its height still scales in full.
 *
 * Nixie (TV 1.4, grid): a modifier node that runs its own 200 ms zoom when the focus changes, in place of an
 * `animateFloatAsState` per element: every card of a row composed on a 2 GB box made an animation and its coroutine
 * that only ever ran for the one card that took the focus.
 */
@Composable
fun Modifier.focusScale(focused: Boolean, maxWidthGrowth: Dp = Dp.Unspecified): Modifier = this then FocusScaleElement(
    // Nixie: a theme's own focus zoom (Cinematic: 1.1).
    target = if (focused && !LocalReduceMotion.current) themedFocusScale() else 1f,
    maxWidthGrowth = maxWidthGrowth,
)

/** How long the focus zoom takes, as Glacier's `animateFloatAsState(tween(200))`. */
internal const val FOCUS_SCALE_MS = 200

internal data class FocusScaleElement(val target: Float, val maxWidthGrowth: Dp) :
    ModifierNodeElement<FocusScaleNode>() {
    override fun create() = FocusScaleNode(target, maxWidthGrowth)

    override fun update(node: FocusScaleNode) = node.update(target, maxWidthGrowth)

    override fun InspectorInfo.inspectableProperties() {
        name = "focusScale"
        properties["target"] = target
        properties["maxWidthGrowth"] = maxWidthGrowth
    }
}

/** The zoom of [FocusScaleElement]: at its target at once when made or reused, animated to a new one. */
internal class FocusScaleNode(private var target: Float, private var maxWidthGrowth: Dp) :
    Modifier.Node(),
    LayoutModifierNode {
    private var scale by mutableFloatStateOf(target)
    private var zoom: Job? = null

    override val shouldAutoInvalidate = false

    /** Read in the layer only, so the zoom's frames redraw the element without composing or measuring it. */
    private val layer: GraphicsLayerScope.() -> Unit = {
        val s = scale
        scaleY = s
        scaleX = if (maxWidthGrowth == Dp.Unspecified || size.width <= 0f) {
            s
        } else {
            val growth = ((s - 1f) / (themedFocusScale() - 1f)) * maxWidthGrowth.toPx()
            minOf(s, 1f + growth / size.width)
        }
    }

    fun update(newTarget: Float, newMaxWidthGrowth: Dp) {
        if (newMaxWidthGrowth != maxWidthGrowth) {
            maxWidthGrowth = newMaxWidthGrowth
            if (isAttached) invalidatePlacement()
        }
        if (newTarget == target) return
        target = newTarget
        zoom?.cancel()
        if (!isAttached) {
            scale = newTarget
            return
        }
        val from = scale
        zoom = coroutineScope.launch {
            animate(from, newTarget, animationSpec = tween(FOCUS_SCALE_MS)) { value, _ -> scale = value }
        }
    }

    override fun onReset() = settle()

    override fun onDetach() = settle()

    private fun settle() {
        zoom?.cancel()
        zoom = null
        scale = target
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.placeWithLayer(0, 0, layerBlock = layer) }
    }
}

/** Accent border, 4px ring and drop shadow while focused; [unfocusedBorder] otherwise. */
@Composable
fun Modifier.focusFrame(
    focused: Boolean,
    shape: Shape,
    unfocusedBorder: Color = Color.Transparent,
    borderWidth: Int = 2,
): Modifier {
    val accent = LocalAccent.current.main
    // Nixie: a theme's own focus frame (Drive-in: a two-tone neon ring).
    NixieTheme.tokens.focus?.let { return themedFocusFrame(focused, shape, it, unfocusedBorder, borderWidth) }
    // Nixie (TV-S2): no invisible border drawn on every card at rest.
    if (!focused && unfocusedBorder.alpha == 0f) return this
    return this
        .then(if (focused) Modifier.focusRing(shape, accent) else Modifier)
        .border(borderWidth.dp, if (focused) accent else unfocusedBorder, shape)
}

/** `box-shadow: 0 0 0 4px accent/0.3, 0 22px 48px -16px rgba(0,0,0,.7)`. */
private fun Modifier.focusRing(shape: Shape, accent: Color): Modifier = this
    // Nixie: no soft shadow (an offscreen blur) on boxes that cannot afford it (NixieVisuals).
    .then(
        if (NixieVisuals.current.shadows) {
            Modifier.dropShadow(
                shape,
                Shadow(
                    radius = 48.dp,
                    spread = (-16).dp,
                    color = Color.Black.copy(alpha = 0.7f),
                    offset = DpOffset(0.dp, 22.dp),
                ),
            )
        } else {
            Modifier
        },
    )
    .drawWithContent {
        val ring = 4.dp.toPx()
        val outline = shape.createOutline(Size(size.width + ring, size.height + ring), layoutDirection, this)
        translate(-ring / 2, -ring / 2) {
            drawOutline(outline, accent.copy(alpha = 0.3f), style = Stroke(width = ring))
        }
        drawContent()
    }

// Nixie: the theme's focus zoom, Glacier's FocusScale when the theme leaves it unset.
private fun themedFocusScale(): Float = NixieTheme.tokens.focusZoom.takeIf { !it.isNaN() } ?: FocusScale

/** The remote's menu key, the other way to a long press's options. */
fun Modifier.onMenuKey(action: () -> Unit): Modifier = onKeyEvent { event ->
    if (event.key != Key.Menu) return@onKeyEvent false
    if (event.type == KeyEventType.KeyUp) action()
    true
}

/**
 * For what holding OK opens: OK does nothing here until it is pressed anew.
 * A real remote keeps repeating OK while it is held, and those repeats and
 * the release would otherwise click whatever just got focus.
 */
@Composable
fun Modifier.ignoreHeldOk(): Modifier {
    var armed by remember { mutableStateOf(false) }
    return onPreviewKeyEvent { event ->
        if (event.key != Key.DirectionCenter && event.key != Key.Enter &&
            event.key != Key.NumPadEnter
        ) {
            return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) armed = true
        !armed
    }
}
