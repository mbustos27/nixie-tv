// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
// The codec is desktop 1.11's SiloIds.cs, ported rule for rule: its shape is kept so the two can be read side by side.
@file:Suppress(
    "MagicNumber",
    "ReturnCount",
    "TooManyFunctions",
    "CyclomaticComplexMethod",
    "ComplexCondition",
    "LoopWithTooManyJumpStatements",
    "SwallowedException",
)

package io.github.mbustos27.nixie.tv.silo

import io.github.glacier_jellyfin.androidtv.core.log.Log
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** What a Silo id is: byte 0 of the Guid Silo's Jellyfin-compatible layer gives it ([SiloIds]). */
enum class SiloIdKind(val byte: Int) {
    Library(1),
    Item(2),
    MediaSource(3),
    Season(4),
    PlaySession(5),
    Genre(6),
    Studio(7),
    Person(8),
    ImageProxy(9),
    Collection(10),
    ThemeSong(11),
    ;

    companion object {
        fun of(byte: Int): SiloIdKind? = entries.firstOrNull { it.byte == byte }
    }
}

/**
 * TV 1.1 (S0): the UUID Nixie keys a native Silo id by, which is **the very id Silo's Jellyfin-compatible layer gives
 * it**, so what Nixie for TV keyed by the layer's ids since 1.0.2 (learned skips, settings, the saved Home) carries over
 * to the native path with no remap. A port of desktop Nixie 1.11's `SiloIds` (fluentfin-mpv
 * `ui\FluentFin.Core\Services\SiloIds.cs`), rule for rule: both apps agree byte for byte (`SiloIdsTest` holds desktop's
 * 42 ids of the QA server). The rule, from a [SiloIdKind] and the native id:
 * 1. **A number** (decimal digits that fit 64 bits unsigned): byte 0 the kind, bytes 8 to 15 the number big-endian.
 * 2. **An item's or a season's content id** that packs into 15 bytes: byte 0 the kind, then a tag (movie C0, series C1,
 *    season C2, episode C3, local C4), the provider (TMDb 1, IMDb 2, TheTVDB 3), the id's digit count and value as
 *    unsigned LEB128 varints (IMDb's without "tt"), then the season and episode numbers; a `local-` id is C4 and its 14
 *    hash bytes.
 * 3. **Anything else**: a name-based UUID (version 5) of its UTF-8 under the kind's namespace.
 *
 * The first two decode from the UUID alone ([decode]); the third only through [SiloIdMap], saved per server.
 */
object SiloIds {
    // the namespaces of Silo's name-based ids (UUID version 5), per kind; a kind with none uses RFC 4122's URL namespace
    private val namespaces = mapOf(
        SiloIdKind.Item to UUID.fromString("0b6716ca-1f61-5987-b17b-f592f04fd6b3"),
        SiloIdKind.Season to UUID.fromString("29831b2b-dad5-5a85-b506-4d1fb2da01ed"),
        SiloIdKind.PlaySession to UUID.fromString("75a69ca8-f95f-5e9d-ac0a-d34a37b93eb4"),
        SiloIdKind.Genre to UUID.fromString("c0cbb8ea-8331-52c0-b160-15e7cf899fb0"),
        SiloIdKind.Studio to UUID.fromString("23712982-b769-592d-9360-b4d3f39654db"),
        SiloIdKind.Person to UUID.fromString("a4e7c1d6-3b8f-5a2e-9c01-7d6f4e8b2a13"),
        SiloIdKind.Collection to UUID.fromString("7f3c2a91-5b64-5c1d-8e07-9a2f4d6b1c35"),
    )
    private val urlNamespace = UUID.fromString("6ba7b811-9dad-11d1-80b4-00c04fd430c8")

    // the layer's user of a household profile: a name-based UUID of "<account id>:<profile id>"
    private val profileUserNamespace = UUID.fromString("3dfcc388-bf95-5572-bc16-7f1a375992dd")

    private const val TAG_MOVIE = 0xC0
    private const val TAG_SERIES = 0xC1
    private const val TAG_SEASON = 0xC2
    private const val TAG_EPISODE = 0xC3
    private const val TAG_LOCAL = 0xC4
    private const val LOCAL_HASH_BYTES = 14
    private const val PAYLOAD_MOST = 15

