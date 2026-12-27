package com.mapsbledisplay

import com.mapsbledisplay.NavigationSession.Post
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RouteTest {
    @get:Rule val folder = TemporaryFolder()
    private val session = NavigationSession()
    private fun send(text:String, big:String? = null) =
        GuidanceFields("300 ft",text,big).post(session,"a",true,"navigation")
    private fun frame(text:String) = (send(text) as Post.Guidance).nav.toPayload()

    @Test fun filterGenericServiceContent() {
        val distanceBody = GuidanceFields("Other update","30 ft")
        assertFalse(RouteLanguage.eligible(true,"service",distanceBody,false,false))
        assertFalse(RouteLanguage.eligible(true,"message",distanceBody,true,true))
        assertFalse(RouteLanguage.eligible(false,"navigation",distanceBody,true,true))
        assertTrue(RouteLanguage.eligible(true,"service",GuidanceFields("2 mi","Demo Rd"),false,false))
        assertTrue(RouteLanguage.eligible(true,"navigation",distanceBody,false,false))
        assertTrue(RouteLanguage.sensitive("test@example.invalid"))
        assertFalse(RouteLanguage.sensitive("Exit 5 toward Trade Dr"))
    }

    @Test fun trafficCirclesNeverInventGeometry() {
        for (ordinal in listOf("1st","2nd","4th")) {
            val label = "At the traffic circle, take the $ordinal exit onto Example Rd"
            assertFalse(GuidanceFields("300 ft",label).baseline(true,"navigation"))
            assertEquals("roundabout|300 ft|$ordinal exit / Example Rd", frame(label))
        }
        assertEquals("roundabout|300 ft|Road",frame("At the traffic circle, turn left onto Road"))
        assertEquals("roundabout|300 ft|Road",frame("At the roundabout, continue straight to stay on Road"))
    }

    @Test fun laneAndCompound() {
        assertEquals("slight-right|300 ft|West Rd",frame("Use the right 2 lanes to turn slightly right to stay on West Rd"))
        assertEquals("turn-right|300 ft|Left St",frame("Use the middle lane to turn right onto Left St"))
        assertEquals("straight|300 ft|Merge Way",frame("Continue straight to stay on Merge Way"))
        assertEquals("turn-left|300 ft|I-40 E",frame("Turn left to merge onto I-40 E"))
        assertTrue(frame("Make a U-turn").startsWith("uturn|"))
        assertSame(Post.Clear,send("Traffic Circle Rd"))
        assertSame(Post.Ignore,send("Slight Left Lane"))
        assertSame(Post.Ignore,send("Slight left","Turn right"))
    }

    @Test fun unsidedExitsNeedOwnership() {
        val number = "Use the right lane to take exit 289 for Wade Avenue toward I-440/US-1 N"
        assertSame(Post.Ignore,send(number))
        frame("Turn right")
        assertTrue(frame(number).startsWith("unknown|300 ft|exit 289"))
        assertEquals("unknown|300 ft|the Test Rd exit",frame("Take the Test Rd exit"))
        assertSame(Post.Clear,send("Navigation ended"))
    }

    @Test fun recoveryAndDistinctSessions() {
        val root = folder.root
        val a = RouteJournal.start(root,"01A")
        val id = "a".repeat(64)
        repeat(100) { a.save(id,byteArrayOf(1)) }
        assertEquals(1,a.icons)
        repeat(500) {
            a.append("""{"type":"post","seq":$it,"ms":$it}""",it.toLong(),true)
        }
        a.close("completed",0)
        val b = RouteJournal.start(root,"01B")
        b.append("""{"type":"start","seq":1,"ms":0}""",0,false)
        File(b.dir,"events.jsonl").appendText("{\"fields\":{}")
        val stored = RouteJournal.list(root)
        assertEquals(2,stored.size)
        assertEquals(500,stored.single { it.route=="01A" }.posts)
        val interrupted = stored.single { it.route=="01B" }
        assertEquals("interrupted",interrupted.status)
        assertEquals(1,interrupted.events)
        val zip = ByteArrayOutputStream()
        interrupted.export(zip)
        ZipInputStream(zip.toByteArray().inputStream()).use {
            assertEquals("manifest.json",it.nextEntry.name)
            assertEquals("events.jsonl",it.nextEntry.name)
            assertTrue(it.readBytes().decodeToString().endsWith("}\n"))
        }
        interrupted.delete()
        assertEquals(1,RouteJournal.list(root).size)
    }

    @Test fun boundsAndOrder() {
        val a = RouteJournal.start(folder.root,"custom")
        a.append("{}",100,false)
        assertThrows(IllegalStateException::class.java) { a.append("{}",99,true) }
        assertThrows(IllegalArgumentException::class.java) { a.save("../x",byteArrayOf(1)) }
        a.close("limited",5)
        assertEquals(5,RouteJournal.list(folder.root).single().dropped)
        assertThrows(IllegalStateException::class.java) { a.append("{}",101,false) }
    }
}
