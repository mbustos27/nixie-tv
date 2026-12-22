// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
@file:Suppress("MaxLineLength")

package io.github.mbustos27.nixie.tv.start

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.setup.SiloField
import io.github.glacier_jellyfin.androidtv.setup.SiloSignInViewModel
import io.github.glacier_jellyfin.androidtv.setup.SiloStage
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.jellyfin.InconclusiveFailure
import io.github.mbustos27.nixie.tv.jellyfin.SiloApiFactory
import io.github.mbustos27.nixie.tv.silo.SiloClient
import io.github.mbustos27.nixie.tv.silo.SiloClientFactory
import io.github.mbustos27.nixie.tv.silo.SiloContract
import io.github.mbustos27.nixie.tv.silo.SiloIds
import io.github.mbustos27.nixie.tv.silo.SiloSessions
import io.github.mbustos27.nixie.tv.silo.nixieSignedIn
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.0.2 (Silo native, step 2a), finished natively in TV 1.1 (S0): typing a Silo server's own address. The real view
 * model, Silo client and session store against a small Silo on 127.0.0.1 (the contract's routes): the native session
 * is the sign-in, kept with the accounts, and nothing goes to Silo's Jellyfin layer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SiloSignInTest {

    /** What the fake Silo does; every request it got is in [seen] as "METHOD path [headers]". */
    private class Silo {
        var expires = 900
        var pollHttp = 200
        var loginRaw: String? = null
        var truncate = false
        var apiMajor = 2
        var profiles = """[{"id":"p1","name":"Main","has_pin":false,"is_primary":true}]"""
        var login = 200
        var deviceStatus = "approved"
        var pollProfile = ""
        val seen = CopyOnWriteArrayList<String>()
    }

    private val silo = Silo()
    private lateinit var server: HttpServer
    private var state = AccountState()
    private val accounts = mockk<AccountRepository>(relaxed = true)
    private val sessions = mockk<SessionManager>(relaxed = true)
    private lateinit var address: String

    @Before
    fun start() {
        Dispatchers.setMain(Dispatchers.Unconfined) // real time: the code poll waits
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x -> answer(x) }
        server.start()
        address = "http://127.0.0.1:${server.address.port}"
        coEvery { accounts.current() } answers { state }
        coEvery { sessions.open(any(), any()) } returns true
        coEvery { accounts.nixieUpdate(any()) } answers {
            synchronized(this@SiloSignInTest) { state = firstArg<(AccountState) -> AccountState>()(state) }
        }
    }

    @After
    fun stop() {
        server.stop(0)
        Dispatchers.resetMain()
    }

    @Suppress("CyclomaticComplexMethod")
    private fun answer(x: HttpExchange) {
        val path = x.requestURI.path
        fun header(name: String) = x.requestHeaders.getFirst(name)
        val profile = header("X-Profile-Id")
        val proof = header("X-Profile-Token")
        val device = header("X-Silo-Device-Name")
        val deviceId = header("X-Silo-Device-Id")
        val bearer = header("Authorization")?.removePrefix("Bearer ")
        silo.seen += "${x.requestMethod} $path profile=$profile ptoken=$proof dev=$device id=$deviceId bearer=$bearer"
        val body = x.requestBody.readBytes().decodeToString()
        var status = 200
        var headers = mapOf("Content-Type" to "application/json")
        val json = when {
            path == "/api/v2/auth/login" && silo.truncate -> {
                x.sendResponseHeaders(200, 500)
                x.responseBody.write("{\"access".toByteArray())
                x.responseBody.flush()
                x.close()
                return
            }

            path == "/api/v2/auth/login" && silo.loginRaw != null -> silo.loginRaw!!

            path == "/api/v2/auth/login" -> {
                status = silo.login
                if (status == 429) headers = headers + ("Retry-After" to "120")
                if (status == 200) PAIR else """{"type":"x/invalid_credentials"}"""
            }

            path == "/api/v2/auth/device/start" ->
                """{"device_code":"dc","user_code":"ABCD-1234","verification_uri":"http://silo.invalid/activate","expires_in":${silo.expires},"interval":1}"""

            path == "/api/v2/auth/device/poll" && silo.pollHttp != 200 -> {
                status = silo.pollHttp
                headers = headers + ("Retry-After" to "100")
                "{}"
            }

            path == "/api/v2/auth/device/poll" -> if (silo.deviceStatus == "approved") {
                """{"status":"consumed","poll_after":1,"profile_id":"${silo.pollProfile}","profile_token":"${if (silo.pollProfile.isEmpty()) "" else "pt-9"}","tokens":$PAIR}"""
            } else {
                """{"status":"${silo.deviceStatus}","poll_after":1}"""
            }

            path == "/api/v2/system/info" -> """{"api_major":${silo.apiMajor},"server_version":"qa","contract_digest":"${SiloContract.BUILT_AGAINST}","links":{}}"""

            path == "/api/v2/system/identity" -> """{"server_id":"silo-server-1"}"""

            path == "/api/v2/account/me" -> """{"id":"acct-7","username":"anna","password_change_required":false}"""

            path == "/api/v2/profiles" -> """{"items":${silo.profiles}}"""

            path.endsWith("/verify-pin") ->
                if (body.contains("1234")) """{"valid":true,"profile_token":"pt-1"}""" else """{"valid":false}"""

            path == "/api/v2/auth/logout" || path.endsWith("/device/cancel") -> "{}"

            else -> {
                status = 404
                "{}"
            }
        }
        val bytes = json.toByteArray()
        headers.forEach { (k, v) -> x.responseHeaders.add(k, v) }
        x.sendResponseHeaders(status, bytes.size.toLong())
        x.responseBody.use { it.write(bytes) }
    }

    private fun model(): SiloSignInViewModel {
        val factory = SiloClientFactory(SiloClient.http(), "Living room TV")
        return SiloSignInViewModel(
            SavedStateHandle(mapOf("address" to address)),
            factory,
            SiloSessions(accounts, factory, RuntimeEnvironment.getApplication()),
            accounts,
            sessions,
        )
    }

    /** Waits (real time) until [ok] holds: the view model's work runs on its own threads. */
    private fun until(what: String, ok: () -> Boolean) = runBlocking {
        val end = System.currentTimeMillis() + 15_000
        while (!ok() && System.currentTimeMillis() < end) kotlinx.coroutines.delay(25)
        assertTrue("timed out waiting for $what; seen ${silo.seen}", ok())
    }

    private fun typePassword(vm: SiloSignInViewModel) {
        vm.usePassword()
        vm.setText(SiloField.Username, "anna")
        vm.setText(SiloField.Password, "pw")
        vm.signInWithPassword()
    }

    private fun events(vm: SiloSignInViewModel): MutableList<Any> {
        val got = CopyOnWriteArrayList<Any>()
        kotlinx.coroutines.GlobalScope.launch(Dispatchers.Unconfined) { vm.events.collect { got += it } }
        return got
    }

    private fun waitedFor(ms: Long) = runBlocking { kotlinx.coroutines.delay(ms) }

    private fun navigated(got: List<Any>) = got.any { it is UiEvent.Navigate }

    private val profileUser get() = SiloIds.profileUser("acct-7", "p1").toString()

    @Test
    fun `a code is shown, approved, and the native session is the sign-in, with nothing asked of the Jellyfin layer`() {
        val vm = model()
        val got = events(vm)
        until("the sign-in") { navigated(got) }
        val kept = state.nixieSilo.single()
        assertEquals("silo-server-1", kept.serverId)
        assertEquals("acct-7", kept.accountId)
        assertEquals(address, kept.siloUrl)
        assertEquals("access-1", kept.accessToken)
        assertEquals("refresh-1", kept.refreshToken)
        val user = state.users.single()
        assertEquals(profileUser, user.userId)
        assertEquals("Main", user.name)
        assertNull(user.accessToken)
        assertEquals("p1", user.nixieSilo?.profileId)
        assertTrue(state.nixieSignedIn(user))
        assertEquals(address, state.servers.single().address)
        coVerify { sessions.open("silo-server-1", profileUser) }
        // the login session's device id is kept with it, and every request of the attempt sent the same one
        assertEquals(1, silo.seen.map { it.substringAfter(" id=").substringBefore(" ") }.distinct().size)
        assertTrue(silo.seen.first().contains("id=${kept.deviceId}"))
        assertTrue("only Silo's own API: ${silo.seen}", silo.seen.all { it.split(' ')[1].startsWith("/api/v2/") })
        assertTrue(silo.seen.none { it.contains("connect-info") || it.contains("approve-handoff") })
        assertTrue("the kept session is not ended", silo.seen.none { it.contains("/auth/logout") })
        assertEquals("", vm.state.value.password)
    }

    @Test
    fun `a password works the same way, and a wrong one says so and stays`() {
        silo.login = 401
        val vm = model()
        val got = events(vm)
        typePassword(vm)
        until("the wrong-password words") { vm.state.value.message?.first == R.string.nixie_silo_wrong_password }
        assertEquals(SiloStage.Password, vm.state.value.stage)
        silo.login = 200
        vm.setText(SiloField.Password, "pw2")
        vm.signInWithPassword()
        until("the sign-in") { navigated(got) }
        assertEquals(1, state.nixieSilo.size)
    }

    @Test
    fun `only a code sign-in says Quick Connect, never a password one`() {
        // TV 1.4: the box said "Signed in with Quick Connect" after a password sign-in
        silo.deviceStatus = "pending" // the code is never approved: the password is the sign-in
        val byPassword = model()
        val gotPassword = events(byPassword)
        typePassword(byPassword)
        until("the password sign-in") { navigated(gotPassword) }
        assertTrue(silo.seen.toString(), silo.seen.any { it.startsWith("POST /api/v2/auth/login") })
        assertFalse(gotPassword.toString(), UiEvent.Toast(R.string.quick_connect_signed_in) in gotPassword)

        silo.deviceStatus = "approved"
        val byCode = model()
        val gotCode = events(byCode)
        until("the code sign-in") { navigated(gotCode) }
        assertTrue(gotCode.toString(), UiEvent.Toast(R.string.quick_connect_signed_in) in gotCode)
    }

    @Test
    fun `a locked name says how long, from Retry-After`() {
        silo.login = 429
        val vm = model()
        typePassword(vm)
        until("the busy words") { vm.state.value.message?.first == R.string.nixie_server_busy_minutes }
        assertEquals(listOf(2), vm.state.value.message?.second)
    }

    @Test
    fun `a PIN profile asks for the PIN, a wrong one says so, the right one keeps its proof`() {
        silo.profiles =
            """[{"id":"p1","name":"Main","has_pin":false,"is_primary":true},{"id":"p2","name":"locked","has_pin":true,"is_primary":false}]"""
        val vm = model()
        val got = events(vm)
        typePassword(vm)
        until("the profiles") { vm.state.value.stage == SiloStage.Profiles }
        vm.pickProfile(vm.state.value.profiles.last())
        assertEquals(SiloStage.Pin, vm.state.value.stage)
        vm.setText(SiloField.Pin, "0000")
        vm.submitPin()
        until("the wrong PIN words") { vm.state.value.message?.first == R.string.nixie_silo_wrong_pin }
        vm.setText(SiloField.Pin, "1234")
        vm.submitPin()
        until("the sign-in") { navigated(got) }
        val user = state.users.single()
        assertEquals("pt-1", user.nixieSilo?.profileToken)
        assertEquals("locked", user.name)
        assertEquals(SiloIds.profileUser("acct-7", "p2").toString(), user.userId)
        assertEquals("", vm.state.value.pin)
    }

    @Test
    fun `a code approved for one profile signs in as it, with the PIN proof the other device gave`() {
        silo.pollProfile = "p1"
        val vm = model()
        val got = events(vm)
        until("the sign-in") { navigated(got) }
        assertEquals("pt-9", state.users.single().nixieSilo?.profileToken)
    }

    @Test
    fun `a server that needs a newer Nixie says so, keeps nothing and ends the session`() {
        silo.apiMajor = 3
        val vm = model()
        typePassword(vm)
        until("the update words") { vm.state.value.message?.first == R.string.nixie_silo_update_nixie }
        until("the session ended") { silo.seen.any { it.contains("/auth/logout") } }
        assertTrue(state.nixieSilo.isEmpty() && state.users.isEmpty())
        coVerify(exactly = 0) { sessions.open(any(), any()) }
    }

    @Test
    fun `a 426 on the sign-in is update Nixie too`() {
        silo.login = 426
        val vm = model()
        typePassword(vm)
        until("the update words") { vm.state.value.message?.first == R.string.nixie_silo_update_nixie }
    }

    @Test
    fun `a declined or expired code says so`() {
        silo.deviceStatus = "denied"
        assertEquals(R.string.nixie_silo_denied, awaitMessage())
        silo.deviceStatus = "expired"
        assertEquals(R.string.nixie_silo_expired, awaitMessage())
    }

    private fun awaitMessage(): Int? {
        val vm = model()
        until("a message") { vm.state.value.message != null }
        return vm.state.value.message?.first
    }

    @Test
    fun `the typed address becomes http for a port or an IP and https for a name`() {
        val f = SiloApiFactory("x")
        assertEquals("http://10.0.2.2:8290", f.baseAddress("10.0.2.2:8290"))
        assertEquals("https://g1.example.com", f.baseAddress(" g1.example.com/ "))
        assertEquals("http://localhost", f.baseAddress("localhost"))
        assertEquals("https://x.org/a", f.baseAddress("https://x.org/a/"))
    }

    @Test
    fun `no password token or code is put in a header`() {
        silo.login = 401
        val vm = model()
        typePassword(vm)
        until("the words") { vm.state.value.message != null }
        assertTrue(silo.seen.none { it.contains("pw") })
    }

    @Test
    fun `leaving at the code step stops the poll for good, cancels the open code and goes nowhere`() {
        silo.deviceStatus = "pending"
        val vm = model()
        val got = events(vm)
        until("the first poll") { silo.seen.count { it.contains("device/poll") } >= 1 }
        vm.leave()
        until("the code cancelled") { silo.seen.any { it.contains("/device/cancel") } }
        val polls = silo.seen.count { it.contains("device/poll") }
        waitedFor(2_500) // two more poll intervals
        assertEquals("no poll after leaving", polls, silo.seen.count { it.contains("device/poll") })
        assertTrue(!navigated(got))
    }

    @Test
    fun `leaving after the sign-in to Silo, before a profile, ends Silo's session and keeps nothing`() {
        silo.profiles = TWO_PROFILES
        val vm = model()
        typePassword(vm)
        until("the profiles") { vm.state.value.stage == SiloStage.Profiles }
        vm.leave()
        until("the session ended") { silo.seen.any { it.contains("/auth/logout") } }
        assertTrue(state.nixieSilo.isEmpty())
    }

    @Test
    fun `a code that is never entered ends at expires_in, even when Silo keeps asking for 100 seconds`() {
        silo.deviceStatus = "pending"
        silo.expires = 2
        silo.pollHttp = 429
        val vm = model()
        val started = System.nanoTime()
        until("the code to expire") { vm.state.value.message?.first == R.string.nixie_silo_expired }
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue("took $seconds s, not the 100 s Silo asked", seconds < 6)
        until("the code cancelled") { silo.seen.any { it.contains("/device/cancel") } }
    }

    @Test
    fun `Back while the session is being saved keeps it, and ends nothing on Silo`() {
        coEvery { accounts.nixieUpdate(any()) } coAnswers {
            kotlinx.coroutines.delay(1_500) // a slow encrypted write
            synchronized(this@SiloSignInTest) { state = firstArg<(AccountState) -> AccountState>()(state) }
        }
        val vm = model()
        typePassword(vm)
        until("the save under way") { silo.seen.any { it.contains("/account/me") } }
        waitedFor(300)
        vm.leave() // Back on "Signing in …"
        until("the session saved") { state.nixieSilo.isNotEmpty() }
        waitedFor(1_000)
        assertTrue("the saved pair is not logged out", silo.seen.none { it.contains("/auth/logout") })
    }

    @Test
    fun `a profile that is kept but doesn't open says so in its own words, and stays kept`() {
        coEvery { sessions.open(any(), any()) } returns false
        val vm = model()
        typePassword(vm)
        until("the words") { vm.state.value.message?.first == R.string.nixie_silo_not_opened }
        assertEquals(1, state.nixieSilo.size)
        assertTrue(silo.seen.none { it.contains("/auth/logout") })
    }

    @Test
    fun `a save that fails on this TV says so, not that Silo refused, and ends the pair on Silo`() {
        val vm = model()
        coEvery { accounts.current() } throws IllegalStateException("the accounts file couldn't be read")
        typePassword(vm)
        until("the words") { vm.state.value.message?.first == R.string.nixie_silo_failed_here }
        until("the pair ended on Silo") { silo.seen.any { it.contains("/auth/logout") } }
    }

    @Test
    fun `a reply that is not an object, or is cut off, is plain words and not a crash`() {
        silo.loginRaw = "[1,2,3]"
        val vm = model()
        typePassword(vm)
        until("words for the array") { vm.state.value.message?.first == R.string.nixie_silo_odd_answer }
        silo.loginRaw = null
        silo.truncate = true
        val cut = model()
        typePassword(cut)
        until("words for the cut-off body") { cut.state.value.message?.first == R.string.nixie_silo_unreachable }
    }

    @Test
    fun `the device name is the one the Jellyfin path sends`() {
        val vm = model()
        until("the start") { silo.seen.any { it.contains("device/start") } }
        assertTrue(silo.seen.first { it.contains("device/start") }.contains("dev=Living room TV"))
        vm.leave()
    }

    @Test
    fun `a failure that says nothing about the address is no reason to look for Silo there`() {
        assertTrue(InconclusiveFailure.of(java.net.SocketTimeoutException()))
        assertTrue(InconclusiveFailure.of(javax.net.ssl.SSLHandshakeException("x")))
        assertTrue(InconclusiveFailure.of(RuntimeException(java.net.SocketTimeoutException())))
        assertTrue(InconclusiveFailure.of(InvalidStatusException(503)))
        assertTrue(InconclusiveFailure.of(InvalidStatusException(429)))
        assertTrue(!InconclusiveFailure.of(InvalidStatusException(404)))
        assertTrue(!InconclusiveFailure.of(java.net.UnknownHostException()))
        assertTrue(!InconclusiveFailure.of(null))
    }

    private companion object {
        const val PAIR = """{"access_token":"access-1","refresh_token":"refresh-1","expires_in":900,"user":{"id":"acct-7","username":"anna"}}"""
        const val TWO_PROFILES =
            """[{"id":"p1","name":"Main","has_pin":false,"is_primary":true},{"id":"p2","name":"Kids","has_pin":false,"is_primary":false}]"""
    }
}
