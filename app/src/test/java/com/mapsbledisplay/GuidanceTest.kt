package com.mapsbledisplay

import org.junit.Assert.*
import org.junit.Test

class GuidanceTest {
    private val session = NavigationSession()
    private fun guidance(title: String, text: String? = null, category: String = "navigation") =
        session.update("trip", true, category, title, text)?.toPayload()

    @Test fun keepAndMergeReachTheParser() {
        assertEquals("slight-right|1,2 km|A2", guidance("1,2 km", "Rechts halten Richtung A2"))
        assertEquals("slight-left|500 ft|I-98 West", guidance("500 ft", "Keep left onto I-98 West"))
        assertEquals("merge|0.5 mi|I-98 East", guidance("0.5 mi · Merge onto I-98 East"))
        assertEquals("merge||I-98 East", guidance("Merge onto I-98 East"))
        assertNull(guidance("Merge onto I-98 East", category = "service"))
    }

    @Test fun narrowSpacesWorkInSplitAndCombinedForms() {
        assertEquals("turn-left|800 ft|Test Road", guidance("800\u202fft", "Turn left onto Test Road"))
        assertEquals("straight|2 km|Test Lane", guidance("2\u00a0km · Head north on Test Lane"))
    }

    @Test fun existingHeadingFormsAndStreetMarkers() {
        assertEquals("straight|1 mi|Test Street", guidance("1 mi", "Continue onto Test Street"))
        assertEquals("straight||Example Lane", guidance("Head westbound on Example Lane"))
        assertEquals("straight||Testweg", guidance("Auf Testweg nach Nordosten"))
        assertEquals("straight|20 m|Testweg", guidance("20 m · Richtung Testweg"))
        assertEquals("turn-left|10 m|Testweg", guidance("10 m · Links Richtung Testweg abbiegen"))
        assertEquals("straight||I-98 toward Route 24", guidance("Continue on I-98 toward Route 24"))
        assertEquals("turn-left||Exit 12 onto I-98", guidance("Turn left toward Exit 12 onto I-98"))
    }

    @Test fun keepExitNumberAndHighwaySuffix() {
        val route = "Exit 42B toward Fictional Observatory and North Example District / I-98 West"
        assertEquals("slight-right|700 ft|$route", guidance("700 ft", "Keep right to take $route"))
        assertEquals("slight-right|700 ft|$route", guidance("700 ft · Keep right to take $route"))
    }

    @Test fun longStreetReachedWithinFrameBudget() {
        val road = "Fictional Observatory and North Example District Memorial Parkway Extension SW"
        assertEquals("turn-left|400 m|$road", guidance("400 m", "Turn left onto $road"))
        assertArrayEquals("Nturn-left|400 m|$road".toByteArray(),
            navigationFrame(guidance("400 m · Turn left onto $road")!!))
    }

    @Test fun boundAfterTransliterationWithVisibleOmission() {
        val road = "Exit 42B toward " + "Über | ".repeat(40) + "I-98 West"
        val payload = guidance("200 m", "Keep right to take $road")!!
        assertTrue(payload.startsWith("slight-right|200 m|Exit 42B toward Ueber / "))
        assertTrue(payload.contains("..."))
        assertTrue(payload.endsWith("I-98 West"))
        assertEquals(2, payload.count { it == '|' })
        val bytes = navigationFrame(payload)
        assertEquals(193, bytes.size)
        assertTrue(canWriteFrame(bytes.size, 196, true))
        assertEquals("N$payload", bytes.toString(Charsets.US_ASCII))
    }

    @Test fun streetWordsCannotOverrideTheManeuver() {
        assertEquals("turn-left|200 m|Emergency Lane", guidance("200 m", "Turn left onto Emergency Lane"))
        assertEquals("straight||Destination Drive", guidance("Head north on Destination Drive"))
    }

    @Test fun ambiguousOrUnsupportedFormsStayOut() {
        assertNull(guidance("200 m", "Turn rightfully"))
        assertNull(guidance("200 m", "300 m · Turn left onto Test Lane"))
        assertNull(guidance("200 m", "Take exit 42B toward Example"))
        assertNull(guidance("800 ft", "Toward Example Street"))
        assertNull(guidance("Keep right away from the construction site"))
        assertNull(guidance("200 m", "Merge accounts"))
        assertNull(guidance("Turn left onto Example Road", "Keep right onto Test Lane"))
    }
}
