package app.opeka.core.ftms

import app.opeka.core.hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// RIDE-2: `2AD8`, docs/trainer.md sections 1 and 5
class PowerRangeTest {
    @Test
    fun `minimum, maximum and step are read`() {
        assertEquals(PowerRange(10, 1500, 5), PowerRange.parse(hex("0A 00 DC 05 05 00")))
    }

    @Test
    fun `the KICKR CORE 2 offers 0 to 2000 W`() {
        assertEquals(PowerRange(0, 2000, 1), PowerRange.parse(hex("00 00 D0 07 01 00")))
    }

    @Test
    fun `a negative minimum is read as signed`() {
        assertEquals(PowerRange(-10, 1000, 1), PowerRange.parse(hex("F6 FF E8 03 01 00")))
    }

    @Test
    fun `a step of 0 becomes 1 W`() {
        assertEquals(PowerRange(0, 800, 1), PowerRange.parse(hex("00 00 20 03 00 00")))
    }

    @Test
    fun `short and empty ranges are not used`() {
        for (bytes in listOf("", "00 00 E8 03 01", "00 00 00 00 01 00", "64 00 32 00 01 00")) {
            assertNull(bytes, PowerRange.parse(hex(bytes)))
        }
    }

    @Test
    fun `default range is 0 to 1000 W`() {
        assertEquals(PowerRange(0, 1000, 1), PowerRange.DEFAULT)
    }
}
