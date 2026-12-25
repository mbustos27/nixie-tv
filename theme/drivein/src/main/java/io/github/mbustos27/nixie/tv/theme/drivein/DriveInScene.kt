// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// The scene is drawn from coordinates and shares of the screen: those numbers are the art, not magic.
@file:Suppress("MagicNumber", "MatchingDeclarationName")

package io.github.mbustos27.nixie.tv.theme.drivein

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import io.github.mbustos27.nixie.tv.designsystem.NIXIE_SET_APART_PICTURE_TAG
import io.github.mbustos27.nixie.tv.designsystem.NixieHeroRoom
import io.github.mbustos27.nixie.tv.designsystem.NixiePictureAt
import io.github.mbustos27.nixie.tv.designsystem.nixieStill
import kotlin.random.Random

/**
 * Drive-in's dusk, drawn at run time from a few shapes (no image, no blur): a sky from night to a coral horizon, faint
 * stars, the sun low behind the lot, and two layers of mesas. Everything is in dp on the theme's 1920-wide grid, so
 * one drawing fits every TV.
 *
 * TV 1.3 (desktop 1.14 and 1.14.3): the lot and the page's night are in the palette picked for Drive-in, and with an
 * accent picked (not "Theme's own") the whole scene is in the accent's hue at the lightness it has
 * ([DriveInPalette.inAccentHue]), so no pink is left and the sun stays the brightest thing in the sky: the sky, the
 * sun, the stars, the hills, the lot, the screen's frame and lit edge, the beam, the shade and the horizon's glow.
 * The colors are read here, at draw time, so a pick in Settings redraws the scene at once.
 */
internal object Dusk {
    private const val STAR_COUNT = 70

    /** The sky's stops, top to bottom: night to the coral horizon. */
    val skyStops: List<Pair<Float, Color>>
        get() = listOf(
            0f to DriveInPalette.sceneGround(DriveInPalette.Own.Night2),
            0.4f to DriveInPalette.inAccentHue(Color(0xFF2E0A1C)),
            0.72f to DriveInPalette.inAccentHue(Color(0xFF6A1736)),
            1f to DriveInPalette.inAccentHue(Color(0xFFD0475E)),
        )

    /** The afterglow at the horizon under the sun. */
    val glowStops: List<Pair<Float, Color>>
        get() = listOf(
            0f to DriveInPalette.inAccentHue(DriveInPalette.Coral.copy(alpha = 0.55f)),
            0.5f to DriveInPalette.inAccentHue(DriveInPalette.Rose.copy(alpha = 0.16f)),
            1f to Color.Transparent,
        )

    /** The far mesas and the near ridge. */
    val ridges: Pair<Color, Color>
        get() = DriveInPalette.inAccentHue(Color(0xFF3A0B1E)) to DriveInPalette.inAccentHue(Color(0xFF1E0610))

    /** The lot below the horizon, and the page's night (top and bottom of [ground]). */
    val lot: Color get() = DriveInPalette.sceneGround(DriveInPalette.Own.Night2)
    val night: Color get() = DriveInPalette.sceneGround(DriveInPalette.Own.Night)

    /** The last of the glow, low on the page ([ground]). */
    val pageGlow: Color get() = DriveInPalette.inAccentHue(DriveInPalette.Crimson.copy(alpha = 0.22f))

    /** The stars and the sun, top to its foot: in the accent's hue too, each at its own lightness. */
    val star: Color get() = DriveInPalette.inAccentHue(DriveInPalette.NeonCore)
    val sun: List<Color>
        get() = listOf(DriveInPalette.inAccentHue(DriveInPalette.Sun), DriveInPalette.inAccentHue(DriveInPalette.Coral))

    /** Stars as (x share, y share of the sky, radius dp, alpha), fixed so the sky never shuffles between frames. */
    private val stars: List<FloatArray> = Random(66).let { r ->
        List(STAR_COUNT) {
            floatArrayOf(
                r.nextFloat(),
                r.nextFloat() * r.nextFloat(),
                0.7f + r.nextFloat() * 1.1f,
                0.2f + r.nextFloat() * 0.5f,
            )
        }
    }

