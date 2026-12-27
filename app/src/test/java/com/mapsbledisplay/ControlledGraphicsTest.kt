package com.mapsbledisplay

import org.junit.Assert.*
import org.junit.Test

class ControlledGraphicsTest {
    @Test fun opaqueColoredBranchesAndShieldsRemainEligible() {
        val w = 400
        val h = 300
        val rgba = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                x in 175..225 || x + y in 190..215 -> 0xff4888cc.toInt()
                x - y in 165..195 -> 0xff223344.toInt()
                else -> -1
            }
        }
        assertEquals("opaque", IconPolicy.screen(32, 32, IntArray(1024) { -1 }))
        assertNull(ControlledGraphics.reject(w, h, rgba))
        val png = IconPolicy.png(w, h, rgba)
        assertTrue(png.size in 1..(5 * 1024 * 1024))
        val id = IconPolicy.id(w, h, rgba)
        assertEquals(id, IconPolicy.id(w, h, rgba.clone()))
        assertNotEquals(id, IconPolicy.id(w,h,rgba.reversedArray()))
    }

    @Test fun transparentAntialiasedGraphicsAndLimits() {
        val pixels = IntArray(1024) { i -> if (i % 32 < 24) i.shl(24) or 0x55aabb else 0 }
        assertNull(ControlledGraphics.reject(32,32,pixels))
        assertEquals("empty", ControlledGraphics.reject(32,32,IntArray(1024)))
        assertEquals("size", ControlledGraphics.reject(32,33,pixels))
        assertEquals("size", ControlledGraphics.reject(1025,1,IntArray(1025)))
        assertThrows(IllegalArgumentException::class.java) { IconPolicy.png(1025,1,IntArray(1025)) }
    }

    @Test fun highEntropyPhotographicSubstituteIsFlagged() {
        val noise = IntArray(64 * 64) { (it * 733457) or (255 shl 24) }
        assertEquals("possiblePhoto", ControlledGraphics.reject(64,64,noise))
    }
}
