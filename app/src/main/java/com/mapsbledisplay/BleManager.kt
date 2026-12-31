package com.mapsbledisplay

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.Calendar
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@SuppressLint("MissingPermission")
object BleManager {
    val SERVICE_UUID: UUID = UUID.fromString("87d6c1cb-2194-4b28-9199-6c9d73298a20")
    private val dataId = UUID.fromString("87d6c1cd-2194-4b28-9199-6c9d73298a20")
    private val cccd = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val controlId = UUID.fromString("87d6c1cf-2194-4b28-9199-6c9d73298a20")
    enum class State { DISCONNECTED, CONNECTING, CONNECTED }
    private val status = MutableStateFlow(State.DISCONNECTED)
    val state = status.asStateFlow()
    private val sent = MutableStateFlow<String?>(null)
    val lastSent = sent.asStateFlow()
    private lateinit var context: Context
    private val main = Handler(Looper.getMainLooper())
    private data class Update(val frame: ByteArray, val display: String?, val personal: Boolean,
                              val ref: ControlledCapture.Ref?, val image: ByteArray? = null,
                              val part: ArtStream.Part? = null, val hint: Boolean = false)
    @Volatile private var active: Link? = null
    internal val artEnabled get() = active?.art?.enabled == true
    private val manager get() = context.getSystemService(BluetoothManager::class.java)

    fun init(ctx: Context) { context = ctx.applicationContext }
    fun isBluetoothOn() = Permissions.hasBle(context) && manager?.adapter?.isEnabled == true
    fun startScanAndConnect() { CompanionPairing.pairedAddress(context)?.let { connectTo(it) } }
    fun connectTo(address: String) = open(address, false)
    fun enroll(address: String) = open(address, true)

    private fun open(address: String, enrolling: Boolean) {
        if (active != null || !CompanionPairing.isSupported(context) || !isBluetoothOn()) return
        val canonical = canonicalBluetoothAddress(address) ?: return
        val device = manager?.adapter?.getRemoteDevice(canonical) ?: return
        val link = Link(device, enrolling)
        active = link
        status.value = State.CONNECTING
        link.runStep("register") {
            if (enrolling) {
                check(!CompanionPairing.isPaired(context) && device.bondState == BluetoothDevice.BOND_NONE)
            } else check(owned())
            connect()
            main.postDelayed({
                if (active === this && !ready) fail("timeout")
            }, if (enrolling) 60000L else 15000L)
        }
    }

    // Android callbacks and all application state changes are serialized on main.
    private class Link(val device: BluetoothDevice, val enrolling: Boolean) {
        var ready = false
        private var controls: BluetoothGattCharacteristic? = null
        var client: BluetoothGatt? = null
        private var data: BluetoothGattCharacteristic? = null
        private var mtu = 23
        private var waitingForBond = false
        private var registered = false
        private val pending = linkedMapOf<Byte, Update>()
        private var writing: Update? = null
        private var operation = 0
        val art = ArtStream()
        private var snapshot: ArtStream.Snapshot? = null
        private var currentRef: ControlledCapture.Ref? = null

        private fun artEvent(outcome: String) = ControlledCapture.artwork(currentRef, snapshot, outcome)

        fun owned() = CompanionPairing.matches(context, device.address) &&
            device.bondState == BluetoothDevice.BOND_BONDED

        fun fail(stage: String) {
            if (active !== this) return
            PairingTrace.event(context, "GATT rejected stage=$stage")
            disconnect()
        }

        fun runStep(stage: String, action: Link.() -> Unit) {
            if (active !== this) return
            try {
                check(Permissions.hasBle(context))
                action()
            } catch (_: Exception) { fail(stage) }
        }

