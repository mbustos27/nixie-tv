// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.play

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.OverlayCard
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillButton

/** "Still watching?": the episode ended and nothing plays until Continue; Back or no answer in 30 s stops. */
@Composable
fun StillWatchingCard(onContinue: () -> Unit, onStop: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    OverlayCard {
        Text(stringResource(R.string.nixie_still_title), style = GlacierText.display(44), color = GlacierColors.Ice)
        Text(stringResource(R.string.nixie_still_body), style = GlacierText.body(21), color = GlacierColors.Mist)
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            PillButton(
                stringResource(R.string.nixie_still_continue),
                onClick = onContinue,
                primary = true,
                width = 260,
                modifier = Modifier.focusRequester(first),
            )
            PillButton(stringResource(R.string.nixie_still_stop), onClick = onStop, width = 260)
        }
    }
}
