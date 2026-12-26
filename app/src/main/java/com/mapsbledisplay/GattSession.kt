package com.mapsbledisplay

// One type byte plus at most 192 display bytes and three ATT header bytes.
internal const val MAX_PAYLOAD = 192
internal const val MIN_FRAME_MTU = MAX_PAYLOAD + 1 + 3

internal fun navigationFrame(payload: String) =
    byteArrayOf(78) + payload.take(MAX_PAYLOAD).toByteArray(Charsets.US_ASCII)

internal fun canWriteFrame(size: Int, mtu: Int, bonded: Boolean) =
    bonded && mtu >= MIN_FRAME_MTU && size in 1..(MAX_PAYLOAD + 1)

internal fun playbackCommand(value: ByteArray): Byte? =
    value.singleOrNull()?.takeIf { it.toInt().toChar() in "PNV" }
