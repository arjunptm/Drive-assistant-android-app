package com.mapsbledisplay

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import com.mapsbledisplay.NavigationSession.Post

internal enum class Signal {
    ListenerUp, ListenerDown, LinkReady, LinkClosed, Refresh, MapsPost, OfflineSkip,
    Accepted, WithDistance, Roundabout, Ignored, StatusClear, OtherClear,
    Recalculating, GpsUnavailable, EtaOrStatus, RemovalScheduled, RemovalCancelled,
    RemovalExpired, GuidanceAck, ClearAck, NavWriteError, ReplacedPending,
    ExitInSource, ExitInPayload, OrdinalInSource, OrdinalInPayload,
    GuidanceQueued, ClearQueued, Neutral, BaselineAccepted, BaselineRejected,
    ExpandedCommandOnly, ExpandedCandidate, Competing, RoadAndDistance, UnsupportedWithIcon,
    Malformed, ProgressPresent, ProgressScaleChanged, LabelChanged,
    ProgressLowerOnLabelChange, SameDistance, ProgressChangedAtSameDistance,
    DistanceChanged, DistanceChangedAtSameProgress
}

internal object Journey {
    const val duration = 7200000L
    fun active(start: Long, now: Long, boot: Int, current: Int) =
        start >= 0 && boot >= 0 && boot == current && now >= start && now - start < duration

    private val exit = Regex("""\b(?:exit|ausfahrt)\s*#?\s*\d+[a-z]?\b""", RegexOption.IGNORE_CASE)
    private val circle = Regex("""\b(?:roundabout|rotary|kreisverkehr)\b""", RegexOption.IGNORE_CASE)
    private val ordinal = Regex("""\b(?:\d+(?:st|nd|rd|th|\.)|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth|erste|zweite|dritte|vierte)\s+(?:exit|ausfahrt)\b""", RegexOption.IGNORE_CASE)
    private val gps = Regex("gps.signal|searching for gps|gps wird gesucht", RegexOption.IGNORE_CASE)
    private val reroute = Regex("rerouting|recalculating|neu berechnet|wird berechnet", RegexOption.IGNORE_CASE)

    fun classify(title: String?, text: String?, post: Post, invalidation: String? = null): Set<Signal> {
        val source = NavParser.normalize(listOfNotNull(title, text).joinToString(" "))
        val payload = (post as? Post.Guidance)?.nav?.toPayload().orEmpty()
        return buildSet {
            if (exit.containsMatchIn(source)) {
                add(Signal.ExitInSource)
                if (exit.containsMatchIn(payload)) add(Signal.ExitInPayload)
            }
            if (circle.containsMatchIn(source) && ordinal.containsMatchIn(source)) {
                add(Signal.OrdinalInSource)
                if (ordinal.containsMatchIn(payload)) add(Signal.OrdinalInPayload)
            }
            val status = invalidation != null || NavParser.isStatusOnly(title, text)
            val reason = invalidation ?: source
            if (status) add(when {
                gps.containsMatchIn(reason) -> Signal.GpsUnavailable
                reroute.containsMatchIn(reason) -> Signal.Recalculating
                else -> Signal.EtaOrStatus
            })
            when (post) {
                is Post.Guidance -> {
                    add(Signal.Accepted)
                    if (post.nav.distance.isNotBlank()) add(Signal.WithDistance)
                    if (post.nav.maneuver == "roundabout") add(Signal.Roundabout)
                }
                Post.Clear -> add(if (status) Signal.StatusClear else Signal.OtherClear)
                Post.Ignore -> add(Signal.Ignored)
            }
        }
    }
}

