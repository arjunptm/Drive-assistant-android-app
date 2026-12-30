package com.mapsbledisplay

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.util.Log
import android.os.SystemClock
import android.view.KeyEvent

/**
 * Beobachtet die aktiven Media-Sessions des Systems (Spotify, YouTube Music,
 * Radio-Apps ...) und spiegelt Titel/Interpret/Wiedergabestatus auf den
 * Drive Assistant. Tasten-Kommandos vom Display (Play/Pause, weiter, zurueck)
 * werden hier auf die passende Session ausgefuehrt.
 *
 * Voraussetzung: Benachrichtigungszugriff (dieselbe Berechtigung wie fuer den
 * Maps-Listener) - MediaSessionManager.getActiveSessions verlangt sie und
 * bekommt dafuer die Komponente unseres NotificationListenerService.
 *
 * BLE-Format (Media-Charakteristik, siehe PROTOCOL.md):
 *   <state>|<title>|<artist>     state: play / pause / none
 */
object MediaWatcher {

    private const val TAG = "MediaWatcher"

    private var sessionManager: MediaSessionManager? = null
    private var listenerComponent: ComponentName? = null
    private var controllers: List<MediaController> = emptyList()
    private var lastSent: String? = null

    internal val trial = PlaybackTrial(SystemClock::elapsedRealtime, SystemClock::uptimeMillis)
    private val callbacks = mutableMapOf<MediaController, MediaController.Callback>()
    private fun unbind() {
        callbacks.forEach { (controller, callback) -> controller.unregisterCallback(callback) }
        callbacks.clear()
    }

    private val sessionChanges = MediaSessionManager.OnActiveSessionsChangedListener { rebind() }

    fun stop() {
        trial.detached()
        try {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionChanges)
        } catch (_: SecurityException) { }
        unbind()
        controllers = emptyList()
        sessionManager = null
        listenerComponent = null
        lastSent = null
    }

    private fun observe(controller: MediaController) {
        val token = controller.sessionToken
        val callback = object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) = push()
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                if (trial.recording) trial.state(token, state?.state, state?.actions, true)
                push()
            }
            override fun onSessionDestroyed() {
                trial.destroyed(token)
                rebind()
            }
        }
        controller.registerCallback(callback)
        callbacks[controller] = callback
    }

    internal fun snapshotTrial() {
        if (!trial.recording) return
        trial.discovery(controllers.size)
        controllers.forEach {
            val state = it.playbackState
            trial.state(it.sessionToken, state?.state, state?.actions, false)
        }
    }

    internal fun sessionStatus(): String {
        if (!MapsNotificationListenerService.mediaAllowed) return "Listener unavailable"
        if (BleManager.state.value != BleManager.State.CONNECTED) return "Watch offline"
        return when (pick()?.playbackState?.state) {
            PlaybackState.STATE_PLAYING -> "Connected · Playing"
            PlaybackState.STATE_PAUSED -> "Connected · Paused"
            else -> "Connected · No ready session"
        }
    }

    /** Ab jetzt Media-Sessions beobachten. Mehrfachaufruf ist ok. */
    fun start(context: Context) {
        if (sessionManager == null) {
            sessionManager = context.getSystemService(Context.MEDIA_SESSION_SERVICE)
                    as MediaSessionManager
            listenerComponent = ComponentName(
                context.applicationContext,
                MapsNotificationListenerService::class.java
            )
            try {
                sessionManager?.addOnActiveSessionsChangedListener(
                    sessionChanges, listenerComponent
                )
            } catch (e: SecurityException) {
                Log.w(TAG, "Kein Zugriff auf Media-Sessions: ${e.javaClass.simpleName}")
                sessionManager = null
                return
            }
        }
        rebind()
    }

    /** Session-Liste neu einlesen und Callbacks umhaengen. */
    private fun rebind() {
        val mgr = sessionManager ?: return
        try {
            unbind()
            controllers = mgr.getActiveSessions(listenerComponent).orEmpty().filter {
                it.packageName == "com.google.android.apps.youtube.music"
            }
            controllers.forEach(::observe)
        } catch (e: SecurityException) {
            Log.w(TAG, "getActiveSessions verweigert: ${e.javaClass.simpleName}")
            unbind()
            controllers = emptyList()
        }
        snapshotTrial()
        push()
    }

    /** Die relevanteste Session: bevorzugt die, die gerade spielt. */
    private fun pick(): MediaController? =
        controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PAUSED
        }

    /** Aktuellen Stand (dedupliziert) an den ESP32 schicken. */
    private fun push() {
        if (!MapsNotificationListenerService.connected.value || BleManager.state.value != BleManager.State.CONNECTED) return
        val c = pick()
        val payload = if (c == null) {
            "none||"
        } else {
            val md = c.metadata
            val title = md?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
            // Spotify haengt z.T. "• Fuer dich empfohlen" o.ae. an den
            // Interpreten - alles ab dem Bullet gehoert nicht aufs Display.
            val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty()
                .substringBefore('•').substringBefore('·').trim()
            val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
            val st = if (playing) "play" else "pause"
            // '|' ist Feldtrenner im Protokoll -> aus den Texten heraushalten
            "$st|${title.toDisplayAscii().take(85).replace('|', '/')}" +
                "|${artist.toDisplayAscii().take(85).replace('|', '/')}"
        }
        if (payload != lastSent) {
            lastSent = payload
            BleManager.sendMedia(payload)
        }
    }

    /** Tasten-Kommando vom Display ausfuehren ('P' Play/Pause, 'N', 'V'). */
    fun handleCommand(cmd: Byte) {
        val allowed = MapsNotificationListenerService.mediaAllowed
        val linked = BleManager.state.value == BleManager.State.CONNECTED
        val controller = if (allowed && linked) pick() else null
        val state = controller?.playbackState
        trial.command(cmd.toInt().toChar(), allowed, linked, controllers.size,
            controller?.sessionToken, state?.state, state?.actions ?: 0, controller?.let(::Target))
    }

    private class Target(private val controller: MediaController) : PlaybackTarget {
        override fun direct(action: Transport) {
            val tc = controller.transportControls
            when (action) {
                Transport.PLAY -> tc.play()
                Transport.PAUSE -> tc.pause()
                Transport.NEXT -> tc.skipToNext()
                Transport.PREVIOUS -> tc.skipToPrevious()
            }
        }

        override fun key(code: Int, action: Int, down: Long, at: Long): Boolean =
            controller.dispatchMediaButtonEvent(KeyEvent(down, at, action, code, 0))
    }
}
