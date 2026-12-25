package app.opeka.core

import java.security.SecureRandom
import java.util.UUID

private val random = SecureRandom()

/** A new record ID: 48 bits of time, then random bits, as in RFC 9562 section 5.7. */
fun uuidV7(unixMs: Long = System.currentTimeMillis()): UUID {
    val high = (unixMs shl 16) or 0x7000L or (random.nextLong() and 0x0FFFL)
    val low = (random.nextLong() ushr 2) or Long.MIN_VALUE
    return UUID(high, low)
}
