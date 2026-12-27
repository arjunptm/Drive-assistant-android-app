package com.mapsbledisplay

import com.mapsbledisplay.NavigationSession.Post

internal data class Progress(val state: String, val value: Int = 0, val max: Int = 0) {
    companion object {
        fun read(value: Any?, max: Any?, indeterminate: Any?) = when {
            indeterminate == true -> Progress("indeterminate")
            value == null && max == null -> Progress("none")
            value == 0 && max == 0 -> Progress("zero")
            value !is Int || max !is Int || max < 1 || value !in 0..max ||
                (indeterminate != null && indeterminate !is Boolean) -> Progress("invalid")
            else -> Progress("bounded", value, max)
        }
    }
}

internal data class Format(
    val large: Boolean = false, val expanded: Boolean = false,
    val view: Boolean = false, val bigView: Boolean = false,
    val template: String = "none", val progress: Progress = Progress("none"),
    val description: Shape = Shape.Absent
)

/** Relative changes only. Comparators live in memory for one successive same-source pair.
 * A change in instruction text may be mere reformatting. A decrease is not necessarily a reset. */
internal class ProgressComparison {
    private data class Previous(val source: Int, val distance: Int, val instruction: Int, val progress: Progress)
    private var previous: Previous? = null
    fun reset() { previous = null }
    fun compare(key: String, fields: GuidanceFields, progress: Progress): Set<Signal> = buildSet {
        val last = previous
        reset()
        if (progress.state != "bounded") return@buildSet
        add(Signal.ProgressPresent)
        val distance = fields.distance ?: return@buildSet
        val instruction = if (fields.title?.let(NavParser::normalize) == distance) fields.body else fields.title
        if (instruction.isNullOrBlank() || fields.status != null || fields.conflict) return@buildSet
        val next = Previous(key.hashCode(), distance.hashCode(), instruction.hashCode(), progress)
        previous = next
        if (last == null || last.source != next.source) return@buildSet
        if (last.progress.max != progress.max) add(Signal.ProgressScaleChanged)
        else if (last.instruction != next.instruction) {
            add(Signal.LabelChanged)
            if (progress.value < last.progress.value) add(Signal.ProgressLowerOnLabelChange)
        } else if (last.distance == next.distance) {
            add(Signal.SameDistance)
            if (last.progress.value != progress.value) add(Signal.ProgressChangedAtSameDistance)
        } else {
            add(Signal.DistanceChanged)
            if (last.progress.value == progress.value) add(Signal.DistanceChangedAtSameProgress)
        }
    }
}

/** Export vocabulary is closed, including on re-read after an interrupted or corrupt write. */
internal object Transitions {
    const val limit = 120
    private val lifecycle = setOf(Signal.LinkReady, Signal.LinkClosed, Signal.ListenerUp,
        Signal.ListenerDown, Signal.RemovalScheduled, Signal.RemovalCancelled, Signal.RemovalExpired,
        Signal.NavWriteError, Signal.ClearAck, Signal.GuidanceAck, Signal.Refresh)
    private val image = Regex("""busy|(large|expanded)_(bitmap|adaptive|resource|other)_(pending|saved|duplicate|full|complex|size|unsupported|error|eligible|absent|opaque|review)""")
    private val post = Regex("""(nav|service|other) (ongoing|ended) (tracked|new) (accept|reject) (offline|clear|ignore|neutral|send) (invalid|status|conflict|expanded|command|street|other) [aesdcrx]{8,12} [01]{4} (none|progress|big|other) (zero|none|bounded|invalid|indeterminate)""")
    fun allowed(value: String) = value.length <= 130 &&
        (lifecycle.any { it.name == value } || image.matches(value) || post.matches(value))

    private fun code(shape: Shape) = when (shape) {
        Shape.Absent -> 'a'
        Shape.Empty -> 'e'
        Shape.Status -> 's'
        Shape.Distance -> 'd'
        Shape.Command -> 'c'
        Shape.RoadLike -> 'r'
        Shape.Other -> 'x'
    }

    fun describe(category: String?, ongoing: Boolean, tracked: Boolean, accepted: Boolean, live: Post?,
                 fields: GuidanceFields, format: Format): String {
        val kind = when (category) { "navigation" -> "nav"; "service" -> "service"; else -> "other" }
        val outcome = when (live) {
            null -> "offline"
            Post.Clear -> "clear"
            Post.Ignore -> "ignore"
            is Post.Guidance -> if (live.nav.maneuver == "unknown") "neutral" else "send"
        }
        val evidence = when {
            fields.malformed -> "invalid"
            fields.status != null -> "status"
            fields.conflict -> "conflict"
            fields.expandedOnly -> "expanded"
            fields.hasCommand -> "command"
            fields.possibleStreet -> "street"
            else -> "other"
        }
        val codes = with(fields) {
            (listOf(title, text, bigText, bigTitle, sub, summary, info).map { GuidanceFields.shape(it) } +
                format.description + lines.take(4).map { GuidanceFields.shape(it) }).joinToString("") { code(it).toString() }
        }
        val icons = with(format) { listOf(large, expanded, view, bigView).joinToString("") { if (it) "1" else "0" } }
        return listOf(kind, if (ongoing) "ongoing" else "ended", if (tracked) "tracked" else "new",
            if (accepted) "accept" else "reject", outcome, evidence, codes, icons,
            format.template, format.progress.state).joinToString(" ")
    }
}
