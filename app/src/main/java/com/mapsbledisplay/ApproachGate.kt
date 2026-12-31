package com.mapsbledisplay

import com.mapsbledisplay.NavigationSession.Post

/** One ephemeral anchor on the listener thread. A hint is permission to soften
 * the disappearance of the perimeter only. It never supplies a missing field. */
internal class ApproachGate {
    enum class Decision { Reset, Ignore, Snapshot, Ineligible, Numeric, NoAnchor, Changed, Expired, Hint }

    private class Anchor(val key: String, val command: String, val nav: NavData, val image: ByteArray,
                         val numericAt: Long, var missingAt: Long? = null)
    private var anchor: Anchor? = null

    fun reset() { anchor = null }

    fun select(key: String, owned: Boolean, refresh: Boolean, fields: GuidanceFields,
               post: Post?, image: ByteArray?, now: Long): Decision {
        val last = anchor
        if (post == Post.Ignore && !owned && !refresh) return Decision.Ignore
        reset()
        // Active notifications can be old. Only a live numeric post can arm.
        if (refresh) return Decision.Snapshot
        val nav = (post as? Post.Guidance)?.nav ?: return Decision.Reset
        if ((nav.maneuver != "turn-left" && nav.maneuver != "turn-right") ||
            nav.street.toDisplayAscii().isBlank() || image == null) return Decision.Ineligible
        val command = CurrentInstruction.identity(fields) ?: return Decision.Ineligible
        if (nav.distance.isNotEmpty()) {
            if (!near(nav.distance)) return Decision.Ineligible
            anchor = Anchor(key, command, nav, image, now)
            return Decision.Numeric
        }
        if (last == null || !owned) return Decision.NoAnchor
        if (last.key != key || last.command != command || last.nav.street != nav.street ||
            last.nav.maneuver != nav.maneuver || !last.image.contentEquals(image) ||
            nav.toPayload(184).length >= 184) return Decision.Changed
        if (last.missingAt == null) {
            if (now - last.numericAt !in 0L..5000L) return Decision.Expired
            last.missingAt = now
        }
        if (now - checkNotNull(last.missingAt) !in 0L until 5000L) return Decision.Expired
        anchor = last
        return Decision.Hint
    }

    companion object {
        private fun near(distance: String): Boolean {
            val value = distance.substringBefore(' ').replace(',', '.').toDoubleOrNull() ?: return false
            val feet = when (distance.substringAfter(' ')) {
                "ft" -> value
                "m" -> value / 0.3048
                "mi" -> value * 5280
                "km" -> value * 1000 / 0.3048
                else -> return false
            }
            return feet > 0 && feet <= 200
        }

        // K4 G only. Legacy receivers treat this non-number as absent. Never
        // budget away any label text or touch the app's display/capture value.
        fun wire(text: String, hint: Boolean): String =
            if (hint && text.length < 184 && (text.startsWith("turn-left||") || text.startsWith("turn-right||")))
                text.replaceFirst("||", "|~|") else text
    }
}
