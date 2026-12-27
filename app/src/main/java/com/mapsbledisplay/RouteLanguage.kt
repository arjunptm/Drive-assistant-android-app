package com.mapsbledisplay

/** Rewrite whole, explicit English commands only, leaving the Preview 02 parser intact. */
internal object RouteLanguage {
    private fun rule(s: String) = Regex(s, RegexOption.IGNORE_CASE)
    private val account = rule("""(?:\S+@\S+\.[a-z]{2,}|://|\b(?:access_token|auth_token|password|bearer)\b)""")
    fun sensitive(s: String) = account.containsMatchIn(s)

    fun eligible(ongoing: Boolean, category: String?, f: GuidanceFields, known: Boolean, exit: Boolean) =
        ongoing && (category == "navigation" || (category == "service" &&
            (exit || f.possibleStreet || f.hasCommand && f.distance != null ||
                f.baseline(true,"service") || known && f.status != null)))
    private const val road = """([\p{L}\d][\p{L}\d .'&/-]{0,110})"""
    private val stay = rule("continue straight to stay on $road")
    private val circle = rule("at the (?:traffic circle|roundabout),? " +
        "(?:continue straight (?:to stay on|onto)|turn (?:left|right) onto|" +
        "take the (1st|2nd|3rd|[4-9]th) exit (?:onto|and stay on)) $road")
    private val lane = rule("use the (?:left|right|middle) (?:(?:[23]|two|three) lanes|lane) to " +
        "turn (slightly )?(left|right) (?:onto|to stay on) $road")
    private val slight = rule("slight (left|right)")
    private val numbered = rule("""use the (?:left|right) lane to take (exit [0-9]{1,4}[a-z]?(?: (?:for|towards?) [\p{L}\d .'&/-]{1,100})?)""")
    private val named = rule("""take (the [\p{L}\d .'&/-]{1,70} exit)""")

    fun neutral(s: String) = (numbered.matchEntire(s) ?: named.matchEntire(s))?.groupValues?.get(1)

    fun rewrite(s: String): String? {
        stay.matchEntire(s)?.let { return "Continue on " + it.groupValues[1] }
        slight.matchEntire(s)?.let { return "Turn slight " + it.groupValues[1] }
        lane.matchEntire(s)?.destructured?.let { (degree,side,label) ->
            return "Turn " + (if (degree.isEmpty()) "" else "slight ") + side + " onto " + label
        }
        circle.matchEntire(s)?.destructured?.let { (ordinal,label) ->
            val prefix = if (ordinal.isEmpty()) "" else "$ordinal exit / "
            return "At the roundabout onto " + prefix + label
        }
        return null
    }
}
