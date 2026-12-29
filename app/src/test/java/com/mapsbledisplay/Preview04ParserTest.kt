package com.mapsbledisplay

import com.mapsbledisplay.NavigationSession.Post
import org.junit.Assert.*
import org.junit.Test

class Preview04ParserTest {
    private val session = NavigationSession()

    private fun post(title: String, body: String? = null, key: String = "A") =
        GuidanceFields(title, body).post04(session, key, true, "navigation")

    private fun payload(title: String, body: String? = null) =
        (post(title, body) as Post.Guidance).nav.toPayload()

    @Test fun circleGeometryAndOrdinalAreIndependent() {
        for (number in listOf("1st", "2nd", "3rd", "4th", "11th", "second")) {
            val command = "At the traffic circle, take the $number exit onto Test Ave"
            assertEquals("roundabout|0.1 mi|$number exit / Test Ave", payload("0.1\u00a0mi · $command"))
            assertEquals("roundabout|100 m|$number exit / Test Ave", payload("100 m", command))
            assertEquals("roundabout||$number exit / Test Ave", payload(command))
        }
        assertEquals("roundabout|50 ft|Left / North Rd",
            payload("50ft—At the roundabout, turn left onto North Rd"))
        assertEquals("roundabout||Straight / First St",
            payload("At the traffic circle, continue straight to stay on First St"))
        assertEquals("roundabout||3rd exit / Middle St",
            payload("At the traffic circle, take the 3rd exit and stay on Middle St"))
        assertEquals("roundabout||2nd exit", payload("At the roundabout, take the 2nd exit"))
    }

    @Test fun missingFieldsAreNeverInherited() {
        assertEquals("turn-left|350 ft|Sample Rd", payload("350\u202fft • Turn left onto Sample Rd"))
        assertEquals("turn-left||", payload("Turn left"))
        assertEquals("slight-right||", payload("Slight right."))
        assertEquals("unknown||U-turn at Example Lane", payload("Make a U-turn at Example Lane"))
        assertEquals("unknown|1,2 km|U-turn", payload("1,2\tkm: Make a U-turn"))
        assertEquals("unknown||U-turn", payload("Make a U-turn"))
        assertEquals("unknown||Head south", payload("Head south"))
        assertEquals("straight||North Lane", payload("Head north on North Lane"))
        assertEquals("straight||Merge Lane", payload("Continue onto Merge Lane"))
    }

    @Test fun noOwnershipOrLaneSideNeededForAnExplicitExit() {
        val step = "Use the right 2 lanes to take Exit 73A for North Ave toward I-97/SR-1 N"
        assertEquals("unknown|3.2 mi|Exit 73A for North Ave toward I-97/SR-1 N", payload("3.2 mi · $step"))
        assertEquals("unknown||Exit 73A for North Ave toward I-97/SR-1 N", payload(step))
        assertSame(Post.Clear, post("Rerouting…"))
        assertEquals("unknown||Pine Rd exit", payload("Take the Pine Rd exit"))
        assertEquals("unknown|1 mi|South ramp to I-97", payload("1 mi", "Use the left 2 lanes to take the South ramp to I-97"))
        assertEquals("merge|300 m|I-97", payload("300m · Merge onto I-97"))
        assertEquals("slight-right|1 mi|North Rd", payload("1 mi · Slight right onto North Rd"))
        assertEquals("slight-left||North Rd", payload("Use the right 2 lanes to turn slightly left to stay on North Rd"))
        assertEquals("turn-right||North Rd", payload("Use the middle lane to turn right onto North Rd"))
        assertEquals("slight-right||Exit 73A toward West", payload("Keep right at the fork to take Exit 73A toward West"))
    }

    @Test fun conflictsStatusUnrelatedContentAndWaypointVeto() {
        for (f in listOf(
            GuidanceFields("100 ft", "300 m · Turn left"),
            GuidanceFields("1,000 ft", "Turn right"),
            GuidanceFields("200 ft", "Turn left", "Rerouting"),
            GuidanceFields("200 ft", "Turn left", "Arrived at destination"),
            GuidanceFields("200 ft", "Turn left", "Take the Pond Rd exit"),
            GuidanceFields("Turn left", "Slight right"),
            GuidanceFields("Turn left onto First St, turn right onto Elm Rd", null),
            GuidanceFields("1 mi · Turn left onto Test St then turn right", null),
            GuidanceFields("Exit the parking lot toward North St", null),
            GuidanceFields("100 ft · West Ave & First St", null),
            GuidanceFields("200 ft", "Slight Left Lane"),
            GuidanceFields("200 ft", "Turn Left Road"),
            GuidanceFields("400 ft", "Example Rd", "Turn left onto Example Rd"),
            GuidanceFields("Turn left", null, malformed = true)
        )) {
            payload("Turn right onto Test Ave")
            assertSame(Post.Clear, f.post04(session, "A", true, "navigation"))
        }
    }

    @Test fun removalAndStatusCannotBringBackStaleGuidance() {
        payload("Turn right")
        assertTrue(session.removed("A"))
        assertSame(Post.Ignore, post("Rerouting", key = "B"))
        assertTrue(post("Take Exit 71", key = "B") is Post.Guidance)
        assertFalse(session.finishRemoval())
        assertSame(Post.Clear, post("Rerouting", key = "B"))
        assertTrue(session.owns("B"))
        assertSame(Post.Clear, post("Arriving", key = "B"))
        assertFalse(session.owns("B"))
        assertSame(Post.Ignore, post("Navigation ended", key = "B"))
        assertTrue(post("Turn left", key = "A") is Post.Guidance)
        assertSame(Post.Clear, GuidanceFields("Turn left", null).post04(session, "A", false, "navigation"))
        assertFalse(session.owns("A"))
    }

    @Test fun priorFormatsAndEligibility() {
        assertEquals("turn-left|200 m|Beispielweg", payload("200 m · Links abbiegen auf Beispielweg"))
        assertEquals("slight-right|1,2 km|A2", payload("1,2 km", "Rechts halten Richtung A2"))
        assertEquals("turn-left|200 m|Emergency Lane", payload("200 m", "Turn left onto Emergency Lane"))
        val split = GuidanceFields("700 ft", null, "Keep left onto Highway 1")
        assertEquals("slight-left|700 ft|Highway 1",
            (split.post04(session, "A", true, "service") as Post.Guidance).nav.toPayload())
        assertSame(Post.Clear, GuidanceFields("Keep left", null).post04(session, "A", true, "service"))
        assertSame(Post.Ignore, split.post04(session, "B", true, "message"))
    }
}
