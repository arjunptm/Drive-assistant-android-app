package com.mapsbledisplay

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.appcompat.app.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Private, manually armed phone-only diagnostic. No BLE, notification reads or export. */
internal object AlbumCheck {
    private var active: Run? = null
    private var last: String? = null

    fun show(context: Context) {
        val dialog = AlertDialog.Builder(context).setTitle("Album artwork check")
            .setNegativeButton("Close", null)
        if (active != null) {
            dialog.setMessage("Checking YouTube Music. Stop after switching tracks to see counts.")
                .setPositiveButton("Stop and view") { _, _ -> stop(); show(context) }
        } else {
            val note = "While parked, play YouTube Music, start this two-minute check and switch tracks. " +
                "The app checks artwork in memory. Only counts, image formats, dimensions and delay " +
                "are shown. No listening history or images are saved or sent. Starting resets counts."
            dialog.setMessage(last?.let { "$it\n\n$note" } ?: note)
                .setPositiveButton("Start") { _, _ ->
                    if (active != null) return@setPositiveButton
                    if (!MapsNotificationListenerService.mediaAllowed) {
                        last = "Notification listener unavailable."
                    } else {
                        last = null
                        val run = Run(context.applicationContext)
                        active = run
                        run.start()
                    }
                    show(context)
                }
        }
        dialog.show()
    }

    fun stop() {
        val run = active ?: return
        active = null
        last = run.stop()
    }

    private class Work(val id: Long, val metadata: MediaMetadata?, val at: Long)

    private class Run(context: Context) {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val component = ComponentName(context, MapsNotificationListenerService::class.java)
        val main = Handler(Looper.getMainLooper())
        val scope = MainScope()
        val study = AlbumStudy()
        val callbacks = linkedMapOf<MediaController, MediaController.Callback>()
        val sessions = MediaSessionManager.OnActiveSessionsChangedListener { bind(it.orEmpty()) }
        val timeout = Runnable { if (active === this) stopCurrent() }
        val until = SystemClock.elapsedRealtime() + 120_000
        var selected: MediaController? = null
        var identity: List<Any?>? = null
        var pending: Work? = null
        var busy = false
        var interrupted = false

        private fun stopCurrent() = AlbumCheck.stop()

        private fun guarded(block: () -> Unit) {
            if (active !== this) return
            if (SystemClock.elapsedRealtime() >= until) return stopCurrent()
            try {
                if (MapsNotificationListenerService.mediaAllowed) return block()
            } catch (_: RuntimeException) {
                // Listener revoked or malformed remote data. Never log the payload.
            }
            interrupted = true
            stopCurrent()
        }

        fun start() = guarded {
            main.postDelayed(timeout, 120_000)
            manager.addOnActiveSessionsChangedListener(sessions, component, main)
            bind(manager.getActiveSessions(component))
        }

        private fun unbind() {
            callbacks.forEach { (c, cb) ->
                try { c.unregisterCallback(cb) } catch (_: RuntimeException) { }
            }
            callbacks.clear()
        }

        fun stop(): String {
            main.removeCallbacks(timeout)
            try { manager.removeOnActiveSessionsChangedListener(sessions) } catch (_: RuntimeException) { }
            unbind()
            invalidate()
            scope.cancel()
            return (if (interrupted) "Session access interrupted.\n" else "") + study.report()
        }

        private fun invalidate() {
            pending = null
            identity = null
            study.invalidate()
            selected = null
        }

        private fun bind(list: List<MediaController>): Unit = guarded {
            unbind()
            list.filter { it.packageName == "com.google.android.apps.youtube.music" }.forEach { c ->
                val cb = object : MediaController.Callback() {
                    override fun onMetadataChanged(metadata: MediaMetadata?) = guarded {
                        if (callbacks[c] === this && c === selected) sample(metadata)
                    }
                    override fun onPlaybackStateChanged(state: PlaybackState?) = guarded {
                        if (callbacks[c] === this) pick()
                    }
                    override fun onSessionDestroyed() = guarded {
                        if (callbacks[c] === this) {
                            callbacks.remove(c)
                            c.unregisterCallback(this)
                            pick()
                        }
                    }
                }
                callbacks[c] = cb
                c.registerCallback(cb, main)
            }
            pick()
        }

        private fun pick() {
            val c = callbacks.keys.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: callbacks.keys.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }
            if (selected === c) return
            if (selected?.sessionToken != c?.sessionToken) invalidate()
            selected = c
            if (c != null) sample(c.metadata)
        }

        // Use just the latest item for equality in RAM. Never write it into the report.
        private fun sample(md: MediaMetadata?) {
            val next = md?.let {
                listOf(it.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                    it.getString(MediaMetadata.METADATA_KEY_TITLE),
                    it.getString(MediaMetadata.METADATA_KEY_ARTIST),
                    it.getString(MediaMetadata.METADATA_KEY_ALBUM),
                    it.getLong(MediaMetadata.METADATA_KEY_DURATION))
            }
            val now = SystemClock.elapsedRealtime()
            val id = study.begin(identity == null || identity != next, now)
            identity = next
            pending = Work(id, md, now)
            if (busy) return
            busy = true
            scope.launch {
                while (true) {
                    val work = pending ?: break
                    pending = null
                    val result = withContext(Dispatchers.Default) {
                        try {
                            work.metadata?.let { read(it) { study.current(work.id) } }
                        } catch (_: RuntimeException) { null }
                        catch (_: OutOfMemoryError) { null }
                    }
                    guarded { study.finish(work.id, result, work.at) }
                }
                busy = false
            }
        }
    }

    internal fun read(md: MediaMetadata, current: () -> Boolean): AlbumResult {
        val art = MediaMetadata.METADATA_KEY_ART
        val album = MediaMetadata.METADATA_KEY_ALBUM_ART
        val icon = MediaMetadata.METADATA_KEY_DISPLAY_ICON
        val fields = listOf(art, album, icon, null).map {
            try {
                (if (it == null) md.description.iconBitmap else md.getBitmap(it))
                    ?.takeUnless { bitmap -> bitmap.isRecycled }?.let(::Source)
            } catch (_: RuntimeException) { null }
        }
        val uris = listOf(md.containsKey(MediaMetadata.METADATA_KEY_ART_URI),
            md.containsKey(MediaMetadata.METADATA_KEY_ALBUM_ART_URI),
            md.containsKey(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI),
            md.description.iconUri != null)
        return extractAlbum(fields, uris, current)
    }

    private class Source(val raw: Bitmap) : AlbumSource {
        override val width = raw.width
        override val height = raw.height
        override val format = raw.config?.name ?: "unknown"

        override fun encode(current: () -> Boolean): ByteArray? {
            if (raw.isRecycled || raw.config == Bitmap.Config.ALPHA_8 || !current()) return null
            val pixels = if (raw.config == Bitmap.Config.HARDWARE) {
                if (width * height > 1024 * 1024) return null
                raw.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            } else raw
            return try {
                val version = pixels.generationId
                AlbumPixels.sample(width, height, 16, true) { x, y, row ->
                    if (!current()) throw IllegalStateException()
                    pixels.getPixels(row, 0, row.size, x, y, row.size, 1)
                }.takeIf { !pixels.isRecycled && pixels.generationId == version }
            } finally {
                if (pixels !== raw) pixels.recycle()
            }
        }
    }
}