    /** The far mesas: (x share, height above the horizon in dp). */
    private val farRidge = listOf(
        0f to 10f, 0.05f to 26f, 0.08f to 30f, 0.1f to 58f, 0.17f to 60f, 0.19f to 32f, 0.27f to 28f, 0.31f to 16f,
        0.43f to 14f, 0.47f to 38f, 0.48f to 70f, 0.56f to 72f, 0.58f to 42f, 0.63f to 36f, 0.71f to 20f, 0.81f to 18f,
        0.85f to 46f, 0.87f to 50f, 0.94f to 48f, 0.96f to 24f, 1f to 22f,
    )

    /** The near ridge, lower and darker. */
    private val nearRidge = listOf(
        0f to 18f, 0.12f to 14f, 0.2f to 22f, 0.22f to 36f, 0.3f to 38f, 0.32f to 20f, 0.5f to 12f, 0.66f to 16f,
        0.69f to 30f, 0.76f to 32f, 0.78f to 14f, 1f to 10f,
    )

    /** The sky down to [horizon] (px), with the sun's glow centred at [sunX] (share of the width). */
    fun DrawScope.sky(horizon: Float, sunX: Float) {
        drawRect(
            Brush.verticalGradient(*skyStops.toTypedArray(), endY = horizon),
            size = Size(size.width, horizon),
        )
        // The afterglow, widest at the horizon under the sun.
        drawRect(
            Brush.radialGradient(
                *glowStops.toTypedArray(),
                center = Offset(size.width * sunX, horizon),
                radius = size.width * 0.42f,
            ),
            size = Size(size.width, horizon),
        )
        val sky = horizon * 0.62f
        for (s in stars) {
            drawCircle(
                star.copy(alpha = s[3]),
                radius = s[2].dp.toPx(),
                center = Offset(s[0] * size.width, s[1] * sky),
            )
        }
        // The sun, half set.
        val r = 150.dp.toPx()
        drawCircle(
            Brush.verticalGradient(sun, startY = horizon - r, endY = horizon),
            radius = r,
            center = Offset(size.width * sunX, horizon + r * 0.35f),
        )
    }

    /** Both ridges and the dark ground below [horizon] (px) to the bottom. */
    fun DrawScope.land(horizon: Float) {
        val (far, near) = ridges
        drawPath(ridge(farRidge, horizon), far)
        drawPath(ridge(nearRidge, horizon), near)
        drawRect(lot, Offset(0f, horizon), Size(size.width, size.height - horizon))
    }

    private fun DrawScope.ridge(points: List<Pair<Float, Float>>, horizon: Float) = Path().apply {
        moveTo(0f, horizon + 1f)
        for ((x, h) in points) lineTo(x * size.width, horizon - h.dp.toPx())
        lineTo(size.width, horizon + 1f)
        close()
    }

    /** The page ground: night sky, the last of the glow low down, a few stars. */
    fun DrawScope.ground() {
        drawRect(Brush.verticalGradient(listOf(lot, night)))
        drawRect(
            Brush.radialGradient(
                0f to pageGlow,
                1f to Color.Transparent,
                center = Offset(size.width * 0.7f, size.height * 1.05f),
                radius = size.width * 0.6f,
            ),
        )
        val sky = size.height * 0.4f
        for (s in stars) {
            drawCircle(
                star.copy(alpha = s[3] * 0.6f),
                radius = s[2].dp.toPx(),
                center = Offset(s[0] * size.width, s[1] * sky),
            )
        }
    }
}

/** Where the outdoor screen stands on the hero's 1920 x 680 grid; other heights scale it, right edge fixed. */
private object Screen {
    const val HERO_HEIGHT = 680
    const val RIGHT = 1800
    const val TOP = 136
    const val HEIGHT = 414
    const val HORIZON = 600

    /** The frame round the screen, and the clear ground kept between it and the page's text. */
    const val FRAME = 12
    const val TEXT_GAP = 28

    /** TV 1.4.2, Home: the screen starts under the top bar and keeps this clear above the first row. */
    const val ROOM_TOP = 120
    const val ROOM_GAP = 22
}

