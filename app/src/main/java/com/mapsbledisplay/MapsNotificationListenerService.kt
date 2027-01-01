package com.mapsbledisplay

import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.mapsbledisplay.NavigationSession.Post
import kotlinx.coroutines.flow.MutableStateFlow

class MapsNotificationListenerService : NotificationListenerService() {
    companion object {
        val connected = MutableStateFlow(false)
        private var bound: MapsNotificationListenerService? = null
        // Debug navigation trials must never enumerate media sessions or act on playback buttons.
        val mediaAllowed: Boolean
            get() = connected.value && bound?.let {
                BuildConfig.MUSIC_TRIAL || it.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0
            } == true
        fun testAvailable() = connected.value && bound?.session?.tracking() == false
        fun refreshActive() { bound?.refresh() }
        fun clearSession() { bound?.clear(); MediaWatcher.stop() }
        fun startMetadataInspection(): Boolean = bound?.beginInspection() ?: false
        fun finishMetadataInspection(): String? = bound?.finishInspection()
    }

    private val session = NavigationSession()
    private val approach = ApproachGate()
    private val handler = Handler(Looper.getMainLooper())
    private var probe: MapsMetadataProbe? = null
    private val expireProbe = Runnable { probe?.stop() }
    private var removalPending = false
    private fun count(signal: Signal) = FieldDiagnostics.event(this, signal)
    private fun cancelRemoval() {
        handler.removeCallbacks(end)
        if (removalPending) count(Signal.RemovalCancelled)
        removalPending = false
    }
    private val end = Runnable {
        removalPending = false
        if (session.finishRemoval()) {
            count(Signal.RemovalExpired)
            BleManager.sendRaw("end||", ref = ControlledCapture.expiry())
        }
    }
    private fun clear() { cancelRemoval(); approach.reset(); session.reset() }

    override fun onCreate() {
        super.onCreate()
        BleManager.init(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!NavigationSession.acceptsProvider(sbn.packageName)) {
            if (bound === this && MediaStudy.active && mediaAllowed) MediaStudy.posted(sbn)
            return
        }
        ParkedCheck.stop()
        try { probe?.sample(sbn) } catch (_: RuntimeException) { probe?.stop() }
        count(Signal.MapsPost)
        processPosted(sbn, refresh = false)
        if (bound === this && connected.value && sbn.isOngoing &&
            (sbn.notification.category == "navigation" || sbn.notification.category == "service")) {
            try { IconDiscovery.inspect(this, sbn, FieldDiagnostics.active(this)) }
            catch (_: RuntimeException) { /* Discovery must not interrupt live guidance. */ }
        }
    }

    private fun processPosted(sbn: StatusBarNotification, refresh: Boolean) {
        if (!connected.value || bound !== this) return
        val online = BleManager.state.value == BleManager.State.CONNECTED
        val survey = FieldDiagnostics.active(this)
        if (!online) {
            approach.reset()
            count(Signal.OfflineSkip)
            if (!survey && !ControlledCapture.active) return
        }
        val note = sbn.notification
        val eligible = sbn.isOngoing && (note.category == "navigation" || note.category == "service")
        val tracked = session.owns(sbn.key)
        val fields = if (!eligible) GuidanceFields(null, null) else try {
            NotificationReader.fields(note, survey)
        } catch (_: RuntimeException) { GuidanceFields(null, null, malformed = true) }
        val post = if (online) fields.post04(session, sbn.key, sbn.isOngoing, note.category) else null
        if (post != null && post != Post.Ignore) cancelRemoval()
        val art = if (post is Post.Guidance && BleManager.artEnabled) MapsArt.read(this, note) else null
        val decision = approach.select(sbn.key, tracked, refresh, fields, post, art,
            android.os.SystemClock.elapsedRealtime())
        val ref = try {
            ControlledCapture.post(sbn, fields, post, tracked, session.owns(sbn.key), refresh, decision)
        } catch (_: Exception) { ControlledCapture.lifecycle("error"); null }
        when (post) {
            is Post.Guidance -> BleManager.send(post.nav, ref, art, decision == ApproachGate.Decision.Hint)
            Post.Clear -> BleManager.sendRaw("end||", ref = ref)
            Post.Ignore, null -> Unit
        }
        if (survey) FieldDiagnostics.decision(this, sbn.key, note.category, sbn.isOngoing, tracked, fields, post) {
            if (eligible) NotificationReader.format(note) else Format()
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || !NavigationSession.acceptsProvider(sbn.packageName)) return
        probe?.removal()
        val scheduled = session.removed(sbn.key)
        ControlledCapture.remove(sbn.key, scheduled)
        if (scheduled) {
            approach.reset()
            cancelRemoval()
            removalPending = true
            count(Signal.RemovalScheduled)
            // V4 revokes an owned removal immediately. A repost must stand on its own.
            end.run()
        }
    }

    private fun refresh() {
        ParkedCheck.stop()
        val hadGuidance = session.tracking()
        clear()
        if (hadGuidance) BleManager.sendRaw("end||")
        if (!connected.value || BleManager.state.value != BleManager.State.CONNECTED) return
        try {
            count(Signal.Refresh)
            ControlledCapture.lifecycle("refresh")
            activeNotifications?.filter { NavigationSession.acceptsProvider(it.packageName) }
                ?.sortedBy { it.postTime }?.forEach { processPosted(it, refresh = true) }
            if (mediaAllowed) MediaWatcher.start(this)
        } catch (_: SecurityException) { releaseAccess() }
    }
    private fun beginInspection(): Boolean {
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0 || !connected.value) return false
        handler.removeCallbacks(expireProbe)
        probe = MapsMetadataProbe(this)
        handler.postDelayed(expireProbe, 120000)
        try {
            activeNotifications?.filter { NavigationSession.acceptsProvider(it.packageName) }
                ?.forEach { probe?.sample(it, existing = true) }
        } catch (_: RuntimeException) {
            handler.removeCallbacks(expireProbe)
            probe = null
            return false
        }
        return true
    }
    private fun finishInspection(): String? {
        handler.removeCallbacks(expireProbe)
        val captured = probe ?: return null
        captured.stop()
        probe = null
        return captured.report()
    }
    override fun onListenerConnected() {
        count(Signal.ListenerUp)
        ControlledCapture.lifecycle("listenerUp")
        bound = this
        connected.value = true
        BackgroundScan.ensure(this)
        CompanionPairing.ensureObserving(this)
        refresh()
    }
    private fun releaseAccess() {
        if (bound !== this) return
        AlbumCheck.stop()
        MediaStudy.stop("Listener lost")
        IconDiscovery.invalidate()
        handler.removeCallbacks(expireProbe)
        probe = null
        clear()
        count(Signal.ListenerDown)
        ControlledCapture.lifecycle("listenerDown")
        bound = null
        connected.value = false
        BleManager.disconnect()
    }
    override fun onListenerDisconnected() { releaseAccess() }
    override fun onDestroy() { releaseAccess(); super.onDestroy() }
}