        private val bonds = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                @Suppress("DEPRECATION")
                val peer = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                if (peer != device) return
                runStep("bond change") {
                    if (intent.action == "android.bluetooth.device.action.KEY_MISSING") {
                        fail("key missing")
                    } else if (intent.action == BluetoothDevice.ACTION_PAIRING_REQUEST) {
                        check(waitingForBond)
                    } else {
                        val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
                        check(waitingForBond && state != BluetoothDevice.BOND_NONE)
                        if (state == BluetoothDevice.BOND_BONDED) {
                            waitingForBond = false
                            subscribe()
                        }
                    }
                }
            }
        }

        fun connect() {
            val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            filter.addAction(BluetoothDevice.ACTION_PAIRING_REQUEST)
            filter.addAction("android.bluetooth.device.action.KEY_MISSING")
            ContextCompat.registerReceiver(context, bonds, filter, ContextCompat.RECEIVER_EXPORTED)
            registered = true
            client = checkNotNull(device.connectGatt(context, false, outbound,
                BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, main))
            PairingTrace.event(context, "GATT connecting")
        }

        private fun finish() {
            check(device.bondState == BluetoothDevice.BOND_BONDED)
            if (enrolling) {
                check(!CompanionPairing.isPaired(context) && CompanionPairing.remember(context, device.address))
            }
            check(owned())
            ready = true
            status.value = State.CONNECTED
            FieldDiagnostics.event(context, Signal.LinkReady)
            ControlledCapture.lifecycle("linkUp")
            PairingTrace.event(context, "bonded GATT ready")
            if (enrolling) BackgroundScan.start(context)
            CompanionPairing.ensureObserving(context)
            DeviceService.start(context)
            MapsNotificationListenerService.refreshActive()
        }

        private val outbound = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, result: Int, state: Int) {
                runStep("connection") {
                    check(g === client && result == 0 && state == BluetoothProfile.STATE_CONNECTED)
                    check(g.requestMtu(247))
                }
            }
            override fun onMtuChanged(g: BluetoothGatt, size: Int, result: Int) {
                runStep("MTU") {
                    check(g === client && result == 0 && size >= MIN_FRAME_MTU)
                    val first = mtu == 23
                    mtu = size
                    if (first) check(g.discoverServices())
                }
            }
            override fun onServicesDiscovered(g: BluetoothGatt, result: Int) {
                runStep("discovery") {
                    check(g === client && result == 0 && data == null)
                    val service = checkNotNull(g.getService(SERVICE_UUID))
                    data = checkNotNull(service.getCharacteristic(dataId))
                    controls = checkNotNull(service.getCharacteristic(controlId))
                    if (enrolling) {
                        check(device.bondState == BluetoothDevice.BOND_NONE)
                        waitingForBond = true
                        check(device.createBond())
                        PairingTrace.event(context, "bond requested")
                    } else subscribe()
                }
            }
            override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, result: Int) {
                runStep("write") {
                    if (result != 0 && writing?.part != null) artEvent("failure")
                    if (g === client && ch === data && result != 0 && writing?.display != null) {
                        ControlledCapture.delivery("writeError", writing?.ref)
                        FieldDiagnostics.event(context, Signal.NavWriteError)
                    }
                    check(g === client && ch === data && result == 0)
                    operation++
                    if (!ready) {
                        finish()
                    } else {
                        val update = checkNotNull(writing)
                        writing = null
                        update.part?.let { if (art.acknowledged(it)) artEvent("complete") }
                        ControlledCapture.delivery("ack", update.ref)
                        if (update.display != null) FieldDiagnostics.event(context,
                            if (update.display == "end||") Signal.ClearAck else Signal.GuidanceAck)
                        if (update.display != null) sent.value = update.display.takeUnless { it == "end||" }
                        drain()
                    }
                }
            }
            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, result: Int) {
                runStep("control subscription") {
                    check(g === client && d.characteristic === controls && d.uuid == cccd && result == 0)
                    check(!ready && device.bondState == BluetoothDevice.BOND_BONDED)
                    startClock()
                }
            }
            override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
                runStep("control") {
                    if (g !== client || ch !== controls || device.bondState != BluetoothDevice.BOND_BONDED)
                        return@runStep
                    // K4 may arrive during the initial encrypted clock write, before its callback.
                    if (art.capability(value)) return@runStep
                    if (!ready || !owned()) return@runStep
                    art.feedback(value)?.let {
                        artEvent(it)
                        drain()
                        return@runStep
                    }
                    val command = playbackCommand(value) ?: return@runStep
                    MediaWatcher.handleCommand(command)
                }
            }
            @Deprecated("Pre-33 callback")
            override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
                if (Build.VERSION.SDK_INT < 33) ch.value?.let { onCharacteristicChanged(g, ch, it) }
            }
            override fun onServiceChanged(gatt: BluetoothGatt) { fail("service changed") }
        }

        @Suppress("DEPRECATION")
        private fun subscribe() {
            check(device.bondState == BluetoothDevice.BOND_BONDED)
            val g = checkNotNull(client)
            val ch = checkNotNull(controls)
            check(g.setCharacteristicNotification(ch, true))
            val d = checkNotNull(ch.getDescriptor(cccd))
            val enable = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) {
                check(g.writeDescriptor(d, enable) == BluetoothStatusCodes.SUCCESS)
            } else {
                d.value = enable
                check(g.writeDescriptor(d))
            }
        }

        // The watch only acknowledges this ordinary clock write on an encrypted bonded link.
        private fun startClock() {
            val now = Calendar.getInstance()
            val t = now.get(Calendar.HOUR_OF_DAY) * 3600 + now.get(Calendar.MINUTE) * 60 + now.get(Calendar.SECOND)
            transmit(byteArrayOf(84, (t shr 16).toByte(), (t shr 8).toByte(), t.toByte()))
            PairingTrace.event(context, "GATT clock submitted")
        }

        @Suppress("DEPRECATION")
        private fun transmit(bytes: ByteArray) {
            check(canWriteFrame(bytes.size, mtu, device.bondState == BluetoothDevice.BOND_BONDED))
            val g = checkNotNull(client)
            val ch = checkNotNull(data)
            if (Build.VERSION.SDK_INT >= 33) {
                check(g.writeCharacteristic(ch, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    BluetoothStatusCodes.SUCCESS)
            } else {
                ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ch.value = bytes
                check(g.writeCharacteristic(ch))
            }
            val id = ++operation
            main.postDelayed({ if (operation == id) fail("write timeout") }, 6000)
        }

        fun enqueue(update: Update) {
            if (!ready) return
            if (update.display != null && pending.containsKey(update.frame[0]))
                FieldDiagnostics.event(context, Signal.ReplacedPending)
            ControlledCapture.delivery("replaced", pending[update.frame[0]]?.ref)
            // Use the legacy queue key even for extended guidance. Never allow a
            // pending snapshot for an older protocol to overtake a new one.
            val payload = update.display
            val queued = if (payload != null && art.enabled) {
                val wasTransferring = art.transferring
                val next = art.select(ApproachGate.wire(payload, update.hint), update.image)
                if (wasTransferring && !art.transferring) artEvent("superseded")
                currentRef = update.ref
                snapshot = next
                artEvent(when {
                    payload == "end||" -> "clear"
                    next.id == 0 -> "fallback"
                    else -> "paired"
                })
                update.copy(frame = next.frame, image = null)
            } else {
                if (payload != null) ControlledCapture.artwork(update.ref, null, "legacy")
                update
            }
            pending[update.frame[0]] = queued
            ControlledCapture.delivery("queued", update.ref)
            if (update.display != null) FieldDiagnostics.event(context,
                if (update.display == "end||") Signal.ClearQueued else Signal.GuidanceQueued)
            drain()
        }

        private fun drain() {
            if (writing != null) return
            while (pending.isNotEmpty()) {
                val key = pending.entries.firstOrNull { it.value.display == "end||" }?.key ?: pending.keys.first()
                val update = pending.remove(key) ?: continue
                if (update.personal && !MapsNotificationListenerService.connected.value) {
                    ControlledCapture.delivery("cancelled", update.ref)
                    continue
                }
                check(owned())
                writing = update
                transmit(update.frame)
                return
            }
            if (!MapsNotificationListenerService.connected.value) return
            val part = art.next() ?: return
            check(owned())
            writing = Update(part.frame, null, true, null, part = part)
            transmit(part.frame)
        }

        fun close() {
            pending.values.forEach { ControlledCapture.delivery("cancelled", it.ref) }
            ControlledCapture.delivery("cancelled", writing?.ref)
            if (art.transferring) artEvent("cancelled")
            art.close()
            currentRef = null
            snapshot = null
            pending.clear()
            writing = null
            if (registered) runCatching { context.unregisterReceiver(bonds) }
            runCatching { client?.disconnect() }
            runCatching { client?.close() }
            if (enrolling && !CompanionPairing.isPaired(context))
                CompanionPairing.removeAssociation(context, device.address)
        }
    }

    fun disconnect() {
        val old = active
        active = null
        ParkedCheck.stop(clear = false)
        if (old != null && status.value == State.CONNECTED) FieldDiagnostics.event(context, Signal.LinkClosed)
        if (old != null && status.value == State.CONNECTED) ControlledCapture.lifecycle("linkDown")
        old?.close()
        status.value = State.DISCONNECTED
        sent.value = null
        MapsNotificationListenerService.clearSession()
    }

    private fun write(frame: ByteArray, displayed: String? = null, personal: Boolean = false,
                      ref: ControlledCapture.Ref? = null, image: ByteArray? = null, hint: Boolean = false) {
        val link = active
        if (link == null || status.value != State.CONNECTED) return ControlledCapture.delivery("cancelled",ref)
        val submit = Runnable {
            if (link !== active) ControlledCapture.delivery("cancelled",ref)
            else link.runStep("send") { enqueue(Update(frame, displayed, personal, ref, image, hint = hint)) }
        }
        if (Looper.myLooper() == main.looper) submit.run() else main.post(submit)
    }

    internal fun send(nav: NavData, ref: ControlledCapture.Ref? = null, image: ByteArray? = null,
                      hint: Boolean = false) {
        val text = nav.toPayload(if (artEnabled) 184 else MAX_PAYLOAD)
        write(navigationFrame(text), text, true, ref, image, hint && image != null)
    }
    internal fun sendRaw(payload: String, personal: Boolean = false, ref: ControlledCapture.Ref? = null) {
        val text = payload.take(184)
        write(navigationFrame(text), text, personal, ref)
    }
    fun sendMedia(payload: String) =
        write(byteArrayOf(77) + payload.take(192).toByteArray(Charsets.US_ASCII), personal = true)
}
