package com.mapsbledisplay

import android.content.Context
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import com.mapsbledisplay.NavigationSession.Post
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Main-thread sequence assignment. The single writer owns all file and graphic operations.
 * Active state is deliberately process-local. A crashed run stays exportable as interrupted. */
internal object ControlledCapture {
    val writer = Executors.newSingleThreadExecutor()
    fun root(c: Context) = File(c.noBackupFilesDir, "route-v2")
    data class Ref(val session: String, val seq: Int)
    private class Run(val context: Context, val journal: RouteJournal) {
        val start = SystemClock.elapsedRealtime()
        val baseline = NavigationSession()
        var baselineDeadline = Long.MAX_VALUE
        fun expireBaseline() {
            if (SystemClock.elapsedRealtime() >= baselineDeadline) {
                baseline.finishRemoval()
                baselineDeadline = Long.MAX_VALUE
            }
        }
        val keys = mutableMapOf<String,Int>()
        var seq = 0
        var pendingRemoval: Ref? = null
        val lost = AtomicInteger()
        val queued = AtomicInteger()
        val images = AtomicInteger()
        @Volatile var limited = false
        @Volatile var summary = "Starting"
    }
    @Volatile private var run: Run? = null
    val active get() = run != null
    fun status(): String? = run?.let {
        val seconds = (SystemClock.elapsedRealtime() - it.start)/1000
        val state = if (it.limited) "Storage error · stop now" else "Recording"
        "$state "+it.journal.route+" · "+seconds/60+"m "+seconds%60+"s\n"+it.summary+" · gaps "+it.lost.get()
    }

    fun begin(c: Context, journal: RouteJournal) {
        check(!active)
        val r = Run(c.applicationContext, journal)
        run = r
        writer.execute { ControlledGraphics.reset() }
        val bound = MapsNotificationListenerService.connected.value
        val online = BleManager.state.value == BleManager.State.CONNECTED
        record(r, "start") { it.put("listener", bound).put("online", online) }
    }

    fun stop(interrupted: Boolean = false, done: () -> Unit = {}) {
        val r = run ?: return
        run = null
        record(r, "stop", essential = true) {}
        writer.execute {
            try {
                val state = when {
                    r.limited -> "limited"
                    interrupted -> "interrupted"
                    else -> "completed"
                }
                r.journal.close(state, r.lost.get())
            } catch (_: Exception) {
                // Missing closing marker means interrupted.
            } finally {
                ControlledGraphics.reset()
                done()
            }
        }
    }

    private fun record(r: Run, type: String, essential: Boolean = false,
                       fill: (JSONObject) -> Unit): Ref? {
        val seq = ++r.seq
        val ms = SystemClock.elapsedRealtime() - r.start
        if (r.limited || (!essential && r.queued.get() >= 512)) {
            r.lost.incrementAndGet()
            return null
        }
        r.queued.incrementAndGet()
        writer.execute {
            try {
                val row = JSONObject().put("seq", seq).put("ms", ms).put("type", type)
                try { fill(row) } catch (_: Exception) {
                    r.lost.incrementAndGet()
                    row.put("incomplete", true)
                }
                if (r.limited) r.lost.incrementAndGet()
                else {
                    val db = r.journal
                    db.append(row.toString(), ms, type == "post")
                    r.summary = ""+db.posts+" posts · "+db.icons+" graphics · "+db.bytes/1024+" KiB"
                }
            } catch (_: Exception) {
                r.limited = true
                r.lost.incrementAndGet()
            } finally { r.queued.decrementAndGet() }
        }
        return Ref(r.journal.dir.name, seq)
    }

    fun lifecycle(type: String) {
        val r = run ?: return
        if (type == "refresh" || type == "listenerDown" || type == "linkDown") {
            r.baseline.reset()
            r.baselineDeadline = Long.MAX_VALUE
            r.pendingRemoval = null
        }
        record(r, type) {}
    }

    fun delivery(type: String, ref: Ref?) {
        val r = run ?: return
        if (ref != null && r.journal.dir.name == ref.session) record(r, type) { it.put("ref", ref.seq) }
    }

    fun artwork(ref: Ref?, snapshot: ArtStream.Snapshot?, outcome: String) {
        val r = run ?: return
        if (ref == null || r.journal.dir.name != ref.session) return
        record(r, "art") { row ->
            row.put("ref", ref.seq).put("outcome", outcome)
                .put("revision", snapshot?.revision).put("asset", snapshot?.id)
                .put("source", if ((snapshot?.id ?: 0) != 0) "smallPair" else "none")
        }
    }

