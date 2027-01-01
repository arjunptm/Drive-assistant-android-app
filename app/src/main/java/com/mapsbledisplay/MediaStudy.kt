package com.mapsbledisplay

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.Rating
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Release only, owned by the main thread. No player commands or watch dependencies. */
internal object MediaStudy {
    private var run: Study? = null
    private var summary = "Off"
    var report: String? = null
        private set
    val active get() = run != null
    fun status() = run?.status() ?: summary

    fun start(context: Context) {
        if (active || BuildConfig.DEBUG || !MapsNotificationListenerService.mediaAllowed) return
        val next = Study(context.applicationContext)
        report = null
        run = next
        next.start()
    }

    fun stop(reason: String = "Stopped") {
        val old = run ?: return
        run = null
        old.close()
        summary = reason + "\n" + old.status()
        report = summary + "\n" + old.events.export()
    }

    fun posted(note: StatusBarNotification) { run?.notice(note) }

    private class Study(context: Context) {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val component = ComponentName(context, MapsNotificationListenerService::class.java)
        val main = Handler(Looper.getMainLooper())
        val scope = MainScope()
        val events = EventWindow()
        val started = SystemClock.elapsedRealtime()
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        private var stopTarget: (() -> Unit)? = null
        val sources = mutableMapOf<MediaSession.Token, Watch>()
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { bind(it.orEmpty()) }
        val expire = Runnable { if (run === this) stop("30 min limit") }
        val records = SourceApp.values().associateWith { Counts() }
        var serial = 0
        var owner: Watch? = null
        @Volatile var generation = 0L
        var pending: Runnable? = null
        var busy = false
        var skipped = 0

        private class Counts {
            var samples = 0
            var starts = 0
            var tiles = 0
            var notes = 0
            var last = "No sample"
        }

        fun status() = buildString {
            appendLine("Selected · ${owner?.source?.label ?: "none or uncertain"}")
            for ((provider, count) in records) {
                appendLine("\n${provider.label} · ${count.samples} updates")
                appendLine("${count.starts} boundaries · ${count.tiles} tiles · ${count.notes} notices")
                appendLine(count.last)
            }
            append("Art superseded $skipped · older rows omitted ${events.dropped}")
        }

        fun log(row: String) = events.add("${SystemClock.elapsedRealtime() - started} $row")

        fun guarded(block: () -> Unit) {
            if (run !== this) return
            if (SystemClock.elapsedRealtime() - started >= 1_800_000) return stop("30 min limit")
            if (!MapsNotificationListenerService.mediaAllowed) return stop("Listener lost")
            try { block() } catch (_: RuntimeException) { stop("Observation interrupted") }
        }

        fun start() = guarded {
            main.postDelayed(expire, 1_800_000)
            manager.addOnActiveSessionsChangedListener(listener, component, main)
            bind(manager.getActiveSessions(component))
            if (Build.VERSION.SDK_INT >= 33 && run === this) watchTarget()
        }

        @androidx.annotation.RequiresApi(33)
        private fun watchTarget() {
            val target = MediaSessionManager.OnMediaKeyEventSessionChangedListener { _, _ ->
                guarded { pick(null, false) }
            }
            try {
                manager.addOnMediaKeyEventSessionChangedListener({ main.post(it) }, target)
                stopTarget = { manager.removeOnMediaKeyEventSessionChangedListener(target) }
            } catch (_: SecurityException) { log("target-listener unavailable") }
        }

        fun close() {
            main.removeCallbacks(expire)
            generation++
            pending = null
            scope.cancel()
            try { stopTarget?.invoke() } catch (_: RuntimeException) { }
            stopTarget = null
            try { manager.removeOnActiveSessionsChangedListener(listener) } catch (_: RuntimeException) { }
            sources.values.forEach { it.unregister() }
            sources.clear()
        }

