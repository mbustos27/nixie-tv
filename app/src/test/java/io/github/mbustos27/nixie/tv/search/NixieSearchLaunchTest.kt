// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.search

import android.annotation.SuppressLint
import android.app.Application
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import io.github.glacier_jellyfin.androidtv.MainActivity
import io.github.glacier_jellyfin.androidtv.R
import io.github.glacier_jellyfin.androidtv.navigation.HomeRoute
import io.github.glacier_jellyfin.androidtv.navigation.LibraryRoute
import io.github.glacier_jellyfin.androidtv.navigation.ProfilesRoute
import io.github.glacier_jellyfin.androidtv.navigation.SearchRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * TV 1.2 (F6): the TV's search intents and the remote's search key open Nixie's search page above Home, with the words
 * the intent carries, once a profile is open. A real NavHostController with Nixie's routes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NixieSearchLaunchTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var nav: NavHostController
    private val launches = SearchLaunches()

    private fun host(start: Any = HomeRoute) {
        compose.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = start) {
                composable<HomeRoute> { }
                composable<LibraryRoute> { }
                composable<ProfilesRoute> { }
                composable<SearchRoute> { }
            }
            NixieSearchLaunch(nav, launches)
        }
        compose.waitForIdle()
    }

    @SuppressLint("RestrictedApi")
    private fun stack(): List<String> = nav.currentBackStack.value
        .filter { it.destination.id != nav.graph.id }
        .map { it.destination.route.orEmpty().substringAfterLast('.').substringBefore('/').substringBefore('?') }

    private fun searchedFor(): String? = nav.currentBackStackEntry!!.toRoute<SearchRoute>().query

    @Test
    fun `a search intent opens the search page above Home with its words, the pages between closed`() {
        host()
        compose.runOnIdle { nav.navigate(LibraryRoute("Movies")) }
        compose.waitForIdle()

        launches.ask("Dune")
        compose.waitForIdle()

        assertEquals(listOf("HomeRoute", "SearchRoute"), stack())
        assertEquals("Dune", compose.runOnIdle { searchedFor() })
        assertNull("the search is taken once", launches.pending.value)
    }

    @Test
    fun `before a profile is open the search waits, and opens once Home does`() {
        host(start = ProfilesRoute("server", appStart = true))
        assertFalse("no profile: the search key leaves the TV its own way", launches.keyPressed())

        launches.ask("Alien")
        compose.waitForIdle()
        assertEquals("Who's watching stays", listOf("ProfilesRoute"), stack())

        compose.runOnIdle { nav.navigate(HomeRoute) { popUpTo(0) { inclusive = true } } }
        compose.waitForIdle()

        assertEquals(listOf("HomeRoute", "SearchRoute"), stack())
        assertEquals("Alien", compose.runOnIdle { searchedFor() })
    }

    @Test
    fun `the search key opens an empty search page, and on that page changes nothing`() {
        host()
        assertTrue(compose.runOnIdle { launches.keyPressed() })
        compose.waitForIdle()
        assertEquals(listOf("HomeRoute", "SearchRoute"), stack())
        assertNull(compose.runOnIdle { searchedFor() })
        val page = nav.currentBackStackEntry

        assertTrue(compose.runOnIdle { launches.keyPressed() })
        compose.waitForIdle()

        assertEquals("the same search page", page, nav.currentBackStackEntry)
        assertEquals(listOf("HomeRoute", "SearchRoute"), stack())
    }

    @Test
    fun `a search intent on the search page searches its words`() {
        host()
        compose.runOnIdle { nav.navigate(SearchRoute(query = "Old")) }
        compose.waitForIdle()

        launches.ask("New")
        compose.waitForIdle()

        assertEquals(listOf("HomeRoute", "SearchRoute"), stack())
        assertEquals("New", compose.runOnIdle { searchedFor() })
    }

    @Test
    fun `the intents' words - Android's and Google's search, other actions none`() {
        val android = Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, "  The   Thing ")
        val google = Intent(NixieSearchIntent.GMS_SEARCH_ACTION).putExtra(SearchManager.QUERY, "Heat")
        assertEquals("The Thing", NixieSearchIntent.queryOf(android))
        assertEquals("Heat", NixieSearchIntent.queryOf(google))
        assertEquals("no words: the page opens empty", "", NixieSearchIntent.queryOf(Intent(Intent.ACTION_SEARCH)))
        assertNull(NixieSearchIntent.queryOf(Intent(Intent.ACTION_MAIN).putExtra(SearchManager.QUERY, "Heat")))
        assertNull(NixieSearchIntent.queryOf(null))
    }

    @Test
    fun `the app declares the TV's search intents, on its one activity, with its search set up`() {
        val app = RuntimeEnvironment.getApplication()
        for (action in listOf(Intent.ACTION_SEARCH, NixieSearchIntent.GMS_SEARCH_ACTION)) {
            val found = app.packageManager.queryIntentActivities(Intent(action).setPackage(app.packageName), 0)
            val takers = found.map { it.activityInfo.name }
            assertEquals("$action is taken by", listOf(MainActivity::class.java.name), takers)
        }
        val activity = app.packageManager.getActivityInfo(
            ComponentName(app, MainActivity::class.java),
            PackageManager.GET_META_DATA,
        )
        assertEquals(R.xml.searchable, activity.metaData?.getInt("android.app.searchable"))
    }

    @Test
    fun `words from outside - control characters out, at most 100 characters, no broken surrogate at the cut`() {
        assertEquals("Blade Runner", NixieSearchIntent.clean("Blade\nRunner\u0000"))
        assertEquals(NixieSearchIntent.MOST, NixieSearchIntent.clean("x".repeat(500)).length)
        val emoji = "a".repeat(NixieSearchIntent.MOST - 1) + "🎬"
        assertEquals("a".repeat(NixieSearchIntent.MOST - 1), NixieSearchIntent.clean(emoji))
        assertEquals("", NixieSearchIntent.clean(null))
    }
}
