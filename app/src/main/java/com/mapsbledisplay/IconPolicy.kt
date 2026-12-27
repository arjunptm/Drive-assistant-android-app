package com.mapsbledisplay

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.io.OutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.DataInputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** Pixel triage only. Never translates graphics to a driving instruction. */
internal object IconPolicy {
    const val limit = 64
    const val maxBytes = 4 * 1024 * 1024
    const val maxPng = 128 * 1024
    const val enabledDefault = false
    fun fits(size: Int, bytes: Int, added: Int) =
        size in 0 until limit && added in 1..maxPng && bytes in 0..(maxBytes - added)

    fun candidate(provider: String, ongoing: Boolean, category: String?, title: String?, text: String?): Boolean {
        if (!NavigationSession.acceptsProvider(provider) || !ongoing ||
            (category != "navigation" && category != "service")) return false
        if (title.isNullOrBlank() || text.isNullOrBlank() || title.length > 128 || text.length > 160) return false
        return NavParser.distanceOnly.matches(NavParser.normalize(title)) && !NavParser.isStatusOnly(title, text)
    }

    fun sized(w: Int, h: Int) = w in 16..256 && h in 16..256 && w <= h * 2 && h <= w * 2

    private fun rgba(w: Int, h: Int, pixels: IntArray): ByteArray {
        require(w in 1..1024 && h in 1..1024 && pixels.size == w * h)
        val bytes = ByteBuffer.allocate(pixels.size * 4)
        for (p in pixels) bytes.putInt(if (p ushr 24 == 0) 0 else Integer.rotateLeft(p, 8))
        return bytes.array()
    }

    fun id(w: Int, h: Int, pixels: IntArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(ByteBuffer.allocate(8).putInt(w).putInt(h).array())
        return digest.digest(rgba(w, h, pixels)).joinToString("") {
            (256 + (it.toInt() and 255)).toString(16).substring(1)
        }
    }

    // Use precisely the straight RGBA bytes fingerprinted above. Platform compressors
    // can round partially transparent channels differently or include profiles.
    fun png(w: Int, h: Int, pixels: IntArray): ByteArray {
        val data = rgba(w, h, pixels)
        val bytes = ByteArrayOutputStream()
        val writer = DataOutputStream(bytes)
        fun chunk(name: String, content: ByteArray) {
            val type = name.toByteArray(Charsets.US_ASCII)
            writer.writeInt(content.size)
            writer.write(type)
            writer.write(content)
            writer.writeInt(CRC32().apply { update(type); update(content) }.value.toInt())
        }
        writer.writeLong(-8552249625308161526L) // PNG signature
        chunk("IHDR", ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(6).array())
        val compressed = ByteArrayOutputStream()
        DeflaterOutputStream(compressed).use {
            for (row in 0 until h) {
                it.write(0)
                it.write(data, row * w * 4, w * 4)
            }
        }
        chunk("IDAT", compressed.toByteArray())
        chunk("IEND", ByteArray(0))
        return bytes.toByteArray()
    }

