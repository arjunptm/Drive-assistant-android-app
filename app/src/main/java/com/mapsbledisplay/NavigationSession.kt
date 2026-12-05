package com.mapsbledisplay

/** Only foreground Maps navigation/service notifications with recognized guidance can own a session. */
internal class NavigationSession {
    private var key: String? = null
    private var removedKey: String? = null
    private val instruction = Regex(
        """^(?:\d+(?:[.,]\d+)?\s*(?:km|mi|ft|m)\s*(?:[·,:-]\s*)?)?(?:turn (?:slight |sharp )?(?:left|right)|(?:links|rechts) abbiegen|(?:links|rechts) richtung|(?:continue|head) (?:on|toward|north|south|east|west)|(?:auf .+ nach (?:nord|süd|sued|ost|west))|richtung |geradeaus|im kreisverkehr|(?:at |enter )the roundabout|make a u-turn|wenden\b)""",
        RegexOption.IGNORE_CASE
    )
    private val distanceOnly = Regex("""\d+(?:[.,]\d+)?\s*(?:km|mi|ft|m)""", RegexOption.IGNORE_CASE)
    fun update(id: String, ongoing: Boolean, category: String?, title: String?, text: String?): NavData? {
        if (!ongoing || (category != "navigation" && category != "service")) return null
        if (NavParser.isStatusOnly(title, text)) return null
        val fields = listOfNotNull(title, text).map { it.trim() }.distinct()
        val guidance = fields.singleOrNull { instruction.containsMatchIn(it) } ?: return null
        val distance = fields.firstOrNull { distanceOnly.matches(it) }
        val nav = if (distance != null) NavParser.parse(distance, guidance, null)
            else NavParser.parse(guidance, null, null)
        if (nav.maneuver == "unknown" || (nav.distance.isEmpty() && nav.street.isEmpty())) return null
        if (category == "service" && nav.distance.isEmpty()) return null
        removedKey = null
        key = id
        return nav
    }
    fun owns(id: String) = key == id
    fun statusUpdate(id: String) { if (owns(id)) removedKey = null }
    fun removed(id: String): Boolean {
        if (!owns(id)) return false
        removedKey = id
        return true
    }
    fun finishRemoval(): Boolean {
        if (removedKey == null || key != removedKey) return false
        reset()
        return true
    }
    fun reset() { key = null; removedKey = null }
}
