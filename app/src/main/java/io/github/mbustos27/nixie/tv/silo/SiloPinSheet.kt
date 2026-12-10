// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierIcons
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.LocalAccent
import io.github.glacier_jellyfin.androidtv.core.designsystem.ModalSheet
import io.github.glacier_jellyfin.androidtv.core.designsystem.PillButton
import io.github.glacier_jellyfin.androidtv.core.designsystem.SystemTextInput
import io.github.glacier_jellyfin.androidtv.setup.InputField
import io.github.glacier_jellyfin.androidtv.ui.Toaster
import io.github.mbustos27.nixie.tv.designsystem.asAccentText

/**
 * TV 1.1 (E): a Silo PIN profile's PIN on "Who's watching". Silo's PINs are any length (1 to 72 bytes), so it is typed
 * with the system keyboard, as on Silo's sign-in, and sent with Continue: once per press, never by itself.
 */
@Composable
fun SiloPinSheet(
    ask: SiloPinAsk,
    onType: (Boolean) -> Unit,
    onText: (String) -> Unit,
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalSheet(onDismiss = onDismiss) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.pin_title, ask.profile.name),
                style = GlacierText.display(28),
                color = GlacierColors.Ice,
                textAlign = TextAlign.Center,
            )
            Text(
                wordsOf(ask.words),
                style = GlacierText.body(17),
                color = if (ask.words != null) LocalAccent.current.main.asAccentText() else GlacierColors.Mist,
                textAlign = TextAlign.Center,
            )
        }
        val first = remember { FocusRequester() }
        // F (the emulator pass): the keyboard's own field sits inside the sheet, under the PIN field. The sheet keeps
        // focus in itself, so one beside it never got focus and the system keyboard never came up.
        Box {
            InputField(
                label = stringResource(R.string.nixie_silo_pin),
                icon = GlacierIcons.Password,
                value = ask.pin,
                placeholder = stringResource(R.string.nixie_silo_pin_hint),
                editing = ask.typing,
                onClick = { onType(true) },
                masked = true,
                focusRequester = first,
            )
            SystemTextInput(
                text = ask.pin,
                onTextChange = onText,
                open = ask.typing,
                onClose = { done ->
                    onType(false)
                    if (done) onContinue()
                },
                password = true,
            )
        }
        PillButton(
            text = stringResource(R.string.nixie_silo_pin_continue),
            onClick = onContinue,
            primary = true,
            enabled = !ask.busy,
        )
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    }
}

@Composable
private fun wordsOf(words: SiloPinWords?): String = when (words) {
    null -> stringResource(R.string.nixie_silo_pin_ask)

    SiloPinWords.Wrong -> stringResource(R.string.nixie_silo_wrong_pin)

    SiloPinWords.Failed -> stringResource(R.string.nixie_silo_pin_failed)

    is SiloPinWords.Locked -> words.minutes?.let { pluralStringResource(R.plurals.nixie_silo_pin_locked, it, it) }
        ?: stringResource(R.string.nixie_silo_pin_locked_while)
}

/**
 * TV 1.1 (E): "update Nixie", in plain words, once a Silo server refused this Nixie as too old (a 426, or a 410
 * `client_upgrade_required`: [SiloUpgrade]). Said once per run, on whatever screen is showing.
 */
@Composable
fun SiloUpgradeNotice(toaster: Toaster) {
    val required = SiloUpgrade.required.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    LaunchedEffect(required.value) {
        if (required.value) toaster.show(resources.getString(R.string.nixie_silo_update_signed_in))
    }
}
