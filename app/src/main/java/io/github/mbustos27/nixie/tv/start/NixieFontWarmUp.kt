// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.start

import android.content.Context
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import io.github.glacier_jellyfin.androidtv.core.designsystem.GoogleSans
import io.github.glacier_jellyfin.androidtv.core.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * TV 1.2 (queue 3, the owner's box: the cold start's first frames skipped 30): Google Sans, the app's one font file
 * (a variable font in four weights), is read and made into its typefaces beside the start, off the main thread. The
 * first screen's text then finds them in Compose's shared typeface cache instead of reading the file on the main
 * thread while it lays out the first frame. Nothing waits for it: whatever is not ready yet, the first frame reads
 * itself, as before.
 */
object NixieFontWarmUp {

    /** One typeface asked for, as a screen's text asks Compose's font resolver; the typeface made. */
    fun interface Resolve {
        fun resolve(family: FontFamily, weight: FontWeight): Any?
    }

    /** Starts the warm-up on [Dispatchers.Default]; [resolve] as the app's screens resolve theirs. */
    fun start(context: Context, resolve: Resolve = resolverOf(context)) {
        CoroutineScope(Dispatchers.Default).launch {
            val ready = warm(resolve)
            Log.d(TAG, "Fonts ready off the main thread: $ready weights")
        }
    }

    /** Every weight of [family] resolved, as a first composition asks for it; how many came. */
    fun warm(resolve: Resolve, family: FontFamily = GoogleSans): Int {
        val weights = (family as? FontListFontFamily)?.fonts?.map { it.weight }?.distinct().orEmpty()
        return weights.count { weight -> runCatching { resolve.resolve(family, weight) }.isSuccess }
    }

    /** Compose's own resolver for [context]: its typefaces land in the cache every screen's resolver reads. */
    fun resolverOf(context: Context): Resolve {
        val resolver = createFontFamilyResolver(context.applicationContext)
        return Resolve { family, weight -> resolver.resolve(family, weight).value }
    }

    private const val TAG = "Start"
}
