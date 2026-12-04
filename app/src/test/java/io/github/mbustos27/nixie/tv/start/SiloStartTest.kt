// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.start

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.Profile
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import io.github.glacier_jellyfin.androidtv.core.data.settings.SettingsRepository
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerFinder
import io.github.glacier_jellyfin.androidtv.navigation.HomeRoute
import io.github.glacier_jellyfin.androidtv.navigation.ProfilesRoute
import io.github.glacier_jellyfin.androidtv.navigation.SiloSignInRoute
import io.github.glacier_jellyfin.androidtv.profiles.ProfilesViewModel
import io.github.glacier_jellyfin.androidtv.setup.ServerConnector
import io.github.glacier_jellyfin.androidtv.setup.ServerReachability
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.data.SavedHome
import io.github.mbustos27.nixie.tv.data.StartLine
import io.github.mbustos27.nixie.tv.silo.SiloError
import io.github.mbustos27.nixie.tv.silo.SiloFailure
import io.github.mbustos27.nixie.tv.silo.SiloIds
import io.github.mbustos27.nixie.tv.silo.SiloListed
import io.github.mbustos27.nixie.tv.silo.SiloOpened
import io.github.mbustos27.nixie.tv.silo.SiloPinCheck
import io.github.mbustos27.nixie.tv.silo.SiloPinWords
import io.github.mbustos27.nixie.tv.silo.SiloProfileInfo
import io.github.mbustos27.nixie.tv.silo.SiloProfiles
import io.github.mbustos27.nixie.tv.silo.SiloSessions
import io.github.mbustos27.nixie.tv.silo.SiloWhoIsWatching
import io.github.mbustos27.nixie.tv.silo.StoredSiloProfile
import io.github.mbustos27.nixie.tv.silo.StoredSiloSession
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * TV 1.1 (E): the start and "Who's watching" on a Silo server go through the native session only. A Silo profile kept
 * with its account's session opens from what is saved after a restart; the check after Home lists the profiles with
 * that session; the profiles screen lists the account's profiles from Silo, switches without a new sign-in, and
 * leaves a PIN to Silo. **Zero Jellyfin requests**: the Jellyfin finder and authenticator are never asked, at Silo's
 * own address or its layer's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SiloStartTest {

    private val server = StoredServer(
        "s1",
        "Home Silo",
        "http://silo.invalid",
        null,
        0,
        siloUrl = "http://silo.invalid",
    )
    private val mainId = SiloIds.profileUser("acct", "p-main").toString()
    private val kidsId = SiloIds.profileUser("acct", "p-kids").toString()
    private val anna = StoredUser(
        "s1",
        mainId,
        "Anna",
        null,
        null,
        lastUsedAt = 2,
        nixieSilo = StoredSiloProfile("acct", "p-main", primary = true),
    )
    private val session = StoredSiloSession("s1", "acct", "http://silo.invalid", "a", "r", deviceId = "d")
    private val main = SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true)
    private val kids = SiloProfileInfo("p-kids", "Kids", hasPin = true, isPrimary = false)
    private val listed = listOf(SiloListed("s1", "acct", main), SiloListed("s1", "acct", kids))

    /** Every Jellyfin request the start could make: none may happen on a Silo server. */
    private val finder = mockk<ServerFinder>(relaxed = true)
    private val authenticator = mockk<Authenticator>(relaxed = true)
    private val connector = mockk<ServerConnector>(relaxed = true)
    private val sessions = mockk<SessionManager>(relaxed = true) {
        coEvery { open(any(), any()) } returns true
        every { session } returns MutableStateFlow(null)
    }
    private val memory = mockk<StartMemory>(relaxed = true)
    private val who = mockk<SiloWhoIsWatching> {
        coEvery { listed(any()) } returns listed
        coEvery { open(any(), any(), any(), any()) } returns SiloOpened.Home
    }

    @After
    fun noJellyfin() {
        coVerify(exactly = 0) { finder.identify(any()) }
        coVerify(exactly = 0) { finder.probe(any()) }
        coVerify(exactly = 0) { authenticator.publicUsers(any()) }
        coVerify(exactly = 0) { authenticator.isTokenValid(any(), any(), any()) }
        coVerify(exactly = 0) { authenticator.tokenUserId(any(), any(), any()) }
        coVerify(exactly = 0) { connector.adopt(any()) }
        coVerify(exactly = 0) { connector.connect(any()) }
    }

    private fun accounts(state: AccountState) = mockk<AccountRepository> {
        coEvery { current() } returns state
        every { this@mockk.state } returns flowOf(state)
    }

    private fun profiles(
        state: AccountState,
        appStart: Boolean,
        check: StartCheck = mockk(
            relaxed = true,
        ),
    ): ProfilesViewModel {
        val settings = mockk<SettingsRepository> { every { accents(any()) } returns flowOf(emptyMap()) }
        val accounts = accounts(state)
        return ProfilesViewModel(
            SavedStateHandle(mapOf("serverId" to "s1", "appStart" to appStart)),
            accounts,
            authenticator,
            sessions,
            settings,
            ServerReachability(),
            finder,
            connector,
            StartFromSaved(accounts, sessions, memory, mockk<SavedHome>(relaxed = true), check, StartLine()),
            memory,
            who,
        )
    }

    private fun firstEvent(model: ProfilesViewModel): UiEvent? = runBlocking {
        withTimeoutOrNull(2_000) {
            var event: UiEvent? = null
            while (event == null) {
                ShadowLooper.idleMainLooper()
                event = withTimeoutOrNull(50) { model.events.first() }
            }
            event
        }
    }

    private fun idle(model: ProfilesViewModel, until: (ProfilesViewModel) -> Boolean) = runBlocking {
        withTimeoutOrNull(2_000) {
            while (!until(model)) {
                ShadowLooper.idleMainLooper()
                kotlinx.coroutines.delay(10)
            }
        }
    }

    @Test
    fun `after a restart a Silo profile opens from its account's session, with no request`() {
        every { memory.single("s1") } returns mainId
        val check = mockk<StartCheck>(relaxed = true)
        val state = AccountState(servers = listOf(server), users = listOf(anna), nixieSilo = listOf(session))
        val model = profiles(state, appStart = true, check = check)
        assertEquals(HomeRoute, (firstEvent(model) as? UiEvent.Navigate)?.route)
        coVerify { sessions.open("s1", mainId) }
        verify { check.verify(server, match { it.userId == mainId }) }
        coVerify(exactly = 0) { who.listed(any()) }
    }

    @Test
    fun `a signed-out Silo profile never opens from what is saved`() {
        val state = AccountState(servers = listOf(server), users = listOf(anna)) // no session kept
        assertNull(SavedStart.choice(state, "s1", null, mainId))
    }

    @Test
    fun `Who's watching lists the account's profiles from Silo and switches with no new sign-in`() {
        val state = AccountState(servers = listOf(server), users = listOf(anna), nixieSilo = listOf(session))
        val model = profiles(state, appStart = false)
        idle(model) { !it.state.value.loading && it.state.value.profiles.size == 2 }
        val shown = model.state.value.profiles.map { it.profile }
        assertEquals(listOf("Anna", "Kids"), shown.map { it.name })
        assertTrue(shown.all { it.isSignedIn })
        assertEquals(listOf(false, true), shown.map { it.nixieSiloPin })
        model.select(shown[0])
        assertEquals(HomeRoute, (firstEvent(model) as? UiEvent.Navigate)?.route)
        coVerify { who.open("s1", shown[0], listed, null) }
    }

    @Test
    fun `a Silo PIN profile's PIN is Silo's to check, once per press, and a lockout says how long`() {
        val state = AccountState(servers = listOf(server), users = listOf(anna), nixieSilo = listOf(session))
        val model = profiles(state, appStart = false)
        idle(model) { it.state.value.profiles.size == 2 }
        val kidsProfile = model.state.value.profiles[1].profile
        coEvery { who.checkPin("s1", kidsProfile, listed, "0000") } returns SiloPinCheck.Wrong
        coEvery { who.checkPin("s1", kidsProfile, listed, "1111") } returns SiloPinCheck.Locked(287_000)
        model.select(kidsProfile)
        assertEquals(kidsProfile, model.state.value.nixieSiloPin?.profile)
        assertNull("not this TV's own PIN pad", model.state.value.pinFor)
        model.nixieSiloPinText("0000")
        model.nixieSiloPinContinue()
        idle(model) { it.state.value.nixieSiloPin?.words != null }
        assertEquals(SiloPinWords.Wrong, model.state.value.nixieSiloPin?.words)
        assertEquals("the PIN is gone from the field", "", model.state.value.nixieSiloPin?.pin)
        model.nixieSiloPinText("1111")
        model.nixieSiloPinContinue()
        idle(model) { it.state.value.nixieSiloPin?.words is SiloPinWords.Locked }
        assertEquals(SiloPinWords.Locked(5), model.state.value.nixieSiloPin?.words)
        coVerify(exactly = 1) { who.checkPin("s1", kidsProfile, listed, "0000") }
        coVerify(exactly = 1) { who.checkPin("s1", kidsProfile, listed, "1111") }
        coVerify(exactly = 0) { who.open(any(), any(), any(), any()) }
    }

    @Test
    fun `the right PIN opens the profile with Silo's proof`() {
        val state = AccountState(servers = listOf(server), users = listOf(anna), nixieSilo = listOf(session))
        val model = profiles(state, appStart = false)
        idle(model) { it.state.value.profiles.size == 2 }
        val kidsProfile = model.state.value.profiles[1].profile
        coEvery { who.checkPin(any(), any(), any(), any()) } returns SiloPinCheck.Granted("pt")
        model.select(kidsProfile)
        model.nixieSiloPinText("1234")
        model.nixieSiloPinContinue()
        assertEquals(HomeRoute, (firstEvent(model) as? UiEvent.Navigate)?.route)
        coVerify { who.open("s1", kidsProfile, listed, "pt") }
        assertNull(model.state.value.nixieSiloPin)
    }

    @Test
    fun `with no session kept, nobody to pick opens Silo's own sign-in`() {
        coEvery { who.listed(any()) } returns emptyList()
        val model = profiles(AccountState(servers = listOf(server)), appStart = false)
        assertEquals(SiloSignInRoute("http://silo.invalid"), (firstEvent(model) as? UiEvent.Navigate)?.route)
    }

    @Test
    fun `a profile whose account signed out signs in at Silo's own address`() {
        coEvery { who.listed(any()) } returns emptyList()
        val model = profiles(AccountState(servers = listOf(server), users = listOf(anna)), appStart = false)
        idle(model) { it.state.value.profiles.size == 1 }
        val profile = model.state.value.profiles.single().profile
        assertTrue(!profile.isSignedIn)
        model.select(profile)
        assertEquals(SiloSignInRoute("http://silo.invalid"), (firstEvent(model) as? UiEvent.Navigate)?.route)
        model.otherUser()
        assertEquals(SiloSignInRoute("http://silo.invalid"), (firstEvent(model) as? UiEvent.Navigate)?.route)
    }

    // ---- the check after Home

    private fun check(state: AccountState, profiles: SiloProfiles) = StartCheck(
        finder,
        connector,
        authenticator,
        accounts(state),
        sessions,
        memory,
        StartLine(),
        profiles,
        mockk<SiloSessions> { every { ended } returns MutableSharedFlow() },
    )

    private fun redirect(check: StartCheck): Any? = runBlocking { withTimeoutOrNull(2_000) { check.redirects.first() } }

    private val profileAnna = Profile(mainId, "Anna", null, isSignedIn = true, pinLocked = false)

    @Test
    fun `the check after Home lists the profiles with the session, and remembers the single one`() {
        val profiles = mockk<SiloProfiles> { coEvery { list(any()) } returns listOf(main) }
        val state = AccountState(servers = listOf(server), users = listOf(anna), nixieSilo = listOf(session))
        val remembered = kotlinx.coroutines.CompletableDeferred<String?>()
        every { memory.rememberSingle("s1", any()) } answers { remembered.complete(secondArg()) }
        check(state, profiles).verify(server, profileAnna)
        assertEquals(mainId, runBlocking { withTimeoutOrNull(2_000) { remembered.await() } })
        coVerify { profiles.list(StoredSiloSession.keyOf("s1", "acct")) }
    }

    @Test
    fun `a session Silo ended sends the start to Silo's sign-in`() {
        val profiles = mockk<SiloProfiles> {
            coEvery { list(any()) } throws SiloError(SiloFailure.Refused, 401, code = "no_session")
        }
        val state = AccountState(servers = listOf(server), users = listOf(anna), nixieSilo = listOf(session))
        val check = check(state, profiles)
        check.verify(server, profileAnna)
        assertEquals(SiloSignInRoute("http://silo.invalid"), redirect(check))
    }

    @Test
    fun `a profile Silo no longer lists goes back to the profiles`() {
        val profiles = mockk<SiloProfiles> { coEvery { list(any()) } returns listOf(kids) }
        val state = AccountState(servers = listOf(server), users = listOf(anna), nixieSilo = listOf(session))
        val check = check(state, profiles)
        check.verify(server, profileAnna)
        assertEquals(ProfilesRoute("s1"), redirect(check))
    }
}
