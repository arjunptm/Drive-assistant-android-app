package com.mapsbledisplay

import org.junit.Assert.*
import org.junit.Test

class ChannelDiscoveryTest {
    private fun awaitingValue() = ChannelDiscovery().apply {
        assertTrue(connected())
        assertTrue(reading())
    }

    @Test fun acceptsOnlyDynamicLittleEndianChannel() {
        assertEquals(0x80, awaitingValue().apply { assertTrue(accept(byteArrayOf(0x80.toByte(), 0))) }.disconnected())
        assertEquals(0xff, awaitingValue().apply { assertTrue(accept(byteArrayOf(0xff.toByte(), 0))) }.disconnected())
        for (bad in listOf(byteArrayOf(), byteArrayOf(0x81.toByte()),
            byteArrayOf(0x81.toByte(), 0, 0), byteArrayOf(0, 0x81.toByte()),
            byteArrayOf(0x7f, 0), byteArrayOf(0, 1))) {
            val operation = awaitingValue()
            assertFalse(operation.accept(bad))
            assertFalse(operation.accept(byteArrayOf(0x81.toByte(), 0)))
        }
    }

    @Test fun outOfOrderOrDuplicateCallbacksDoNotAdvance() {
        val operation = ChannelDiscovery()
        assertFalse(operation.reading())
        assertFalse(operation.accept(byteArrayOf(0x81.toByte(), 0)))
        assertTrue(operation.connected())
        assertFalse(operation.connected())
        assertTrue(operation.reading())
        assertFalse(operation.reading())
        assertTrue(operation.accept(byteArrayOf(0x81.toByte(), 0)))
        assertEquals(0x81, operation.disconnected())
        assertNull(operation.disconnected())
        assertFalse(operation.accept(byteArrayOf(0x81.toByte(), 0)))
    }

    @Test fun cancellationDiscardsLateDiscoveryFromEveryStage() {
        for (attempt in listOf(ChannelDiscovery(), ChannelDiscovery().apply { connected() }, awaitingValue(),
            awaitingValue().apply { accept(byteArrayOf(0x81.toByte(), 0)) })) {
            attempt.cancel()
            assertFalse(attempt.connected())
            assertFalse(attempt.reading())
            assertFalse(attempt.accept(byteArrayOf(0x81.toByte(), 0)))
            assertNull(attempt.disconnected())
        }
    }
    @Test fun earlyDisconnectCannotSupplyChannel() {
        val operation = awaitingValue()
        assertNull(operation.disconnected())
        assertFalse(operation.accept(byteArrayOf(0x81.toByte(), 0)))
    }
}
