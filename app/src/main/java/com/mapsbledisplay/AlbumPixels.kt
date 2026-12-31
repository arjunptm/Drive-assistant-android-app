package com.mapsbledisplay

/** Shared by the synthetic JVM renderer and the opt-in Android album study. */
object AlbumPixels {
    const val MAX_EDGE = 4096
    const val MAX_PIXELS = 4 * 1024 * 1024

    internal fun valid(width: Int, height: Int) =
        width in 1..MAX_EDGE && height in 1..MAX_EDGE && width * height <= MAX_PIXELS

    @JvmStatic
    fun encode(argb: IntArray, width: Int, height: Int, size: Int = 16, blur: Boolean = true): ByteArray {
        require(valid(width, height) && argb.size == width * height)
        return sample(width, height, size, blur) { x, y, row ->
            val start = y * width + x
            argb.copyInto(row, 0, start, start + row.size)
        }
    }

    // Each source cell spans "size" units. Each destination cell spans "edge".
    // Area-weight unpremultiplied sRGB over black. Only one source row lives here.
    internal fun sample(
        width: Int, height: Int, size: Int, blur: Boolean,
        read: (x: Int, y: Int, row: IntArray) -> Unit
    ): ByteArray {
        require(valid(width, height) && size in 1..64)
        val edge = minOf(width, height)
        val left = (width - edge) / 2
        val top = (height - edge) / 2
        val row = IntArray(edge)
        val sums = LongArray(3 * size * size)
        for (y in 0 until edge) {
            read(left, top + y, row)
            val y0 = y * size
            val y1 = y0 + size
            for (dy in y0 / edge..(y1 - 1) / edge) {
                val h = minOf(y1, (dy + 1) * edge) - maxOf(y0, dy * edge)
                for (x in row.indices) {
                    val pixel = row[x]
                    val x0 = x * size
                    val x1 = x0 + size
                    for (dx in x0 / edge..(x1 - 1) / edge) {
                        val w = minOf(x1, (dx + 1) * edge) - maxOf(x0, dx * edge)
                        val weight = w.toLong() * h * (pixel ushr 24)
                        val base = (dy * size + dx) * 3
                        sums[base] += weight * (pixel ushr 16 and 255)
                        sums[base + 1] += weight * (pixel ushr 8 and 255)
                        sums[base + 2] += weight * (pixel and 255)
                    }
                }
            }
        }
        val divisor = edge.toLong() * edge * 255
        val rgb = IntArray(sums.size) { ((sums[it] + divisor / 2) / divisor).toInt() }
        if (blur) {
            val tmp = IntArray(rgb.size)
            for (i in rgb.indices) {
                val x = i / 3 % size
                val l = if (x == 0) i else i - 3
                val r = if (x == size - 1) i else i + 3
                tmp[i] = (rgb[l] + 2 * rgb[i] + rgb[r] + 2) / 4
            }
            val stride = size * 3
            for (i in rgb.indices) {
                val t = if (i < stride) i else i - stride
                val b = if (i >= rgb.size - stride) i else i + stride
                rgb[i] = (tmp[t] + 2 * tmp[i] + tmp[b] + 2) / 4
            }
        }
        val bytes = ByteArray(size * size * 2)
        for (i in 0 until size * size) {
            val p = i * 3
            val packed = ((rgb[p] and 248) shl 8) or ((rgb[p + 1] and 252) shl 3) or (rgb[p + 2] ushr 3)
            bytes[2 * i] = packed.toByte()
            bytes[2 * i + 1] = (packed ushr 8).toByte()
        }
        return bytes
    }
}
