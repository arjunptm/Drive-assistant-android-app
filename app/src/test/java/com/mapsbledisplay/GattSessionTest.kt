package com.mapsbledisplay

import org.junit.Assert.*
import org.junit.Test

class GattSessionTest {
    @Test fun requiresBondAndCapacity() {
        assertFalse(canWriteFrame(4, 247, false))
        assertFalse(canWriteFrame(4, 195, true))
        assertTrue(canWriteFrame(4, 196, true))
    }

    @Test fun capsFramesEvenOnLargerLinks() {
        assertFalse(canWriteFrame(0, 247, true))
        assertTrue(canWriteFrame(193, 196, true))
        assertFalse(canWriteFrame(194, 517, true))
    }

    @Test fun onlySingleKnownPlaybackBytes() {
        for (cmd in "PNV") assertEquals(cmd.code.toByte(), playbackCommand(byteArrayOf(cmd.code.toByte())))
        assertNull(playbackCommand(byteArrayOf()))
        assertNull(playbackCommand(byteArrayOf(80, 78)))
        assertNull(playbackCommand(byteArrayOf(82)))
    }
}