    /** The UUID Silo's Jellyfin-compatible layer gives the native id [nativeId] of this kind. */
    fun compat(kind: SiloIdKind, nativeId: String): UUID {
        unsignedLong(nativeId)?.let { return numeric(kind, it) }
        if (kind == SiloIdKind.Item || kind == SiloIdKind.Season) {
            pack(nativeId)?.let { payload ->
                val raw = ByteArray(16)
                raw[0] = kind.byte.toByte()
                payload.copyInto(raw, 1)
                return uuidOf(raw)
            }
        }
        return nameBased(namespaces[kind] ?: urlNamespace, nativeId)
    }

    /** The layer's user id of a household profile (`account/me`'s id, the profile's id). */
    fun profileUser(accountId: String, profileId: String): UUID = nameBased(
        profileUserNamespace,
        "$accountId:$profileId",
    )

    /**
     * The native id and kind a UUID of the first two forms stands for (a number, a packed content id); null for a
     * name-based one (only the map knows it, [SiloIdMap.toNative]) or a UUID that isn't Silo's.
     */
    fun decode(id: UUID): Pair<SiloIdKind, String>? {
        val raw = bytesOf(id)
        val kind = SiloIdKind.of(raw[0].toInt() and 0xFF) ?: return null
        if ((1 until 8).all { raw[it].toInt() == 0 }) {
            return kind to java.lang.Long.toUnsignedString(ByteBuffer.wrap(raw, 8, 8).long)
        }
        if (kind != SiloIdKind.Item && kind != SiloIdKind.Season) return null
        // a packed content id, confirmed by packing it again (a name-based id whose bytes happen to read is not one)
        val contentId = unpack(raw.copyOfRange(1, 16)) ?: return null
        return if (compat(kind, contentId) == id) kind to contentId else null
    }

    private fun numeric(kind: SiloIdKind, number: Long): UUID {
        val raw = ByteArray(16)
        raw[0] = kind.byte.toByte()
        ByteBuffer.wrap(raw, 8, 8).putLong(number)
        return uuidOf(raw)
    }

    /** A name-based UUID, version 5 (RFC 9562): SHA-1 of the namespace's bytes and the name's UTF-8. */
    internal fun nameBased(namespace: UUID, name: String): UUID {
        val sha = MessageDigest.getInstance("SHA-1")
        sha.update(bytesOf(namespace))
        sha.update(name.toByteArray(Charsets.UTF_8))
        val hash = sha.digest()
        hash[6] = ((hash[6].toInt() and 0x0F) or 0x50).toByte()
        hash[8] = ((hash[8].toInt() and 0x3F) or 0x80).toByte()
        return uuidOf(hash.copyOf(16))
    }

    // decimal digits only (no sign, no spaces), within 64 bits unsigned, as .NET's ulong.TryParse(NumberStyles.None)
    private fun unsignedLong(text: String): Long? =
        if (text.isEmpty() || !text.all { it in '0'..'9' }) null else text.toULongOrNull()?.toLong()

    // movie-<p>-<id>, series-<p>-<id>, season-<p>-<id>-<s>, episode-<p>-<id>-<s>-<e>, local-<28 hex>: at most 15 bytes
    private fun pack(contentId: String): ByteArray? {
        val id = contentId.trim()
        if (id.startsWith("local-")) {
            val hex = id.substring("local-".length)
            if (hex.length != LOCAL_HASH_BYTES * 2 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                return null
            }
            return byteArrayOf(TAG_LOCAL.toByte()) + ByteArray(LOCAL_HASH_BYTES) {
                hex.substring(it * 2, it * 2 + 2).toInt(16).toByte()
            }
        }
        val parts = id.split('-')
        val (tag, count) = when (parts[0]) {
            "movie" -> TAG_MOVIE to 3
            "series" -> TAG_SERIES to 3
            "season" -> TAG_SEASON to 4
            "episode" -> TAG_EPISODE to 5
            else -> return null
        }
        if (parts.size != count) return null
        var digits = parts[2].trim()
        val provider = when (parts[1]) {
            "tmdb" -> 1

            "imdb" -> {
                digits = digits.lowercase()
                if (!digits.startsWith("tt")) return null
                digits = digits.substring(2)
                2
            }

            "tvdb" -> 3

            else -> return null
        }
        val value = unsignedLong(digits) ?: return null
        val bytes = ArrayList<Byte>(16)
        bytes += tag.toByte()
        bytes += provider.toByte()
        varint(bytes, digits.length.toLong())
        varint(bytes, value)
        for (part in parts.drop(3)) varint(bytes, unsignedLong(part) ?: return null)
        return if (bytes.size <= PAYLOAD_MOST) bytes.toByteArray() else null
    }

