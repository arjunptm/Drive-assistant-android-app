package com.mapsbledisplay

import android.media.session.PlaybackState.*
import android.view.KeyEvent.*
import org.junit.Assert.*
import org.junit.Test

class PlaybackTrialTest {
    private var time = 5000L
    private var trial = PlaybackTrial({ time }, { time++ - 100 })
    private val calls = mutableListOf<String>()
    private var accept = true
    private var fail = false
    private val sink = object : PlaybackTarget {
        override fun direct(action: Transport) { calls += action.name }
        override fun key(code: Int, action: Int, down: Long, at: Long): Boolean {
            calls += "$code/$action/$down/$at"
            if (fail) error("private failure")
            return accept
        }
    }
    private fun send(state: Int = STATE_PAUSED, actions: Long = ACTION_PLAY or ACTION_PAUSE,
                     cmd: Char = 'P', available: Boolean = true, linked: Boolean = true) =
        trial.command(cmd, true, linked, 1, "private token", state, actions, if (available) sink else null)

    private fun pair(code: Int) = listOf("$code/0/4900/4900", "$code/1/4900/4901")

    @Test fun defaultAndDirectEquivalence() {
        send(STATE_PLAYING, 0)
        send(STATE_PAUSED, 0)
        assertEquals(listOf("PAUSE", "PLAY"), calls)
        assertNull(trial.report())
        assertEquals(0, trial.size)
    }

    @Test fun onlyResumeChangesInB() {
        trial.select(Strategy.B)
        time -= 1000
        send(STATE_PLAYING)
        time += 1000
        send()
        assertEquals(listOf("PAUSE") + pair(KEYCODE_MEDIA_PLAY), calls)
    }

    @Test fun explicitPauseAndResume() {
        trial.select(Strategy.C)
        send(STATE_PLAYING)
        assertEquals(pair(KEYCODE_MEDIA_PAUSE), calls)
        time += 500
        send()
        assertEquals(listOf("126/0/5402/5402", "126/1/5402/5403"), calls.takeLast(2))
    }

    @Test fun toggleAndRapidInput() {
        trial.start()
        trial.select(Strategy.D)
        send(STATE_PLAYING, ACTION_PLAY_PAUSE)
        send()
        assertEquals(pair(KEYCODE_MEDIA_PLAY_PAUSE), calls)
        time += 500
        send()
        assertEquals(4, calls.size)
        assertTrue(calls.last().startsWith("85/1/"))
        trial.stop()
        assertTrue(trial.report()!!.contains("reason=RAPID"))
    }

    @Test fun skipUnaffected() {
        Strategy.values().forEach {
            trial.select(it)
            send(cmd = 'N')
            send(cmd = 'V')
        }
        assertEquals(List(4) { listOf("NEXT", "PREVIOUS") }.flatten(), calls)
    }

    @Test fun guardFailures() {
        trial.select(Strategy.C)
        trial.start()
        send(available = false)
        send(linked = false)
        send(STATE_BUFFERING)
        send(STATE_PAUSED, ACTION_PAUSE)
        trial.stop()
        assertTrue(calls.isEmpty())
        listOf("NO_ELIGIBLE_SESSION", "UNAVAILABLE", "TRANSITION", "UNSUPPORTED").forEach {
            assertTrue(trial.report()!!.contains(it))
        }
    }

    @Test fun rejectionAndExceptionStillReleaseWithoutRetry() {
        trial.start()
        trial.select(Strategy.B)
        accept = false
        send()
        assertEquals(pair(KEYCODE_MEDIA_PLAY), calls)
        time += 1000
        fail = true
        send()
        assertEquals(4, calls.size)
        trial.stop()
        val report = trial.report()!!
        assertEquals(2, report.lines().count { it.contains("result=false") })
        assertEquals(2, report.lines().count { it.contains("result=ERROR") })
        assertFalse(report.contains("private"))
    }

    @Test fun stableAnonymousIdentityAndReplacement() {
        trial.start()
        trial.discovery(1)
        trial.state("private token", STATE_PAUSED, ACTION_PLAY, false)
        send()
        trial.destroyed("private token")
        trial.state("replacement token", STATE_PLAYING, ACTION_PAUSE, true)
        trial.stop()
        val report = trial.report()!!
        assertTrue(report.contains("DESTROY id=1"))
        assertTrue(report.contains("STATE id=2"))
        assertFalse(report.contains("token"))
        assertFalse(report.contains("private"))
        trial.detached()
        assertEquals(report, trial.report())
    }

    @Test fun limitsAndReset() {
        trial.select(Strategy.C)
        trial.start()
        assertNull(trial.report())
        time += 600000
        assertFalse(trial.recording)
        assertTrue(trial.report()!!.contains("TIME_LIMIT"))
        trial.start()
        repeat(1200) { trial.discovery(1) }
        assertEquals(1000, trial.size)
        assertTrue(trial.report()!!.contains("EVENT_LIMIT"))
        trial.select(Strategy.A)
        send()
        assertEquals(listOf("PLAY"), calls)
        trial.select(Strategy.D)
        trial = PlaybackTrial({ time }, { time })
        assertEquals(Strategy.A, trial.mode)
        assertFalse(trial.recording)
        assertNull(trial.report())
    }
}
