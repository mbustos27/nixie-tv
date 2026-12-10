// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.start

import android.app.Application
import android.graphics.Typeface
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.github.glacier_jellyfin.androidtv.core.designsystem.GoogleSans
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * TV 1.2 (queue 3, the owner's box: the cold start's first frames skipped 30): Google Sans's four weights are made
 * into typefaces off the main thread when the app starts, through Compose's own resolver, so the first frame's text
 * finds them ready.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real typefaces: a font that can't be read is the TV's own, as on a device
class NixieFontWarmUpTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `the start resolves every weight of Google Sans, off the thread that started it`() {
        val asked = Collections.synchronizedList(mutableListOf<Pair<FontWeight, String>>())
        val done = CountDownLatch(WEIGHTS.size)
        NixieFontWarmUp.start(context) { family, weight ->
            assertSame(GoogleSans, family)
            asked += weight to Thread.currentThread().name
            done.countDown()
        }

        assertTrue("the weights were asked for", done.await(5, TimeUnit.SECONDS))
        assertEquals(WEIGHTS, asked.map { it.first })
        val starter = Thread.currentThread().name
        assertTrue("off $starter: $asked", asked.all { (_, thread) -> thread != starter })
    }

    @Test
    fun `Compose's own resolver makes all four typefaces from Google Sans's file, not the TV's own font`() {
        val resolver = NixieFontWarmUp.resolverOf(context)
        assertEquals(WEIGHTS.size, NixieFontWarmUp.warm(resolver))

        // a font that can't be read falls back to the TV's own without a word: the first frame would then read nothing
        val tvs = WEIGHTS.map { resolver.resolve(FontFamily.Default, it) } + Typeface.DEFAULT
        val made = WEIGHTS.map { resolver.resolve(GoogleSans, it) }
        assertTrue("typefaces: $made", made.all { it is Typeface })
        assertTrue("Google Sans, not a fallback: $made", made.none { it in tvs })
    }

    private companion object {
        val WEIGHTS = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)
    }
}
