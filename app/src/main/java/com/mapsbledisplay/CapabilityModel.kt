package com.mapsbledisplay

import java.security.MessageDigest

internal enum class SourceApp(val label: String) {
    Music("YouTube Music"), Video("YouTube");

    companion object {
        fun from(pkg: String): SourceApp? = when (pkg) {
            "com.google.android.apps.youtube.music" -> Music
            "com.google.android.youtube" -> Video
            else -> null
        }
    }
}

internal enum class Phase { Playing, Paused, Buffering, Other }
internal data class Candidate(val session: Int, val phase: Phase)

// A paused fallback is sticky only while ownership remains plausible.
internal fun chooseMedia(list: List<Candidate>, prior: Int?, foreignTarget: Boolean): Int? {
    if (foreignTarget) return null
    val playing = list.filter { it.phase == Phase.Playing }
    if (playing.isNotEmpty()) return playing.singleOrNull()?.session
    val waiting = list.filter { it.phase == Phase.Buffering }
    if (waiting.isNotEmpty()) return waiting.singleOrNull()?.session
    val paused = list.filter { it.phase == Phase.Paused }
    return paused.find { it.session == prior }?.session ?: paused.singleOrNull()?.session
}

internal enum class ActionHint { Positive, Undo, Negative, Other }

// Closed vocabulary only. Provider action identifiers never leave memory.
internal fun actionHint(raw: String): ActionHint {
    val name = raw.take(256).lowercase().filter { it in 'a'..'z' }
    return when {
        name.endsWith("dislike") || name.endsWith("thumbsdown") -> ActionHint.Negative
        name.endsWith("unlike") || name.endsWith("removelike") ||
            name.endsWith("removethumbsup") -> ActionHint.Undo
        name.endsWith("like") || name.endsWith("thumbsup") -> ActionHint.Positive
        else -> ActionHint.Other
    }
}

internal fun alignedOwner(chosen: Int?, target: Int?) =
    chosen?.takeIf { target == null || target == it }

// Private comparison tuple. Never emit this object in the report.
internal data class Clues(val id: String? = null, val queue: Long? = null, val title: String? = null,
    val artist: String? = null, val album: String? = null, val duration: Long? = null,
    val ad: Boolean? = null) {
    fun flags() = listOf(id,queue,title,artist,album,duration,ad).joinToString("") { if (it == null) "-" else "+" }
    fun useful() = id != null || queue != null || title != null
    fun refined(old: Clues) = Clues(id ?: old.id, queue ?: old.queue, title ?: old.title,
        artist ?: old.artist, album ?: old.album, duration ?: old.duration, ad ?: old.ad)
}

internal enum class Change { Start, Identifier, TextConflict, Refinement, Repeat, Gap }
internal enum class Tile { Missing, First, Repeat, Changed, Late, Shared }

internal class ItemEvidence {
    private var known = Clues()
    private var last: Clues? = null
    private var digest: ByteArray? = null
    private var digestItem = 0
    private var gap = false
    var item = 0
        private set
    var revision = 0
        private set
    var art = 0
        private set

    val usable get() = last?.useful() == true && last?.ad != true

    fun lostOwnership() {
        known = Clues()
        last = null
        digest = null
        gap = false
    }

    fun update(next: Clues?): Change {
        val old = known
        val change = when {
            next == null || !next.useful() -> Change.Gap
            !known.useful() -> Change.Start
            conflicts(old.id,next.id) || conflicts(old.queue,next.queue) ||
                conflicts(old.ad,next.ad) -> Change.Identifier
            conflicts(old.title,next.title) ||
                (conflicts(old.artist,next.artist) && old.id == null && next.id == null &&
                    old.queue == null && next.queue == null) -> Change.TextConflict
            next == last -> Change.Repeat
            else -> Change.Refinement
        }
        if (change != Change.Repeat) revision++
        when (change) {
            Change.Start, Change.Identifier, Change.TextConflict -> {
                item++
                known = checkNotNull(next)
                gap = false
            }
            Change.Gap -> {
                // Retain only comparison clues. No usable current cover or clock.
                digest = null
                gap = true
            }
            else -> known = checkNotNull(next).refined(old)
        }
        last = next
        return change
    }

    // A single ephemeral equality digest, never a retrievable image or an exported ID.
    fun tile(bytes: ByteArray?): Tile {
        if (bytes == null) {
            if (digest != null) art++
            digest = null
            gap = true
            return Tile.Missing
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
        val result = when {
            gap -> Tile.Late
            digest == null -> Tile.First
            digestItem != item -> if (hash.contentEquals(digest)) Tile.Shared else Tile.First
            hash.contentEquals(digest) -> Tile.Repeat
            else -> Tile.Changed
        }
        if (result != Tile.Repeat) art++
        digest = hash
        digestItem = item
        gap = false
        return result
    }

    private fun conflicts(a: Any?, b: Any?) = a != null && b != null && a != b
}

internal data class ObservationClock(val position: Long, val duration: Long?, val speed: Float,
    val updated: Long, val now: Long, val phase: Phase) {
    fun estimate(): Long? {
        val total = duration?.takeIf { it > 0 } ?: return null
        if (position !in 0..total || updated <= 0 || updated > now || phase == Phase.Other) return null
        if (phase != Phase.Playing) return position
        if (!speed.isFinite() || speed <= 0 || now - updated > 120_000) return null
        return (position + speed.toDouble() * (now - updated)).toLong().coerceIn(0, total)
    }
}

internal class EventWindow(private val limit: Int = 1500) {
    private val rows = ArrayDeque<String>()
    var dropped = 0
        private set
    fun add(row: String) {
        if (rows.size == limit) { rows.removeFirst(); dropped++ }
        rows.addLast(row)
    }
    fun export() = "media-study-v1 omitted=$dropped\n" + rows.joinToString("\n")
}
