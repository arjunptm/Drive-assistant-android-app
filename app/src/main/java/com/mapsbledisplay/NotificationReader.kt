package com.mapsbledisplay

import android.app.Notification
import android.os.Build

/** Read the standard extras independently. Optional auxiliary fields never drive the arrow. */
internal object NotificationReader {
    @Suppress("DEPRECATION")
    fun fields(note: Notification, survey: Boolean): GuidanceFields {
        val extras = note.extras
        var malformed = false
        fun read(raw: Any?, core: Boolean = true): String? {
            if (raw == null) return null
            if (raw !is CharSequence || raw.length > 512) {
                if (core) malformed = true
                return null
            }
            return raw.toString()
        }
        fun aux(key: String) = if (survey) try { read(extras.get(key), false) }
            catch (_: RuntimeException) { null } else null
        val lines = if (survey) try {
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.take(4)?.map { read(it, false) }.orEmpty()
        } catch (_: RuntimeException) { emptyList() } else emptyList()
        return GuidanceFields(
            read(extras.get(Notification.EXTRA_TITLE)), read(extras.get(Notification.EXTRA_TEXT)),
            read(extras.get(Notification.EXTRA_BIG_TEXT)), read(extras.get(Notification.EXTRA_TITLE_BIG)),
            aux(Notification.EXTRA_SUB_TEXT), aux(Notification.EXTRA_SUMMARY_TEXT),
            aux(Notification.EXTRA_INFO_TEXT), lines, malformed
        )
    }

    @Suppress("DEPRECATION")
    fun format(note: Notification): Format {
        val extras = note.extras
        val progress = Progress.read(extras.get(Notification.EXTRA_PROGRESS),
            extras.get(Notification.EXTRA_PROGRESS_MAX), extras.get(Notification.EXTRA_PROGRESS_INDETERMINATE))
        val template = when (extras.get(Notification.EXTRA_TEMPLATE)) {
            null -> "none"
            "android.app.Notification\$ProgressStyle" -> "progress"
            "android.app.Notification\$BigTextStyle" -> "big"
            else -> "other"
        }
        return Format(note.getLargeIcon() != null, extras.get(Notification.EXTRA_LARGE_ICON_BIG) != null,
            note.contentView != null, note.bigContentView != null, template, progress,
            if (Build.VERSION.SDK_INT >= 31) GuidanceFields.shape(
                extras.getCharSequence(Notification.EXTRA_PICTURE_CONTENT_DESCRIPTION)
                    ?.takeIf { it.length <= 512 }?.toString()) else Shape.Absent)
    }
}
