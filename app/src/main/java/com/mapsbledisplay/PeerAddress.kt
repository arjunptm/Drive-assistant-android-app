package com.mapsbledisplay

import java.util.Locale

/** BluetoothAdapter.getRemoteDevice(String) requires upper-case colon-separated hex. */
internal fun canonicalBluetoothAddress(address: String): String? =
    address.takeIf { Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}").matches(it) }
        ?.uppercase(Locale.ROOT)
