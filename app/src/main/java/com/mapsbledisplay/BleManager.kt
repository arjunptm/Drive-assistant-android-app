package com.mapsbledisplay

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Central for the StopWatch secure LE connection-oriented channel. */
@SuppressLint("MissingPermission")
object BleManager {
    val SERVICE_UUID: UUID = UUID.fromString("87d6c1cb-2194-4b28-9199-6c9d73298a20")
    private const val PSM = 0x81
    enum class State { DISCONNECTED, CONNECTING, CONNECTED }
    private val status = MutableStateFlow(State.DISCONNECTED)
    val state = status.asStateFlow()
    private val sent = MutableStateFlow<String?>(null)
    val lastSent = sent.asStateFlow()
    private lateinit var context: Context
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor()
    private data class Update(val link: BluetoothSocket, val frame: ByteArray, val display: String?, val personal: Boolean)
    private val pending = linkedMapOf<Byte, Update>()
    private var draining = false
    private var pendingEnrollment: String? = null
    @Volatile private var socket: BluetoothSocket? = null
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    fun init(ctx: Context) { context = ctx.applicationContext }
    fun isBluetoothOn() = Permissions.hasBle(context) && adapter?.isEnabled == true

    fun startScanAndConnect() {
        CompanionPairing.pairedAddress(context)?.let { connectTo(it) }
    }

    fun connectTo(address: String) = open(address, enrolling = false)
    fun enroll(address: String) {
        open(address, enrolling = true)
        if (pendingEnrollment != address) CompanionPairing.removeAssociation(context, address)
    }

    private fun open(address: String, enrolling: Boolean) {
        if (Build.VERSION.SDK_INT < 29 || !isBluetoothOn() || socket != null) return
        if (!enrolling && !CompanionPairing.matches(context, address)) return
        if (enrolling && CompanionPairing.pairedAddress(context) != null) return
        val s = try {
            val peer = adapter?.getRemoteDevice(address) ?: return
            if (!enrolling && peer.bondState != BluetoothDevice.BOND_BONDED) return
            peer.createL2capChannel(PSM)
        } catch (_: Exception) { return }

        socket = s
        if (enrolling) pendingEnrollment = address
        status.value = State.CONNECTING
        main.postDelayed({
            if (socket === s && status.value == State.CONNECTING) disconnect()
        }, 60000)
        Thread({
            try {
                s.connect()
                main.post {
                    if (socket !== s) return@post
                    if (!Permissions.hasBle(context) || s.remoteDevice.bondState != BluetoothDevice.BOND_BONDED ||
                        (enrolling && !CompanionPairing.remember(context, address)) ||
                        !CompanionPairing.matches(context, address)) {
                        disconnect()
                        return@post
                    }
                    pendingEnrollment = null
                    status.value = State.CONNECTED
                    if (enrolling) BackgroundScan.start(context)
                    CompanionPairing.ensureObserving(context)
                    DeviceService.start(context)
                    val now = Calendar.getInstance()
                    val sec = now.get(Calendar.HOUR_OF_DAY) * 3600 + now.get(Calendar.MINUTE) * 60 + now.get(Calendar.SECOND)
                    write(byteArrayOf(84, (sec shr 16).toByte(), (sec shr 8).toByte(), sec.toByte()))
                    MapsNotificationListenerService.refreshActive()
                }
                val input = s.inputStream
                val command = ByteArray(2)
                while (true) {
                    // Android reads one CoC SDU at a time. Two bytes are enough
                    // to reject any SDU larger than the one-byte command.
                    if (input.read(command) != 1) break
                    val value = command[0]
                    if (value == 'P'.code.toByte() || value == 'N'.code.toByte() || value == 'V'.code.toByte()) {
                        main.post {
                            if (usable(s) && MapsNotificationListenerService.connected.value)
                                MediaWatcher.handleCommand(value)
                        }
                    }
                }
            } catch (_: IOException) {
                // A failed security negotiation or radio drop closes this session.
            } catch (_: SecurityException) {
                // Permission was withdrawn.
            } finally {
                main.post { if (socket === s) disconnect() }
            }
        }, "keychain-link").start()
    }

    private fun usable(s: BluetoothSocket): Boolean {
        return socket === s && status.value == State.CONNECTED && Permissions.hasBle(context) &&
            s.remoteDevice.bondState == BluetoothDevice.BOND_BONDED &&
            CompanionPairing.matches(context, s.remoteDevice.address)
    }

    fun disconnect() {
        val old = socket
        socket = null
        pendingEnrollment?.let { CompanionPairing.removeAssociation(context, it) }
        pendingEnrollment = null
        synchronized(pending) { pending.clear() }
        status.value = State.DISCONNECTED
        sent.value = null
        MapsNotificationListenerService.clearSession()
        try { old?.close() } catch (_: IOException) { }
    }

    // At most one waiting update per kind. Only the live socket owns these values.
    private fun write(frame: ByteArray, displayed: String? = null, personal: Boolean = false) {
        val link = socket ?: return
        synchronized(pending) {
            pending[frame[0]] = Update(link, frame, displayed, personal)
            if (draining) return
            draining = true
        }
        writer.execute {
            while (true) {
                val next = synchronized(pending) {
                    val first = pending.keys.firstOrNull()
                    if (first == null) draining = false
                    first?.let { pending.remove(it) }
                } ?: break
                val s = next.link
                try {
                    if (!usable(s) || (next.personal && !MapsNotificationListenerService.connected.value)) continue
                    // Preserve one update per L2CAP SDU even if an implementation negotiates a small MTU.
                    if (next.frame.size > s.maxTransmitPacketSize) continue
                    s.outputStream.write(next.frame)
                    if (next.display != null) main.post {
                        if (socket === s && (!next.personal || MapsNotificationListenerService.connected.value))
                            sent.value = next.display.takeUnless { it == "end||" }
                    }
                } catch (_: Exception) {
                    main.post { if (socket === s) disconnect() }
                }
            }
        }
    }

    fun send(nav: NavData) = sendRaw(nav.toPayload(), personal = true)
    fun sendRaw(payload: String, personal: Boolean = false) {
        write(byteArrayOf(78) + payload.take(192).toByteArray(Charsets.US_ASCII), payload, personal)
    }
    fun sendMedia(payload: String) =
        write(byteArrayOf(77) + payload.take(192).toByteArray(Charsets.US_ASCII), personal = true)
}
