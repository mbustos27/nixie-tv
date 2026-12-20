// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.gate.c

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mbustos27.nixie.tv.gate.kit.Fixture
import io.github.mbustos27.nixie.tv.gate.kit.Gate
import io.github.mbustos27.nixie.tv.gate.kit.GateRule
import io.github.mbustos27.nixie.tv.gate.kit.Nixie
import io.github.mbustos27.nixie.tv.gate.kit.Remote
import io.github.mbustos27.nixie.tv.gate.kit.Screen
import io.github.mbustos27.nixie.tv.gate.kit.SignIn
import io.github.mbustos27.nixie.tv.gate.kit.Themes
import io.github.mbustos27.nixie.tv.gate.kit.check
import io.github.mbustos27.nixie.tv.gate.kit.waitUntil
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * TV 1.4.1: "Still watching?" on the emulator. Three episodes of the fake's show play back to back with no press (each
 * resumes 20 s before its end, so the walk takes about two minutes); at the third one's end the prompt asks. Then:
 * OK on Continue plays the fourth episode, Back stops, and no answer stops after 30 s.
 */
@RunWith(AndroidJUnit4::class)
class StillWatchingGate {
    @get:Rule val gate = GateRule()

    private var firstBefore = 0
    private var fourthBefore = 0

    @After fun accountsChanged() = Nixie.forgetState()

    @Test fun ok_onContinue_playsTheNextEpisode() {
        val (fake, episodes) = threeEpisodesPlayed()
        val askedAt = System.currentTimeMillis()
        Remote.ok()
        check(waitUntil(GONE_MS) { !Screen.shows(TITLE) }) { "OK on Continue left the prompt up: ${Screen.summary()}" }
        check(waitUntil(PLAY_MS) { fake.playing(episodes[3]) && fake.playReports(episodes[3]) > fourthBefore }) {
            "OK on Continue never started the next episode: ${Screen.summary()}"
        }
        check(System.currentTimeMillis() - askedAt < PROMPT_MS) { "Continue took the whole prompt time" }
        Screen.shot("still-continue")
        Remote.back()
    }

    @Test fun back_stops_andTheNextEpisodeNeverPlays() {
        val (fake, episodes) = threeEpisodesPlayed()
        Remote.back()
        check(waitUntil(GONE_MS) { !Screen.shows(TITLE) }) { "Back left the prompt up: ${Screen.summary()}" }
        Thread.sleep(SETTLE_MS)
        Screen.shot("still-back")
        check(fake.playReports(episodes[3]) == fourthBefore) { "Back on the prompt still played the next episode" }
        check(!Screen.shows(TITLE) && !Screen.shows(CONTINUE)) { "the prompt came back after Back: ${Screen.summary()}" }
    }

    @Test fun noAnswer_stopsAfterThirtySeconds() {
        val (fake, episodes) = threeEpisodesPlayed()
        val askedAt = System.currentTimeMillis()
        check(waitUntil(PROMPT_MS + GONE_MS) { !Screen.shows(TITLE) }) {
            "30 s passed (and more) with no answer and the prompt is still up: ${Screen.summary()}"
        }
        val took = System.currentTimeMillis() - askedAt
        check(took >= PROMPT_MS - EARLY_MS) { "the prompt went after ${took / 1000} s, not 30 s, with no answer" }
        Screen.shot("still-timeout")
        check(fake.playReports(episodes[3]) == fourthBefore) { "with no answer the next episode played anyway" }
        check(!Screen.shows(CONTINUE)) { "the player's prompt is gone but Continue still shows: ${Screen.summary()}" }
    }

    /** Signs in, plays episode 1 of the fake's show with no press until the prompt shows; returns the fake and the ids. */
    private fun threeEpisodesPlayed(): Pair<RefusedTranscodeGate.RefusingServer, List<String>> {
        val server = Fixture.refusing
        val fake = RefusedTranscodeGate.RefusingServer(server.address)
        Nixie.clearData()
        Nixie.launch()
        SignIn.addServer(server)
        SignIn.withPassword(Fixture.refusingUser)
        SignIn.landHome()
        Themes.wear(Gate.theme)
        val ids = fake.ids()
        val episodes = ids.getJSONArray("episode_ids").let { a -> (0 until a.length()).map { a.getString(it) } }
        check(episodes.size >= 4) { "the fake has no show with four episodes" }
        // The fake serves the whole gate run: other themes' and checks' reports of these episodes must not count here.
        firstBefore = fake.playReports(episodes[0])
        fourthBefore = fake.playReports(episodes[3])
        // The first three each resume 20 s before their end (the video is 120 s); the fourth starts from its beginning.
        for (id in episodes.take(3)) position(server.address, id, TAIL_START_MS)
        Nixie.forceStop()
        Gate.shell(
            "am start -a $OPEN_TITLE -n ${Gate.pkg}/${Nixie.ACTIVITY} --es server ${ids.getString("server_id")} " +
                "--es user ${ids.getString("user_id")} --es item ${episodes[0]} --ez play true",
        )
        check(waitUntil(START_MS) { fake.playing(episodes[0]) && fake.playReports(episodes[0]) > firstBefore }) {
            "episode 1 never started: ${Screen.summary()}"
        }
        // No key from here to the prompt: any press would start the count again (the rule, "any press resets it").
        check(waitUntil(WALK_MS) { Screen.shows(TITLE) }) {
            "no '$TITLE' within ${WALK_MS / 1000} s of three episodes; ep2 playing=${fake.playing(episodes[1])}, " +
                "ep3 playing=${fake.playing(episodes[2])}: ${Screen.summary()}"
        }
        check(Screen.shows(CONTINUE) && Screen.shows(STOP)) { "the prompt lacks its buttons: ${Screen.summary()}" }
        Screen.shot("still-prompt")
        return fake to episodes
    }

    private fun position(address: String, item: String, ms: Long) {
        val connection = (URL("$address/__harness/tv-position").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            connection.outputStream.use { it.write(JSONObject().put("item", item).put("ms", ms).toString().toByteArray()) }
            check(connection.responseCode == 200) { "the fake refused the resume point of $item (${connection.responseCode})" }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val OPEN_TITLE = "io.github.glacier_jellyfin.androidtv.OPEN_TITLE"
        const val TITLE = "Still watching?"
        const val CONTINUE = "Continue"
        const val STOP = "Stop"
        const val TAIL_START_MS = 100_000L
        const val START_MS = 90_000L
        const val WALK_MS = 300_000L
        const val PLAY_MS = 45_000L
        const val GONE_MS = 15_000L
        const val SETTLE_MS = 3_000L
        const val PROMPT_MS = 30_000L
        const val EARLY_MS = 5_000L
    }
}
