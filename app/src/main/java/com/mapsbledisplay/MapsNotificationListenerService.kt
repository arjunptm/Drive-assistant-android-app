package com.mapsbledisplay

import android.app.Notification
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
        fun refreshActive() { bound?.refresh() }
        fun clearSession() { bound?.clear(); MediaWatcher.stop() }
        fun startMetadataInspection(): Boolean = bound?.beginInspection() ?: false
        fun finishMetadataInspection(): String? = bound?.finishInspection()
    }

    private val session = NavigationSession()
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
        if (session.finishRemoval()) { count(Signal.RemovalExpired); BleManager.sendRaw("end||") }
    }
    private fun clear() { cancelRemoval(); session.reset() }

    override fun onCreate() {
        super.onCreate()
        BleManager.init(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || !NavigationSession.acceptsProvider(sbn.packageName)) return
        try { probe?.sample(sbn) } catch (_: RuntimeException) { probe?.stop() }
        count(Signal.MapsPost)
        processPosted(sbn)
    }

    private fun processPosted(sbn: StatusBarNotification) {
        if (!connected.value ||
            BleManager.state.value != BleManager.State.CONNECTED) { count(Signal.OfflineSkip); return }
        val note = sbn.notification
        val title = note.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (note.extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: note.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString()
        val post = session.posted(sbn.key, sbn.isOngoing, note.category, title, text)
        if (post != Post.Ignore) cancelRemoval()
        FieldDiagnostics.decision(this, title, text, post)
        when (post) {
            is Post.Guidance -> BleManager.send(post.nav)
            Post.Clear -> BleManager.sendRaw("end||")
            Post.Ignore -> Unit
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || !NavigationSession.acceptsProvider(sbn.packageName)) return
        probe?.removal()
        if (session.removed(sbn.key)) {
            cancelRemoval()
            removalPending = true
            count(Signal.RemovalScheduled)
            handler.postDelayed(end, 15000)
        }
    }

    private fun refresh() {
        clear()
        if (!connected.value || BleManager.state.value != BleManager.State.CONNECTED) return
        try {
            count(Signal.Refresh)
            activeNotifications?.filter { NavigationSession.acceptsProvider(it.packageName) }
                ?.sortedBy { it.postTime }?.forEach(::processPosted)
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
        bound = this
        connected.value = true
        BackgroundScan.ensure(this)
        CompanionPairing.ensureObserving(this)
        refresh()
    }
    private fun releaseAccess() {
        if (bound !== this) return
        handler.removeCallbacks(expireProbe)
        probe = null
        clear()
        count(Signal.ListenerDown)
        bound = null
        connected.value = false
        BleManager.disconnect()
    }
    override fun onListenerDisconnected() { releaseAccess() }
    override fun onDestroy() { releaseAccess(); super.onDestroy() }
}
