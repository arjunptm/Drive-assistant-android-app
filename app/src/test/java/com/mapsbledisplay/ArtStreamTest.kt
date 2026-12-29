package com.mapsbledisplay

import org.junit.Assert.*
import org.junit.Test

class ArtStreamTest {
    private fun picture(value: Int = 255) = ArtCodec.pack(ByteArray(135 * 135) {
        if (it % 135 in 30..50) value.toByte() else 0
    })!!
    private fun link() = ArtStream().apply { assertTrue(capability(byteArrayOf(75,52))) }
    private fun reply(s: ArtStream.Snapshot, type: Char = 'R') =
        s.frame.copyOf(9).also { it[0] = type.code.toByte() }

    @Test fun parkedSequenceUsesCurrentFieldsAndEndsCleared() {
        assertNotNull(ParkedSequence.testImage())
        val s = NavigationSession()
        val frames = ParkedSequence.steps.map {
            val p = GuidanceFields(it, null).post04(s, "test", true, "navigation")
            if (p is NavigationSession.Post.Guidance) p.nav.toPayload() else "end||"
        }
        assertEquals(listOf("turn-left|0.2 mi|TEST Lane", "turn-left|0.1 mi|TEST Lane",
            "unknown|250 ft|exit 17 for TEST", "unknown||exit 17 for TEST",
            "unknown||U-turn at TEST Lane", "end||"), frames)
    }

    @Test fun pairGateAndBounds() {
        fun block(n: Int) = IntArray(n*n) { if (it%n in n/4 until n/2) -1 else 0 }
        val image = block(135)
        val other = block(101)
        assertNotNull(ArtCodec.pair(image, other))
        assertNull(ArtCodec.pair(block(68), other))
        assertNull(ArtCodec.pair(image, other.reversedArray()))
        assertNull(ArtCodec.pair(IntArray(135*135), other))
        image[35] = 0xff00ff00.toInt()
        assertNull(ArtCodec.pair(image, other))
        assertNull(ArtCodec.pack(ByteArray(135*135) { it.toByte() }))
        assertNull(ArtCodec.pack(ByteArray(1)))
    }

    @Test fun capabilityAndStaleConnection() {
        val old = ArtStream()
        assertFalse(old.capability(byteArrayOf(75, 51)))
        assertFalse(old.enabled)
        assertNull(playbackCommand(byteArrayOf(75, 52)))
        assertNull(old.next())
        val first = link()
        val m = first.select("turn-right||", picture())
        first.feedback(reply(m))
        val part = first.next()!!
        first.close()
        assertNull(first.feedback(reply(m)))
        assertFalse(first.acknowledged(part))
        val fresh = link()
        assertNull(fresh.next())
        assertFalse(fresh.acknowledged(part))
    }

    @Test fun advancingCountdownDoesNotRestartAnImage() {
        val s = link()
        val initial = s.select("turn-left|500 ft|Oak", picture())
        assertEquals("miss", s.feedback(reply(initial)))
        val part = s.next()!!
        val closer = s.select("turn-left|400 ft|Oak", picture())
        assertEquals(initial.id, closer.id)
        assertNotEquals(initial.revision, closer.revision)
        assertNull(s.feedback(reply(initial)))
        assertFalse(s.acknowledged(part))
        assertEquals("continuing", s.feedback(reply(closer)))
        val second = s.next()!!
        assertEquals(184, second.offset)
        var p = second
        while (!s.acknowledged(p)) { p = s.next()!! }
        assertNull(s.next())
        val same = s.select("turn-left||Next", picture())
        assertEquals("hit", s.feedback(reply(same, 'H')))
        assertNull(s.next())
        val lost = s.select("turn-left||Next", picture())
        assertEquals("miss", s.feedback(reply(lost)))
        assertEquals(0, s.next()!!.offset)
    }

    @Test fun supersessionAndClear() {
        val s = link()
        val first = s.select("unknown|3 mi|Exit 11", picture())
        s.feedback(reply(first))
        val part = s.next()!!
        val other = s.select("unknown|3 mi|Exit 11", picture(127))
        assertNotEquals(first.id, other.id)
        assertNull(s.feedback(reply(first)))
        s.feedback(reply(other))
        assertFalse(s.acknowledged(part))
        val newPart = s.next()!!
        assertEquals(0, newPart.offset)
        assertEquals(0, s.select("end||", null).id)
        assertFalse(s.acknowledged(newPart))
        assertNull(s.next())
        assertNull(s.feedback(reply(other)))
        val long = NavData("unknown", "100 ft", "Exit 26 " + "x".repeat(220) + " North")
        val g = s.select(long.toPayload(184), null)
        assertEquals(193, g.frame.size)
        assertTrue(long.toPayload(184).endsWith(" North"))
        assertEquals(0, g.id)
    }
}
