package com.mapsbledisplay

import android.media.session.PlaybackState
import android.view.KeyEvent

internal enum class Strategy(val label: String) {
    A("Baseline · Direct pause and play"),
    B("Direct pause · Play key"),
    C("Pause and play keys"),
    D("Toggle key for both")
}

internal enum class Transport { PLAY, PAUSE, NEXT, PREVIOUS }

internal interface PlaybackTarget {
    fun direct(action: Transport)
    fun key(code: Int, action: Int, down: Long, at: Long): Boolean
}

// Called on the main looper by the GATT callback, media callbacks and activity.
// The only session identifiers leaving this class are small per-run ordinals.
internal class PlaybackTrial(
    private val elapsed: () -> Long,
    private val uptime: () -> Long
) {
    var mode = Strategy.A
        private set
    private var started: Long? = null
    private val lines = mutableListOf<String>()
    private val aliases = mutableMapOf<Any, Int>()
    private var sequence = 0
    private var lastToggle: Long? = null

    val recording: Boolean get() {
        val start = started ?: return false
        if (elapsed() - start >= 600_000) finish("TIME_LIMIT")
        return started != null
    }
    val size get() = lines.size

    fun select(value: Strategy) {
        mode = value
        log("MODE")
    }

    fun start() {
        if (recording) return
        lines.clear()
        aliases.clear()
        sequence = 0
        started = elapsed()
        log("START")
    }

    fun stop() {
        if (recording) finish("STOP")
    }

    fun report(): String? =
        if (recording || lines.isEmpty()) null else lines.joinToString("\n", postfix = "\n")

    private fun finish(reason: String) {
        lines.add("${elapsed()} $mode $reason")
        started = null
        aliases.clear()
    }

    private fun log(fields: String) {
        if (!recording) return
        lines.add("${elapsed()} $mode $fields")
        if (lines.size >= 999) finish("EVENT_LIMIT")
    }

    private fun alias(id: Any?): Int {
        if (!recording || id == null) return 0
        return aliases.getOrPut(id) { aliases.size + 1 }
    }

    fun discovery(count: Int) = log("BIND count=$count")
    fun detached() = log("DETACH")
    fun destroyed(id: Any) = log("DESTROY id=${alias(id)}")
    fun state(id: Any, state: Int?, actions: Long?, callback: Boolean) {
        log("${if (callback) "STATE" else "FOUND"} id=${alias(id)} state=${state ?: -1} actions=${actions ?: 0}")
    }

    fun command(cmd: Char, allowed: Boolean, linked: Boolean, count: Int, id: Any?,
                state: Int?, actions: Long, target: PlaybackTarget?) {
        if (cmd !in "PNV") return
        val n = ++sequence
        val now = elapsed()
        log("RX n=$n cmd=$cmd allowed=$allowed link=$linked count=$count id=${alias(id)} state=${state ?: -1} actions=$actions")
        fun skip(reason: String) = log("SKIP n=$n reason=$reason")
        if (!allowed || !linked) return skip("UNAVAILABLE")
        if (target == null) return skip("NO_ELIGIBLE_SESSION")
        val playing = state == PlaybackState.STATE_PLAYING
        val direct = when (cmd) {
            'N' -> Transport.NEXT
            'V' -> Transport.PREVIOUS
            else -> if (playing) Transport.PAUSE else Transport.PLAY
        }
        // A retains Preview 04's second state read and unguarded toggle.
        // Next and previous are identical in every mode.
        if (cmd == 'P' && mode != Strategy.A) {
            if (!playing && state != PlaybackState.STATE_PAUSED) return skip("TRANSITION")
            if (lastToggle?.let { now - it < 500 } == true) return skip("RAPID")
        }
        val key = when {
            cmd != 'P' || mode == Strategy.A || (mode == Strategy.B && playing) -> null
            mode == Strategy.D -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            playing -> KeyEvent.KEYCODE_MEDIA_PAUSE
            else -> KeyEvent.KEYCODE_MEDIA_PLAY
        }
        if (key != null) {
            val direction = if (playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
            // The default callback can handle a toggle via the directional action too.
            val mask = if (mode == Strategy.D) direction or PlaybackState.ACTION_PLAY_PAUSE else direction
            if ((actions and mask) == 0L) return skip("UNSUPPORTED")
        }
        if (cmd == 'P') lastToggle = now
        if (key == null) {
            log("DIRECT n=$n action=$direct")
            try {
                target.direct(direct)
                log("RETURN n=$n result=VOID")
            } catch (e: RuntimeException) {
                log("ERROR n=$n")
                throw e // existing BLE error handling
            }
            return
        }
        val down = uptime()
        // Even a false/ambiguous down gets its matching release. Never retry,
        // switch controllers or send a second transport request.
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val at = if (action == KeyEvent.ACTION_DOWN) down else uptime().coerceAtLeast(down)
            val result = try {
                target.key(key, action, down, at).toString()
            } catch (_: RuntimeException) {
                "ERROR"
            }
            log("KEY n=$n code=$key edge=$action down=$down at=$at result=$result")
        }
    }
}
