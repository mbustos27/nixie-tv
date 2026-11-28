package io.github.glacier_jellyfin.androidtv.core.jellyfin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerInfoTest {

    private fun server(version: String?) = ServerInfo(
        id = "id",
        name = "Home",
        address = "http://h:8096",
        version = version,
    )

    @Test
    fun `12_0 and newer are supported`() {
        assertTrue(server("12.0.0").isSupported)
        assertTrue(server("12.1.0").isSupported)
        assertTrue(server("13.0.0").isSupported)
    }

    @Test
    fun `10_12_0 is what an older Silo reports and is supported, the real 10_x releases are not`() {
        assertTrue(server("10.12.0").isSupported)
        assertFalse(server("10.11.11").isSupported)
        assertFalse(server("10.12.1").isSupported)
        assertFalse(server("10.10.7").isSupported)
    }

    @Test
    fun `older or unknown versions are not supported`() {
        assertFalse(server("10.11.4").isSupported)
        assertFalse(server(null).isSupported)
        assertFalse(server("unknown").isSupported)
    }
}