internal object FieldDiagnostics {
    private fun prefs(c: Context) = c.getSharedPreferences("journey_counts_v1", Context.MODE_PRIVATE)
    private fun boot(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
    private fun current(c: Context, p: SharedPreferences): Int {
        val slot = p.getInt("active", 0)
        if (slot !in 1..2) return 0
        return if (Journey.active(p.getLong("start", -1), SystemClock.elapsedRealtime(),
                p.getInt("boot", -1), boot(c))) slot else 0
    }

    fun active(c: Context) = try { current(c, prefs(c)) != 0 } catch (_: RuntimeException) { false }
    private val comparison = ProgressComparison()

    // Independent lanes compress decisions, lifecycle events and each image source.
    // The minute marks the first observation in each run, not a duration.
    @Synchronized private fun count(c: Context, lane: String, signals: () -> Set<Signal>,
                                    transition: () -> String) {
        try {
            val p = prefs(c)
            val slot = current(c, p)
            if (slot == 0) return
            val edit = p.edit()
            for (signal in signals()) {
                val key = "$slot.$signal"
                edit.putInt(key, (p.getInt(key, 0) + 1).coerceAtMost(99999))
            }
            val value = transition()
            if (Transitions.allowed(value)) {
                val end = p.getInt("$slot.end", 0).coerceIn(0, 1000000)
                val last = p.getInt("$slot.$lane", -1)
                val prefix = "$slot.row.${last % Transitions.limit}"
                if (last in maxOf(0, end - Transitions.limit) until end && p.getString(prefix, "") == value) {
                    edit.putInt("$prefix.n", (p.getInt("$prefix.n", 1) + 1).coerceIn(1, 99999))
                } else if (end < 1000000) {
                    val row = "$slot.row.${end % Transitions.limit}"
                    val minute = ((SystemClock.elapsedRealtime() - p.getLong("start", 0)) / 60000).toInt()
                    edit.putInt("$slot.end", end + 1).putInt("$slot.$lane", end)
                        .putString(row, value).putInt("$row.n", 1).putInt("$row.m", minute)
                }
            }
            edit.apply()
        } catch (_: RuntimeException) { /* Optional counts must not interrupt guidance. */ }
    }
    fun event(c: Context, signal: Signal) = count(c, "lifecycle", {
        if (signal == Signal.ListenerDown || signal == Signal.Refresh ||
            signal == Signal.RemovalScheduled) comparison.reset()
        setOf(signal)
    }) { signal.name }

    // A queued image result may outlive a stopped slot or a clear and restart.
    @Volatile var epoch = 0L
        private set
    @Synchronized fun graphic(c: Context, outcome: String, started: Long) {
        if (started == epoch)
            count(c, if (outcome.startsWith("expanded_")) "expanded" else "large", { emptySet() }) { outcome }
    }

    fun decision(c: Context, key: String, category: String?, ongoing: Boolean, tracked: Boolean,
                 fields: GuidanceFields, live: Post?, metadata: () -> Format) {
        var row = ""
        count(c, "format", {
            val baseline = fields.baseline(ongoing, category)
            val format = metadata()
            row = Transitions.describe(category, ongoing, tracked, baseline, live, fields, format)
            buildSet {
                if (live != null) addAll(Journey.classify(fields.title, fields.body, live, fields.status))
                if (live is Post.Guidance && live.nav.maneuver == "unknown") add(Signal.Neutral)
                if (fields.malformed) add(Signal.Malformed)
                if (ongoing && (category == "navigation" || category == "service")) {
                    add(if (baseline) Signal.BaselineAccepted else Signal.BaselineRejected)
                    if (fields.conflict) add(Signal.Competing)
                    if (fields.expandedOnly) add(Signal.ExpandedCommandOnly)
                    if (!baseline && fields.expandedCandidate(category)) add(Signal.ExpandedCandidate)
                    if (fields.possibleStreet) add(Signal.RoadAndDistance)
                    if (!baseline && (format.large || format.expanded)) add(Signal.UnsupportedWithIcon)
                    addAll(comparison.compare(key, fields, format.progress))
                }
            }
        }) { row }
    }

    @Synchronized fun export(c: Context): String = buildString {
        val p = prefs(c)
        appendLine("Journey transitions v1")
        appendLine("First minute, repeats per lane, lifecycle / graphic / format")
        appendLine("Format = category ongoing ownership preview02 live evidence fields images template progress")
        appendLine("Fields = title text bigText bigTitle sub summary info pictureDescription lines[0..3]")
        appendLine("a absent, e empty, s status, d distance, c command, r road-like, x other")
        appendLine("Images = large, expanded, collapsed layout, expanded layout. No inference of direction.")
        for (i in 1..p.getInt("used", 0).coerceIn(0, 2)) {
            appendLine("Journey $i")
            for (signal in Signal.values()) {
                val n = p.getInt("$i.$signal", 0)
                if (n in 1..99999) appendLine("$signal $n")
            }
            val end = p.getInt("$i.end", 0).coerceIn(0, 1000000)
            if (end > Transitions.limit) appendLine("Older transitions omitted")
            for (index in maxOf(0, end - Transitions.limit) until end) {
                val row = "$i.row.${index % Transitions.limit}"
                val value = p.getString(row, null) ?: continue
                val minute = p.getInt("$row.m", -1)
                val n = p.getInt("$row.n", -1)
                if (minute in 0..119 && n in 1..99999 && Transitions.allowed(value))
                    appendLine("$minute $n $value")
            }
        }
    }

    fun show(c: MainActivity) {
        val p = prefs(c)
        val running = current(c, p)
        val used = p.getInt("used", 0).coerceIn(0, 2)
        val report = buildString {
            if (running == 0) appendLine("Off")
            else {
                val left = Journey.duration - (SystemClock.elapsedRealtime() - p.getLong("start", 0))
                val minutes = (left + 59999) / 60000
                appendLine("Journey $running active / $minutes min left")
            }
            appendLine("Parked use only. Two 2-hour sessions. Local counts and last 120 changes per session by minute, including Maps format and link state. No route or notification text. Stop after each trip. Reopen to refresh. ACK confirms a BLE write only. Export from icon discovery.")
            for (i in 1..used) {
                appendLine("\nJourney $i")
                for (signal in Signal.values()) {
                    val value = p.getInt("$i.$signal", 0)
                    if (value > 0) appendLine("$signal  $value")
                }
            }
        }
        val dialog = AlertDialog.Builder(c).setTitle("Journey diagnostics")
            .setMessage(report).setNegativeButton("Close", null)
        if (running != 0) dialog.setPositiveButton("Stop") { _, _ ->
            synchronized(this) { epoch++; comparison.reset(); p.edit().remove("active").apply() }
            show(c)
        } else {
            val next = used + 1
            if (used < 2 && boot(c) >= 0) dialog.setPositiveButton("Start $next") { _, _ ->
                synchronized(this) {
                    epoch++
                    comparison.reset()
                    p.edit().putInt("used", next).putInt("active", next)
                        .putInt("boot", boot(c)).putLong("start", SystemClock.elapsedRealtime()).apply()
                }
                show(c)
            }
            if (used > 0) dialog.setNeutralButton("Clear") { _, _ ->
                AlertDialog.Builder(c).setMessage("Erase both journey summaries and transitions?")
                    .setPositiveButton("Erase") { _, _ ->
                        synchronized(this) { epoch++; comparison.reset(); p.edit().clear().apply() }
                        show(c)
                    }
                    .setNegativeButton("Cancel", null).show()
            }
        }
        dialog.show()
    }
}
