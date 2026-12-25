package app.opeka.core.ftms

// FTMS values are little-endian.

internal fun ByteArray.uint8(offset: Int): Int = this[offset].toInt() and 0xFF

internal fun ByteArray.uint16(offset: Int): Int = uint8(offset) or (uint8(offset + 1) shl 8)

internal fun ByteArray.sint16(offset: Int): Int = uint16(offset).toShort().toInt()
