package com.mapsbledisplay

import org.junit.Assert.*
import org.junit.Test

class CapabilityModelTest {
    private val a = Candidate(1, Phase.Playing)
    private val b = Candidate(2, Phase.Paused)

    @Test fun selection() {
        assertEquals(SourceApp.Video, SourceApp.from("com.google.android.youtube"))
        assertEquals(SourceApp.Music, SourceApp.from("com.google.android.apps.youtube.music"))
        assertNull(SourceApp.from("com.google.android.youtube.test"))
        assertEquals(1, chooseMedia(listOf(a,b),2,false))
        assertEquals(2, chooseMedia(listOf(b),1,false))
        assertNull(chooseMedia(emptyList(),1,false))
        assertNull(chooseMedia(listOf(b),2,true))
    }

    @Test fun ambiguousOwnership() {
        val both = listOf(a.copy(phase=Phase.Paused), b)
        assertNull(chooseMedia(both,null,false))
        assertEquals(2, chooseMedia(both.reversed(),2,false))
        assertNull(chooseMedia(listOf(a,b.copy(phase=Phase.Playing)),1,false))
        assertEquals(1, chooseMedia(listOf(a.copy(phase=Phase.Buffering),b),2,false))
    }

    @Test fun stagedRefinements() {
        val m = ItemEvidence()
        val first = Clues(title="Example")
        val full = first.copy(id="a", duration=100, artist="A")
        assertEquals(Change.Start,m.update(first))
        assertEquals(Change.Refinement,m.update(full))
        assertEquals(Change.Repeat,m.update(full))
        assertEquals(Change.Gap,m.update(null))
        assertEquals(Change.Refinement,m.update(first))
        assertEquals(1,m.item)
        assertEquals(Change.Identifier,m.update(full.copy(id="b")))
        assertEquals(2,m.item)
    }

    @Test fun queueAndText() {
        val m = ItemEvidence()
        m.update(Clues(queue=1, title="A"))
        assertEquals(Change.Identifier,m.update(Clues(queue=2, title="A")))
        assertEquals(Change.TextConflict,m.update(Clues(title="B")))
        assertEquals(Change.Refinement,m.update(Clues(title="B", duration=120)))
        assertEquals(3,m.item)
    }

    @Test fun coverRevisions() {
        val m = ItemEvidence()
        m.update(Clues(id="a"))
        assertEquals(Tile.First,m.tile(byteArrayOf(1)))
        assertEquals(Tile.Repeat,m.tile(byteArrayOf(1)))
        assertEquals(1,m.art)
        assertEquals(Tile.Changed,m.tile(byteArrayOf(2)))
        m.update(Clues(id="b"))
        assertEquals(Tile.Shared,m.tile(byteArrayOf(2)))
        assertEquals(Tile.Missing,m.tile(null))
        assertEquals(Tile.Late,m.tile(byteArrayOf(2)))
        assertEquals(5,m.art)
    }

    @Test fun clock() {
        val c = ObservationClock(0,5000,1.5f,500,1500,Phase.Playing)
        assertEquals(1500L,c.estimate())
        assertEquals(0L,c.copy(phase=Phase.Paused).estimate())
        assertEquals(0L,c.copy(phase=Phase.Buffering).estimate())
        assertEquals(5000L,c.copy(now=7000).estimate())
        assertNull(c.copy(duration=null).estimate())
        assertNull(c.copy(updated=1700).estimate())
        assertNull(c.copy(now=500000).estimate())
        assertNull(c.copy(speed=Float.NaN).estimate())
        assertNull(c.copy(position=-1).estimate())
    }

    @Test fun targeting() {
        assertNull(alignedOwner(1,2))
        assertNull(alignedOwner(null,1))
        assertEquals(2,alignedOwner(2,2))
        assertEquals(1,alignedOwner(1,null))
    }

    @Test fun hintsOnly() {
        assertEquals(ActionHint.Positive,actionHint("example.THUMBS_UP"))
        assertEquals(ActionHint.Negative,actionHint("example.DISLIKE"))
        assertEquals(ActionHint.Undo,actionHint("example.unlike"))
        assertEquals(ActionHint.Other,actionHint("example.shuffle"))
    }

    @Test fun interruptedOwnership() {
        val m = ItemEvidence()
        val first = Clues(id="example")
        m.update(first)
        assertTrue(m.usable)
        m.tile(byteArrayOf(1))
        m.lostOwnership()
        assertFalse(m.usable)
        assertEquals(Change.Start,m.update(first))
        assertEquals(2,m.item)
        assertEquals(Tile.First,m.tile(byteArrayOf(1)))
        m.update(null)
        assertFalse(m.usable)
        m.update(first.copy(ad=true))
        assertFalse(m.usable)
    }

    @Test fun ringBuffer() {
        val window = EventWindow(2)
        listOf("one","two","three").forEach(window::add)
        assertEquals("media-study-v1 omitted=1\ntwo\nthree",window.export())
    }
}