/** TV 1.4.2: where the outdoor screen's picture stands on an item page with a [height] dp backdrop (ItemSlots.pictureAt). */
internal fun driveInPictureAt(height: Int): NixiePictureAt {
    val k = height / Screen.HERO_HEIGHT.toFloat()
    val h = Screen.HEIGHT * k
    val w = h * 16f / 9f
    return NixiePictureAt(Screen.RIGHT - w, Screen.TOP * k, w, h)
}

/**
 * TV 1.4.2 (text clear of pictures): where the text of a page with a [height] dp backdrop ends, in dp from the left edge:
 * the outdoor screen's frame less a gap. The item pages' text was as wide as on a page with no picture set apart, so a
 * long title, the overview's right part and the buttons were laid over the screen.
 */
internal fun driveInTextEnd(height: Int): Int {
    val k = height / Screen.HERO_HEIGHT.toFloat()
    val screenLeft = Screen.RIGHT - Screen.HEIGHT * k * 16f / 9f
    return (screenLeft - Screen.FRAME * k - Screen.TEXT_GAP).toInt()
}

/**
 * Home's hero and the item pages' backdrop in Drive-in: dusk over the lot, the feature on the outdoor screen at the
 * right, and the text over the dark sky at the left. [height] is the region's height in dp (Home's hero is 680); the
 * screen scales with it. The projector's beam is a faint wedge, never a blur.
 */
