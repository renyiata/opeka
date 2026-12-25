package app.opeka.core.ftms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// RIDE-1, RIDE-2
class MachineFeaturesTest {
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun `power target support is bit 3 of the target settings`() {
        assertEquals(true, MachineFeatures.parse(bytes(0, 0, 0, 0, 0x08, 0, 0, 0))?.supportsPowerTarget)
        assertEquals(false, MachineFeatures.parse(bytes(0, 0, 0, 0, 0xF7, 0, 0, 0))?.supportsPowerTarget)
    }

    @Test
    fun `the KICKR CORE 2 supports power targets`() {
        assertEquals(true, MachineFeatures.parse(bytes(3, 0x40, 0, 0, 0x0C, 0x60, 0, 0))?.supportsPowerTarget)
    }

    @Test
    fun `machine features are not mistaken for target settings`() {
        assertEquals(false, MachineFeatures.parse(bytes(0xFF, 0xFF, 0xFF, 0xFF, 0, 0, 0, 0))?.supportsPowerTarget)
    }

    @Test
    fun `a short value is unreadable`() {
        assertNull(MachineFeatures.parse(bytes(0, 0, 0, 0, 8, 0, 0)))
    }
}