    // Only a completely isolated, single-ink, solid shaft with a widening tip
    // can enter automatically. Other simple glyphs require parked confirmation.
    fun screen(w: Int, h: Int, pixels: IntArray): String {
        if (!sized(w, h) || pixels.size != w * h) return "size"
        val colors = mutableSetOf<Int>()
        var solid = 0
        var ink = 0
        var monochrome = true
        var left = w
        var right = -1
        var top = h
        var bottom = -1
        for ((i, p) in pixels.withIndex()) {
            val alpha = p ushr 24
            if (alpha == 0) continue
            ink++
            val x = i % w
            val y = i / w
            if (x == 0 || x == w - 1 || y == 0 || y == h - 1) return "opaque"
            if (alpha >= 128) {
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
                solid++
                colors.add(p and 0x00ffffff)
                if (colors.size > 12) return "complex"
            }
            val rgb = p and 0xffffff
            if (rgb != 0 && rgb != 0xffffff) monochrome = false
        }
        if (solid < pixels.size / 32 || ink > pixels.size * 0.6 ||
            solid * 2 < ink || right - left < 5 || bottom - top < 7) return "complex"
        if (!monochrome || colors.size != 1) return "review"
        val span = right - left + 1
        val length = bottom - top + 1
        if (length < span || length > 3 * span) return "review"
        val shaft = (left..right).count { pixels[bottom * w + it] ushr 24 >= 128 }
        if (shaft !in 2..(span / 2)) return "review"
        var widest = 0
        var shaftStarted = false
        for (y in top..bottom) {
            val row = (left..right).filter { pixels[y * w + it] ushr 24 >= 128 }
            if (row.isEmpty() || row.size != row.last() - row.first() + 1 ||
                kotlin.math.abs(row.first() + row.last() - left - right) > 1) return "review"
            if (widest == span && row.size == shaft) shaftStarted = true
            if (shaftStarted) {
                if (row.size != shaft) return "review"
            } else {
                if (row.size !in widest..(widest + 4) || y - top > length / 2) return "review"
                widest = row.size
            }
        }
        // Allow a single anti-aliased edge, never detached extra ink.
        if (!shaftStarted) return "review"
        for ((i, p) in pixels.withIndex()) {
            if (p ushr 24 in 1..127 && pixels[i-1] ushr 24 < 128 && pixels[i+1] ushr 24 < 128 &&
                pixels[i-w] ushr 24 < 128 && pixels[i+w] ushr 24 < 128) return "review"
        }
        return "eligible"
    }
}

internal data class Sample(
    val id: String, val source: String, val kind: String, val width: Int, val height: Int,
    val review: String, val count: Int, val png: ByteArray
) {
    init {
        require(id.matches(Regex("[a-f0-9]{64}")) && source in setOf("large", "expanded"))
        require(kind in setOf("bitmap", "resource") && IconPolicy.sized(width, height))
        require(review in setOf("pending", "confirmed") && count in 1..1_000_000)
        require(png.size in 1..IconPolicy.maxPng)
    }

    // All strings above use closed alphabets. No notification fields in this schema.
    fun json() = """{"id":"$id","source":"$source","kind":"$kind","rendered":false,"width":$width,"height":$height,"alpha":true,"count":$count,"review":"$review"}"""

    fun write(out: DataOutputStream) = with(out) {
        writeInt(width)
        writeInt(height)
        writeInt(count)
        writeUTF(source)
        writeUTF(kind)
        writeUTF(review)
        writeInt(png.size)
        write(png)
        flush()
    }

    companion object {
        fun read(id: String, input: DataInputStream, size: Int, bytes: Int): Sample = with(input) {
            val width = readInt()
            val height = readInt()
            val count = readInt()
            val source = readUTF()
            val kind = readUTF()
            val review = readUTF()
            val n = readInt()
            require(IconPolicy.fits(size, bytes, n))
            val png = ByteArray(n)
            readFully(png)
            require(read() == -1)
            Sample(id, source, kind, width, height, review, count, png)
        }
    }
}

internal fun exportSamples(out: OutputStream, samples: List<Sample>, diagnostics: String) {
    require(samples.size <= IconPolicy.limit && samples.map { it.id }.distinct().size == samples.size)
    require(samples.sumOf { it.png.size } <= IconPolicy.maxBytes)
    val report = diagnostics.toByteArray()
    require(report.size <= 240 * 1024)
    ZipOutputStream(out).use { zip ->
        fun entry(name: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry(name).apply { time = 0L })
            zip.write(bytes)
            zip.closeEntry()
        }
        val sorted = samples.sortedBy { it.id }
        val rows = sorted.joinToString(",") { it.json() }
        entry("manifest.json", """{"version":1,"samples":[$rows]}""".toByteArray())
        for (s in sorted) entry("icons/"+s.id+".png", s.png)
        if (report.isNotEmpty()) entry("diagnostics.txt", report)
    }
}
