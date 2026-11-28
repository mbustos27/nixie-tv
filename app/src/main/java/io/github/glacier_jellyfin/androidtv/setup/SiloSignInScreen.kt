package io.github.glacier_jellyfin.androidtv.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.designsystem.BusyOverlay
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierColors
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierIcons
import io.github.glacier_jellyfin.androidtv.core.designsystem.GlacierText
import io.github.glacier_jellyfin.androidtv.core.designsystem.SystemTextInput
import io.github.glacier_jellyfin.androidtv.core.designsystem.blockKeysWhile
import io.github.glacier_jellyfin.androidtv.ui.CollectEvents
import io.github.glacier_jellyfin.androidtv.ui.UiEvent

/**
 * TV 1.0.2 (Silo native, step 2a): signing in to a Silo server by its own address. A code first (shown as Quick Connect
 * shows its code, with the page to open), a password as the other way, then the profile (and its PIN) and, if Silo gave no
 * address that answers, the Jellyfin address to type. See [SiloSignInViewModel].
 */
@Composable
fun SiloSignInScreen(onNavigate: (UiEvent.Navigate) -> Unit, viewModel: SiloSignInViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CollectEvents(viewModel.events, onNavigate)
    val first = remember { FocusRequester() }
    var keyboardOpen by remember { mutableStateOf(false) }
    // The first control of each stage takes the focus (not while the keyboard is up).
    LaunchedEffect(state.stage) {
        if (state.stage != SiloStage.Working && !keyboardOpen) runCatching { first.requestFocus() }
    }

    fun typing(field: SiloField) {
        viewModel.edit(field)
        keyboardOpen = true
    }

    SetupLayout(
        modifier = Modifier.blockKeysWhile(state.stage == SiloStage.Working),
        intro = { SetupHeading(stringResource(R.string.nixie_silo_title), stringResource(R.string.nixie_silo_intro)) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
            state.message?.let { (id, args) ->
                Text(stringResource(id, *args.toTypedArray()), style = GlacierText.body(20), color = GlacierColors.Ice)
            }
            when (state.stage) {
                SiloStage.Code -> CodeStage(state, first, viewModel)

                SiloStage.Password -> PasswordStage(state, first, viewModel, ::typing, keyboardOpen)

                SiloStage.Profiles -> Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(
                        stringResource(R.string.nixie_silo_profiles),
                        style = GlacierText.body(18),
                        color = GlacierColors.Mist,
                    )
                    state.profiles.forEachIndexed { index, profile ->
                        val pinned = stringResource(R.string.nixie_silo_profile_pin, profile.name)
                        val label = if (profile.hasPin) pinned else profile.name
                        SetupButton(
                            label,
                            onClick = { viewModel.pickProfile(profile) },
                            primary = index == 0,
                            modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                        )
                    }
                }

                SiloStage.Pin -> Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
                    InputField(
                        label = stringResource(R.string.nixie_silo_pin),
                        icon = GlacierIcons.Password,
                        value = state.pin,
                        placeholder = stringResource(R.string.nixie_silo_pin_hint),
                        editing = keyboardOpen && state.field == SiloField.Pin,
                        onClick = { typing(SiloField.Pin) },
                        masked = true,
                        focusRequester = first,
                    )
                    SetupButton(stringResource(R.string.signin_title), onClick = viewModel::submitPin, primary = true)
                }

                SiloStage.Address -> Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
                    InputField(
                        label = stringResource(R.string.nixie_silo_address),
                        icon = GlacierIcons.Server,
                        value = state.jellyfinAddress,
                        placeholder = "http://",
                        editing = keyboardOpen && state.field == SiloField.Address,
                        onClick = { typing(SiloField.Address) },
                        focusRequester = first,
                    )
                    SetupButton(
                        stringResource(R.string.nixie_silo_address_use),
                        onClick = viewModel::useJellyfinAddress,
                        primary = true,
                    )
                }

                SiloStage.Confirm -> Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    SetupButton(
                        stringResource(R.string.nixie_silo_address_use),
                        onClick = viewModel::acceptProposed,
                        primary = true,
                        modifier = Modifier.focusRequester(first),
                    )
                    SetupButton(stringResource(R.string.nixie_silo_confirm_other), onClick = viewModel::typeAnother)
                }

                SiloStage.Working -> Unit
            }
        }
    }

    key(state.field) {
        val field = state.field
        if (field != null) {
            SystemTextInput(
                text = when (field) {
                    SiloField.Username -> state.username
                    SiloField.Password -> state.password
                    SiloField.Pin -> state.pin
                    SiloField.Address -> state.jellyfinAddress
                },
                onTextChange = { viewModel.setText(field, it) },
                open = keyboardOpen,
                onClose = { done ->
                    when {
                        done && field == SiloField.Username -> viewModel.edit(SiloField.Password)

                        else -> {
                            keyboardOpen = false
                            viewModel.edit(null)
                            if (done && field == SiloField.Password) viewModel.signInWithPassword()
                            if (done && field == SiloField.Pin) viewModel.submitPin()
                            if (done && field == SiloField.Address) viewModel.useJellyfinAddress()
                        }
                    }
                },
                password = field == SiloField.Password || field == SiloField.Pin,
            )
        }
    }

    state.status?.let { (id, args) -> BusyOverlay(stringResource(id, *args.toTypedArray())) }
}

@Composable
private fun CodeStage(
    state: SiloUiState,
    first: FocusRequester,
    viewModel: SiloSignInViewModel,
) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        if (state.userCode.isNotEmpty()) {
            Text(
                stringResource(R.string.nixie_silo_code_open),
                style = GlacierText.body(20),
                color = GlacierColors.Mist,
            )
            Text(state.verificationUri, style = GlacierText.mono(26), color = GlacierColors.Ice)
            Text(state.userCode, style = GlacierText.mono(72), color = GlacierColors.Ice)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PulseDot()
                Text(
                    stringResource(R.string.nixie_silo_code_waiting),
                    style = GlacierText.body(18),
                    color = GlacierColors.Mist,
                )
            }
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SetupButton(
                stringResource(R.string.nixie_silo_new_code),
                onClick = viewModel::newCode,
                primary = true,
                modifier = Modifier.focusRequester(first),
            )
            SetupButton(stringResource(R.string.nixie_silo_use_password), onClick = viewModel::usePassword)
        }
    }
}

@Composable
private fun PasswordStage(
    state: SiloUiState,
    first: FocusRequester,
    viewModel: SiloSignInViewModel,
    typing: (SiloField) -> Unit,
    keyboardOpen: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(26.dp)) {
        InputField(
            label = stringResource(R.string.signin_username),
            icon = GlacierIcons.User,
            value = state.username,
            placeholder = stringResource(R.string.signin_username_hint),
            editing = keyboardOpen && state.field == SiloField.Username,
            onClick = { typing(SiloField.Username) },
            focusRequester = first,
        )
        InputField(
            label = stringResource(R.string.signin_password),
            icon = GlacierIcons.Password,
            value = state.password,
            placeholder = stringResource(R.string.signin_password_hint),
            editing = keyboardOpen && state.field == SiloField.Password,
            onClick = { typing(SiloField.Password) },
            masked = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SetupButton(stringResource(R.string.signin_title), onClick = viewModel::signInWithPassword, primary = true)
            SetupButton(stringResource(R.string.nixie_silo_use_code), onClick = viewModel::newCode)
        }
    }
}
