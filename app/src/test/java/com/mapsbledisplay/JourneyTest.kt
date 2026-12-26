package com.mapsbledisplay

import com.mapsbledisplay.NavigationSession.Post
import org.junit.Assert.*
import org.junit.Test

class JourneyTest {
    @Test fun durationAndReboot() {
        assertFalse(Journey.active(-1, 10, 1, 1))
        assertTrue(Journey.active(10, 7200009, 1, 1))
        assertFalse(Journey.active(10, 7200010, 1, 1))
        assertFalse(Journey.active(10, 20, 1, 2))
        assertFalse(Journey.active(10, 9, 1, 1))
        assertFalse(Journey.active(10, 11, -1, -1))
    }

    @Test fun ordinalCanDisappear() {
        val title = "At the roundabout take the 3rd exit onto Cedar Lane"
        val result = Journey.classify(title, null, Post.Guidance(NavParser.parse(title, null, null)))
        assertEquals(setOf(Signal.Accepted, Signal.Roundabout, Signal.OrdinalInSource), result)
        assertFalse(Journey.classify("Exit 2", null, Post.Ignore).contains(Signal.OrdinalInSource))
    }

    @Test fun highwayCountsMatchFinalPayload() {
        val text = "Keep right to take Exit 42B toward Example"
        val post = NavigationSession().posted("test", true, "navigation", "700 ft", text)
        assertEquals(setOf(Signal.ExitInSource, Signal.ExitInPayload, Signal.Accepted, Signal.WithDistance),
            Journey.classify("700 ft", text, post))
        assertEquals(setOf(Signal.Ignored, Signal.ExitInSource), Journey.classify(null, text, Post.Ignore))
    }

    @Test fun clearReasons() {
        assertEquals(setOf(Signal.StatusClear, Signal.GpsUnavailable), Journey.classify("GPS signal lost", null, Post.Clear))
        assertEquals(setOf(Signal.StatusClear, Signal.Recalculating), Journey.classify("Rerouting", null, Post.Clear))
        assertEquals(setOf(Signal.OtherClear), Journey.classify("Example", null, Post.Clear))
    }
}
