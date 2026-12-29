package com.mapsbledisplay

import com.mapsbledisplay.NavigationSession.Post

/** Ephemeral. Never persist fields, keys, parsed street, actual distance or direction. */
internal class GuidanceFields(
    val title: String?,
    val text: String?,
    val bigText: String? = null,
    val bigTitle: String? = null,
    val sub: String? = null,
    val summary: String? = null,
    val info: String? = null,
    val lines: List<String?> = emptyList(),
    val malformed: Boolean = false
) {
    val body = text ?: bigText // Preview 02 ordinary/fallback selection
    private val primary = listOfNotNull(title, body).map(NavParser::normalize)
    private val expanded = listOfNotNull(bigText, bigTitle).map(NavParser::normalize)
    private val commands = (primary + expanded).filter(::explicit).distinctBy { it.lowercase() }
    // Expanded ETA often describes the whole journey. Only an explicit invalidation
    // there can veto a primary command. Expanded text selected as fallback is primary.
    val status = primary.firstOrNull { termination.containsMatchIn(it) || NavParser.isStatusOnly(it, null) || summaryPattern.containsMatchIn(it) }
        ?: expanded.firstOrNull(::invalidation)
    val conflict = commands.size > 1 || primary.any { multiple.containsMatchIn(it) } ||
        (primary + expanded).filter { NavParser.distanceOnly.matches(it) }.distinct().size > 1
    val distance = primary.firstOrNull { NavParser.distanceOnly.matches(it) }
    private val label = text?.let(NavParser::normalize)

    // Text alone cannot establish that a bare street is current, or that the number is maneuver distance.
    val possibleStreet = title?.let { distance != null && NavParser.normalize(it) == distance } == true &&
        label != null && road.matches(label) && !explicit(label) && status == null
    val expandedOnly = commands.any { it in expanded } && primary.none(::explicit)
    val newStraight = primary.any { straight.matches(it) }
    val hasCommand = primary.any(::explicit)

    // Retain the old post() implementation for side-by-side release replay.
    private val current by lazy(LazyThreadSafetyMode.NONE) { CurrentInstruction.read(this) }
    fun reason04() = current.reason
    fun post04(session: NavigationSession, key: String, ongoing: Boolean, category: String?): Post =
        session.current(key, ongoing, category, current.nav, status != null && NavParser.isStatusOnly(status, null))

    fun baseline(ongoing: Boolean, category: String?): Boolean =
        NavigationSession().update("probe", ongoing, category, title, body) != null

    // Independent probe only. A successful parse cannot establish whether the command is current.
    fun expandedCandidate(category: String?): Boolean {
        if (malformed || status != null || conflict || !expandedOnly) return false
        val command = commands.singleOrNull() ?: return false
        val separate = expanded.firstOrNull { NavParser.distanceOnly.matches(it) } ?: distance
        val candidate = GuidanceFields(separate, command)
        return candidate.post(NavigationSession(), "probe", true, category) is Post.Guidance
    }

    fun post(session: NavigationSession, key: String, ongoing: Boolean, category: String?): Post {
        // Never resurrect an instruction from an unrelated alternate field.
        if (malformed || conflict || status != null) {
            return session.posted(key, ongoing, category, status?.takeIf { NavParser.isStatusOnly(it, null) }, null)
        }
        if (distance != null && distance == title?.let(NavParser::normalize)) {
            val current = body?.let(NavParser::normalize).orEmpty()
            RouteLanguage.rewrite(current)?.let {
                return session.posted(key,ongoing,category,distance,it)
            }
            if (ongoing && category == "navigation" && session.owns(key) && exitDistance.matches(distance) &&
                expanded.all { it == current || it == distance || it.isEmpty() }) {
                RouteLanguage.neutral(current)?.let { return session.neutralExit(distance,it) }
            }
        }
        if (newStraight) {
            fun adapt(field: String?): String? = field?.let { raw ->
                val match = straight.matchEntire(NavParser.normalize(raw)) ?: return@let raw
                match.groupValues[1] + "Continue on " + match.groupValues[2]
            }
            return session.posted(key, ongoing, category, adapt(title), adapt(body))
        }
        // A very narrow fallback. An explicit numbered exit is a current instruction
        // only on an already tracked navigation key with an independent distance.
        if (ongoing && category == "navigation" && session.owns(key) &&
            distance != null && exitDistance.matches(distance) && title?.let(NavParser::normalize) == distance &&
            label != null && exit.matches(label) && commands.size == 1 &&
            expanded.all { it == label || it == distance || it.isEmpty() }) {
            return session.neutralExit(distance, label.substringAfter(' '))
        }
        return session.posted(key, ongoing, category, title, body)
    }

    companion object {
        private val straight = Regex(
            """^((?:\d{1,5}(?:[.,]\d{1,2})? *(?:km|mi|ft|m) *(?:[·,:-] *)?)?)continue straight (?:on|onto) ([\p{L}\d][\p{L}\d .'/-]{0,100})$""",
            RegexOption.IGNORE_CASE
        )
        private val exit = Regex("""take exit \d{1,4}[a-z]?(?: towards? [a-z0-9][a-z0-9 .'/-]{0,80})?""", RegexOption.IGNORE_CASE)
        private val exitDistance = Regex("""[0-9]{1,5}(?:[.,][0-9]{1,2})? ?(?:km|mi|ft|m)""", RegexOption.IGNORE_CASE)
        private val road = Regex("""[\p{L}\d][\p{L}\d .'/-]{0,70} (?:st|street|rd|road|drive|dr|lane|ln|pkwy|parkway|avenue|ave|blvd|boulevard)\.?""", RegexOption.IGNORE_CASE)
        private val termination = Regex("""^(?:trip ended|navigation ended|you have arrived|navigation beendet|ziel erreicht)\b""", RegexOption.IGNORE_CASE)
        private fun invalidation(value: String) = NavParser.isStatusOnly(null, value) || termination.containsMatchIn(value)
        private val summaryPattern = Regex("""^(?:eta\b|\d+\s*(?:min(?:utes?)?|hrs?|hours?)\b)|\b(?:remaining|time left|distance left)\b""", RegexOption.IGNORE_CASE)
        private val multiple = Regex("""\b(?:then|after that|and (?:turn|keep|merge|take|continue))\b|[\r\n]""", RegexOption.IGNORE_CASE)
        private fun explicit(value: String) = NavParser.instruction.containsMatchIn(value) ||
            straight.matches(value) || exit.matches(value) || RouteLanguage.rewrite(value) != null ||
                RouteLanguage.neutral(value) != null

        fun shape(value: String?): Shape {
            if (value == null) return Shape.Absent
            val field = NavParser.normalize(value)
            return when {
                field.isEmpty() -> Shape.Empty
                NavParser.isStatusOnly(field, null) || termination.containsMatchIn(field) || summaryPattern.containsMatchIn(field) -> Shape.Status
                NavParser.distanceOnly.matches(field) -> Shape.Distance
                explicit(field) -> Shape.Command
                road.matches(field) -> Shape.RoadLike
                else -> Shape.Other
            }
        }
    }
}

internal enum class Shape { Absent, Empty, Status, Distance, Command, RoadLike, Other }