@OptIn(ExperimentalComposeUiApi::class) // testTagsAsResourceId
@Composable
internal fun BoxScope.DriveInHero(
    imageUrl: String?,
    artwork: @Composable (String?, Modifier) -> Unit,
    height: Int = Screen.HERO_HEIGHT,
    /** Fade the foot into the page (the item pages; Home's hero has Glacier's own fade). */
    fadeFoot: Boolean = false,
    /**
     * TV 1.4.2: the outdoor screen stands in the lot. False on an episode's page, whose text takes the page's width
     * beside its still: the dusk alone, shaded all the way across.
     */
    screen: Boolean = true,
    /**
     * TV 1.4.2: Home's room for the screen (LocalNixieHeroRoom). The screen is fitted into it, whole, with the lot's
     * horizon drawn up under it; while the room is not known the lot is drawn without the screen. Null: the grid's
     * own size (the item pages).
     */
    room: NixieHeroRoom? = null,
) {
    val fitted = room?.pictureHeight(Screen.ROOM_TOP, Screen.ROOM_GAP, most = Screen.HEIGHT)
    // The screen stands: not on an episode's page, and on Home only once its room is known and holds it.
    val stands = screen && (room == null || fitted != null)
    val k = fitted?.let { it / Screen.HEIGHT.toFloat() } ?: (height / Screen.HERO_HEIGHT.toFloat())
    // The grid's rows, moved so a fitted screen starts right under the top bar.
    val shift = if (fitted != null) Screen.ROOM_TOP - Screen.TOP * k else 0f
    val screenHeight = Screen.HEIGHT * k
    val screenWidth = screenHeight * 16f / 9f
    val screenLeft = Screen.RIGHT - screenWidth
    val screenTop = Screen.TOP * k + shift
    val horizonAt = Screen.HORIZON * k + shift
    // TV 1.4 (speed): the scene is still, so it is drawn once into a layer of its own, not on every frame.
    Canvas(Modifier.matchParentSize().nixieStill()) {
        val horizon = horizonAt.dp.toPx()
        with(Dusk) {
            sky(horizon, sunX = 0.965f)
            land(horizon)
        }
        val left = screenLeft.dp.toPx()
        val top = screenTop.dp.toPx()
        val w = screenWidth.dp.toPx()
        val h = screenHeight.dp.toPx()
        if (!screen) {
            // The text runs to the page's right edge: shade the whole sky, so it reads at 4.5:1 or better over it.
            drawRect(
                Brush.horizontalGradient(
                    0f to Dusk.night.copy(alpha = 0.86f),
                    0.32f to Dusk.night.copy(alpha = 0.72f),
                    1f to Dusk.night.copy(alpha = 0.6f),
                ),
            )
            if (fadeFoot) fadeFoot(horizon)
            return@Canvas
        }
        if (!stands) {
            // Home, its room not known yet (or too small for a screen): the lot and the text's shade, no screen.
            drawRect(
                Brush.horizontalGradient(
                    0f to Dusk.night.copy(alpha = 0.86f),
                    0.32f to Dusk.night.copy(alpha = 0.6f),
                    0.52f to Color.Transparent,
                ),
            )
            if (fadeFoot) fadeFoot(horizon)
            return@Canvas
        }
        // The posts and the frame.
        val post = 18.dp.toPx() * k
        val steel = DriveInPalette.inAccentHue(Color(0xFF1C0810))
        listOf(left + w * 0.2f, left + w * 0.8f - post).forEach { x ->
            drawRect(steel, Offset(x, top + h), Size(post, horizon - top - h + 6.dp.toPx()))
        }
        val frame = Screen.FRAME.dp.toPx() * k
        drawRoundRect(
            Brush.verticalGradient(
                listOf(DriveInPalette.inAccentHue(Color(0xFF3A1824)), DriveInPalette.inAccentHue(Color(0xFF1C0810))),
            ),
            Offset(left - frame, top - frame),
            Size(w + 2 * frame, h + 2 * frame),
            CornerRadius(4.dp.toPx()),
        )
        // The beam from the booth, low at the left of the lot.
        val booth = Offset(left - 260.dp.toPx() * k, horizon + 40.dp.toPx() * k)
        drawPath(
            Path().apply {
                moveTo(booth.x, booth.y)
                lineTo(left, top)
                lineTo(left, top + h)
                close()
            },
            Brush.linearGradient(
                listOf(Dusk.star.copy(alpha = 0.0f), Dusk.star.copy(alpha = 0.07f)),
                start = booth,
                end = Offset(left, top + h / 2),
            ),
        )
        // Shade at the left, where the text sits, so it reads at 4.5:1 or better over any sky.
        drawRect(
            Brush.horizontalGradient(
                0f to Dusk.night.copy(alpha = 0.86f),
                0.32f to Dusk.night.copy(alpha = 0.6f),
                0.52f to Color.Transparent,
            ),
        )
        if (fadeFoot) fadeFoot(horizon)
    }
    if (!stands) return
    Box(
        Modifier
            .offset(screenLeft.dp, screenTop.dp)
            .size(screenWidth.dp, screenHeight.dp)
            .clip(RoundedCornerShape(2.dp))
            // TV 1.4.2: the gate holds every text clear of this picture.
            .semantics { testTagsAsResourceId = true }
            .testTag(NIXIE_SET_APART_PICTURE_TAG),
    ) {
        artwork(imageUrl, Modifier.fillMaxSize())
    }
    // The screen's lit edge.
    Canvas(
        Modifier
            .offset(screenLeft.dp, screenTop.dp)
            .size(screenWidth.dp, screenHeight.dp),
    ) {
        drawRect(DriveInPalette.inAccentHue(Color(0x8CFFF4EE)), style = Stroke(1.dp.toPx()))
    }
}

/** The page's night rising over the scene's foot, from the [horizon] down. */
private fun DrawScope.fadeFoot(horizon: Float) {
    drawRect(
        Brush.verticalGradient(
            0f to Color.Transparent,
            1f to Dusk.night,
            startY = horizon,
            endY = size.height,
        ),
        Offset(0f, horizon),
        Size(size.width, size.height - horizon),
    )
}

/** Behind the setup and sign-in screens: the lot at dusk, low along the bottom. */
@Composable
internal fun BoxScope.DriveInLot() {
    Canvas(Modifier.matchParentSize().nixieStill()) {
        // TV 1.4 (speed): drawn once, not on every frame
        val horizon = size.height * 0.86f
        with(Dusk) {
            ground()
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    1f to DriveInPalette.inAccentHue(Color(0xFF7A1F3A).copy(alpha = 0.55f)),
                    startY = horizon - 220.dp.toPx(),
                    endY = horizon,
                ),
                Offset(0f, horizon - 220.dp.toPx()),
                Size(size.width, 220.dp.toPx()),
            )
            land(horizon)
        }
    }
}
