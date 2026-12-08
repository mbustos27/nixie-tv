// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.AccountState
import io.github.glacier_jellyfin.androidtv.core.data.StoredServer
import io.github.glacier_jellyfin.androidtv.core.data.StoredUser
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1.1 (feature review): "Who's watching" shows a Silo profile's picture when Silo lists one as an address; a
 * preset's bare name, "none" or anything else keeps the initial, and no picture is looked for on another path.
 */
class SiloAvatarTest {

    private fun profile(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    @Test
    fun `an address Silo lists is the picture, absolute or a root path`() {
        assertEquals(
            "https://silo.invalid/a/p-main.webp?exp=1&sig=x",
            avatarOf(profile("""{"avatar_url": "https://silo.invalid/a/p-main.webp?exp=1&sig=x"}""")),
        )
        assertEquals(
            "/api/v2/profiles/p-main/avatar",
            avatarOf(profile("""{"avatar": "/api/v2/profiles/p-main/avatar", "avatar_source": "upload"}""")),
        )
    }

    @Test
    fun `no address keeps the initial - none, blank, a preset's name, a host-relative or other scheme`() {
        assertNull(avatarOf(profile("""{"avatar": "", "avatar_source": "none"}""")))
        assertNull(avatarOf(profile("""{"avatar": "/x.png", "avatar_source": "none"}""")))
        assertNull(avatarOf(profile("""{"avatar": "   "}""")))
        assertNull(avatarOf(profile("""{"avatar": "fox", "avatar_source": "preset"}""")))
        assertNull(avatarOf(profile("""{"avatar": "//elsewhere.invalid/fox.svg"}""")))
        assertNull(avatarOf(profile("""{"avatar": "file:///sdcard/fox.svg"}""")))
        assertNull(avatarOf(profile("""{"name": "Anna"}""")))
    }

    @Test
    fun `Silo's list in the QA server's shape gives each profile its picture or none`() = runBlocking {
        FakeSilo().use { silo ->
            silo.routes["GET /api/v2/profiles"] = {
                FakeSilo.Answer(
                    200,
                    """{"items":[""" +
                        """{"id":"p-main","name":"Anna","avatar":"/a/p-main.webp","avatar_source":"upload"},""" +
                        """{"id":"p-two","name":"Second","avatar":"fox","avatar_source":"preset"},""" +
                        """{"id":"p-kids","name":"Kids","avatar":"","avatar_source":"none"}""" +
                        """],"avatar_upload_enabled":false}""",
                )
            }
            val auth = SiloAuth(SiloClient(SiloClient.http(), silo.address, SiloDevice("dev-1", "TV")))
            val listed = auth.profiles(auth.login("anna", "pw").accessToken)
            assertEquals(listOf("/a/p-main.webp", null, null), listed.map { it.avatarUrl })
            assertTrue(silo.seen.none { "avatar" in it.path || "fox" in it.path })
        }
    }

    @Test
    fun `a listed profile's picture is resolved on its Silo, a profile Silo didn't list keeps the initial`() {
        val server = StoredServer("srv-1", "Home Silo", "http://silo.invalid", null, 0, siloUrl = "http://silo.invalid")
        val session = StoredSiloSession("srv-1", "acct-1", "http://silo.invalid", "a", "r", deviceId = "d")
        val oldId = SiloIds.profileUser("acct-1", "old").toString()
        val old = StoredUser("srv-1", oldId, "Old", null, null, lastUsedAt = 1)
        val state = AccountState(servers = listOf(server), users = listOf(old), nixieSilo = listOf(session))
        val anna = SiloProfileInfo("p-main", "Anna", hasPin = false, isPrimary = true, avatarUrl = "/a/p-main.webp")
        val kids = SiloProfileInfo("p-kids", "Kids", hasPin = true, isPrimary = false)
        val listed = listOf(SiloListed("srv-1", "acct-1", anna), SiloListed("srv-1", "acct-1", kids))
        val shown = state.nixieProfilesFor("srv-1", null, listed)
        assertEquals(listOf("Anna", "Kids", "Old"), shown.map { it.name })
        assertEquals(listOf("http://silo.invalid/a/p-main.webp", null, null), shown.map { it.nixieImageUrl })
    }

    @Test
    fun `on Jellyfin no Silo picture is set`() {
        val jf = StoredServer("jf", "Jellyfin", "http://jf.invalid", "10.11.0", 0)
        val user = StoredUser("jf", "00000000-0000-0000-0000-000000000001", "ann", null, "token", lastUsedAt = 0)
        val shown = AccountState(servers = listOf(jf), users = listOf(user)).nixieProfilesFor("jf", null, null)
        assertEquals(listOf<String?>(null), shown.map { it.nixieImageUrl })
    }
}
