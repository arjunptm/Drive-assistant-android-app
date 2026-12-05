package com.mapsbledisplay

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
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
    private val CHANNEL_UUID = UUID.fromString("87d6c1cc-2194-4b28-9199-6c9d73298a20")
    private const val DISCOVERY_TIMEOUT_MS = 12_000L
    private const val CONNECT_TIMEOUT_MS = 60_000L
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
    private class Attempt(val device: BluetoothDevice, val address: String, val enrolling: Boolean) {
        val discovery = ChannelDiscovery()
        var gatt: BluetoothGatt? = null
    }
    private var attempt: Attempt? = null
    @Volatile private var socket: BluetoothSocket? = null
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    fun init(ctx: Context) { context = ctx.applicationContext }
    fun isBluetoothOn() = Permissions.hasBle(context) && adapter?.isEnabled == true

    fun startScanAndConnect() {
        CompanionPairing.pairedAddress(context)?.let { connectTo(it) }
    }

    fun connectTo(address: String) = open(address, enrolling = false)
    fun enroll(address: String) {
        if (!open(address, enrolling = true)) CompanionPairing.removeAssociation(context, address)
    }

    private fun open(address: String, enrolling: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 29 || !isBluetoothOn() || attempt != null || socket != null) return false
        try {
            val device = adapter?.getRemoteDevice(address) ?: return false
            if (!expectedPeer(device, address, enrolling)) return false
            val next = Attempt(device, address, enrolling)
            attempt = next
            status.value = State.CONNECTING
            next.gatt = device.connectGatt(
                context, false, DiscoveryCallback(next), BluetoothDevice.TRANSPORT_LE,
                BluetoothDevice.PHY_LE_1M_MASK, main
            ) ?: run { disconnect(); return false }
            main.postDelayed({
                if (attempt === next && next.gatt != null) disconnect()
            }, DISCOVERY_TIMEOUT_MS)
            main.postDelayed({
                if (attempt === next) disconnect()
            }, CONNECT_TIMEOUT_MS)
            return true
        } catch (_: IllegalArgumentException) {
            disconnect()
        } catch (_: SecurityException) {
            disconnect()
        }
        return false
    }

    private fun expectedPeer(device: BluetoothDevice, address: String, enrolling: Boolean): Boolean {
        if (!Permissions.hasBle(context) || !device.address.equals(address, true)) return false
        return if (enrolling) CompanionPairing.pairedAddress(context) == null
        else CompanionPairing.matches(context, address) && device.bondState == BluetoothDevice.BOND_BONDED
    }

    private class DiscoveryCallback(private val next: Attempt) : BluetoothGattCallback() {
        private fun current(gatt: BluetoothGatt) = attempt === next && next.gatt === gatt

        override fun onConnectionStateChange(gatt: BluetoothGatt, result: Int, linkState: Int) {
            if (!current(gatt)) return
            gattOperation {
                if (result != BluetoothGatt.GATT_SUCCESS) return@gattOperation false
                if (linkState == BluetoothProfile.STATE_CONNECTED) {
                    return@gattOperation next.discovery.connected() && gatt.discoverServices()
                }
                if (linkState != BluetoothProfile.STATE_DISCONNECTED) return@gattOperation false
                val channel = next.discovery.disconnected() ?: return@gattOperation false
                if (!expectedPeer(next.device, next.address, next.enrolling)) return@gattOperation false
                next.gatt = null
                gatt.close()
                openSecureChannel(next, channel)
                true
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, result: Int) {
            if (!current(gatt)) return
            gattOperation {
                if (result != BluetoothGatt.GATT_SUCCESS || !next.discovery.reading()) return@gattOperation false
                val value = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHANNEL_UUID)
                    ?: return@gattOperation false
                gatt.readCharacteristic(value)
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, result: Int
        ) = channelRead(gatt, characteristic, value, result)

        @Deprecated("Legacy callback on Android 10–12")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, result: Int
        ) {
            if (Build.VERSION.SDK_INT < 33)
                channelRead(gatt, characteristic, characteristic.value ?: byteArrayOf(), result)
        }

        private fun channelRead(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, result: Int
        ) {
            if (!current(gatt)) return
            gattOperation {
                if (result != BluetoothGatt.GATT_SUCCESS || characteristic.uuid != CHANNEL_UUID ||
                    characteristic.service.uuid != SERVICE_UUID) return@gattOperation false
                if (!next.discovery.accept(value)) return@gattOperation false
                // Wait for the discovery link's disconnect callback before opening CoC.
                gatt.disconnect()
                true
            }
        }
    }

    private inline fun gattOperation(operation: () -> Boolean) {
        try {
            if (!operation()) disconnect()
        } catch (_: SecurityException) {
            disconnect()
        } catch (_: IOException) {
            disconnect()
        }
    }

    private fun closeGatt(gatt: BluetoothGatt) {
        try { gatt.disconnect() } catch (_: SecurityException) { }
        try { gatt.close() } catch (_: SecurityException) { }
    }

    private fun openSecureChannel(next: Attempt, channel: Int) {
        if (Build.VERSION.SDK_INT < 29) throw IOException("LE CoC unavailable")
        val s = next.device.createL2capChannel(channel)
        socket = s
        Thread({
            try {
                s.connect()
                if (s.maxTransmitPacketSize < 4) return@Thread
                val now = Calendar.getInstance()
                val seconds = now.get(Calendar.HOUR_OF_DAY) * 3600 +
                    now.get(Calendar.MINUTE) * 60 + now.get(Calendar.SECOND)
                s.outputStream.write(byteArrayOf('T'.code.toByte(), (seconds shr 16).toByte(),
                    (seconds shr 8).toByte(), seconds.toByte()))
                val input = s.inputStream
                val command = ByteArray(2)
                if (input.read(command) != 1 || command[0] != 'R'.code.toByte()) return@Thread
                main.post { finishConnect(next, s) }
                while (input.read(command) == 1) {
                    val value = command[0]
                    if (value == 'P'.code.toByte() || value == 'N'.code.toByte() || value == 'V'.code.toByte()) {
                        main.post {
                            if (usable(s) && MapsNotificationListenerService.connected.value)
                                MediaWatcher.handleCommand(value)
                        }
                    }
                }
            } catch (_: IOException) {
                // Failed security negotiation, timeout or radio disconnect.
            } catch (_: SecurityException) {
                // Permission was withdrawn.
            } finally {
                main.post { if (socket === s) disconnect() }
            }
        }, "keychain-link").start()
    }

    private fun finishConnect(next: Attempt, s: BluetoothSocket) {
        if (attempt !== next || socket !== s) return
        gattOperation {
            if (!expectedPeer(next.device, next.address, next.enrolling) ||
                next.device.bondState != BluetoothDevice.BOND_BONDED ||
                (next.enrolling && !CompanionPairing.remember(context, next.address))) return@gattOperation false
            attempt = null
            status.value = State.CONNECTED
            if (next.enrolling) BackgroundScan.start(context)
            CompanionPairing.ensureObserving(context)
            DeviceService.start(context)
            MapsNotificationListenerService.refreshActive()
            true
        }
    }

    private fun usable(s: BluetoothSocket): Boolean {
        return try {
            socket === s && status.value == State.CONNECTED && Permissions.hasBle(context) &&
                s.remoteDevice.bondState == BluetoothDevice.BOND_BONDED &&
                CompanionPairing.matches(context, s.remoteDevice.address)
        } catch (_: SecurityException) { false }
    }

    fun disconnect() {
        val old = socket
        socket = null
        val cancelled = attempt
        attempt = null
        cancelled?.discovery?.cancel()
        cancelled?.gatt?.let(::closeGatt)
        if (cancelled?.enrolling == true) CompanionPairing.removeAssociation(context, cancelled.address)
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
