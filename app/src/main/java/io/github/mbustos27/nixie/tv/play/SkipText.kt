// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.glacier_jellyfin.androidtv.R
import io.github.mbustos27.nixie.tv.data.skips.SegmentSource
import java.util.Locale

/** Where a skip came from, in the Skip button's description. */
@StringRes
fun SegmentSource.descriptionRes(): Int = when (this) {
    SegmentSource.Server -> R.string.nixie_skip_source_server
    SegmentSource.Chapters -> R.string.nixie_skip_source_chapters
    SegmentSource.Online -> R.string.nixie_skip_source_online
    SegmentSource.Learned -> R.string.nixie_skip_source_learned
}

/** The Skip button's description: its label, then where the skip came from ("Skip intro. From the file's chapters"). */
@Composable
fun Modifier.skipSource(
    @StringRes label: Int,
    source: SegmentSource,
    lengthMs: Long,
): Modifier {
    val description = stringResource(
        R.string.nixie_skip_described,
        stringResource(label) + " (" + skipLength(lengthMs) + ")",
        stringResource(source.descriptionRes()),
    )
    return semantics { contentDescription = description }
}

/** How long a skip jumps, as the pill says it: "0:45", "1:05", at least "0:01". Whole seconds, rounded up. */
fun skipLength(ms: Long): String {
    val seconds = ((ms + 999) / 1000).coerceAtLeast(1)
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
