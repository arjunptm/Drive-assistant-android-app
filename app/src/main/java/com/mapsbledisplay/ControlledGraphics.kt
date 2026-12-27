package com.mapsbledisplay

import android.app.Notification
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.graphics.drawable.VectorDrawable
import android.os.Build
import android.widget.RemoteViews
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import kotlin.math.max

/** Controlled sessions only. Caller gates package and navigation eligibility before dispatch.
 * All operations, including reset and storage callbacks, run on one session writer. */
internal object ControlledGraphics {
    private const val MAPS = "com.google.android.apps.maps"
    private const val STYLE = "android.app.Notification\$ProgressStyle"
    private const val NS = "http://schemas.android.com/apk/res/android"
    private val encoded = linkedMapOf<String, ByteArray>()
    private val resources = mutableMapOf<Pair<Int, Int>, JSONObject>()

    fun reset() {
        encoded.clear()
        resources.clear()
    }

    // SDK 34 build. Only documented API 36 classes and public getters, no hidden access.
    private fun progressStyle(c: Context, n: Notification): Notification.Style? {
        if (Build.VERSION.SDK_INT < 36 || n.extras.getString(Notification.EXTRA_TEMPLATE) != STYLE) return null
        return Notification.Builder.recoverBuilder(c, n.clone()).style?.takeIf { it.javaClass.name == STYLE }
    }

    fun progress(c: Context, n: Notification): JSONObject {
        val row = JSONObject()
        try {
            if (Build.VERSION.SDK_INT < 36) return row.put("outcome", "apiBelow36")
            val style = progressStyle(c, n) ?: return row.put("outcome", "noProgressStyle")
            fun get(method: String): Any = style.javaClass.getMethod(method).invoke(style)!!
            fun numbers(list: String, type: String, getter: String): JSONArray {
                val items = get(list) as List<*>
                if (items.size > 4096) row.put("truncated", true)
                val values = JSONArray()
                for (item in items.take(4096)) {
                    require(item != null && item.javaClass.name == STYLE + "$" + type)
                    values.put(item.javaClass.getMethod(getter).invoke(item) as Int)
                }
                return values
            }
            row.put("value", get("getProgress")).put("max", get("getProgressMax"))
                .put("indeterminate", get("isProgressIndeterminate"))
                .put("segments", numbers("getProgressSegments", "Segment", "getLength"))
                .put("points", numbers("getProgressPoints", "Point", "getPosition"))
            return row.put("outcome", "read")
        } catch (_: Exception) {
            return row.put("outcome", "recoveryFailed")
        }
    }

    @Suppress("DEPRECATION")
    fun inspect(c: Context, n: Notification, save: (String, ByteArray) -> Unit): JSONArray {
        val results = JSONArray()
        fun source(name: String, value: () -> Any?) {
            val row = JSONObject().put("source", name).put("kind", "none")
            val data = try {
                read(c, row, value())
            } catch (_: Exception) {
                row.put("outcome", "decodeFailed")
                null
            }
            if (data != null) {
                // Do not mistake persistence failures for bad images.
                save(row.getString("id"), data)
                row.put("outcome", "saved")
            }
            results.put(row)
        }
        source("large") { n.getLargeIcon() }
        source("expanded") { n.extras.get(Notification.EXTRA_LARGE_ICON_BIG) }
        source("small") { n.smallIcon }
        source("legacyLarge") { n.extras.get(Notification.EXTRA_LARGE_ICON) }
        // BigPicture may contain a complete map, destination photo or promotional content.
        val picture = n.extras.containsKey(Notification.EXTRA_PICTURE) ||
            (Build.VERSION.SDK_INT >= 31 && n.extras.containsKey(Notification.EXTRA_PICTURE_ICON))
        if (picture) results.put(JSONObject().put("source", "picture").put("kind", "picture")
            .put("outcome", "notIsolated"))
        try {
            val style = progressStyle(c, n)
            if (style != null) for (role in listOf("Start", "Tracker", "End")) {
                source("progress$role") { style.javaClass.getMethod("getProgress" + role + "Icon").invoke(style) }
            }
        } catch (_: Exception) {
            results.put(JSONObject().put("source", "progress").put("kind", "style").put("outcome", "recoveryFailed"))
        }
        for ((name, view) in listOf("collapsed" to n.contentView, "expandedView" to n.bigContentView,
                "headsUp" to n.headsUpContentView)) {
            val row = JSONObject().put("source", name).put("kind", "layout")
            val literal = try { layout(c, view, row) } catch (_: Exception) {
                row.put("outcome", "layoutUnavailable")
                null
            }
            results.put(row)
            if (literal != null) source(name + "Static") { Icon.createWithResource(MAPS, literal) }
        }
        return results
    }