    private fun unpack(payload: ByteArray): String? {
        val tag = payload[0].toInt() and 0xFF
        val body = payload.copyOfRange(1, payload.size)
        if (tag == TAG_LOCAL) {
            return if (body.size == LOCAL_HASH_BYTES) "local-" + body.joinToString("") { "%02x".format(it) } else null
        }
        val (kind, numbers) = when (tag) {
            TAG_MOVIE -> "movie" to 0
            TAG_SERIES -> "series" to 0
            TAG_SEASON -> "season" to 1
            TAG_EPISODE -> "episode" to 2
            else -> return null
        }
        if (body.isEmpty()) return null
        val provider = when (body[0].toInt()) {
            1 -> "tmdb"
            2 -> "imdb"
            3 -> "tvdb"
            else -> return null
        }
        val reader = Varints(body, 1)
        val width = reader.next() ?: return null
        if (width == 0L || java.lang.Long.compareUnsigned(width, 64) > 0) return null
        val value = reader.next() ?: return null
        val text = StringBuilder(kind).append('-').append(provider).append('-')
        if (provider == "imdb") text.append("tt")
        text.append(java.lang.Long.toUnsignedString(value).padStart(width.toInt(), '0'))
        repeat(numbers) { text.append('-').append(java.lang.Long.toUnsignedString(reader.next() ?: return null)) }
        return text.toString()
    }

    private fun varint(bytes: MutableList<Byte>, number: Long) {
        var value = number
        while (java.lang.Long.compareUnsigned(value, 0x80) >= 0) {
            bytes += (value or 0x80).toByte()
            value = value ushr 7
        }
        bytes += value.toByte()
    }

    /** Unsigned LEB128 varints, read as .NET's ReadVarint does (at most 64 bits). */
    private class Varints(private val body: ByteArray, private var at: Int) {
        fun next(): Long? {
            var value = 0L
            var shift = 0
            var i = at
            while (i < body.size && shift < 64) {
                val b = body[i].toInt() and 0xFF
                if (shift == 63 && b > 1) return null // over 64 bits
                value = value or ((b and 0x7F).toLong() shl shift)
                if (b < 0x80) {
                    at = i + 1
                    return value
                }
                i++
                shift += 7
            }
            return null
        }
    }

    private fun bytesOf(id: UUID): ByteArray =
        ByteBuffer.allocate(16).putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).array()

    private fun uuidOf(raw: ByteArray): UUID = ByteBuffer.wrap(raw).let { UUID(it.long, it.long) }
}

/**
 * TV 1.1 (S0): the name-based ids of one server ([SiloIds] form 3) with their native ids, so a UUID of a genre, a studio
 * or a collection finds its way back after a restart. One file per server in [folder], named by a hash of the server's
 * own id (`system/identity`): nothing readable about the server. The file is desktop's format (`{"V":1,"Ids":{...}}`).
 */
