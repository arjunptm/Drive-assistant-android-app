package com.mapsbledisplay

import com.mapsbledisplay.NavigationSession.Post
import org.junit.Assert.*
import org.junit.Test

class NavigationPostTest {
    private val session = NavigationSession()
    private fun post(title: String, id: String = "trip", ongoing: Boolean = true) =
        session.posted(id, ongoing, "navigation", title, null)
    private fun turn(id: String = "trip") =
        post("200 m · Turn right onto Example Street", id) as Post.Guidance

    @Test fun trackedUpdateClearsUntilFreshGuidance() {
        for (summary in listOf("12 min (4.1 mi)", "Recalculating", "Searching for GPS")) {
            assertEquals("turn-right", turn().nav.maneuver)
            assertTrue(session.removed("trip"))
            assertSame(Post.Clear, post(summary))
            assertTrue(session.owns("trip"))
            assertFalse(session.finishRemoval())
            val next = post("Head north on Test Drive") as Post.Guidance
            assertEquals("straight||Test Drive", next.nav.toPayload())
        }
        assertSame(Post.Clear, post("Unclassified update"))
        assertFalse(session.owns("trip"))
        assertSame(Post.Ignore, post("Searching for GPS"))
        assertEquals("turn-right", turn().nav.maneuver)
        assertSame(Post.Clear, post("Trip ended", ongoing = false))
        assertFalse(session.owns("trip"))
    }

    @Test fun removalAndReplacementAreDistinctFromStatus() {
        turn()
        assertTrue(session.removed("trip"))
        assertSame(Post.Ignore, post("GPS signal lost", "other"))
        assertTrue(session.finishRemoval())
        assertFalse(session.finishRemoval())
        turn()
        assertTrue(session.removed("trip"))
        turn("replacement")
        assertFalse(session.finishRemoval())
        assertFalse(session.removed("trip"))
        assertTrue(session.owns("replacement"))
    }

    @Test fun refreshStartsEmptyAndOnlyActiveRecognizedNotificationsCanRepopulate() {
        turn()
        assertTrue(session.removed("trip"))
        session.reset()
        assertFalse(session.owns("trip"))
        assertFalse(session.finishRemoval())
        assertSame(Post.Ignore, post("Rerouting"))
        assertSame(Post.Ignore, post("Toward Example Street"))
        assertEquals("turn-right", turn("current").nav.maneuver)
        val next = post("100 ft · Keep left onto Test Road", "current") as Post.Guidance
        assertEquals("slight-left|100 ft|Test Road", next.nav.toPayload())
    }

    @Test fun exactProviderOnly() {
        assertTrue(NavigationSession.acceptsProvider("com.google.android.apps.maps"))
        assertFalse(NavigationSession.acceptsProvider("com.google.android.apps.maps.other"))
        assertFalse(NavigationSession.acceptsProvider("com.google.android.youtube"))
        assertFalse(NavigationSession.acceptsProvider(null))
    }
}