    // Static XML only. A RemoteViews action can replace any of these defaults.
    private fun layout(c: Context, view: RemoteViews?, row: JSONObject): Int? {
        if (view == null) return row.skip("absent")
        row.put("dynamic", "deferredUriActions")
        if (view.getPackage() != MAPS) return row.skip("foreignLayout")
        val res = c.packageManager.getResourcesForApplication(MAPS)
        row.put("layout", res.getResourceEntryName(view.layoutId))
        val ids = JSONArray()
        row.put("images", ids)
        var literal: Int? = null
        res.getLayout(view.layoutId).use { xml ->
            repeat(512) {
                when (xml.next()) {
                    XmlPullParser.END_DOCUMENT -> {
                        row.put("outcome", "staticOnly")
                        return literal
                    }
                    XmlPullParser.START_TAG -> if (xml.name.endsWith("ImageView")) {
                        if (ids.length() >= 32) return row.skip("layoutLimit")
                        val id = xml.getAttributeResourceValue(NS, "id", 0)
                        val name = if (id == 0) "unnamed" else res.getResourceEntryName(id)
                        ids.put(name)
                        if (name.startsWith("nav_notification_icon") || name == "right_icon") {
                            row.put("candidate", name)
                            val label = xml.getAttributeResourceValue(NS, "contentDescription", 0)
                            if (label != 0 && res.getResourceTypeName(label) == "string")
                                row.put("staticDescription", res.getString(label).take(512))
                            literal = xml.getAttributeResourceValue(NS, "src", 0).takeIf { it != 0 }
                        }
                    }
                }
            }
        }
        return row.skip("layoutLimit")
    }

    private fun JSONObject.skip(reason: String): Nothing? {
        put("outcome", reason)
        return null
    }

    private fun read(c: Context, row: JSONObject, value: Any?): ByteArray? {
        if (value == null) return row.skip("absent")
        if (value is Bitmap) {
            row.put("kind", "bitmap")
            return bitmap(row, value)
        }
        if (value !is Icon || Build.VERSION.SDK_INT < 28) return row.skip("unsupported")
        row.put("iconType", value.type)
        when (value.type) {
            Icon.TYPE_RESOURCE -> {
                row.put("kind", "resource")
                if (value.resPackage != MAPS) return row.skip("foreignResource")
                return resource(c.packageManager.getResourcesForApplication(MAPS), row, value.resId)
            }
            Icon.TYPE_BITMAP, Icon.TYPE_ADAPTIVE_BITMAP -> {
                row.put("kind", if (value.type == Icon.TYPE_BITMAP) "bitmapIcon" else "adaptiveForeground")
                val d = value.loadDrawable(c) ?: return row.skip("unavailable")
                val layer = if (d is AdaptiveIconDrawable) d.foreground else d
                if (layer !is BitmapDrawable) return row.skip("unsupportedLayer")
                row.put("intrinsicWidth", layer.intrinsicWidth).put("intrinsicHeight", layer.intrinsicHeight)
                return bitmap(row, layer.bitmap)
            }
            else -> return row.skip("uriDataOrUnknown")
        }
    }

