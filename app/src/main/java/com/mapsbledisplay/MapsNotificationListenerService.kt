package com.mapsbledisplay

import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow

class MapsNotificationListenerService : NotificationListenerService() {
    companion object {
        private const val MAPS = "com.google.android.apps.maps"
        val connected = MutableStateFlow(false)
        private var bound: MapsNotificationListenerService? = null
        fun refreshActive() { bound?.refresh() }
        fun clearSession() { bound?.clear(); MediaWatcher.stop() }
    }

    private val session = NavigationSession()
    private val handler = Handler(Looper.getMainLooper())
    private val end = Runnable {
        if (session.finishRemoval()) BleManager.sendRaw("end||")
    }
    private fun clear() { handler.removeCallbacks(end); session.reset() }

    override fun onCreate() {
        super.onCreate()
        BleManager.init(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != MAPS || !connected.value ||
            BleManager.state.value != BleManager.State.CONNECTED) return
        val note = sbn.notification
        val title = note.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (note.extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: note.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString()
        val nav = session.update(sbn.key, sbn.isOngoing, note.category, title, text)
        if (nav != null) {
            handler.removeCallbacks(end)
            BleManager.send(nav)
        } else if (session.owns(sbn.key) && sbn.isOngoing && NavParser.isStatusOnly(title, text)) {
            session.statusUpdate(sbn.key)
            handler.removeCallbacks(end)
            BleManager.sendRaw("end||")
        } else if (session.owns(sbn.key)) {
            handler.removeCallbacks(end)
            session.reset()
            BleManager.sendRaw("end||")
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn?.packageName == MAPS && session.removed(sbn.key)) {
            handler.removeCallbacks(end)
            handler.postDelayed(end, 15000)
        }
    }

    private fun refresh() {
        clear()
        if (!connected.value || BleManager.state.value != BleManager.State.CONNECTED) return
        try {
            activeNotifications?.filter { it.packageName == MAPS }?.sortedBy { it.postTime }?.forEach(::onNotificationPosted)
            MediaWatcher.start(this)
        } catch (_: SecurityException) { releaseAccess() }
    }
    override fun onListenerConnected() {
        bound = this
        connected.value = true
        BackgroundScan.ensure(this)
        CompanionPairing.ensureObserving(this)
        refresh()
    }
    private fun releaseAccess() {
        if (bound !== this) return
        clear()
        bound = null
        connected.value = false
        BleManager.disconnect()
    }
    override fun onListenerDisconnected() { releaseAccess() }
    override fun onDestroy() { releaseAccess(); super.onDestroy() }
}
