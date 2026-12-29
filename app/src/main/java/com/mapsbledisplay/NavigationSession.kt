package com.mapsbledisplay

/** Only foreground Maps navigation/service notifications with recognized guidance can own a session. */
internal class NavigationSession {
    companion object {
        fun acceptsProvider(name: String?) = name == "com.google.android.apps.maps"
    }

    private var key: String? = null
    private var removedKey: String? = null

    sealed interface Post {
        data class Guidance(val nav: NavData) : Post
        object Clear : Post
        object Ignore : Post
    }

    // Only removal waits for a repost. A changed, tracked notification can
    // invalidate the turn immediately, even while the link is still healthy.
    fun posted(id: String, ongoing: Boolean, category: String?, title: String?, text: String?): Post {
        update(id, ongoing, category, title, text)?.let { return Post.Guidance(it) }
        if (!owns(id)) return Post.Ignore
        if (ongoing && NavParser.isStatusOnly(title, text)) removedKey = null else reset()
        return Post.Clear
    }

    fun update(id: String, ongoing: Boolean, category: String?, title: String?, text: String?): NavData? {
        if (!ongoing || (category != "navigation" && category != "service")) return null
        if (NavParser.isStatusOnly(title, text)) return null
        val fields = listOfNotNull(title, text).map { NavParser.normalize(it) }.distinct()
        val guidance = fields.singleOrNull { NavParser.instruction.containsMatchIn(it) } ?: return null
        val distance = fields.firstOrNull { NavParser.distanceOnly.matches(it) }
        if (distance != null && guidance.first().isDigit()) return null // competing distance prefixes
        val nav = if (distance != null) NavParser.parse(distance, guidance, null)
            else NavParser.parse(guidance, null, null)
        if (nav.maneuver == "unknown" || nav.distance.length + nav.maneuver.length + 2 > MAX_PAYLOAD ||
            (nav.distance.isEmpty() && nav.street.toDisplayAscii().isBlank())) return null
        if (category == "service" && nav.distance.isEmpty()) return null
        removedKey = null
        key = id
        return nav
    }
    fun tracking() = key != null
    fun owns(id: String) = key == id

    // A complete replacement, even if the new command has no street or countdown.
    // Ownership selects which invalidations matter. No prior fields are retained.
    fun current(id: String, ongoing: Boolean, category: String?, nav: NavData?, transient: Boolean): Post {
        val eligible = category == "navigation" ||
            (category == "service" && nav != null && nav.distance.isNotEmpty())
        if (ongoing && eligible && nav != null) {
            key = id
            removedKey = null
            return Post.Guidance(nav)
        }
        if (!owns(id)) return Post.Ignore
        if (ongoing && eligible && transient) removedKey = null else reset()
        return Post.Clear
    }
    // Only for an already owned post validated by GuidanceFields.
    fun neutralExit(distance: String, instruction: String): Post {
        check(key != null)
        removedKey = null
        return Post.Guidance(NavData("unknown", distance, instruction))
    }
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
