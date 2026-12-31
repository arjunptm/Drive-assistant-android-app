package com.mapsbledisplay

import java.security.MessageDigest

internal enum class AlbumField { ART, ALBUM_ART, DISPLAY_ICON, DESCRIPTION }

internal interface AlbumSource {
    val width: Int
    val height: Int
    val format: String
    /** Produces one RGB565 thumbnail, or null if the source is unsafe to sample. */
    fun encode(current: () -> Boolean): ByteArray?
}

internal class AlbumResult(
    val fields: List<AlbumSource?>,
    val uris: List<Boolean>,
    val selected: AlbumField?,
    val bytes: ByteArray?
)

/** Description and display icons are diagnostic observations, never eligible covers. */
internal fun extractAlbum(
    fields: List<AlbumSource?>, uris: List<Boolean>, current: () -> Boolean
): AlbumResult {
    for (key in listOf(AlbumField.ART, AlbumField.ALBUM_ART)) {
        if (!current()) break
        val source = fields[key.ordinal] ?: continue
        val bytes = try {
            if (!AlbumPixels.valid(source.width, source.height)) continue
            source.encode(current)
        } catch (_: RuntimeException) { null }
        if (bytes?.size == 512 && current()) return AlbumResult(fields, uris, key, bytes)
    }
    return AlbumResult(fields, uris, null, null)
}

/** Main-thread aggregate. No metadata values, identifiers, URI strings or saved covers. */
internal class AlbumStudy {
    @Volatile private var generation = 0L
    private var previous: ByteArray? = null
    private var waitingFrom: Long? = null
    private var awaiting = false
    private var changes = 0
    private var repeats = 0
    private var replacements = 0
    private var missing = 0
    private var late = 0
    private var maxWait = 0L
    private var events = 0
    private var completed = 0
    private var valid = 0
    private class Stats {
        var seen = 0
        var selected = 0
        var uris = 0
        var maxW = 0
        var maxH = 0
        val formats = mutableSetOf<String>()
    }
    private val sources = AlbumField.values().associateWith { Stats() }

    fun invalidate() {
        generation++
        previous = null
        waitingFrom = null
        awaiting = false
    }

    fun begin(changed: Boolean, now: Long): Long {
        if (changed) {
            invalidate()
            changes++
            waitingFrom = now
        }
        events++
        return ++generation
    }

    fun current(id: Long) = id == generation

    fun finish(id: Long, result: AlbumResult?, at: Long): Boolean {
        if (!current(id)) return false
        generation++
        completed++
        if (result != null) for ((key, stats) in sources) {
            if (result.uris[key.ordinal]) stats.uris++
            if (result.selected == key) stats.selected++
            val source = result.fields[key.ordinal] ?: continue
            stats.seen++
            if (source.width.toLong() * source.height > stats.maxW.toLong() * stats.maxH) {
                stats.maxW = source.width
                stats.maxH = source.height
            }
            stats.formats.add(source.format)
        }
        val payload = result?.bytes
        if (payload == null) {
            previous = null
            missing++
            if (waitingFrom == null) waitingFrom = at
            awaiting = true
        } else {
            valid++
            val digest = MessageDigest.getInstance("SHA-256").digest(payload)
            if (awaiting) {
                late++
                maxWait = maxOf(maxWait, at - (waitingFrom ?: at))
            }
            awaiting = false
            waitingFrom = null
            if (previous != null) {
                if (digest.contentEquals(previous)) repeats++ else replacements++
            }
            previous = digest
        }
        return true
    }

    fun report() = buildString {
        appendLine("Observed metadata $events · examined $completed")
        appendLine("Track or session starts $changes")
        appendLine("Transformed $valid · unavailable $missing")
        appendLine("Same item · repeated $repeats · changed $replacements")
        appendLine("Present after missing $late · longest gap ${maxWait} ms")
        appendLine("16 × 16 RGB565 · 512 bytes each")
        for ((key, stats) in sources) {
            appendLine()
            appendLine("$key · bitmaps ${stats.seen} · URI fields ${stats.uris}")
            if (stats.seen > 0) {
                appendLine("Largest ${stats.maxW} × ${stats.maxH} · ${stats.formats.joinToString()}")
                appendLine("Used ${stats.selected}")
            }
        }
        append("Only ART and ALBUM_ART are eligible. Rapid updates can replace unexamined samples.")
    }
}