    private fun resource(res: Resources, row: JSONObject, id: Int): ByteArray? {
        val key = id to res.configuration.hashCode()
        val cached = resources[key]
        if (cached != null) encoded[cached.getString("id")]?.let { data ->
            for (field in cached.keys()) if (field != "source") row.put(field, cached.get(field))
            return data
        }
        val name = res.getResourceEntryName(id)
        if (res.getResourcePackageName(id) != MAPS || res.getResourceTypeName(id) != "drawable" ||
            Regex("avatar|account|profile|launcher|photo", RegexOption.IGNORE_CASE).containsMatchIn(name))
            return row.skip("unrelatedResource")
        row.put("resource", name)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inScaled = false }
        BitmapFactory.decodeResource(res, id, options)
        val image = if (options.outWidth > 0) {
            if (!sized(options.outWidth, options.outHeight)) return row.skip("size")
            options.inJustDecodeBounds = false
            BitmapFactory.decodeResource(res, id, options) ?: return row.skip("unavailable")
        } else {
            val vector = res.getXml(id).use { xml -> xml.nextTag() == XmlPullParser.START_TAG && xml.name == "vector" }
            if (!vector) return row.skip("unsupportedDrawable")
            val d = res.getDrawable(id, null) as? VectorDrawable ?: return row.skip("unsupportedDrawable")
            val w = d.intrinsicWidth
            val h = d.intrinsicHeight
            if (w <= 0 || h <= 0) return row.skip("size")
            row.put("kind", "vector").put("intrinsicWidth", w).put("intrinsicHeight", h)
            val scale = 256.0 / max(w, h)
            val b = Bitmap.createBitmap(max(1, (w * scale).toInt()), max(1, (h * scale).toInt()), Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, b.width, b.height)
            d.draw(Canvas(b))
            b
        }
        return try {
            val data = bitmap(row, image)
            if (data != null && resources.size < 32) resources[key] = row
            data
        } finally { image.recycle() }
    }

    private fun bitmap(row: JSONObject, raw: Bitmap): ByteArray? {
        val w = raw.width
        val h = raw.height
        row.put("width", w).put("height", h).put("rendered", row.optString("kind") == "vector")
        if (!sized(w, h)) return row.skip("size")
        // getPixels provides straight, 8-bit sRGB. Never recycle a notification-owned bitmap.
        row.put("convertedToSrgb", raw.colorSpace?.isSrgb == false)
        val readable = if (raw.config == Bitmap.Config.HARDWARE)
            raw.copy(Bitmap.Config.ARGB_8888, false) ?: return row.skip("unreadable") else raw
        val pixels = try { readable.pixels() } finally { if (readable !== raw) readable.recycle() }
        val reason = reject(w, h, pixels)
        if (reason != null) return row.skip(reason)
        val id = IconPolicy.id(w, h, pixels)
        row.put("id", id).put("alpha", pixels.any { it ushr 24 != 255 })
        encoded[id]?.let { return it }
        val png = IconPolicy.png(w, h, pixels)
        if (png.size <= 256 * 1024) {
            if (encoded.size >= 8) encoded.remove(encoded.keys.first())
            encoded[id] = png
        }
        return png
    }

    private fun sized(w: Int, h: Int) = w in 1..1024 && h in 1..1024

    // No arrow, alpha, palette or semantic requirement. Guard high-entropy photographic
    // content using the fraction of ink sharing flat regions and coarse color bins.
    fun reject(w: Int, h: Int, pixels: IntArray): String? {
        if (!sized(w, h) || w * h != pixels.size) return "size"
        val bins = IntArray(4096)
        var ink = 0
        var flat = 0
        var dominant = 0
        for ((i, p) in pixels.withIndex()) {
            if (p ushr 24 < 16) continue
            ink++
            if (i % w > 0 && p == pixels[i-1]) flat++
            val bin = ((p shr 12) and 0xf00) or ((p shr 8) and 0xf0) or ((p shr 4) and 0xf)
            dominant = max(dominant, ++bins[bin])
        }
        if (ink == 0) return "empty"
        if (dominant * 5 < ink && flat * 6 < ink) return "possiblePhoto"
        return null
    }
}
