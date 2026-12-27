package com.mapsbledisplay

import com.mapsbledisplay.NavigationSession.Post
import org.junit.Assert.*
import org.junit.Test

class Preview03Test {
    private val session = NavigationSession()
    private fun GuidanceFields.send(id: String = "test", category: String = "navigation", ongoing: Boolean = true) =
        post(session, id, ongoing, category)
    private fun turn() = GuidanceFields("300 ft", "Turn left onto Test Rd").send() as Post.Guidance

    @Test fun straightAdaptsOnlyExplicitCommands() {
        val fields = GuidanceFields("300 ft", "Continue straight on Test Pkwy")
        assertFalse(fields.baseline(true, "navigation"))
        assertEquals("straight|300 ft|Test Pkwy", (fields.send() as Post.Guidance).nav.toPayload())
        assertEquals("straight|2 mi|Test Rd",
            (GuidanceFields("2 mi · Continue straight onto Test Rd", null).send() as Post.Guidance).nav.toPayload())
        assertSame(Post.Clear, GuidanceFields("300 ft", "Straight Rd").send())
        assertSame(Post.Ignore, GuidanceFields("300 ft", "Continue straight on Test Rd then turn right").send())
        assertSame(Post.Ignore, GuidanceFields("Continue straight on Example Rd", null).send(category = "service"))
    }

    @Test fun numberedUnsidedExitNeedsPriorOwnershipNavigationAndDistance() {
        val exit = GuidanceFields("500 ft", "Take Exit 42B toward Hawthorn")
        assertFalse(exit.baseline(true, "navigation"))
        assertSame(Post.Ignore, exit.send())
        turn()
        session.removed("test")
        assertSame(Post.Ignore, exit.send(id = "other"))
        val payload = (exit.send() as Post.Guidance).nav.toPayload()
        assertEquals("unknown|500 ft|Exit 42B toward Hawthorn", payload)
        assertFalse(session.finishRemoval())
        assertSame(Post.Clear, exit.send(category = "service"))
        turn()
        assertSame(Post.Clear, exit.send(ongoing = false))
        turn()
        assertSame(Post.Clear, GuidanceFields(null, "Take Exit 42B toward Hawthorn").send())
        turn()
        assertSame(Post.Clear, GuidanceFields("300 ft", "Take Exit 4 toward X", "Different text").send())
        turn()
        assertSame(Post.Clear, GuidanceFields("1,000 ft", "Take Exit 4 toward X").send())
    }

    @Test fun repeatedRoadOnlyStillRequiresEvidence() {
        val road = GuidanceFields("200 ft", "Example Rd")
        assertTrue(road.possibleStreet)
        assertFalse(road.baseline(true, "navigation"))
        turn()
        assertSame(Post.Clear, road.send())
        assertSame(Post.Ignore, road.send())
        assertSame(Post.Ignore, GuidanceFields("300 ft", "Sample Lane").send())
        assertEquals("turn-left", turn().nav.maneuver)
    }

    @Test fun expandedShadowAndFallbackAreSeparate() {
        val alternate = GuidanceFields("300 ft", "Example Rd", "Turn left onto Example Rd")
        assertTrue(alternate.expandedOnly)
        assertTrue(alternate.expandedCandidate("navigation"))
        assertFalse(GuidanceFields("300 ft", "Recalculating", "Turn left onto Example Rd")
            .expandedCandidate("navigation"))
        assertSame(Post.Ignore, alternate.send())
        val fallback = GuidanceFields("300 ft", null, "Turn left onto Example Rd")
        assertFalse(fallback.expandedOnly)
        assertTrue(fallback.baseline(true, "navigation"))
        assertEquals("turn-left", (fallback.send() as Post.Guidance).nav.maneuver)
        val conflict = GuidanceFields("300 ft", "Turn right onto Test Rd", "Turn left onto Test Rd")
        assertTrue(conflict.baseline(true, "navigation"))
        assertTrue(conflict.conflict)
        assertSame(Post.Clear, conflict.send())
        assertSame(Post.Ignore, GuidanceFields("300 ft", "Turn right onto Example Rd", bigTitle = "Continue straight on Test St").send())
    }

