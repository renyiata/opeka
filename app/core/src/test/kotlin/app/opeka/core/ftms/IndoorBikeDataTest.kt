package app.opeka.core.ftms

import app.opeka.core.hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

// RIDE-3: docs/trainer.md section 4
class IndoorBikeDataTest {
    // Flag bit to field length, copied from the table. Bit 0 is separate because it is inverted.
    private val lengths = mapOf(1 to 2, 2 to 2, 3 to 2, 4 to 3, 5 to 2, 6 to 2, 7 to 2, 8 to 5, 9 to 1, 10 to 1, 11 to 2, 12 to 2)

    /** Builds a packet with 85 rpm and 133 W where present, and FF in every field the app skips. */
    private fun packet(bits: Set<Int>, withSpeed: Boolean): ByteArray {
        val flags = bits.fold(if (withSpeed) 0 else 1) { acc, bit -> acc or (1 shl bit) }
        var bytes = byteArrayOf(flags.toByte(), (flags shr 8).toByte())
        if (withSpeed) bytes += hex("C4 09")
        for (bit in bits.sorted()) {
            bytes += when (bit) {
                2 -> hex("AA 00")
                6 -> hex("85 00")
                else -> ByteArray(lengths.getValue(bit)) { -1 }
            }
        }
        return bytes
    }

    @Test
    fun `documented example is read`() {
        val data = IndoorBikeData.parse(hex("44 00 C4 09 AA 00 85 00"))!!
        assertEquals(25.0, data.speedMps!! * 3.6, 1e-9)
        assertEquals(85.0, data.cadenceRpm!!, 0.0)
        assertEquals(133, data.powerWatts)
    }

    @Test
    fun `each flag moves the later fields by the right amount`() {
        for (bit in lengths.keys) {
            for (withSpeed in listOf(true, false)) {
                val name = "bit $bit, speed $withSpeed"
                val data = IndoorBikeData.parse(packet(setOf(2, 6, bit), withSpeed))!!
                assertEquals(name, 85.0, data.cadenceRpm!!, 0.0)
                assertEquals(name, 133, data.powerWatts)
                assertEquals(name, withSpeed, data.speedMps != null)
            }
        }
    }

    @Test
    fun `all fields together are read`() {
        val data = IndoorBikeData.parse(packet(lengths.keys, withSpeed = true))!!
        assertEquals(85.0, data.cadenceRpm!!, 0.0)
        assertEquals(133, data.powerWatts)
    }

    @Test
    fun `a packet one byte too short is refused for every flag`() {
        for (bit in lengths.keys) {
            val whole = packet(setOf(bit), withSpeed = false)
            assertNotNull("bit $bit", IndoorBikeData.parse(whole))
            assertNull("bit $bit", IndoorBikeData.parse(whole.copyOf(whole.size - 1)))
        }
        assertNull(IndoorBikeData.parse(hex("00 00 C4")))
        assertNull(IndoorBikeData.parse(hex("44")))
        assertNull(IndoorBikeData.parse(hex("")))
    }

    @Test
    fun `fields not in the packet are null, not 0`() {
        assertEquals(IndoorBikeData(null, null, null), IndoorBikeData.parse(hex("01 00")))
    }

    @Test
    fun `half revolutions and negative power are kept`() {
        val data = IndoorBikeData.parse(hex("45 00 AB 00 FB FF"))!!
        assertEquals(85.5, data.cadenceRpm!!, 0.0)
        assertEquals(-5, data.powerWatts)
    }
}
