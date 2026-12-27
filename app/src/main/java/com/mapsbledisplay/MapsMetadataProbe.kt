package com.mapsbledisplay

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.service.notification.StatusBarNotification

/** A short, explicitly armed inspection. Only aggregate metadata counts survive each event. */
internal class MapsMetadataProbe(private val context: Context) {
    private val fields = linkedMapOf(
        "title" to Notification.EXTRA_TITLE,
        "text" to Notification.EXTRA_TEXT,
        "bigText" to Notification.EXTRA_BIG_TEXT,
        "subText" to Notification.EXTRA_SUB_TEXT,
        "summaryText" to Notification.EXTRA_SUMMARY_TEXT,
        "infoText" to Notification.EXTRA_INFO_TEXT,
        "textLines" to Notification.EXTRA_TEXT_LINES
    )
    private val fieldTypes = fields.mapValues { IntArray(3) }
    private val categories = IntArray(4)
    private val icons = sortedMapOf<Int, Int>()
    private var lastShape: Int? = null
    private var samples = 0
    private var initial = 0
    private var removed = 0
    private var ongoing = 0
    private var recognized = 0
    private var statusOnly = 0
    private var iconPresent = 0
    private var rendered = 0
    private var usableShape = 0
    private var darkShape = 0
    private var changedShape = 0
    private var running = true

    fun sample(sbn: StatusBarNotification, existing: Boolean = false) {
        if (!running || samples + removed >= MAX_EVENTS) return
        samples++
        if (existing) initial++
        if (sbn.isOngoing) ongoing++
        val note = sbn.notification
        categories[when (note.category) {
            "navigation" -> 0
            "service" -> 1
            null -> 2
            else -> 3
        }]++
        @Suppress("DEPRECATION")
        for ((label, key) in fields) {
            val value = note.extras.get(key)
            val kind = when (value) {
                null -> 0
                is CharSequence -> 1
                else -> 2
            }
            fieldTypes.getValue(label)[kind]++
        }
        val title = note.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (note.extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: note.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString()
        if (NavParser.isStatusOnly(title, text)) statusOnly++
        // Exercise the actual conservative classifier without changing the live session.
        if (NavigationSession().update("probe", sbn.isOngoing, note.category, title, text) != null) recognized++
        if (sbn.isOngoing && note.category in setOf("navigation", "service")) inspectIcon(note)
        if (samples + removed >= MAX_EVENTS) stop()
    }

    fun removal() {
        if (!running || samples + removed >= MAX_EVENTS) return
        removed++
        if (samples + removed >= MAX_EVENTS) stop()
    }

    private fun inspectIcon(note: Notification) {
        val icon = note.getLargeIcon() ?: return
        iconPresent++
        val type = if (Build.VERSION.SDK_INT >= 28) icon.type else 0
        icons[type] = (icons[type] ?: 0) + 1
        if (Build.VERSION.SDK_INT < 28 || type != android.graphics.drawable.Icon.TYPE_BITMAP) return
        try {
            val drawable = icon.loadDrawable(context) ?: return
            val bitmap = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
            try {
                drawable.setBounds(0, 0, ICON_SIZE, ICON_SIZE)
                drawable.draw(Canvas(bitmap))
                rendered++
                val pixels = IntArray(ICON_SIZE * ICON_SIZE)
                bitmap.getPixels(pixels, 0, ICON_SIZE, 0, 0, ICON_SIZE, ICON_SIZE)
                // Match the upstream monochrome extraction's light/dark shape criterion.
                val opaque = pixels.count { Color.alpha(it) > 96 }
                val bright = pixels.count { Color.alpha(it) > 96 && luminance(it) > 40 }
                val shapeOnly = opaque > 0 && bright * 10 < opaque
                if (shapeOnly) darkShape++
                val mask = BooleanArray(pixels.size) {
                    Color.alpha(pixels[it]) > 96 && (shapeOnly || luminance(pixels[it]) > 40)
                }
                val count = mask.count { it }
                if (count in 1 until mask.size) {
                    usableShape++
                    val shape = mask.contentHashCode()
                    if (lastShape != null && lastShape != shape) changedShape++
                    lastShape = shape
                }
            } finally {
                bitmap.recycle()
            }
        } catch (_: RuntimeException) {
            // A bad or inaccessible drawable is a failed render, with no content log.
        }
    }

    private fun luminance(pixel: Int) = (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3

    fun stop() {
        running = false
        lastShape = null
    }

    fun report(): String = buildString {
        appendLine("Maps samples: $samples (initial: $initial), removals: $removed")
        appendLine("Ongoing: $ongoing; conservative guidance matches: $recognized; status-only: $statusOnly")
        appendLine("Category navigation/service/absent/other: ${categories.joinToString("/")}")
        appendLine("Field counts (absent/text/other type):")
        for ((label, counts) in fieldTypes) appendLine("$label: ${counts.joinToString("/")}")
        appendLine("Large icons present/rendered/nonblank shape: $iconPresent/$rendered/$usableShape")
        appendLine("Dark shape criterion: $darkShape; successive shape changes: $changedShape")
        appendLine("Android icon type codes and counts: ${icons.entries.joinToString { "${it.key}=${it.value}" }}")
        append("Only aggregate counts. Shape presence does not establish a maneuver's meaning.")
    }

    companion object {
        private const val ICON_SIZE = 40
        private const val MAX_EVENTS = 40
    }
}
