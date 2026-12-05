package com.mapsbledisplay

import org.junit.Assert.*
import org.junit.Test

class NavigationSessionTest {
    private val session = NavigationSession()
    private fun turn(id: String = "trip") =
        session.update(id, true, "navigation", "200 m", "Turn right onto Example Lane")

    @Test fun englishAndGermanDirections() {
        assertEquals("turn-right|200 m|Example Lane", turn()?.toPayload())
        assertEquals("turn-left", session.update("trip", true, "service",
            "230 m · Links abbiegen auf Beispielweg", null)?.maneuver)
    }
    @Test fun unrelatedContentDoesNotOwnOrEndTrip() {
        turn()
        assertNull(session.update("review", true, "service", "Maps update", "A fictional review is ready"))
        assertFalse(session.removed("review"))
        assertFalse(session.finishRemoval())
        assertTrue(session.owns("trip"))
    }
    @Test fun ambiguousOrWrongMetadataIsIgnored() {
        assertNull(session.update("x", false, "navigation", "200 m", "Turn right onto Example Lane"))
        assertNull(session.update("x", true, "promo", "200 m", "Turn right onto Example Lane"))
        assertNull(session.update("x", true, null, "200 m", "Turn right onto Example Lane"))
        assertNull(session.update("x", true, "service", "Review", "The right restaurant"))
        assertFalse(session.owns("x"))
    }
    @Test fun reroutingCannotStartSession() {
        assertNull(session.update("x", true, "navigation", "Rerouting", null))
        assertFalse(session.owns("x"))
        turn()
        assertNull(session.update("trip", true, "navigation", "Rerouting", null))
        assertTrue(session.owns("trip"))
    }
    @Test fun replacedOrEndedTripDropsOldIdentity() {
        turn(); turn("replacement")
        assertFalse(session.owns("trip"))
        assertTrue(session.owns("replacement"))
        assertTrue(session.removed("replacement"))
        assertTrue(session.finishRemoval())
        assertFalse(session.owns("replacement"))
    }
    @Test fun sameTripRepostCancelsPendingEnd() {
        turn()
        assertTrue(session.removed("trip"))
        turn()
        assertFalse(session.finishRemoval())
        assertTrue(session.owns("trip"))
    }
    @Test fun genericServiceTextNeedsDistanceAndMayNotSupplyStreet() {
        assertNull(session.update("x", true, "service", "Turn right onto Example Lane", null))
        val note = session.update("trip", true, "navigation",
            "200 m · Turn right onto Example Lane", "Your review is ready")
        assertEquals("turn-right|200 m|Example Lane", note?.toPayload())
    }

    @Test fun inconsistentDirectionsAndProtocolDelimiters() {
        assertNull(session.update("x", true, "navigation",
            "200 m · Turn right onto Example Lane", "Turn left onto Example Road"))
        assertEquals("turn-right|200 m|Example / Lane", session.update(
            "x", true, "navigation", "200 m", "Turn right onto Example | Lane")?.toPayload())
    }
}
