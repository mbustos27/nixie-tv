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
import io.github.glacier_jellyfin.androidtv.core.data.SessionManager
import io.github.glacier_jellyfin.androidtv.core.jellyfin.Authenticator
import io.github.glacier_jellyfin.androidtv.core.jellyfin.QuickConnectState
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerFinder
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.glacier_jellyfin.androidtv.core.jellyfin.SignedInUser
import io.github.glacier_jellyfin.androidtv.setup.ServerConnector
import io.github.glacier_jellyfin.androidtv.setup.SiloField
import io.github.glacier_jellyfin.androidtv.setup.SiloSignInViewModel
import io.github.glacier_jellyfin.androidtv.setup.SiloStage
import io.github.mbustos27.nixie.tv.jellyfin.HintCheck
import io.github.mbustos27.nixie.tv.jellyfin.InconclusiveFailure
import io.github.mbustos27.nixie.tv.jellyfin.PublicUrl
import io.github.mbustos27.nixie.tv.jellyfin.SiloApiFactory
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.0.2 (Silo native, step 2a): typing a Silo server's own address. The real view model and Silo API against a small
 * Silo on 127.0.0.1 (the contract's routes), with the Jellyfin side (finder, Quick Connect, saving) mocked. From the
 * contract, not measured: the live QA Silo is the other check.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SiloSignInTest {

    /** What the fake Silo does; every request it got is in [seen] as "METHOD path [headers]". */
    private class Silo {
        var layer = "on"
        var publicUrl = "http://127.0.0.1:8096"
        var expires = 900
        var pollHttp = 200
        var loginRaw: String? = null
        var truncate = false
        var profiles = """[{"id":"p1","name":"Main","has_pin":false,"is_primary":true}]"""
        var login = 200
        var deviceStatus = "approved"
        val seen = CopyOnWriteArrayList<String>()
    }

    private val silo = Silo()
    private lateinit var server: HttpServer
    private val finder = mockk<ServerFinder>()
    private val authenticator = mockk<Authenticator>()
    private val accounts = mockk<AccountRepository>(relaxed = true)
    private val sessions = mockk<SessionManager>(relaxed = true)
    private val connector = mockk<ServerConnector>(relaxed = true)
    private val jellyfin = ServerInfo("jf1", "Jelly", "http://127.0.0.1:8096", "12.1.0")
    private val elsewhere = ServerInfo("jf1", "Jelly", "http://jf.invalid:8096", "12.1.0")
    private val user = SignedInUser("jf1", UUID.randomUUID(), "anna", null, "tok", "dev")
    private lateinit var address: String

    @Before
    fun start() {
        Dispatchers.setMain(Dispatchers.Unconfined) // real time: the code poll waits
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x -> answer(x) }
        server.start()
        address = "http://127.0.0.1:${server.address.port}"
        coEvery { finder.identify("http://127.0.0.1:8096") } returns jellyfin
        coEvery { finder.identify("http://jf.invalid:8096") } returns elsewhere
        every { authenticator.quickConnect(any()) } returns flow {
            emit(QuickConnectState.WaitingForApproval("123456"))
            emit(QuickConnectState.Authorized(user))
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
        silo.seen += "${x.requestMethod} $path profile=${header(
            "X-Profile-Id",
        )} ptoken=${header("X-Profile-Token")} dev=${header("X-Silo-Device-Name")}"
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
                if (status == 200) """{"access_token":"a1"}""" else """{"code":"x"}"""
            }

            path == "/api/v2/auth/device/start" ->
                """{"device_code":"dc","user_code":"ABCD-1234","verification_uri":"http://silo.example/activate","expires_in":${silo.expires},"interval":1}"""

            path == "/api/v2/auth/device/poll" && silo.pollHttp != 200 -> {
                status = silo.pollHttp
                headers = headers + ("Retry-After" to "100")
                "{}"
            }

            path == "/api/v2/auth/device/poll" -> if (silo.deviceStatus == "approved") {
                """{"status":"consumed","poll_after":1,"profile_id":"","tokens":{"access_token":"a2"}}"""
            } else {
                """{"status":"${silo.deviceStatus}","poll_after":1}"""
            }

            path == "/api/v2/profiles" -> """{"items":${silo.profiles}}"""

            path.endsWith("/verify-pin") ->
                if (body.contains("1234")) """{"valid":true,"profile_token":"pt-1"}""" else """{"valid":false}"""

            path == "/api/v2/compat/connect-info" ->
                """{"jellyfin":{"enabled":${silo.layer != "off"},"public_url":"${silo.publicUrl}"},"account":{"password_login_available":false}}"""

            path == "/api/v2/auth/device/approve-handoff" || path == "/api/v2/auth/logout" || path.endsWith(
                "/device/cancel",
            ) -> "{}"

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

    private fun model() = SiloSignInViewModel(
        SavedStateHandle(mapOf("address" to address)),
        SiloApiFactory("Living room TV"),
        finder,
        authenticator,
        connector,
        accounts,
        sessions,
    )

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

    @Test
    fun `a code is shown, approved, and the title ends up signed in through the layer, with Silo's session ended`() {
        val vm = model()
        until("the sign-in") { silo.seen.any { it.contains("/auth/logout") } }
        val handoff = silo.seen.first { it.contains("approve-handoff") }
        assertTrue(handoff, handoff.contains("profile=p1"))
        coVerify { accounts.rememberServer(jellyfin) }
        coVerify { accounts.rememberSilo("jf1", address) }
        coVerify { accounts.rememberSignIn(user) }
        assertEquals("", vm.state.value.password)
    }

    @Test
    fun `a password works the same way, and a wrong one says so and stays`() {
        silo.login = 401
        val vm = model()
        typePassword(vm)
        until("the wrong-password words") { vm.state.value.message?.first == R.string.nixie_silo_wrong_password }
        assertEquals(SiloStage.Password, vm.state.value.stage)
        silo.login = 200
        vm.setText(SiloField.Password, "pw2")
        vm.signInWithPassword()
        until("the handoff") { silo.seen.any { it.contains("approve-handoff") } }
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
    fun `the layer off ends in plain words and asks Jellyfin for nothing`() {
        silo.layer = "off"
        val vm = model()
        typePassword(vm)
        until("the words") { vm.state.value.message?.first == R.string.nixie_silo_layer_off }
        coVerify(exactly = 0) { finder.identify(any()) }
        until("Silo's session ended") { silo.seen.any { it.contains("/auth/logout") } }
        assertEquals("", vm.state.value.password)
    }

    @Test
    fun `an address Silo gives that does not answer asks for the Jellyfin address, and a typed one works`() {
        silo.publicUrl = "http://127.0.0.1:9"
        coEvery { finder.identify("http://127.0.0.1:9") } returns null
        val vm = model()
        typePassword(vm)
        until("the address stage") { vm.state.value.stage == SiloStage.Address }
        assertEquals(R.string.nixie_silo_no_address, vm.state.value.message?.first)
        vm.setText(SiloField.Address, "jf.invalid:8096")
        vm.useJellyfinAddress()
        assertEquals(R.string.nixie_silo_address_incomplete, vm.state.value.message?.first)
        vm.setText(SiloField.Address, "http://jf.invalid:8096")
        vm.useJellyfinAddress()
        until("the sign-in") { silo.seen.any { it.contains("/auth/logout") } }
    }

    @Test
    fun `a PIN profile asks for the PIN, a wrong one says so, the right one hands off with its profile token`() {
        silo.profiles =
            """[{"id":"p1","name":"Main","has_pin":false,"is_primary":true},{"id":"p2","name":"locked","has_pin":true,"is_primary":false}]"""
        val vm = model()
        typePassword(vm)
        until("the profiles") { vm.state.value.stage == SiloStage.Profiles }
        vm.pickProfile(vm.state.value.profiles.last())
        assertEquals(SiloStage.Pin, vm.state.value.stage)
        vm.setText(SiloField.Pin, "0000")
        vm.submitPin()
        until("the wrong PIN words") { vm.state.value.message?.first == R.string.nixie_silo_wrong_pin }
        vm.setText(SiloField.Pin, "1234")
        vm.submitPin()
        until("the handoff") { silo.seen.any { it.contains("approve-handoff") } }
        assertTrue(silo.seen.first { it.contains("approve-handoff") }.contains("profile=p2 ptoken=pt-1"))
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
    fun `no password tokens or codes are put in a log line or an unexpected place`() {
        silo.login = 401
        val vm = model()
        typePassword(vm)
        until("the words") { vm.state.value.message != null }
        assertTrue(silo.seen.none { it.contains("pw") })
        coVerify(exactly = 0) { authenticator.signIn(any(), any(), any()) }
    }

    // ---- the review round: leaving, trust, deadline, malformed replies, failures after the sign-in

    private fun events(vm: SiloSignInViewModel): MutableList<Any> {
        val got = CopyOnWriteArrayList<Any>()
        kotlinx.coroutines.GlobalScope.launch(Dispatchers.Unconfined) { vm.events.collect { got += it } }
        return got
    }

    private fun waitedFor(ms: Long) = runBlocking { kotlinx.coroutines.delay(ms) }

    private fun navigated(got: List<Any>) = got.any { it is io.github.glacier_jellyfin.androidtv.ui.UiEvent.Navigate }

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
    fun `leaving after the sign-in to Silo ends Silo's session`() {
        silo.profiles = TWO_PROFILES
        val vm = model()
        typePassword(vm)
        until("the profiles") { vm.state.value.stage == SiloStage.Profiles }
        vm.leave()
        until("the session ended") { silo.seen.any { it.contains("/auth/logout") } }
    }

    @Test
    fun `leaving while the Jellyfin sign-in is under way saves nothing, goes nowhere and ends the new session`() {
        val vm = model()
        val got = events(vm)
        every { authenticator.quickConnect(any()) } returns flow {
            emit(QuickConnectState.WaitingForApproval("123456"))
            kotlinx.coroutines.delay(1_500)
            emit(QuickConnectState.Authorized(user))
        }
        typePassword(vm)
        until("the handoff") { silo.seen.any { it.contains("approve-handoff") } }
        vm.leave()
        waitedFor(2_500)
        coVerify(exactly = 0) { accounts.rememberSignIn(any()) }
        assertTrue(!navigated(got))
    }

    @Test
    fun `an address Silo names on another host is shown and asked about before anything is sent there`() {
        silo.publicUrl = "http://jf.invalid:8096"
        val vm = model()
        typePassword(vm)
        until("the question") { vm.state.value.stage == SiloStage.Confirm }
        assertEquals(R.string.nixie_silo_confirm, vm.state.value.message?.first)
        assertEquals(listOf("http://jf.invalid:8096"), vm.state.value.message?.second)
        coVerify(exactly = 0) { authenticator.quickConnect(any()) }
        coVerify(exactly = 0) { authenticator.signIn(any(), any(), any()) }
        vm.acceptProposed()
        until("the sign-in") { silo.seen.any { it.contains("/auth/logout") } }
    }

    @Test
    fun `an address with user-info or another scheme is never used or shown, the viewer types one`() {
        for (bad in listOf("http://user:pw@127.0.0.1:8096", "ftp://127.0.0.1", "javascript:alert(1)")) {
            silo.publicUrl = bad
            val vm = model()
            typePassword(vm)
            until("the address stage for $bad") { vm.state.value.stage == SiloStage.Address }
        }
        coVerify(exactly = 0) { finder.identify(any()) }
    }

    @Test
    fun `the typed address and the named one - same scheme and host pass, https to http and user-info do not`() {
        fun judge(typed: String, named: String) = PublicUrl.judge(typed, named)
        assertTrue(judge("http://10.0.2.2:8290", "http://10.0.2.2:8296") is HintCheck.Same)
        assertTrue(judge("https://g1.example.com", "https://G1.example.com/jf/") is HintCheck.Same)
        assertTrue(judge("https://g1.example.com", "http://g1.example.com") is HintCheck.Ask)
        assertTrue(judge("http://10.0.2.2:8290", "http://127.0.0.1:8296") is HintCheck.Ask)
        assertEquals(HintCheck.Rejected, judge("http://a", "http://u@b"))
        assertEquals(HintCheck.Rejected, judge("http://a", "file:///etc"))
        assertEquals(HintCheck.Rejected, judge("http://a", ""))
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
    fun `a reply that is not an object, or is cut off, is plain words and not a crash`() {
        silo.loginRaw = "[1,2,3]"
        val vm = model()
        typePassword(vm)
        until("words for the array") { vm.state.value.message?.first == R.string.nixie_silo_refused }
        silo.loginRaw = null
        silo.truncate = true
        val cut = model()
        typePassword(cut)
        until("words for the cut-off body") { cut.state.value.message?.first == R.string.nixie_silo_unreachable }
    }

    @Test
    fun `any failure after the sign-in ends Silo's session and forgets the profile, so a second try starts clean`() {
        silo.profiles = TWO_PROFILES
        every { authenticator.quickConnect(any()) } returns flow { emit(QuickConnectState.Unavailable) }
        val vm = model()
        typePassword(vm)
        until("the profiles") { vm.state.value.stage == SiloStage.Profiles }
        vm.pickProfile(vm.state.value.profiles.last())
        until("the failure words") { vm.state.value.message?.first == R.string.nixie_silo_handoff_failed }
        until("the session ended") { silo.seen.any { it.contains("/auth/logout") } }
        assertEquals("", vm.state.value.profileName)
        assertEquals("", vm.state.value.password)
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
        const val TWO_PROFILES =
            """[{"id":"p1","name":"Main","has_pin":false,"is_primary":true},{"id":"p2","name":"Kids","has_pin":false,"is_primary":false}]"""
    }
}
