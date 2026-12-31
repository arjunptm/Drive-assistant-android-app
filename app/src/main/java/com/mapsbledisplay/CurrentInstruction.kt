package com.mapsbledisplay

/** One notification, one instruction. Every optional value comes from that same post. */
internal class CurrentInstruction private constructor(val reason: String, val nav: NavData? = null) {
    companion object {
        private fun rule(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)
        private val prefix = rule("""^([0-9]{1,6}(?:[.,][0-9]{1,2})?) *(km|mi|ft|m)(?: *[·•,:–—-] *| +|$)""")
        private val veto = rule("""^(?:arriv(?:ing|ed)|you['’]ve arrived|you have arrived|destination reached|waypoint reached|navigation (?:cancell?ed|ended|stopped|paused)|trip ended|rerouting|recalculating|searching for gps|gps signal lost)\b""")
        private val unsafe = rule("""[\u0000-\u0008\u000a-\u001f\u007f]""")
        private val second = rule("""(?:[;,·•] *| and | or | then )(?:turn|take|make|continue|keep|merge|exit|head|slight|use the|at the|arriv(?:ing|ed))\b""")
        private const val position = "(?:1 *st|2 *nd|3 *rd|[4-9] *th|10 *th|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth)"
        private const val side = "from (?:the )?(?:left|right)"
        private val lanes = rule(
            "^use the (?:(?:left|right|middle|center)(?: (?:[234]|two|three|four))? lanes?|" +
                "$position (?:$side lane|lane $side)) to "
        )
        private val departure = rule("""exit (?:the )?parking lot(?: (towards?|onto) ([\p{L}\d].*))?""")
        private val circle = rule("""(?:at|enter) the (?:roundabout|traffic circle)(?:,? (.+))?""")
        private val ordinal = rule("""take the (1st|2nd|3rd|[4-9]th|1[0-9]th|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth) exit(?: (?:onto|and stay on|towards?) (.+))?""")
        private val circleDirection = rule("""(continue straight|turn (?:left|right))(?: (?:to stay on|onto|on|towards?) (.+))?""")
        private val uTurn = rule("""(?:make a |take a )?u[-‑– ]?turn(?: ((?:at|onto|on|towards?|to stay on) .+))?""")
        private val numberedExit = rule("""take (exit [0-9]{1,4}[a-z]?(?: (?:for|towards?|onto|to) .+)?)""")
        private val namedExit = rule("""take the (.+? exit(?: (?:towards?|onto|to|for) .+)?)""")
        private val ramp = rule("""take (?:the )?((?:.+? )?ramp(?: (?:to|onto|towards?|for) .+)?)""")
        private val turn = rule("""(?:turn (?:(slight(?:ly)?|sharp(?:ly)?) )?|(slight|sharp) )(left|right)(?: (?:onto|on|towards?|to stay on|to merge onto|at) (.+))?""")
        private val keep = rule("""keep (left|right)(?: at the fork)?(?: (?:to stay on|onto|on|towards?|to take|to continue on) (.+))?""")
        private val merge = rule("""merge (?:onto|on|towards?) (.+)""")
        private val straight = rule("""continue (?:straight(?: (?:to stay on|on|onto|towards?) (.+))?|(?:on|onto|towards?) (.+))""")
        private val head = rule("""head (?:(?:north(?:east|west)?|south(?:east|west)?|east|west)(?:bound)?(?: on (.+))?|towards? (.+)|on(?:to)? (.+))""")
        private val german = rule("""^(?:rechts|links|geradeaus|auf|richtung|im kreisverkehr|wenden)\b""")
        private val looksLikeCommand = rule("""^(?:exit (?:the )?parking lot|turn|take|slight|sharp|merge|continue|head|make|keep|use the|at the|enter the|u[- ]?turn)\b""")

        private class Field(val distance: String, val command: String)

        private fun field(value: String): Field {
            val line = NavParser.normalize(value.replace('\t', ' ')).trimEnd('.')
            val hit = prefix.find(line) ?: return Field("", line)
            return Field(hit.groupValues[1] + " " + hit.groupValues[2].lowercase(), line.substring(hit.value.length))
        }

        // Only a single unambiguous primary instruction can anchor a visual continuation.
        fun identity(f: GuidanceFields): String? =
            listOfNotNull(f.title, f.body).map { field(it).command.lowercase() }
                .filter { it.isNotEmpty() }.distinct().singleOrNull()

        fun read(f: GuidanceFields): CurrentInstruction {
            val all = listOfNotNull(f.title, f.body, f.bigText, f.bigTitle).distinct()
            if (f.malformed || all.any { it.length > 512 || RouteLanguage.sensitive(it) })
                return CurrentInstruction("malformed")
            if (f.status != null || all.any { veto.containsMatchIn(field(it).command) })
                return CurrentInstruction("status")
            if (all.any { unsafe.containsMatchIn(it) } || f.conflict)
                return CurrentInstruction("conflict")

            // A text body can be the instruction, but never borrow a hidden command
            // from an expanded field when an ordinary primary value is present.
            val primary = listOfNotNull(f.title, f.body).filter { it.isNotBlank() }.map(::field)
            val distances = primary.map { it.distance }.filter { it.isNotEmpty() }
            if (distances.size > 1) return CurrentInstruction("conflict")
            val commands = primary.map { it.command }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
            val command = commands.singleOrNull() ?: return CurrentInstruction(
                if (commands.size > 1) "conflict" else "unsupported")
            val action = command.replaceFirst(lanes, "")
            val inner = circle.matchEntire(action)?.groupValues?.get(1) ?: action
            if (second.containsMatchIn(inner)) return CurrentInstruction("conflict")
            val distance = distances.singleOrNull().orEmpty()
            for (extra in listOfNotNull(f.bigTitle, f.bigText)) {
                val alt = field(extra)
                if (alt.distance.isNotEmpty() && alt.distance != distance ||
                    alt.command.isNotEmpty() && !alt.command.equals(command, true) &&
                    (looksLikeCommand.containsMatchIn(alt.command) || german.containsMatchIn(alt.command)))
                    return CurrentInstruction("conflict")
            }
            return parse(command, action, distance) ?: CurrentInstruction(if (f.possibleStreet) "street" else "unsupported")
        }

        private fun parse(command: String, action: String, distance: String): CurrentInstruction? {
            fun result(kind: String, label: String, reason: String = "command"): CurrentInstruction {
                return CurrentInstruction(reason, NavData(kind, distance, label))
            }
            fun neutral(label: String, reason: String) = result("unknown", label, reason)
            fun tagged(prefix: String, road: String) = if (road.isEmpty()) prefix else "$prefix / $road"

            departure.matchEntire(command)?.let {
                val (_, link, target) = it.groupValues
                if (looksLikeCommand.containsMatchIn(target) || veto.containsMatchIn(target)) return null
                val suffix = if (target.isEmpty()) "" else " $link $target"
                return neutral("Exit parking lot$suffix", "departure")
            }
            // Lane position is not a turn direction. Match the actual action after it.
            circle.matchEntire(action)?.let { hit ->
                val inner = hit.groupValues[1]
                if (inner.isEmpty()) return result("roundabout", "", "circle")
                ordinal.matchEntire(inner)?.let {
                    return result("roundabout", tagged(it.groupValues[1] + " exit", it.groupValues[2]), "circle")
                }
                circleDirection.matchEntire(inner)?.let {
                    val direction = it.groupValues[1].substringAfter(' ').replaceFirstChar(Char::uppercase)
                    return result("roundabout", tagged(direction, it.groupValues[2]), "circle")
                }
                return null
            }
            uTurn.matchEntire(action)?.let {
                val label = ("U-turn " + it.groupValues[1]).trimEnd()
                return neutral(label, "uturn")
            }
            (numberedExit.matchEntire(action) ?: namedExit.matchEntire(action))?.let {
                return neutral(it.groupValues[1], "exit")
            }
            ramp.matchEntire(action)?.let { return neutral(it.groupValues[1], "ramp") }
            turn.matchEntire(action)?.let {
                val degree = (it.groupValues[1] + it.groupValues[2]).lowercase().removeSuffix("ly").ifEmpty { "turn" }
                return result("$degree-" + it.groupValues[3].lowercase(), it.groupValues[4])
            }
            keep.matchEntire(action)?.let {
                return result("slight-" + it.groupValues[1].lowercase(), it.groupValues[2])
            }
            merge.matchEntire(action)?.let { return result("merge", it.groupValues[1]) }
            straight.matchEntire(action)?.let { return result("straight", it.groupValues[1] + it.groupValues[2]) }
            head.matchEntire(action)?.let {
                val road = it.groupValues.drop(1).joinToString("")
                return if (road.isEmpty()) neutral(action, "heading") else result("straight", road, "heading")
            }
            if (german.containsMatchIn(command) && NavParser.instruction.containsMatchIn(command)) {
                val nav = NavParser.parse(command, null, null)
                if (nav.maneuver == "uturn") return neutral(command, "uturn")
                if (nav.maneuver != "unknown") return result(nav.maneuver, nav.street)
            }
            return null
        }
    }
}
