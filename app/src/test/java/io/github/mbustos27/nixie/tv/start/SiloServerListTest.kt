// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.start

import android.app.Application
import io.github.glacier_jellyfin.androidtv.core.data.AccountRepository
import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.jellyfin.DiscoveredServer
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerFinder
import io.github.glacier_jellyfin.androidtv.core.jellyfin.ServerInfo
import io.github.glacier_jellyfin.androidtv.navigation.ProfilesRoute
import io.github.glacier_jellyfin.androidtv.setup.ServerConnector
import io.github.glacier_jellyfin.androidtv.setup.ServerListViewModel
import io.github.glacier_jellyfin.androidtv.setup.ServerReachability
import io.github.glacier_jellyfin.androidtv.ui.UiEvent
import io.github.mbustos27.nixie.tv.endsWithTest
import io.github.mbustos27.nixie.tv.resetMainAfterWork
import io.github.mbustos27.nixie.tv.silo.SiloServerList
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TV 1.1 (E, the review's Major 4): a saved Silo server in the server list is a Silo server, with Silo's build as its
 * version: never "Jellyfin ? · not supported", never asked "Connect anyway", and opened without a Jellyfin request.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SiloServerListTest {
    private val silo =
        StoredServer("s", "Home Silo", "http://silo.invalid", "0a631fb9", 1, siloUrl = "http://silo.invalid")
    private val accounts = mockk<AccountRepository> {
        coEvery { current() } returns AccountState(servers = listOf(silo))
    }
    private val finder = mockk<ServerFinder> {
        every { discover() } returns emptyFlow()
        coEvery { probe(any()) } returns null
    }
    private val connector = mockk<ServerConnector>(relaxed = true)
    private val list = mockk<SiloServerList> {
        coEvery { saved("s") } returns silo
        coEvery { probe(silo) } returns
            DiscoveredServer(ServerInfo("s", "Home Silo", "http://silo.invalid", "0a631fb9"), null, 12)
        coEvery { route("s") } returns ProfilesRoute("s")
    }

    @Before fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun reset() = resetMainAfterWork()

    @Test
    fun `a Silo server is Silo, opens without asking about Jellyfin, and sends no Jellyfin request`() = runTest {
        val vm = ServerListViewModel(accounts, finder, connector, ServerReachability(), mockk(relaxed = true), list)
        vm.endsWithTest()
        val entry = vm.state.value.saved.single()
        assertTrue("a Silo server", entry.nixieSilo)
        assertEquals("0a631fb9", entry.server.version)
        assertFalse("Silo's build is no Jellyfin version", entry.server.isSupported)
        assertTrue(entry.reachable)

        vm.select(entry)
        assertNull("never asked to connect anyway", vm.state.value.confirmUnsupported)
        assertEquals(ProfilesRoute("s"), (vm.events.first() as UiEvent.Navigate).route)
        coVerify(exactly = 0) { finder.probe(any()) }
        coVerify(exactly = 0) { connector.connect(any()) }
    }
}
