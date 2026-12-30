// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.kit

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/** The TV's Silo-native fake: a sign-in to it with the remote, and its test controls. */
object SiloFake {
    private const val USE_A_PASSWORD = "Use a password"
    private const val USERNAME = "USERNAME"
    private const val TYPING = "Typing"
    private const val SETTLE_MS = 3_000L
    private const val EMPTY_PASSWORD = "optional"
    private const val FORM_UP = 3
    private const val CONNECT_MS = 30_000L
    private const val TIMEOUT_MS = 20_000

    /** A Silo sign-in from fresh data: the code screen's "Use a password", then name and password. */
    fun signIn() {
        val user = Fixture.siloUser
        Nixie.clearData()
        Nixie.launch()
        SignIn.addServer(user.server)
        Screen.waitFor(USE_A_PASSWORD, CONNECT_MS)
        Remote.focusOn(USE_A_PASSWORD, { Remote.right() }, max = 2, keyName = "Right")
        Remote.ok()
        Screen.waitFor(USERNAME)
        SignIn.typeIntoFocusedField(user.name)
        // The keyboard's done key signs in with the name alone (a password is optional on Silo): refused, and the form
        // is left in its typing state. Back ends that, then the password goes into its own field, below the name's.
        Thread.sleep(SETTLE_MS)
        if (Screen.shows(TYPING)) Remote.back()
        Remote.up(FORM_UP)
        Remote.focusOn(EMPTY_PASSWORD, { Remote.down() }, max = 2, keyName = "Down")
        SignIn.typeIntoFocusedField(user.password)
        SignIn.landHome()
    }

    /** Posts [body] to the fake's own control [route] (testing/fakeserver). */
    fun control(route: String, body: JSONObject) {
        val connection = (URL("${Fixture.silo.address}/__harness/$route").openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            check(connection.responseCode == 200) { "the fake refused $route (${connection.responseCode})" }
        } finally {
            connection.disconnect()
        }
    }
}
