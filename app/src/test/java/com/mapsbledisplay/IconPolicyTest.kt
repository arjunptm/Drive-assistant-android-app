package com.mapsbledisplay

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class IconPolicyTest {
    private val arrow = IntArray(1024).apply {
        for (y in 4..26) {
            val half = if (y < 12) y - 3 else 2
            for (x in (16 - half) until (16 + half)) this[y * 32 + x] = -1
        }
    }
    private fun screen(a: IntArray) = IconPolicy.screen(32, 32, a)
    private val id = IconPolicy.id(32, 32, arrow)
    private val s = Sample(id, "large", "bitmap", 32, 32, "pending", 1, IconPolicy.png(32,32,arrow))

    @Test fun interruptedOrOversizedRecordCannotBeRestored() {
        val out = ByteArrayOutputStream()
        s.write(java.io.DataOutputStream(out))
        val bytes = out.toByteArray()
        fun read(data: ByteArray, size: Int = 0) =
            Sample.read(id, java.io.DataInputStream(data.inputStream()), size, 0)
        assertEquals(s.json(), read(bytes).json())
        assertArrayEquals(s.png, read(bytes).png)
        assertThrows(java.io.EOFException::class.java) { read(bytes.copyOf(bytes.size-1)) }
        assertThrows(IllegalArgumentException::class.java) { read(bytes + 0.toByte()) }
        assertThrows(IllegalArgumentException::class.java) { read(bytes, 64) }
    }

    @Test fun offAndStrict() {
        assertFalse(IconPolicy.enabledDefault)
        val maps = "com.google.android.apps.maps"
        assertTrue(IconPolicy.candidate(maps, true, "navigation", "300 ft", "Example St"))
        assertFalse(IconPolicy.candidate(maps, true, "msg", "300 ft", "Example St"))
        assertFalse(IconPolicy.candidate(maps, false, "navigation", "300 ft", "Example St"))
        assertFalse(IconPolicy.candidate(maps+".other", true, "navigation", "300 ft", "Example St"))
        assertFalse(IconPolicy.candidate(maps, true, "navigation", "ETA", "Example St"))
        assertFalse(IconPolicy.candidate(maps, true, "navigation", "300 ft", "Recalculating"))
    }

    @Test fun shapeAndLabels() {
        assertEquals("eligible", screen(arrow))
        assertEquals("eligible", screen(arrow.clone().apply { this[32*5+13] = 0x40ffffff }))
        assertEquals("review", screen(arrow.clone().apply { this[34] = -1 }))
        assertEquals("review", screen(arrow.clone().apply { this[34] = 0x40ffffff }))
        assertEquals("opaque", screen(IntArray(1024) { -1 }))
        assertEquals("complex", screen(IntArray(1024)))
        assertEquals("complex", screen(arrow.mapIndexed { i, p -> if (p == 0) 0 else p-i }.toIntArray()))
        assertEquals("size", screen(IntArray(5)))
        assertFalse(IconPolicy.sized(257, 256))
    }

    @Test fun orientationAndTransparency() {
        assertEquals(id, IconPolicy.id(32, 32, arrow.clone().apply { this[1] = 0xffffff }))
        assertNotEquals(id, IconPolicy.id(32, 32, arrow.reversedArray()))
        val offCenter = arrow.clone().apply { this[34] = -1 }
        assertNotEquals(IconPolicy.id(32,32,offCenter), IconPolicy.id(32,32,
            IntArray(1024) { offCenter[it xor 31] }))
    }

    @Test fun bounds() {
        assertTrue(IconPolicy.fits(63, IconPolicy.maxBytes-1, 1))
        assertFalse(IconPolicy.fits(64, 0, 1))
        assertFalse(IconPolicy.fits(1, IconPolicy.maxBytes, 1))
        assertFalse(IconPolicy.fits(0, 0, IconPolicy.maxPng + 1))
        assertThrows(IllegalArgumentException::class.java) { s.copy(source="Example St") }
        assertThrows(IllegalArgumentException::class.java) { s.copy(id="../x") }
        assertThrows(IllegalArgumentException::class.java) { s.copy(count=-1) }
        assertThrows(IllegalArgumentException::class.java) { s.copy(png=byteArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) { exportSamples(ByteArrayOutputStream(), listOf(s,s), "") }
    }

    @Test fun exportWhitelist() {
        val out = ByteArrayOutputStream()
        exportSamples(out, listOf(s), "Journey 1")
        ZipInputStream(out.toByteArray().inputStream()).use {
            assertEquals("manifest.json", it.nextEntry.name)
            assertEquals("{\"version\":1,\"samples\":["+s.json()+"]}", it.readBytes().decodeToString())
            assertEquals("icons/$id.png", it.nextEntry.name)
            assertEquals("diagnostics.txt", it.nextEntry.name)
            assertNull(it.nextEntry)
        }
    }
}
