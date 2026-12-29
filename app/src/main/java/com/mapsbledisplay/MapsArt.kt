package com.mapsbledisplay

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.os.Build

/** Only called after package, ownership and command validation. No resource,
 * URI, RemoteViews, picture or arbitrary extras fallback. */
internal object MapsArt {
    fun read(context: Context, note: Notification): ByteArray? {
        if (Build.VERSION.SDK_INT < 28 || note.category != "navigation") return null
        return try {
            if (note.extras.getString(Notification.EXTRA_TEMPLATE) != "android.app.Notification\$ProgressStyle" ||
                !ControlledFields.hasExit(note)) return null
            fun pixels(icon: Icon?, side: Int): IntArray? {
                if (icon == null || icon.type != Icon.TYPE_BITMAP) return null
                val raw = (icon.loadDrawable(context) as? BitmapDrawable)?.bitmap ?: return null
                if (raw.width != side || raw.height != side || !raw.hasAlpha()) return null
                val data = if (raw.config == Bitmap.Config.HARDWARE)
                    raw.copy(Bitmap.Config.ARGB_8888, false) ?: return null else raw
                return try {
                    IntArray(side * side).also { data.getPixels(it, 0, side, 0, 0, side, side) }
                } finally { if (data !== raw) data.recycle() }
            }
            val small = pixels(note.smallIcon, ArtCodec.SIDE) ?: return null
            val large = pixels(note.getLargeIcon(), ArtCodec.OTHER) ?: return null
            ArtCodec.pair(small, large)
        } catch (_: RuntimeException) { null }
    }
}
