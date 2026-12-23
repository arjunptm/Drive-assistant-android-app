package com.mapsbledisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PeerAddressTest {
    @Test fun lowerAndMixedCaseAddressesNormalizeWithoutChangingIdentity() {
        assertEquals("02:AB:CD:EF:01:23", canonicalBluetoothAddress("02:ab:cd:ef:01:23"))
        assertEquals("02:AB:CD:EF:01:23", canonicalBluetoothAddress("02:aB:Cd:eF:01:23"))
        assertEquals("02:AB:CD:EF:01:23", canonicalBluetoothAddress("02:AB:CD:EF:01:23"))
    }

    @Test fun malformedAddressesAreRejected() {
        assertNull(canonicalBluetoothAddress("02-ab-cd-ef-01-23"))
        assertNull(canonicalBluetoothAddress("02:AB:CD:EF:01"))
        assertNull(canonicalBluetoothAddress("02:AB:CD:EF:01:ZZ"))
        assertNull(canonicalBluetoothAddress(" 02:AB:CD:EF:01:23"))
    }
}
