// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.silo

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * TV 1.1 (S0): a small Silo on 127.0.0.1 with the sign-in's rules as the contract and the QA server have them: a login
 * gives a token pair, every refresh rotates both tokens (a spent refresh token is a 401 `session_expired`), and a
 * request with an access token Silo no longer takes is a 401. Routes can be overridden per test ([routes]). Every
 * request is kept in [seen] with the headers that matter.
 */
class FakeSilo : AutoCloseable {
    data class Seen(
        val method: String,
        val path: String,
        val bearer: String?,
        val profileId: String?,
        val profileToken: String?,
        val deviceId: String?,
        val deviceName: String?,
        val platform: String?,
        val body: String,
        /** TV 1.1 (C): the request's query, as sent (encoded); null for none. */
        val query: String? = null,
    )

    /** An answer: status, JSON body, extra headers. */
    data class Answer(
        val status: Int,
        val body: String = "{}",
        val headers: Map<String, String> = emptyMap(),
    )

    val seen: MutableList<Seen> = CopyOnWriteArrayList()

    /** Overrides by "METHOD /path" (the query left out); return null to fall back to the defaults. */
    val routes = mutableMapOf<String, (Seen) -> Answer?>()

    /** The access tokens Silo takes now, and the one refresh token that works. */
    val liveAccess: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    @Volatile
    var liveRefresh: String? = null

    val refreshes = AtomicInteger()

    /** How long the refresh answer takes (ms), to catch requests that overlap it. */
    @Volatile
    var refreshDelayMs = 0L

    /** TV 1.1 (D): an authenticated request no route or default answers (playback's dynamic paths); null for the default. */
    @Volatile
    var fallback: ((Seen) -> Answer?)? = null

    /** The request's query string, by the order requests came (D's replans and markers read it). */
    val queries: MutableList<String> = CopyOnWriteArrayList()

    /** expires_in of the pairs it hands out. */
    @Volatile
    var expiresIn = 900L

    private var counter = AtomicInteger()
    private val logins = AtomicInteger()

    // the login session each token belongs to: a refresh keeps it, a login makes a new one (PIN proofs are bound to it)
    private val sessionOf = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val pool = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = pool
        createContext("/") { answer(it) }
        start()
    }

    val address: String get() = "http://127.0.0.1:${server.address.port}"

    /**
     * A token pair as login and refresh answer it; the new access token is live, the refresh token is the only one. A
     * login ([withUser]) opens a new login session, a refresh keeps [loginSession]'s.
     */
    fun pair(withUser: Boolean = true, loginSession: Int = logins.incrementAndGet()): String {
        val n = counter.incrementAndGet()
        val access = "access-$n-" + UUID.randomUUID()
        val refresh = "refresh-$n-" + UUID.randomUUID()
        liveAccess += access
        liveRefresh = refresh
        sessionOf[access] = loginSession
        sessionOf[refresh] = loginSession
        val user = if (withUser) ""","user":{"id":"acct-1","username":"anna"}""" else ""
        return """{"access_token":"$access","refresh_token":"$refresh","expires_in":$expiresIn$user}"""
    }

    fun count(route: String): Int = seen.count { "${it.method} ${it.path}" == route }

    private fun answer(x: HttpExchange) {
        val h = x.requestHeaders
        val bearer = h.getFirst("Authorization")?.removePrefix("Bearer ")
        val s = Seen(
            x.requestMethod, x.requestURI.path, bearer, h.getFirst("X-Profile-Id"), h.getFirst("X-Profile-Token"),
            h.getFirst("X-Silo-Device-Id"), h.getFirst("X-Silo-Device-Name"), h.getFirst("X-Silo-Device-Platform"),
            x.requestBody.readBytes().decodeToString(),
            x.requestURI.rawQuery,
        )
        seen += s
        queries += x.requestURI.rawQuery.orEmpty()
        val a = routes["${s.method} ${s.path}"]?.invoke(s) ?: default(s)
        val bytes = a.body.toByteArray()
        val type = if (a.status >= 400) "application/problem+json" else "application/json"
        x.responseHeaders.add("Content-Type", type)
        a.headers.forEach { (k, v) -> x.responseHeaders.add(k, v) }
        x.sendResponseHeaders(a.status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) x.responseBody.use { it.write(bytes) } else x.close()
    }

    private fun default(s: Seen): Answer = when ("${s.method} ${s.path}") {
        "GET /api/v2/system/info" ->
            Answer(200, """{"api_major":2,"server_version":"fake","contract_digest":"$DIGEST","links":{}}""")

        "GET /api/v2/system/identity" -> Answer(200, """{"server_id":"srv-1"}""")

        "POST /api/v2/auth/login" -> Answer(200, pair())

        "POST /api/v2/auth/refresh" -> refresh(s)

        "POST /api/v2/auth/logout" -> {
            liveAccess.remove(s.bearer)
            Answer(204, "")
        }

        else -> if (s.bearer == null || s.bearer !in liveAccess) problem(401, "token_expired") else authed(s)
    }

    private fun refresh(s: Seen): Answer {
        if (refreshDelayMs > 0) Thread.sleep(refreshDelayMs)
        refreshes.incrementAndGet()
        val token = Regex("\"refresh_token\":\"([^\"]+)\"").find(s.body)?.groupValues?.get(1)
        if (token == null || token != liveRefresh) return problem(401, "session_expired")
        return Answer(200, pair(withUser = false, loginSession = sessionOf.getValue(token)))
    }

    /** The PIN profile's proof, bound to the login session it was given in (as Silo, and desktop's fake, bind it). */
    fun proofFor(bearer: String): String = "pt-kids:" + sessionOf[bearer]

    private fun authed(s: Seen): Answer {
        val proofNeeded = s.profileId == "p-kids" && !s.path.endsWith("/verify-pin")
        if (proofNeeded && s.profileToken != proofFor(s.bearer!!)) return problem(403, "profile_verification_required")
        return answers(s)
    }

    private fun answers(s: Seen): Answer = when ("${s.method} ${s.path}") {
        "GET /api/v2/account/me" -> Answer(
            200,
            """{"id":"acct-1","username":"anna","password_change_required":false}""",
        )

        "GET /api/v2/profiles" -> Answer(
            200,
            """{"items":[{"id":"p-main","name":"Anna","has_pin":false,"is_primary":true},""" +
                """{"id":"p-kids","name":"Kids","has_pin":true,"is_primary":false}]}""",
        )

        "POST /api/v2/profiles/p-kids/verify-pin" ->
            if (s.body.contains("1234")) {
                Answer(200, """{"valid":true,"profile_token":"${proofFor(s.bearer!!)}","expires_at":null}""")
            } else {
                Answer(200, """{"valid":false,"expires_at":null}""")
            }

        else -> fallback?.invoke(s) ?: Answer(200, """{"ok":true,"path":"${s.path}"}""")
    }

    override fun close() {
        server.stop(0)
        pool.shutdownNow()
    }

    companion object {
        private const val DIGEST = SiloContract.BUILT_AGAINST

        fun problem(
            status: Int,
            code: String,
            extra: String = "",
        ) = Answer(
            status,
            """{"type":"https://contract.invalid/problems/$code","title":"t","status":$status,"detail":"d",""" +
                """"instance":"urn:silo:request:1"$extra}""",
        )
    }
}
