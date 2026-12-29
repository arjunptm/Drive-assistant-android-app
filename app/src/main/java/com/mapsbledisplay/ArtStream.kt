package com.mapsbledisplay

import java.nio.ByteBuffer
import java.util.zip.CRC32

/** Exact white alpha, including antialiasing and the dim secondary branch.
 * This checks source consistency, never maneuver meaning. */
internal object ArtCodec {
    const val SIDE = 135
    const val OTHER = 101
    const val LIMIT = 4096

    fun pair(small: IntArray, large: IntArray): ByteArray? {
        fun valid(pixels: IntArray, side: Int): Boolean {
            if (pixels.size != side * side) return false
            var ink = 0
            for (p in pixels) {
                if (p ushr 24 == 0) continue
                if ((p and 0xffffff) != 0xffffff) return false
                ink++
            }
            return ink in pixels.size / 30..pixels.size * 2 / 3
        }
        if (!valid(small, SIDE) || !valid(large, OTHER)) return null
        var intersection = 0
        var union = 0
        val alpha = ByteArray(small.size)
        for (i in small.indices) {
            val x = (i % SIDE * OTHER + OTHER / 2) / SIDE
            val y = (i / SIDE * OTHER + OTHER / 2) / SIDE
            val a = small[i] ushr 24
            val b = large[y * OTHER + x] ushr 24
            intersection += minOf(a, b)
            union += maxOf(a, b)
            alpha[i] = a.toByte()
        }
        if (intersection * 100 < union * 85) return null
        return pack(alpha)
    }

    // Each span is 1..128 bytes. High bit set repeats the next byte.
    fun pack(alpha: ByteArray): ByteArray? {
        if (alpha.size != SIDE * SIDE) return null
        val out = ByteBuffer.allocate(LIMIT)
        out.position(4)
        var i = 0
        fun repeated(at: Int) = at + 2 < alpha.size &&
            alpha[at] == alpha[at + 1] && alpha[at] == alpha[at + 2]
        while (i < alpha.size) {
            val start = i
            if (repeated(start)) {
                if (out.remaining() < 2) return null
                while (i < alpha.size && i - start < 128 && alpha[i] == alpha[start]) i++
                out.put((128 + i - start - 1).toByte()).put(alpha[start])
            } else {
                do { i++ } while (i < alpha.size && i - start < 128 && !repeated(i))
                if (out.remaining() <= i - start) return null
                out.put((i - start - 1).toByte()).put(alpha, start, i - start)
            }
        }
        val crc = CRC32().apply { update(out.array(), 4, out.position() - 4) }
        out.putInt(0, crc.value.toInt())
        return out.array().copyOf(out.position())
    }
}

/** Main-thread, link-local sender. No cache assumption survives a new GATT client.
 * A reference is never reused for different bytes, even after local eviction. */
internal class ArtStream {
    data class Snapshot(val revision: Int, val id: Int, val frame: ByteArray)
    class Part(val id: Int, val offset: Int, val frame: ByteArray)
    private val known = LinkedHashMap<Int, ByteArray>(8, .75f, true)
    private var serial = 0
    private var revision = 0
    private var wanted = 0
    private var cursor = 0
    private var requesting = false
    private var inFlight: Part? = null
    private var answered = false
    val transferring get() = requesting
    var enabled = false
        private set

    fun capability(bytes: ByteArray): Boolean {
        if (!bytes.contentEquals(byteArrayOf(75, 52))) return false // K4
        enabled = true
        return true
    }

    fun select(payload: String, compressed: ByteArray?): Snapshot {
        require(enabled && payload.length <= 184)
        val id = if (compressed == null || payload == "end||") 0 else {
            require(compressed.size in 6..ArtCodec.LIMIT)
            val found = known.entries.firstOrNull { it.value.contentEquals(compressed) }?.key
            if (found != null) {
                known.getValue(found) // refresh LRU
                found
            } else {
                if (known.size >= 8) known.remove(known.keys.first())
                known[++serial] = compressed
                serial
            }
        }
        if (wanted != id) {
            wanted = id
            requesting = false
            cursor = 0
            inFlight = null
        }
        answered = false
        val frame = ByteBuffer.allocate(9 + payload.length).put(71).putInt(++revision)
            .putInt(id).put(payload.toByteArray(Charsets.US_ASCII)).array()
        return Snapshot(revision, id, frame)
    }

    fun feedback(bytes: ByteArray): String? {
        if (bytes.size != 9 || wanted == 0 || answered) return null
        val buf = ByteBuffer.wrap(bytes)
        val tag = buf.get().toInt()
        if (buf.int != revision || buf.int != wanted || tag != 82 && tag != 72) return null
        answered = true
        if (tag == 72) {
            requesting = false
            cursor = 0
            inFlight = null
            return "hit"
        }
        if (requesting) return "continuing"
        requesting = true
        cursor = 0
        return "miss"
    }

    // Caller serializes ATT writes. Offer at most one chunk after draining live traffic.
    fun next(): Part? {
        if (!requesting || inFlight != null) return null
        val body = known.getValue(wanted)
        val count = minOf(184, body.size - cursor)
        val frame = ByteBuffer.allocate(count + 9).put(73).putInt(wanted)
            .putShort(body.size.toShort()).putShort(cursor.toShort())
            .put(body, cursor, count).array()
        return Part(wanted, cursor, frame).also { inFlight = it }
    }

    fun acknowledged(part: Part): Boolean {
        if (part !== inFlight) return false
        inFlight = null
        cursor += part.frame.size - 9
        if (cursor != known.getValue(wanted).size) return false
        requesting = false
        return true
    }

    fun close() {
        known.clear()
        requesting = false
        inFlight = null
        enabled = false
        wanted = 0
    }
}