    fun remove(key: String, scheduled: Boolean) {
        val r = run ?: return
        val local = r.keys[key] ?: return
        r.expireBaseline()
        val baseline = r.baseline.removed(local.toString())
        if (baseline) r.baselineDeadline = SystemClock.elapsedRealtime() + 15000
        val ref = record(r, "remove") {
            it.put("key",local).put("scheduled",scheduled).put("baselineScheduled",baseline)
        }
        if (scheduled) r.pendingRemoval = ref
    }

    fun expiry(): Ref? {
        val r = run ?: return null
        val ref = r.pendingRemoval
        r.expireBaseline()
        return record(r, "expiry") {
            it.put("ref", ref?.seq).put("payload","end||")
        }
    }

    private fun decision(p: Post?) = when (p) {
        null -> "offline"
        Post.Clear -> "clear"
        Post.Ignore -> "ignore"
        is Post.Guidance -> if (p.nav.maneuver == "unknown") "neutral" else "send"
    }

    fun post(sbn: StatusBarNotification, f: GuidanceFields, live: Post?, tracked: Boolean,
             ownsAfter: Boolean, refresh: Boolean, approach: ApproachGate.Decision): Ref? {
        val r = run ?: return null
        if (!NavigationSession.acceptsProvider(sbn.packageName)) return null
        val n = sbn.notification
        val ongoing = sbn.isOngoing
        val known = sbn.key in r.keys
        val relevant = live is Post.Guidance || RouteLanguage.eligible(ongoing, n.category, f, known, ControlledFields.hasExit(n))
        if (!relevant && !known && !tracked) return null
        val key = r.keys.getOrPut(sbn.key) { r.keys.size + 1 }
        val cat = when (n.category) { "navigation","service" -> n.category; else -> "other" }
        r.expireBaseline()
        val base = r.baseline.posted(key.toString(), ongoing, cat,
            if (relevant) f.title else null, if (relevant) f.body else null)
        if (base != Post.Ignore) r.baselineDeadline = Long.MAX_VALUE
        val reason = when {
            !relevant -> "eligibility"
            else -> f.reason04()
        }
        val full = relevant && r.images.get() < 12 && r.queued.get() < 512 && !r.limited
        val note = if (full) n else null
        if (full) r.images.incrementAndGet()
        val title = if (relevant) f.title?.takeUnless(RouteLanguage::sensitive) else null
        val text = if (relevant) f.text?.takeUnless(RouteLanguage::sensitive) else null
        val budget = if (BleManager.artEnabled) 184 else MAX_PAYLOAD
        val payload = when (live) {
            Post.Clear -> "end||"
            is Post.Guidance -> live.nav.toPayload(budget)
            else -> null
        }
        val result = record(r,"post") { row ->
            try {
                row.put("parser",5).put("origin", if (refresh) "refresh" else "live")
                    .put("approach", approach.name).put("budget",budget).put("key",key).put("category",cat).put("ongoing",ongoing)
                    .put("online",live != null).put("tracked",tracked).put("ownedAfter",ownsAfter)
                    .put("baseline",decision(base)).put("decision",decision(live))
                    .put("baselinePayload",(base as? Post.Guidance)?.nav?.toPayload()?.takeUnless(RouteLanguage::sensitive))
                    .put("reason",reason).put("payload",payload?.takeUnless(RouteLanguage::sensitive))
                    .put("fields",JSONObject().put("title",title).put("text",text))
                    .put("graphics",JSONArray())
                if (note != null) {
                    row.put("fields", ControlledFields.read(note,row))
                    try { row.put("progressStyle",ControlledGraphics.progress(r.context,note)) }
                    catch (_: Exception) { row.put("styleError",true) }
                    val icons = ControlledGraphics.inspect(r.context,note) { id, data ->
                        try { r.journal.save(id,data) }
                        catch (e: Exception) { r.limited = true; throw e }
                    }
                    row.put("graphics",icons)
                } else if (relevant) {
                    row.put("incomplete",true).put("skip","imageBacklog")
                    r.lost.incrementAndGet()
                }
            } finally { if (full) r.images.decrementAndGet() }
        }
        if (full && result == null) r.images.decrementAndGet()
        return result
    }
}
