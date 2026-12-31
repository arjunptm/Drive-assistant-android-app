package com.mapsbledisplay

import com.mapsbledisplay.NavigationSession.Post
import com.mapsbledisplay.ApproachGate.Decision
import org.junit.Assert.*
import org.junit.Test

class Preview05Test {
    private val session = NavigationSession()
    private val gate = ApproachGate()
    private val turn = "Turn left onto Example Road"
    private val lane = "Use the 2nd from the left lane to "
    private fun post(title: String, body: String? = null, expanded: String? = null) =
        GuidanceFields(title, body, expanded).post04(session, "a", true, "navigation")

    private fun payload(title: String, body: String? = null) =
        (post(title, body) as Post.Guidance).nav.toPayload()

    @Test fun laneSideDoesNotSelectTheArrow() {
        assertEquals("turn-left|4.1 mi|Example Road", payload("4.1 mi · $lane$turn"))
        assertEquals("turn-right||", payload("Use the second lane from the left to turn right."))
        assertEquals("turn-left||", payload("Use the second lane from the right to turn left"))
        assertEquals("turn-right|200 ft|West", payload("200 ft",
            "Use the 3 rd  from\u202fthe left lane to turn right toward West"))
        assertEquals("turn-left||Example Road", payload("Use the right two lanes to $turn"))
        assertEquals("turn-left||Example Road", payload("Use the center lane to $turn"))
    }

    @Test fun laneActionPreservesExitOrMerge() {
        assertEquals("merge||Route 6", payload(lane + "merge onto Route 6"))
        assertEquals("unknown||exit 7B toward North", payload(lane + "take exit 7B toward North"))
        assertEquals("roundabout||2nd exit / West", payload(lane + "at the traffic circle, take the 2nd exit onto West"))
    }

    @Test fun incompleteCompetingAndUnrelatedTextFailClosed() {
        for (bad in listOf(lane, lane + "left", lane + "arrived", lane + "turn right or turn left",
            lane + turn + " then turn right", "Use the 2st lane from the left to turn right",
            "Use the 3rd from the left lane", "The second lane from the left is closed",
            "Park near Exit 7", "Exit the parking lot toward", "Exit parking lot toward turn left",
            "Arrived at parking lot", "Exit the parking lot and turn right", "Parking lot", "Exit navigation")) {
            assertFalse(bad, post(bad) is Post.Guidance)
        }
        assertFalse(post(lane + turn, "Turn right") is Post.Guidance)
        assertFalse(post(lane + turn, expanded = "Exit the parking lot") is Post.Guidance)
        assertFalse(post("Exit the parking lot", expanded = "Rerouting") is Post.Guidance)
    }

    @Test fun departureIsNeutralAndDistinctFromExit() {
        // Former Preview 04 rejection now replaces the old turn with current neutral text.
        payload("Turn right onto Test Ave")
        assertEquals("unknown||Exit parking lot toward North St", payload("Exit the parking lot toward North St"))
        assertEquals("unknown||Exit parking lot", payload("Exit the parking lot"))
        assertEquals("unknown|50 m|Exit parking lot toward Example Road",
            payload("50 m • Exit the parking lot toward Example Road"))
        assertEquals("unknown||Exit parking lot onto Park Ave", payload("Exit parking lot onto Park Ave."))
        assertEquals("unknown||exit 7", payload("Take exit 7"))
        assertEquals("turn-right||Parking Lot Rd", payload("Turn right onto Parking Lot Rd"))
    }

    private fun choose(title: String, time: Long, image: ByteArray? = byteArrayOf(3),
                       key: String = "a", refresh: Boolean = false): Decision {
        val fields = GuidanceFields(title, null)
        val tracked = session.owns(key)
        val result = fields.post04(session, key, true, "navigation")
        return gate.select(key, tracked, refresh, fields, result, image, time)
    }

    @Test fun elapsedTimeIsBoundedEvenWithRepeatedMissingPosts() {
        assertEquals(Decision.Numeric, choose("200 ft $turn", 0))
        assertEquals(Decision.Hint, choose(turn, 5000))
        assertEquals(Decision.Hint, choose(turn, 9999))
        assertEquals(Decision.Expired, choose(turn, 10000))
        assertEquals(Decision.NoAnchor, choose(turn, 10001))
        assertEquals(Decision.Numeric, choose("60 m $turn", 10100))
        assertEquals(Decision.Expired, choose(turn, 15101))
    }

    @Test fun rejectReplacementIncludingSameLabelWithNewSourceOrArt() {
        for (other in listOf(turn + " East", "Turn right onto Example Road", lane + turn)) {
            choose("150 ft $turn", 0)
            assertEquals(Decision.Changed, choose(other, 10))
            assertEquals(Decision.NoAnchor, choose(turn, 20))
        }
        choose("150 ft $turn", 0)
        assertEquals(Decision.Changed, choose(turn, 10, byteArrayOf(4)))
        choose("150 ft $turn", 0)
        assertEquals(Decision.Ineligible, choose(turn, 10, null))
        choose("150 ft $turn", 0)
        assertEquals(Decision.NoAnchor, choose(turn, 10, key = "b"))
    }

    @Test fun noEstimatedProgressForRetreatOrCircle() {
        for (distance in listOf("0 ft", "250 ft", "300 ft", "0.1 mi", "61 m")) {
            assertEquals(Decision.Ineligible, choose("$distance $turn", 0))
            assertEquals(Decision.NoAnchor, choose(turn, 10))
        }
        choose("150 ft $turn", 0)
        choose(turn, 1)
        assertEquals(Decision.Ineligible, choose("450 ft $turn", 2))
        assertEquals("turn-left|450 ft|Example Road", payload("450 ft $turn"))
        for (n in 1..2) assertEquals(Decision.Ineligible,
            choose("200 ft At the traffic circle, take the " + (if (n == 1) "1st" else "2nd") + " exit", 3))
    }

    @Test fun invalidationsAndRefreshCannotSeedOrRestore() {
        choose("150 ft $lane$turn", 0)
        assertEquals(Decision.Reset, choose("Rerouting", 1))
        assertEquals(Decision.NoAnchor, choose(lane + turn, 2))
        assertTrue(session.removed("a"))
        gate.reset()
        assertTrue(session.finishRemoval())
        assertEquals(Decision.NoAnchor, choose(lane + turn, 3))
        assertEquals(Decision.Snapshot, choose("150 ft $turn", 4, refresh = true))
        assertEquals(Decision.NoAnchor, choose(turn, 5))
        choose("150 ft $turn", 6)
        assertEquals(Decision.Reset, choose("You have arrived", 7))
        assertEquals(Decision.NoAnchor, choose(turn, 8))
    }

    @Test fun wireHintCannotAlterAnyOtherField() {
        val text = payload(turn)
        assertEquals("turn-left|~|Example Road", ApproachGate.wire(text, true))
        assertEquals(text, ApproachGate.wire(text, false))
        for (s in listOf("end||", "unknown||Exit parking lot", "turn-right|200 ft|Road", text.padEnd(184)))
            assertEquals(s, ApproachGate.wire(s, true))
    }
}