    @Test fun noStaleArrowAfterInvalidation() {
        for (eta in listOf("5 min (4 mi)", "12 min remaining", "1 Std. 5 Min. (20 km)")) {
            assertTrue(GuidanceFields("300 ft", "Turn right onto Example Rd", eta).send() is Post.Guidance)
            assertSame(Post.Clear, GuidanceFields(eta, "Turn right onto Example Rd").send())
        }
        for (status in listOf("Recalculating", "GPS signal lost", "Navigation ended", "Navigation beendet",
            "GPS wird gesucht", "Route wird neu berechnet")) {
            turn()
            assertSame(Post.Clear, GuidanceFields("300 ft", "Continue straight on Test Rd", status).send())
        }
        turn()
        assertSame(Post.Clear, GuidanceFields("300 ft", "Turn left onto Test Rd", malformed = true).send())
        assertSame(Post.Ignore, GuidanceFields("400 ft", "Continue straight on Test Rd").send(category = "other"))
    }

    @Test fun existingKeepAndServiceCasesStillReachLivePath() {
        val keep = GuidanceFields("100 ft", "Keep right to take Exit 7B toward Example")
        assertEquals("slight-right|100 ft|Exit 7B toward Example",
            (keep.send(category = "service") as Post.Guidance).nav.toPayload())
        assertEquals("turn-right", (GuidanceFields("100 ft · Turn right onto Test Lane", null)
            .send() as Post.Guidance).nav.maneuver)
    }

    @Test fun transitionVocabularyOmitsContentsAndDirection() {
        val fields = GuidanceFields("500 ft", "Turn right onto Example Rd", sub = "Sensitive name",
            info = "2 min", lines = List(10) { "Personal text" })
        val line = Transitions.describe("navigation", true, false, true, fields.send(), fields,
            Format(large = true, bigView = true, progress = Progress.read(27, 200, false)))
        assertTrue(Transitions.allowed(line))
        for (secret in listOf("500", "200", "27", "right", "Example", "Sensitive", "Personal")) {
            assertFalse(line.contains(secret))
        }
        assertTrue(Transitions.allowed("large_bitmap_pending"))
        assertFalse(Transitions.allowed("large_bitmap_personal"))
        assertFalse(Transitions.allowed("arbitrary"))
        assertFalse(Transitions.allowed(line + "\n"))
        val offline = Transitions.describe("private", true, false, false, null, fields, Format())
        assertTrue(Transitions.allowed(offline))
        assertTrue(offline.contains("offline"))
        assertFalse(offline.contains("private"))
    }

    @Test fun progressValidationAndComparisonsAreUnitAgnostic() {
        assertEquals("invalid", Progress.read("4", 5, false).state)
        assertEquals("invalid", Progress.read(6, 5, false).state)
        assertEquals("indeterminate", Progress.read(0, 0, true).state)
        assertEquals("none", Progress.read(null, null, null).state)
        val compare = ProgressComparison()
        val fields = GuidanceFields("300 ft", "Example Rd")
        compare.compare("a", fields, Progress.read(1, 10, false))
        assertTrue(Signal.ProgressChangedAtSameDistance in compare.compare("a", fields, Progress.read(2, 10, false)))
        assertTrue(Signal.ProgressLowerOnLabelChange in compare.compare("a",
            GuidanceFields("200 ft", "Test Ln"), Progress.read(0, 10, false)))
        assertTrue(Signal.ProgressScaleChanged in compare.compare("a", fields, Progress.read(1, 20, false)))
        assertEquals(setOf(Signal.ProgressPresent), compare.compare("b", fields, Progress.read(1, 20, false)))
        compare.reset()
        assertEquals(setOf(Signal.ProgressPresent), compare.compare("b", fields, Progress.read(2, 20, false)))
    }
}
