// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.channels

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import io.github.glacier_jellyfin.androidtv.channels.HomeChannelsWorker
import io.github.glacier_jellyfin.androidtv.core.data.media.HomeScreenContent
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * TV 1.1 (B): the launcher's pictures on Silo. Silo signs every picture address for a while (`exp`), and the launcher
 * keeps the address it was given: an expired one is a 404, a blank card. The rows' own ids are stable (a title's UUID),
 * so writing the rows again in place hands the launcher freshly signed addresses for the same programs. After each
 * write, the rows are written again a little before the first of their pictures expires (one pending refresh, the
 * latest write's), unless the background work's own refresh comes first. A Jellyfin server's pictures carry no
 * signature: nothing is scheduled for them.
 */
object SiloLauncherArt {
    /** How long before the first picture expires the rows are written again. */
    const val MARGIN_MS = 15 * 60_000L

    /** The soonest a refresh is scheduled after a write, whatever the pictures say. */
    const val SOONEST_MS = 15 * 60_000L

    private const val UNIQUE = "home-channels-pictures"
    private const val SECONDS_UP_TO = 100_000_000_000L
    private const val MS_PER_SECOND = 1_000L
    private val ENDS = listOf("exp", "expires")

    /**
     * How long after [now] the rows are to be written again so that none of the pictures in [content] has expired by
     * then; null when none of them is signed with an end (a Jellyfin server's).
     */
    fun refreshInMs(content: HomeScreenContent, now: Long): Long? {
        val titles = content.continueWatching + content.recentlyAdded + content.recentReleases
        val first = titles.asSequence()
            .flatMap { sequenceOf(it.item.posterUrl, it.item.thumbUrl, it.item.backdropUrl) }
            .mapNotNull(::endsAtMs)
            .minOrNull() ?: return null
        return (first - MARGIN_MS - now).coerceAtLeast(SOONEST_MS)
    }

    /** When a signed picture address stops working (epoch ms), from its `exp` (or `expires`); null when unsigned. */
    fun endsAtMs(url: String?): Long? {
        val parsed = url?.toHttpUrlOrNull() ?: return null
        val value = ENDS.firstNotNullOfOrNull { parsed.queryParameter(it)?.toLongOrNull() } ?: return null
        // epoch seconds, as Silo signs them; a value that big is already ms
        return if (value < SECONDS_UP_TO) value * MS_PER_SECOND else value
    }

    /** The rows are written again in [delayMs] (one pending: a later write's replaces it), when online. */
    fun schedule(context: Context, delayMs: Long) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<HomeChannelsWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }
}