        fun notice(sbn: StatusBarNotification) {
            val provider = SourceApp.from(sbn.packageName) ?: return
            guarded {
                val n = sbn.notification
                @Suppress("DEPRECATION")
                val token = n.extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
                val match = sources[token]?.takeIf { it.source == provider }
                if (match == null && n.category != Notification.CATEGORY_TRANSPORT) return@guarded
                val actions = n.actions.orEmpty()
                val thumbs = if (Build.VERSION.SDK_INT >= 28) actions.count {
                    it.semanticAction == Notification.Action.SEMANTIC_ACTION_THUMBS_UP
                } else -1
                records.getValue(provider).notes++
                log("notice $provider s=${match?.id} actions=${actions.size} thumbsUp=$thumbs")
            }
        }

        fun bind(list: List<MediaController>) = guarded {
            val supported = list.filter { SourceApp.from(it.packageName) != null }
            val tokens = supported.map { it.sessionToken }.toSet()
            for (token in sources.keys.toList()) if (token !in tokens) sources.remove(token)?.unregister()
            for (c in supported) if (c.sessionToken !in sources) {
                val w = Watch(c, checkNotNull(SourceApp.from(c.packageName)), ++serial)
                sources[c.sessionToken] = w
                c.registerCallback(w, main)
            }
            pick(null, true)
        }

        inner class Watch(val c: MediaController, val source: SourceApp, val id: Int) : MediaController.Callback() {
            val model = ItemEvidence()
            var updates = 0
            var queue: Long? = null
            fun unregister() {
                try { c.unregisterCallback(this) } catch (_: RuntimeException) { }
            }
            private fun current(block: () -> Unit) = guarded {
                if (sources[c.sessionToken] === this) block()
            }
            override fun onSessionDestroyed() = current {
                sources.remove(c.sessionToken)
                unregister()
                pick(null, true)
            }
            override fun onMetadataChanged(metadata: MediaMetadata?) = current { pick(this, true) }
            override fun onPlaybackStateChanged(state: PlaybackState?) = current { pick(this, false) }
        }

        private fun phase(p: PlaybackState?) = when (p?.state) {
            PlaybackState.STATE_PLAYING -> Phase.Playing
            PlaybackState.STATE_PAUSED -> Phase.Paused
            PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING -> Phase.Buffering
            else -> Phase.Other
        }

        fun pick(trigger: Watch?, metadata: Boolean) {
            val states = sources.values.associateWith { it.c.playbackState }
            val target = if (Build.VERSION.SDK_INT >= 33) try {
                manager.mediaKeyEventSession
            } catch (_: SecurityException) { null } else null
            val foreign = target != null && !sources.containsKey(target)
            val list = states.map { Candidate(it.key.id, phase(it.value)) }
            val preferred = chooseMedia(list, owner?.id, foreign)
            val chosen = alignedOwner(preferred, sources[target]?.id)
            val next = states.keys.firstOrNull { it.id == chosen }
            val replacement = next !== owner
            if (replacement) {
                generation++
                if (pending != null) skipped++
                pending = null
                owner?.model?.lostOwnership()
                owner = next
            }
            log("select s=$chosen preferred=$preferred key=${sources[target]?.id} outside=$foreign states=" +
                list.joinToString(",") { "${it.session}:${it.phase}" })
            if (next != null && (replacement || trigger == null || next === trigger))
                sample(next, states[next], replacement || metadata)
        }

