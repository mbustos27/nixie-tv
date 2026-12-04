// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// SwallowedException: a frame that isn't JSON is no frame (SiloFrame.parse), by design.
@file:Suppress("TooManyFunctions", "SwallowedException")

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.data.Session
import io.github.glacier_jellyfin.androidtv.core.log.Log
import io.github.mbustos27.nixie.tv.data.SocketEvent
import io.github.mbustos27.nixie.tv.data.SocketRefused
import io.github.mbustos27.nixie.tv.data.UserDataChange
import java.io.IOException
import java.util.ArrayDeque
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** TV 1.1 (E): getEventsCapabilities' answer, the parts Nixie uses. */
data class SiloEventsCaps(
    val state: String,
    val allowed: Boolean,
    val declaredChannels: Boolean,
    val channels: List<String>,
) {
    /** Live updates can be used: available, and allowed for this sign-in. */
    val on: Boolean get() = state == "available" && allowed

    companion object {
        fun of(root: JsonObject) = SiloEventsCaps(
            state = root.text("state").orEmpty(),
            allowed = root.flag("allowed"),
            declaredChannels = root.flag("declared_channels"),
            channels = (root["channels"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
        )
    }
}

/**
 * TV 1.1 (E): one frame of Silo's events socket (`silo.events.v2`): its [type] (hello, subscribed, snapshot, event,
 * error...), and for an event its [channel], [event] name and [data]. [toString] names the kind only, never the payload.
 */
class SiloFrame(
    val type: String,
    val channel: String?,
    val event: String?,
    val root: JsonObject,
) {
    val data: JsonObject? get() = root["data"] as? JsonObject

    override fun toString() = "SiloFrame(type: ${safe(type)}, channel: ${safe(channel)}, event: ${safe(event)})"

    companion object {
        /** A frame from its text; null when it isn't a JSON object with a string `type`. */
        fun parse(text: String): SiloFrame? {
            val root = try {
                SiloClient.json.parseToJsonElement(text) as? JsonObject
            } catch (e: kotlinx.serialization.SerializationException) {
                null
            } ?: return null
            val type = root.text("type")?.takeIf { it.isNotEmpty() } ?: return null
            return SiloFrame(type, root.text("channel"), root.text("event"), root)
        }

        /** A server's word, fit for a log line: at most 40 of letters, digits and `._:-`. */
        fun safe(text: String?): String = text?.take(SAFE_MOST)?.map { if (plain(it)) it else '?' }
            ?.joinToString("") ?: "none"

        private fun plain(c: Char) = (c.isLetterOrDigit() && c.code < ASCII_END) || c in "._:-"

        private const val SAFE_MOST = 40
        private const val ASCII_END = 128
    }
}

/**
 * TV 1.1 (E): the live socket's detail reads, at most [most] titles in [windowMs] (desktop's review: 50 per 5 minutes);
 * past that, a quiet reload in place of the reads. Kept per sign-in, across its connections.
 */
class SiloReadCap(
    private val most: Int = MOST_READS,
    private val windowMs: Long = WINDOW_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val taken = ArrayDeque<Long>()

    /** One more title may be read now (and is counted); false once [most] were read in the window. */
    @Synchronized
    fun take(): Boolean {
        val now = clock()
        while (taken.isNotEmpty() && now - taken.peekFirst() >= windowMs) taken.pollFirst()
        if (taken.size >= most) return false
        taken.addLast(now)
        return true
    }

    companion object {
        const val MOST_READS = 50
        const val WINDOW_MS = 300_000L
    }
}

/** TV 1.1 (E): what one connection of a websocket tells ([SiloSocketTransport]). */
sealed interface SiloSocketSignal {
    /** The handshake was taken; [protocol] is the subprotocol Silo chose. */
    data class Opened(val socket: SiloSocket, val protocol: String?) : SiloSocketSignal

    class Text(val text: String) : SiloSocketSignal {
        override fun toString() = "Text(${text.length} characters)"
    }

    data class Closed(val code: Int) : SiloSocketSignal

    /** The handshake was refused ([status]) or the connection broke. */
    data class Failed(val error: Throwable, val status: Int?) : SiloSocketSignal
}

/** An open websocket: a text frame out, and its end. */
interface SiloSocket {
    fun send(text: String): Boolean

    fun close(code: Int)
}

/** TV 1.1 (E): opens one websocket offering [protocols]; the flow ends after [SiloSocketSignal.Closed] or `Failed`. */
fun interface SiloSocketTransport {
    fun connect(url: String, protocols: List<String>): Flow<SiloSocketSignal>
}

/**
 * TV 1.1 (E): Silo's events socket for a native sign-in, in place of the Jellyfin websocket ([OkHttpSocketLink] hands a
 * Silo session here). One connection per collection, as [io.github.mbustos27.nixie.tv.data.SocketLink] says;
 * LiveUserData dials again (and quiet-reloads Home after every reconnect).
 * 1. **Capabilities** (`events/capabilities`), once per sign-in: live updates off or refused end the link
 *    ([SocketRefused]: no more tries for this sign-in).
 * 2. **The ticket after the budget's wait:** a pause Silo asked of the account is waited out first, then
 *    `events/ws-ticket` (single use, about 30 s), so a ticket is never spent waiting.
 * 3. **The socket** (`events/ws?channels=user_state`), offering `silo.events.v2` and `silo.ticket.<ticket>` as
 *    subprotocols: the ticket is never in the address or a log. A hello asking for a subscription gets one.
 * 4. **user_state:** a mark, a favourite or progress of this profile, made anywhere, reads the title
 *    (`catalog/items/{id}`, the frame has no position) and hands its user data on under the id Nixie keys it by
 *    ([SiloIds], a season's as a season); progress waits until the title has been quiet a while. More than
 *    [SiloReadCap.MOST_READS] titles in 5 minutes (or waiting at once), a frame that can't be read, a read that failed or
 *    a dismissal: a quiet reload instead ([UserDataChange.quietReload], at most one every [RELOAD_EVERY_MS]).
 * 5. **The end:** a connection lives no longer than its ticket's `max_connection_seconds` (and some slack); a refused
 *    session ([SiloFailure.Refused] on the capabilities or the ticket) ends the link for good.
 * Nothing here logs a ticket, a token or a payload.
 */
@Singleton
class SiloEventsLink internal constructor(
    private val factory: SiloClientFactory,
    private val transport: SiloSocketTransport,
    private val clock: () -> Long,
) {
    @Inject
    constructor(factory: SiloClientFactory) : this(factory, OkHttpSiloTransport(), System::currentTimeMillis)

    /** Marks and favourites: read this soon (a burst of them is read once). */
    internal var soonMs = SOON_MS

    /** Progress: read once the title has had none for this long (a play sends it every few seconds). */
    internal var progressQuietMs = PROGRESS_QUIET_MS

    /** Handshakes made (tests). */
    @Volatile
    internal var handshakes = 0

    private val states = WeakHashMap<SiloSession, SignInState>()

    /** One sign-in's state across its connections: its capabilities, read once, and its reads' budget. */
    private inner class SignInState {
        @Volatile
        var caps: SiloEventsCaps? = null
        val cap = SiloReadCap(clock = clock)
    }

    private fun stateOf(silo: SiloSession): SignInState =
        synchronized(states) { states.getOrPut(silo) { SignInState() } }

    fun open(session: Session): Flow<SocketEvent> = channelFlow {
        val silo = checkNotNull(session.silo) { "Not a Silo session" }
        val state = stateOf(silo)
        val caps = capabilities(silo, state)
        // the budget's pause before the ticket, never between the ticket and the handshake (a ticket lasts about 30 s)
        factory.pauseOf(silo.key).remaining().takeIf { it > 0 }?.let { delay(it) }
        val (code, lifeMs) = ticket(silo)
        val reads = Reads(this, silo, UUID.fromString(session.user.userId), state.cap)
        handshakes++
        withTimeoutOrNull(lifeMs) {
            transport.connect(socketUrl(silo.siloUrl, caps.declaredChannels), listOf(PROTOCOL, TICKET_PREFIX + code))
                .collect { signal -> onSignal(signal, caps, reads) }
        } ?: Log.i(TAG, "Live updates: no answer past the connection's lifetime; dialled again")
    }

    // the sign-in's capabilities, read once; live updates off or refused end the link
    private suspend fun capabilities(silo: SiloSession, state: SignInState): SiloEventsCaps {
        val caps = state.caps ?: ended("capabilities") { SiloEventsCaps.of(silo.get(CAPABILITIES).obj()) }
        state.caps = caps
        if (!caps.on || USER_STATE !in caps.channels) {
            val said = SiloFrame.safe(caps.state)
            Log.i(TAG, "Silo's live updates are off for this sign-in ($said); rows follow on the next visit")
            throw SocketRefused("live updates are off")
        }
        return caps
    }

    // a ticket for one handshake, and how long its connection may live (ms)
    private suspend fun ticket(silo: SiloSession): Pair<String, Long> {
        val ticket = ended("ticket") { silo.send("POST", TICKET).obj() }
        val code = ticket.text("ticket")?.takeIf { it.isNotEmpty() } ?: throw IOException("a ticket without its ticket")
        val life = ticket.long("max_connection_seconds")?.takeIf { it > 0 }?.times(MS) ?: DEFAULT_LIFE_MS
        return code to life + SLACK_MS
    }

    private suspend fun ProducerScope<SocketEvent>.onSignal(
        signal: SiloSocketSignal,
        caps: SiloEventsCaps,
        reads: Reads,
    ) {
        when (signal) {
            is SiloSocketSignal.Opened -> if (signal.protocol != PROTOCOL) {
                signal.socket.close(NORMAL)
                throw IOException("Silo chose another protocol")
            } else {
                reads.socket = signal.socket
            }

            is SiloSocketSignal.Text -> onText(signal.text, caps, reads)

            is SiloSocketSignal.Closed -> Log.i(TAG, "Live updates: the socket closed (${signal.code})")

            is SiloSocketSignal.Failed -> throw IOException(
                "the socket failed${signal.status?.let { " ($it)" }.orEmpty()}",
                signal.error,
            )
        }
    }

    private suspend fun ProducerScope<SocketEvent>.onText(
        text: String,
        caps: SiloEventsCaps,
        reads: Reads,
    ) {
        val frame = if (text.length > MOST_FRAME) null else SiloFrame.parse(text)
        if (frame == null) {
            Log.d(TAG, "Live updates: a frame couldn't be read; a quiet reload")
            reads.reload()
            return
        }
        when (frame.type) {
            "hello" -> {
                if (frame.root.text("required_action") == "subscribe" || !caps.declaredChannels) {
                    reads.socket?.send(SUBSCRIBE)
                }
                Log.i(TAG, "Live updates: connected")
                send(SocketEvent.Opened)
            }

            "subscribed" -> (frame.root["rejected"] as? JsonArray)?.takeIf { it.isNotEmpty() }?.let {
                Log.i(TAG, "Live updates: Silo refused ${it.size} channel(s)")
            }

            "error" -> Log.i(TAG, "Live updates: Silo said ${SiloFrame.safe(frame.root.text("code"))}")

            "snapshot", "ping", "pong" -> Unit

            "event" -> if (frame.channel == USER_STATE) reads.onUserState(frame) else Log.d(TAG, "Live updates: $frame")

            else -> Log.d(TAG, "Live updates: a frame of a kind this Nixie doesn't know ($frame)")
        }
    }

    // a refusal that ends live updates for this sign-in: its session is over, or live updates are refused or missing
    private suspend fun <T> ended(step: String, call: suspend () -> T): T = try {
        call()
    } catch (e: SiloError) {
        val over = e.failure == SiloFailure.Refused
        val off = e.failure == SiloFailure.Other && e.status in CLIENT_ERRORS && e.status !in TRY_AGAIN
        if (over || off || e.failure == SiloFailure.UpgradeRequired) {
            Log.i(
                TAG,
                "Live updates stop for this sign-in: its $step was refused (${e.status} ${SiloFrame.safe(e.code)})",
            )
            throw SocketRefused("$step refused")
        }
        throw e
    }

    /** The title reads of one connection, under the sign-in's [cap]. */
    private inner class Reads(
        private val scope: ProducerScope<SocketEvent>,
        private val silo: SiloSession,
        private val userId: UUID,
        private val cap: SiloReadCap,
    ) {
        @Volatile
        var socket: SiloSocket? = null

        private val lock = Any()

        // the title's read waiting, and whether it is a soon one
        private val due = HashMap<String, Pair<Job, Boolean>>()
        private var reading = 0
        private val slots = Semaphore(READS_AT_ONCE)
        private var reloadedAt = Long.MIN_VALUE

        fun onUserState(frame: SiloFrame) {
            val data = frame.data
            if (frame.event != "user_state.changed" || data == null) return reload()
            data.text("profile_id")?.let { if (it != silo.acting.profileId) return } // another profile's
            val contentId = data.text("content_id")?.takeIf(::isContentId) ?: return reload()
            val series = data.text("series_id")?.takeIf { isContentId(it) && it != contentId }
            onChange(data, data.text("change"), contentId, series)
        }

        private fun onChange(
            data: JsonObject,
            change: String?,
            contentId: String,
            series: String?,
        ) {
            when (change) {
                "progress" -> if (data.flag("playback_stopped")) {
                    soon(contentId, series)
                } else {
                    schedule(contentId, progressQuietMs, trailing = true)
                    series?.let { schedule(it, progressQuietMs, trailing = true) }
                }

                "home_dismissal", "not_interested" -> reload()

                "in_watchlist", "watchlist" -> Unit

                else -> {
                    if (change != "watched" && change != "favorite") unknown(change)
                    soon(contentId, series)
                }
            }
        }

        private fun unknown(change: String?) =
            Log.d(TAG, "Live updates: a change this Nixie doesn't know (${SiloFrame.safe(change)}); read again")

        private fun soon(contentId: String, series: String?) {
            schedule(contentId, soonMs, trailing = false)
            series?.let { schedule(it, soonMs, trailing = false) }
        }

        /**
         * The title is read [afterMs] from now: a soon read already coming stays; a trailing one (progress) starts its
         * wait again at every frame. A title past the cap (taken in the window, or waiting at once) is a quiet reload
         * instead, and the reads still waiting go with it.
         */
        fun schedule(
            contentId: String,
            afterMs: Long,
            trailing: Boolean,
        ) {
            var overflow = false
            synchronized(lock) {
                val pending = due[contentId]
                if (pending?.second == true) return // a soon read comes: it reads this change too
                if (pending == null && (due.size + reading >= SiloReadCap.MOST_READS || !cap.take())) {
                    due.values.forEach { it.first.cancel() }
                    due.clear()
                    overflow = true
                } else {
                    pending?.first?.cancel()
                    due[contentId] = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                        delay(afterMs)
                        val mine = coroutineContext[Job]
                        synchronized(lock) {
                            if (due[contentId]?.first === mine) due.remove(contentId)
                            reading++
                        }
                        try {
                            slots.withPermit { read(contentId) }
                        } finally {
                            synchronized(lock) { reading-- }
                        }
                    } to !trailing
                }
            }
            if (overflow) {
                Log.i(TAG, "Live updates: more than ${SiloReadCap.MOST_READS} titles changed; a quiet reload instead")
                reload()
            } else {
                synchronized(lock) { due[contentId]?.first?.start() }
            }
        }

        private suspend fun read(contentId: String) {
            val card = try {
                silo.get(ITEM + segment(contentId)).siloAs(SiloCard.serializer())
            } catch (e: CancellationException) {
                throw e
            } catch (e: SiloError) {
                if (e.failure == SiloFailure.Refused) return // the session is over: its end stops live updates
                Log.i(TAG, "Live updates: a changed title couldn't be read (${e.failure} ${e.status}); a quiet reload")
                return reload()
            }
            if (card.userState == null) return reload() // no viewer's state: a guess would clear real marks
            val kind = if (contentId.startsWith("season-")) SiloIdKind.Season else SiloIdKind.Item
            val whole = card.type == "series" || card.type == "season"
            val data = SiloUserData.of(card).let { if (whole) it.copy(positionMs = 0) else it }
            scope.send(SocketEvent.Changed(userId, listOf(data.toChange(silo.ids.remember(kind, contentId)))))
        }

        /** A quiet reload: Home reads its rows again; at most one every [RELOAD_EVERY_MS]. */
        fun reload() {
            val now = clock()
            synchronized(lock) {
                if (reloadedAt != Long.MIN_VALUE && now - reloadedAt < RELOAD_EVERY_MS) return
                reloadedAt = now
            }
            scope.trySend(SocketEvent.Changed(userId, listOf(UserDataChange.quietReload())))
        }
    }

    companion object {
        const val PROTOCOL = "silo.events.v2"
        const val TICKET_PREFIX = "silo.ticket."
        const val USER_STATE = "user_state"
        const val CAPABILITIES = "/api/v2/events/capabilities"
        const val TICKET = "/api/v2/events/ws-ticket"
        const val SOCKET = "/api/v2/events/ws"
        private const val ITEM = "/api/v2/catalog/items/"
        private const val TAG = "SiloLive"
        private const val MS = 1_000L
        private const val DEFAULT_LIFE_MS = 600_000L
        private const val SLACK_MS = 30_000L
        private const val SOON_MS = 300L
        private const val PROGRESS_QUIET_MS = 7_000L
        const val RELOAD_EVERY_MS = 2_000L
        private const val READS_AT_ONCE = 2
        private const val NORMAL = 1000
        private const val MOST_FRAME = 1 shl 20
        private const val MOST_ID = 200
        private const val ASCII = 128
        private val CLIENT_ERRORS = 400..499
        private val TRY_AGAIN = setOf(408, 409, 425, 429)
        private val SUBSCRIBE = buildJsonObject {
            put("type", "subscribe")
            putJsonArray("channels") { add(JsonPrimitive(USER_STATE)) }
        }.toString()

        /** The socket's address on Silo's: ws for http, wss for https; the channel declared on it when Silo takes that. */
        fun socketUrl(siloUrl: String, declared: Boolean): String {
            val base = siloUrl.trim().trimEnd('/')
            val ws = when {
                base.startsWith("https://", ignoreCase = true) -> "wss://" + base.substring("https://".length)
                base.startsWith("http://", ignoreCase = true) -> "ws://" + base.substring("http://".length)
                else -> base
            }
            return ws + SOCKET + if (declared) "?channels=$USER_STATE" else ""
        }

        /** A content id fit to read and key: 1 to 200 of letters, digits and `._:-`. */
        fun isContentId(id: String?): Boolean = !id.isNullOrEmpty() && id.length <= MOST_ID &&
            id.all { (it.isLetterOrDigit() && it.code < ASCII) || it in "._:-" }
    }
}

/** TV 1.1 (E): [SiloSocketTransport] over OkHttp: pings every 30 s, no read timeout, never a redirect. */
class OkHttpSiloTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(PING_SECONDS, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
) : SiloSocketTransport {
    override fun connect(url: String, protocols: List<String>): Flow<SiloSocketSignal> = callbackFlow {
        val request = Request.Builder().url(url).header("Sec-WebSocket-Protocol", protocols.joinToString(", ")).build()
        val socket = client.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    trySend(SiloSocketSignal.Opened(Wrapped(webSocket), response.header("Sec-WebSocket-Protocol")))
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    trySend(SiloSocketSignal.Text(text))
                }

                override fun onClosing(
                    webSocket: WebSocket,
                    code: Int,
                    reason: String,
                ) {
                    webSocket.close(NORMAL, null)
                }

                override fun onClosed(
                    webSocket: WebSocket,
                    code: Int,
                    reason: String,
                ) {
                    trySend(SiloSocketSignal.Closed(code))
                    close()
                }

                override fun onFailure(
                    webSocket: WebSocket,
                    t: Throwable,
                    response: Response?,
                ) {
                    trySend(SiloSocketSignal.Failed(t, response?.code))
                    close()
                }
            },
        )
        awaitClose { socket.close(NORMAL, null) }
    }

    private class Wrapped(private val socket: WebSocket) : SiloSocket {
        override fun send(text: String) = socket.send(text)

        override fun close(code: Int) {
            socket.close(code, null)
        }
    }

    private companion object {
        const val NORMAL = 1000
        const val CONNECT_SECONDS = 8L
        const val PING_SECONDS = 30L
    }
}
