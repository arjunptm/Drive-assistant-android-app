package com.mapsbledisplay

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import java.io.File
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal object IconDiscovery {
    val worker = ScheduledThreadPoolExecutor(1)
    private val generation = AtomicLong()
    private val busy = AtomicBoolean()
    private var last = -1000L
    private var library: IconLibrary? = null
    private val temporary = linkedMapOf<String, Sample>()
    private var accepted = 0
    private var rejected = 0
    private var full = false

    private fun prefs(c: Context) = c.getSharedPreferences("icon_discovery", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("enabled", IconPolicy.enabledDefault)
    fun store(c: Context) = library ?: IconLibrary(File(c.noBackupFilesDir, "icons-v1")).also { library = it }

    fun invalidate() {
        generation.incrementAndGet()
        worker.execute { temporary.clear() }
    }

    fun setEnabled(c: Context, value: Boolean) {
        prefs(c).edit().putBoolean("enabled", value).apply()
        invalidate()
        worker.execute { runCatching { library?.flush() } }
    }

    // Called from listener main thread. Drop busy samples instead of queueing notifications.
    fun inspect(context: Context, sbn: StatusBarNotification, journey: Boolean) {
        val c = context.applicationContext
        val collect = enabled(c)
        if ((!collect && !journey) || !NavigationSession.acceptsProvider(sbn.packageName) || !sbn.isOngoing) return
        val now = SystemClock.elapsedRealtime()
        if (now - last < 750 || !busy.compareAndSet(false, true)) return
        last = now
        val epoch = generation.get()
        val journeyEpoch = FieldDiagnostics.epoch
        worker.execute {
            try {
                if (epoch != generation.get()) return@execute
                val note = sbn.notification
                val extras = note.extras
                if (!IconPolicy.candidate(sbn.packageName, true, note.category,
                        extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
                        extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString())) return@execute
                fun check(source: String, value: () -> Any?) {
                    if (epoch != generation.get()) return
                    var kind = "other"
                    val outcome = try {
                        val graphic = value()
                        kind = representation(graphic)
                        when {
                            graphic == null -> "absent"
                            kind == "other" || kind == "adaptive" -> "unsupported"
                            else -> extract(c, source, kind, graphic, epoch, collect && note.category == "navigation")
                        }
                    } catch (_: Exception) { "error" }
                    if (generation.get() != epoch) return
                    if (journey) FieldDiagnostics.graphic(c, source+"_"+kind+"_"+outcome, journeyEpoch)
                    if (collect && outcome != "absent") {
                        if (outcome == "saved" || outcome == "duplicate") accepted++ else rejected++
                        if (outcome == "full") full = true
                    }
                }
                check("large") { note.getLargeIcon() }
                @Suppress("DEPRECATION")
                check("expanded") { extras.get(Notification.EXTRA_LARGE_ICON_BIG) }
            } catch (_: Exception) {
                // Malformed framework parcel. No content or exception logging.
            } finally { busy.set(false) }
        }
    }

    private fun representation(value: Any?) = when {
        value is Bitmap -> "bitmap"
        value !is Icon || Build.VERSION.SDK_INT < 28 -> "other"
        value.type == Icon.TYPE_BITMAP -> "bitmap"
        value.type == Icon.TYPE_RESOURCE -> "resource"
        value.type == Icon.TYPE_ADAPTIVE_BITMAP -> "adaptive"
        else -> "other"
    }

    private fun resource(c: Context, icon: Icon): Bitmap? {
        if (Build.VERSION.SDK_INT < 28 || !NavigationSession.acceptsProvider(icon.resPackage)) return null
        val res = c.packageManager.getResourcesForApplication(icon.resPackage)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inScaled = false }
        BitmapFactory.decodeResource(res, icon.resId, options)
        if (!IconPolicy.sized(options.outWidth, options.outHeight) || options.outMimeType != "image/png") return null
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeResource(res, icon.resId, options)
    }

    private fun extract(c: Context, source: String, kind: String, graphic: Any, epoch: Long, auto: Boolean): String {
        val raw = when {
            graphic is Bitmap -> graphic
            kind == "resource" -> resource(c, graphic as Icon)
            else -> ((graphic as Icon).loadDrawable(c) as? BitmapDrawable)?.bitmap
        } ?: return "unsupported"
        try {
            val w = raw.width
            val h = raw.height
            if (!IconPolicy.sized(w, h)) return "size"
            if (raw.colorSpace?.isSrgb != true) return "unsupported"
            // Read the decoded pixels, ignoring density scaling and drawable tint.
            val copy = raw.copy(Bitmap.Config.ARGB_8888, false) ?: return "error"
            try {
                val pixels = copy.pixels()
                val verdict = IconPolicy.screen(w, h, pixels)
                if (verdict != "eligible" && verdict != "review") return verdict
                if (epoch != generation.get() || !enabled(c)) return verdict
                val id = IconPolicy.id(w, h, pixels)
                val db = store(c)
                if (epoch != generation.get() || !enabled(c)) return verdict
                if (db.encounter(id)) return "duplicate"
                val held = temporary[id]
                if (held != null) {
                    temporary[id] = held.copy(count = (held.count + 1).coerceAtMost(1_000_000))
                    return "review"
                }
                val s = Sample(id, source, kind, w, h, "pending", 1, IconPolicy.png(w, h, pixels))
                if (generation.get() != epoch || !enabled(c)) return verdict
                if (verdict == "eligible" && auto && kind == "bitmap") return if (db.save(s)) "saved" else "full"
                if (temporary.size >= 8) return "full"
                temporary[id] = s
                val token = java.lang.ref.WeakReference(s.png)
                worker.schedule({ if (temporary[id]?.png === token.get()) temporary.remove(id) }, 2, TimeUnit.HOURS)
                return "review"
            } finally { copy.recycle() }
        } finally { if (kind == "resource") raw.recycle() }
    }

    fun summary(c: Context): String {
        val db = store(c)
        db.flush()
        return buildString {
            appendLine("Discovery " + if (enabled(c)) "ON" else "OFF")
            appendLine("Stored "+db.items.size+"/64 · "+db.bytes/1024+" / 4096 KiB")
            appendLine("Pending desktop review "+db.items.values.count { it.review == "pending" })
            appendLine("Temporary "+temporary.size+"/8 (up to 2 hours)")
            appendLine("This process · stored or matched $accepted · other attempts $rejected")
            if (db.damaged) appendLine("Damaged library. Export valid entries before clearing.")
            if (full || db.items.size >= 64) appendLine("Capacity reached. Review or export and clear.")
            append("Parked use only. Temporary candidates require approval. Check for labels before export. Export includes journey diagnostics. Choose local device storage only.")
        }
    }

    fun next() = temporary.values.firstOrNull()

    fun review(c: Context, id: String, save: Boolean) {
        val s = checkNotNull(temporary[id])
        if (save) check(enabled(c) && store(c).save(s.copy(review = "confirmed")))
        temporary.remove(id)
        full = false
    }

    fun clear(c: Context) {
        temporary.clear()
        accepted = 0
        rejected = 0
        full = false
        store(c).clear()
    }
}
