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
    ExitInSource, ExitInPayload, OrdinalInSource, OrdinalInPayload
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

    fun classify(title: String?, text: String?, post: Post): Set<Signal> {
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
            val status = NavParser.isStatusOnly(title, text)
            if (status) add(when {
                gps.containsMatchIn(source) -> Signal.GpsUnavailable
                reroute.containsMatchIn(source) -> Signal.Recalculating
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

    // Only fixed counter names and bounded integers cross the storage boundary.
    @Synchronized private fun count(c: Context, signals: () -> Set<Signal>) {
        try {
            val p = prefs(c)
            val slot = current(c, p)
            if (slot == 0) return
            val edit = p.edit()
            for (signal in signals()) {
                val key = "$slot.$signal"
                edit.putInt(key, (p.getInt(key, 0) + 1).coerceAtMost(99999))
            }
            edit.apply()
        } catch (_: RuntimeException) { /* Optional counts must not interrupt guidance. */ }
    }
    fun event(c: Context, signal: Signal) = count(c) { setOf(signal) }
    fun decision(c: Context, title: String?, text: String?, post: Post) =
        count(c) { Journey.classify(title, text, post) }

    fun show(c: MainActivity) {
        val p = prefs(c)
        val running = current(c, p)
        val used = p.getInt("used", 0)
        val report = buildString {
            if (running == 0) appendLine("Off")
            else {
                val left = Journey.duration - (SystemClock.elapsedRealtime() - p.getLong("start", 0))
                val minutes = (left + 59999) / 60000
                appendLine("Journey $running active / $minutes min left")
            }
            appendLine("Parked use only. Two 2-hour sessions. Local counts only, no text or route history. Stop after each trip. Reopen to refresh. ACK means a BLE write, not screen display.")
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
            p.edit().remove("active").apply()
            show(c)
        } else {
            val next = used + 1
            if (used < 2 && boot(c) >= 0) dialog.setPositiveButton("Start $next") { _, _ ->
                p.edit().putInt("used", next).putInt("active", next)
                    .putInt("boot", boot(c)).putLong("start", SystemClock.elapsedRealtime()).apply()
                show(c)
            }
            if (used > 0) dialog.setNeutralButton("Clear") { _, _ ->
                AlertDialog.Builder(c).setMessage("Erase both journey summaries?")
                    .setPositiveButton("Erase") { _, _ -> p.edit().clear().apply(); show(c) }
                    .setNegativeButton("Cancel", null).show()
            }
        }
        dialog.show()
    }
}
