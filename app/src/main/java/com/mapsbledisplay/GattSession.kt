package com.mapsbledisplay

// One type byte plus at most 192 display bytes and three ATT header bytes.
internal const val MIN_FRAME_MTU = 196

internal fun canWriteFrame(size: Int, mtu: Int, bonded: Boolean) =
    bonded && mtu >= MIN_FRAME_MTU && size in 1..193

internal fun playbackCommand(value: ByteArray): Byte? =
    value.singleOrNull()?.takeIf { it.toInt().toChar() in "PNV" }