        private fun sample(w: Watch, p: PlaybackState?, metadata: Boolean) {
            val md = w.c.metadata
            val queue = p?.activeQueueItemId?.takeIf { it >= 0 }
            val duration = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
            val now = SystemClock.elapsedRealtime()
            val model = w.model
            val inspect = metadata || w.queue != queue
            if (inspect) {
                w.queue = queue
                fun field(key: String) = md?.getString(key)?.takeIf { it.isNotBlank() }
                val clues = md?.let {
                    val ad = "android.media.metadata.ADVERTISEMENT"
                    Clues(field(MediaMetadata.METADATA_KEY_MEDIA_ID), queue,
                        field(MediaMetadata.METADATA_KEY_TITLE), field(MediaMetadata.METADATA_KEY_ARTIST),
                        field(MediaMetadata.METADATA_KEY_ALBUM), duration,
                        if (it.containsKey(ad)) it.getLong(ad) != 0L else null)
                }
                val before = model.item
                val change = model.update(clues)
                val stats = records.getValue(w.source)
                if (model.item != before) stats.starts++
                val item = "${w.source} s=${w.id} i=${model.item} m=${model.revision}"
                log("$item $change fields=${clues?.flags()} adHint=${clues?.ad}")
                val ticket = ++generation
                if (pending != null) skipped++
                pending = null
                if (md != null && change != Change.Gap) enqueue(ticket, md, model, stats, item)
            }
            val clock = ObservationClock(p?.position ?: -1, duration, p?.playbackSpeed ?: 0f,
                p?.lastPositionUpdateTime ?: 0, now, phase(p))
            val actions = p?.actions ?: 0L
            fun has(bit: Long) = actions and bit != 0L
            val custom = p?.customActions.orEmpty()
            val hints = custom.groupingBy { actionHint(it.action) }.eachCount()
            val rating = md?.getRating(MediaMetadata.METADATA_KEY_USER_RATING)
            val vote = when {
                rating == null -> "unknown"
                !rating.isRated -> "unrated"
                rating.ratingStyle == Rating.RATING_THUMB_UP_DOWN -> if (rating.isThumbUp) "up" else "down"
                rating.ratingStyle == Rating.RATING_HEART -> if (rating.hasHeart()) "heart" else "no-heart"
                else -> "other"
            }
            val stats = records.getValue(w.source)
            val seek = has(PlaybackState.ACTION_SEEK_TO)
            val rate = has(PlaybackState.ACTION_SET_RATING)
            val prefix = "${w.source} s=${w.id} i=${model.item} m=${model.revision} locked=${keyguard.isKeyguardLocked}"
            stats.samples++
            stats.last = "${clock.phase} · seek $seek · rating $vote"
            log("$prefix update=${++w.updates} ${clock.phase} pos=${clock.position} total=$duration " +
                "speed=${clock.speed} age=${clock.updated.takeIf { it > 0 }?.let { now - it }} " +
                "estimate=${if (model.usable) clock.estimate() else null} buffered=${p?.bufferedPosition} actions=$actions seek=$seek " +
                "ratingType=${w.c.ratingType} rate=$rate vote=$vote custom=${custom.size} hints=$hints")
        }

        private fun enqueue(ticket: Long, md: MediaMetadata, model: ItemEvidence, stats: Counts, item: String) {
            pending = Runnable {
                val start = SystemClock.elapsedRealtimeNanos()
                val result = try { AlbumCheck.read(md) { ticket == generation } }
                    catch (_: RuntimeException) { null } catch (_: OutOfMemoryError) { null }
                val us = (SystemClock.elapsedRealtimeNanos() - start) / 1000
                main.post {
                    guarded {
                        if (ticket != generation) skipped++ else {
                            val kind = model.tile(result?.bytes)
                            if (result?.bytes != null) stats.tiles++
                            val dims = result?.fields?.joinToString(",") {
                                if (it == null) "-" else "${it.width}x${it.height}/${it.format}"
                            }
                            val uris = result?.uris?.joinToString("") { if (it) "+" else "-" }
                            log("$item art=${model.art} $kind us=$us source=${result?.selected} size=$dims uri=$uris")
                        }
                        busy = false
                        drain()
                    }
                }
            }
            drain()
        }

        private fun drain() {
            if (busy) return
            val job = pending ?: return
            pending = null
            busy = true
            scope.launch(Dispatchers.Default) { job.run() }
        }
    }
}
