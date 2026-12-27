package com.mapsbledisplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** All access serialized by the discovery worker. One atomic file per distinct sample. */
internal class IconLibrary(private val directory: File) {
    val items = mutableMapOf<String, Sample>()
    private val dirty = mutableSetOf<String>()
    var damaged = false
        private set
    val bytes get() = items.values.sumOf { it.png.size }
    private fun file(id: String) = AtomicFile(File(directory, id))

    init {
        if (directory.exists()) {
            val files = directory.listFiles()
            if (files == null || files.size > IconPolicy.limit * 2) damaged = true
            else for (entry in files) {
                if (entry.name.matches(Regex("[0-9a-f]{64}[.]new"))) {
                    // No writer can be active on this serialized first open.
                    if (!entry.delete()) damaged = true
                    continue
                }
                try {
                    val id = entry.name.removeSuffix(".bak")
                    require(id.matches(Regex("[0-9a-f]{64}")))
                    if (id in items) continue
                    val s = DataInputStream(file(id).openRead()).use { input ->
                        Sample.read(id, input, items.size, bytes)
                    }
                    val bitmap = decode(s)
                    try {
                        val pixels = bitmap.pixels()
                        require(IconPolicy.id(s.width, s.height, pixels) == id)
                        val shape = IconPolicy.screen(s.width, s.height, pixels)
                        require(shape == "eligible" || (shape == "review" && s.review == "confirmed"))
                        // Only export fresh encoded pixels, never an imported source container.
                        items[id] = s.copy(png = IconPolicy.png(s.width, s.height, pixels))
                    } finally { bitmap.recycle() }
                } catch (_: Exception) { damaged = true }
            }
        }
    }

    private fun persist(s: Sample) {
        val target = file(s.id)
        val stream = target.startWrite()
        try {
            s.write(DataOutputStream(stream))
            target.finishWrite(stream)
        } catch (e: Exception) {
            target.failWrite(stream)
            throw e
        }
        dirty.remove(s.id)
    }

    fun encounter(id: String): Boolean {
        val s = items[id] ?: return false
        val updated = s.copy(count = (s.count + 1).coerceAtMost(1_000_000))
        items[id] = updated
        dirty.add(id)
        if (updated.count % 32 == 0) persist(updated)
        return true
    }

    fun flush() = dirty.toList().forEach { persist(items.getValue(it)) }

    fun save(sample: Sample): Boolean {
        check(!damaged)
        if (sample.id !in items && !IconPolicy.fits(items.size, bytes, sample.png.size)) return false
        persist(sample)
        items[sample.id] = sample
        return true
    }

    fun clear() {
        dirty.clear()
        items.clear()
        damaged = true
        if (directory.exists()) {
            val files = checkNotNull(directory.listFiles())
            for (f in files) check(f.isFile && f.delete())
        }
        damaged = false
    }

    companion object {
        fun decode(s: Sample): Bitmap {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(s.png, 0, s.png.size, options)
            require(options.outWidth == s.width && options.outHeight == s.height && options.outMimeType == "image/png")
            return requireNotNull(BitmapFactory.decodeByteArray(s.png, 0, s.png.size))
        }
    }
}

internal fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }
