// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.data.play

import io.github.glacier_jellyfin.androidtv.core.data.media.Languages
import io.github.glacier_jellyfin.androidtv.core.data.media.Track
import io.github.mbustos27.nixie.tv.subtitles.PictureSubtitles
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * TV 1.5.4: what a show's picture subtitle (PGS, VobSub, DVB) came to the last time, so that a next episode that
 * starts with the same kept subtitle asks the server once. Until 1.5.3 every episode was asked for as usual first and
 * then again as a burn-in, with the same answer each time.
 *
 * Only a subtitle carried over from the last episode follows it: one the viewer picks is always asked for in full. Kept
 * per profile and show, for the same language, codec and kind (a file of its own or not), until the app ends.
 */
class PictureAsks(private val account: () -> String?) {
    enum class Way {
        /** Only a burn-in can show it, at any quality: asked for as one from the start. */
        BurnIn,

        /** The server can't burn it in either: the burn-in is not asked for. */
        NotShown,
    }

    private class Asking(
        val itemId: UUID,
        val key: String,
        val kept: Boolean,
    )

    private val ways = ConcurrentHashMap<String, Way>()

    @Volatile private var asking: Asking? = null

    /** The player opens [itemId] of [show] with [subtitle]; [kept]: carried over from the last episode, not picked. */
    fun opens(
        itemId: UUID,
        show: String,
        subtitle: Track?,
        kept: Boolean,
    ) {
        asking = subtitle?.takeIf { PictureSubtitles.isPictureCodec(it.codec) }?.let {
            val language = Languages.iso3(it.language) ?: it.language
            val key = listOf(account(), show, language, it.codec?.lowercase(), it.forced, it.external)
            Asking(itemId, key.joinToString("|"), kept)
        }
    }

    /** What the subtitle [itemId] opens with came to the last time; null when not known or picked by the viewer. */
    fun way(itemId: UUID): Way? = asking?.takeIf { it.kept && it.itemId == itemId }?.let { ways[it.key] }

    /** The subtitle [itemId] was opened with came to [way]; null: it shows without a burn-in. */
    fun came(itemId: UUID, way: Way?) {
        val key = asking?.takeIf { it.itemId == itemId }?.key ?: return
        if (way == null) ways.remove(key) else ways[key] = way
    }
}
