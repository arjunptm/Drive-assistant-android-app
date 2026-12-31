package com.mapsbledisplay

import org.junit.Assert.*
import org.junit.Test

class AlbumStudyTest {
    private class Sample(
        val pixel: Int = -1, override val width: Int = 2, override val height: Int = 2,
        val broken: Boolean = false
    ) : AlbumSource {
        override val format = "ARGB_8888"
        var reads = 0
        override fun encode(current: () -> Boolean): ByteArray {
            reads++
            check(!broken)
            return AlbumPixels.encode(IntArray(width * height) { pixel }, width, height)
        }
    }
    private fun result(art: Sample?, album: Sample? = null, icon: Sample? = null) =
        extractAlbum(listOf(art, album, icon, icon), listOf(false, true, false, true)) { true }

    @Test fun sourceOrderAndNoImplicitIcon() {
        val first = Sample()
        val other = Sample()
        assertEquals(AlbumField.ART, result(first, other).selected)
        assertEquals(0, other.reads)
        assertEquals(AlbumField.ALBUM_ART, result(Sample(broken = true), other).selected)
        assertEquals(1, other.reads)
        assertNull(result(null, null, other).bytes)
        assertEquals(1, other.reads)
        assertNull(result(null).selected)
    }

    @Test fun malformedAndBounds() {
        for (b in listOf(Sample(width = 0), Sample(width = 4097), Sample(width = 4096, height = 1025))) {
            assertNull(result(b).bytes)
            assertEquals(0, b.reads)
        }
        for (size in listOf(0, 65)) {
            assertThrows(IllegalArgumentException::class.java) { AlbumPixels.encode(intArrayOf(-1), 1, 1, size) }
        }
        assertThrows(IllegalArgumentException::class.java) { AlbumPixels.encode(intArrayOf(-1), 2, 1) }
        assertEquals(64 * 64 * 2, AlbumPixels.encode(intArrayOf(-1), 1, 1, 64).size)
        val max = AlbumPixels.encode(IntArray(2048 * 2048) { -1 }, 2048, 2048, 1)
        assertArrayEquals(byteArrayOf(-1, -1), max)
    }

    @Test fun centerCropAlphaAndPacking() {
        val red = 0xffff0000.toInt()
        val green = 0xff00ff00.toInt()
        val blue = 0xff0000ff.toInt()
        val input = intArrayOf(-1, red, green, -1, -1, blue, 0x80ffffff.toInt(), -1)
        assertArrayEquals(byteArrayOf(0,-8,-32,7,31,0,16,-124), AlbumPixels.encode(input, 4, 2, 2, false))
        assertArrayEquals(byteArrayOf(0,-8), AlbumPixels.encode(intArrayOf(-1, red, 0), 1, 3, 1))
        assertArrayEquals(ByteArray(512), AlbumPixels.encode(intArrayOf(0xffffff), 1, 1))
    }

    @Test fun fractionalSamplingAndBlur() {
        val row = intArrayOf(-1, 0, 0)
        val raw = AlbumPixels.encode(row + row + row, 3, 3, 2, false)
        // First column receives two thirds white, the second all black.
        assertArrayEquals(byteArrayOf(85,-83,0,0,85,-83,0,0), raw)
        val blurred = AlbumPixels.encode(row + row + row, 3, 3, 2)
        // Clamp edges, then filter to 128 and 43.
        assertArrayEquals(byteArrayOf(16,-124,69,41,16,-124,69,41), blurred)
    }

    @Test fun lateAndRepeated() {
        val study = AlbumStudy()
        fun observe(at: Long, sample: Sample?, changed: Boolean = false) {
            assertTrue(study.finish(study.begin(changed, at), result(sample), at))
        }
        observe(5, null, true)
        observe(25, Sample())
        observe(30, Sample())
        observe(34, Sample(pixel = 0))
        observe(44, Sample(pixel = 0), true)
        val summary = study.report()
        assertTrue(summary.contains("missing 1 · longest gap 20 ms"))
        assertTrue(summary.contains("repeated 1 · changed 1"))
        assertTrue(summary.contains("Transformed 4 · unavailable 1"))
        assertTrue(summary.contains("ALBUM_ART · bitmaps 0 · URI fields 5"))
        assertTrue(summary.contains("ARGB_8888"))
    }

    @Test fun latestOnlyAndDisconnect() {
        val study = AlbumStudy()
        val id = study.begin(true, 2)
        val next = study.begin(true, 3)
        assertFalse(study.current(id))
        assertFalse(study.finish(id, result(Sample()), 2))
        study.invalidate()
        assertFalse(study.finish(next, result(Sample()), 3))
        val new = study.begin(true, 4)
        assertTrue(study.finish(new, result(Sample()), 4))
        assertFalse(study.finish(new, result(Sample()), 4))
        assertTrue(study.report().contains("examined 1"))
    }

    @Test fun cancelWhileReading() {
        val source = Sample()
        var polls = 0
        val result = extractAlbum(listOf(source, source, null, null), List(4) { false }) { ++polls == 1 }
        assertNull(result.bytes)
        assertEquals(1, source.reads)
    }
}