class SiloIdMap(
    folder: File,
    serverKey: String,
    private val autoFlushMs: Long = 0,
) {
    private val file = File(folder, sha256("silo-ids|" + serverKey.trim().lowercase()).take(32) + ".json")
    private val named = HashMap<UUID, Pair<SiloIdKind, String>>()
    private val lock = Any()
    private val flushing = Any()
    private var dirty = false
    private var fullNoted = false
    private var flushQueued = false

    init {
        require(serverKey.isNotBlank()) { "A server key is needed" }
        load()
    }

    /** How many name-based ids the map holds. */
    val count: Int get() = synchronized(lock) { named.size }

    /**
     * The UUID of a native id ([SiloIds.compat]); a name-based one is kept, to save at the next [flush] (by itself
     * [autoFlushMs] after the first new one, when set).
     */
    fun remember(kind: SiloIdKind, nativeId: String): UUID {
        val id = SiloIds.compat(kind, nativeId)
        if (SiloIds.decode(id) != null) return id // decodes by itself: nothing to keep
        val queue = synchronized(lock) {
            if (named[id] == (kind to nativeId)) return id
            if (named.size >= MOST_SAVED && id !in named) {
                if (!fullNoted) {
                    fullNoted = true
                    Log.w(
                        TAG,
                        "The id map of this server is full (${named.size}); new names are kept for this run only",
                    )
                }
                return id
            }
            named[id] = kind to nativeId
            dirty = true
            (autoFlushMs > 0 && !flushQueued).also { if (it) flushQueued = true }
        }
        if (queue) schedule(autoFlushMs)
        return id
    }

    // one save on the quiet thread after [delayMs]; the caller marked it queued
    private fun schedule(delayMs: Long) {
        FLUSHER.schedule({
            synchronized(lock) { flushQueued = false }
            flush()
        }, delayMs, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    /** How long after a failed save it is tried again (a map that saves itself); tests shorten it. */
    internal var retryMs = RETRY_MS

    /** The native id and kind of a UUID: decoded when it can be, else from the map; null when neither knows it. */
    fun toNative(id: UUID): Pair<SiloIdKind, String>? = SiloIds.decode(id) ?: synchronized(lock) { named[id] }

    /** The native id of a UUID of this kind; null when it is another kind's or unknown. */
    fun toNative(id: UUID, kind: SiloIdKind): String? = toNative(id)?.takeIf { it.first == kind }?.second

    /** Saves the map when something new was kept since the last save (write then rename). Never throws. */
    fun flush() {
        synchronized(flushing) {
            val copy = synchronized(lock) {
                if (!dirty) return
                dirty = false
                named.entries.associate { (id, v) -> id.toString().replace("-", "") to SavedId(v.first.byte, v.second) }
            }
            val temp = File(file.parentFile, "${file.name}.${UUID.randomUUID().toString().replace("-", "")}.tmp")
            try {
                beforeWrite?.invoke()
                file.parentFile?.mkdirs()
                temp.writeText(json.encodeToString(SavedMap.serializer(), SavedMap(FORMAT_VERSION, copy)))
                move(temp, file)
            } catch (e: IOException) {
                // the review's Minor 8: tried again by itself after [retryMs] (a map that saves itself), and at the next flush
                val retry = synchronized(lock) {
                    dirty = true
                    (autoFlushMs > 0 && !flushQueued).also { if (it) flushQueued = true }
                }
                Log.w(TAG, "The id map couldn't be saved (${e.javaClass.simpleName}); it is tried again")
                temp.delete()
                if (retry) schedule(retryMs)
            }
        }
    }

    /** Tests: runs between a flush's copy of the map and its write. */
    internal var beforeWrite: (() -> Unit)? = null

    private fun load() {
        try {
            if (!file.exists()) return
            val saved = json.decodeFromString(SavedMap.serializer(), file.readText())
            if (saved.v != FORMAT_VERSION || saved.ids == null) {
                Log.i(TAG, "The saved id map is of another version; it is made again as ids are met")
                return
            }
            for ((key, value) in saved.ids) {
                val id = parseCompact(key) ?: continue
                val kind = value?.k?.let(SiloIdKind::of) ?: continue
                val native = value.v?.takeIf { it.isNotEmpty() } ?: continue
                // an entry that isn't its own id (a hand edit, a damaged file) is left out
                if (SiloIds.compat(kind, native) == id && named.size < MOST_SAVED) named[id] = kind to native
            }
        } catch (e: IOException) {
            Log.w(TAG, "The saved id map couldn't be read (${e.javaClass.simpleName}); it is made again as ids are met")
        } catch (e: SerializationException) {
            Log.w(TAG, "The saved id map couldn't be read (${e.javaClass.simpleName}); it is made again as ids are met")
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The saved id map couldn't be read (${e.javaClass.simpleName}); it is made again as ids are met")
        }
    }

    @Serializable
    private data class SavedMap(@SerialName("V") val v: Int, @SerialName("Ids") val ids: Map<String, SavedId?>? = null)

    @Serializable
    private data class SavedId(@SerialName("K") val k: Int = 0, @SerialName("V") val v: String? = null)

    companion object {
        /** The map's file format; a file of another version is not read. */
        const val FORMAT_VERSION = 1

        /** A failed save of a map that saves itself is tried again this long after. */
        const val RETRY_MS = 30_000L

        /** The most entries one server's map keeps; past it new ones are kept for the run only. */
        const val MOST_SAVED = 200_000

        private const val TAG = "SiloIds"
        private val json = Json { ignoreUnknownKeys = true }

        // one quiet thread saves every server's map a moment after new names came in
        private val FLUSHER = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "silo-ids").apply { isDaemon = true }
        }

        /** The folder the maps live in, under the app's files folder. */
        fun folderIn(filesDir: File): File = File(filesDir, "silo-ids")

        private fun parseCompact(key: String): UUID? {
            if (key.length != 32 || !key.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            return UUID(
                java.lang.Long.parseUnsignedLong(key.substring(0, 16), 16),
                java.lang.Long.parseUnsignedLong(key.substring(16), 16),
            )
        }

        private fun sha256(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }

        private fun move(from: File, to: File) {
            try {
                Files.move(
                    from.toPath(),
                    to.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}
