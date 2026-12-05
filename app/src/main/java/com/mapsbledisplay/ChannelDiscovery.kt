package com.mapsbledisplay

/** One fresh read per link attempt. Android serializes the callbacks on the main handler. */
internal class ChannelDiscovery {
    private enum class Step { CONNECT, SERVICE, READ, DISCONNECT, COMPLETE }
    private var channel: Int? = null
    private var step = Step.CONNECT

    fun connected(): Boolean {
        if (step != Step.CONNECT) return false
        step = Step.SERVICE
        return true
    }

    fun reading(): Boolean {
        if (step != Step.SERVICE) return false
        step = Step.READ
        return true
    }

    fun accept(value: ByteArray): Boolean {
        if (step != Step.READ) return false
        if (value.size != 2 || value[1] != 0.toByte()) {
            cancel()
            return false
        }
        val parsed = value[0].toInt() and 0xff
        if (parsed !in 0x80..0xff) {
            cancel()
            return false
        }
        channel = parsed
        step = Step.DISCONNECT
        return true
    }

    fun disconnected(): Int? {
        val result = channel.takeIf { step == Step.DISCONNECT }
        cancel()
        return result
    }

    fun cancel() {
        channel = null
        step = Step.COMPLETE
    }
}
