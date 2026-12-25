package app.opeka.core.ftms

import app.opeka.core.hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// RIDE-3: docs/trainer.md sections 4 and 8
class ReadingsMergerTest {
    private val merger = ReadingsMerger()
    private val cadence85 = hex("05 00 AA 00")
    private val cadence0 = hex("05 00 00 00")
    private val power133 = hex("41 00 85 00")

    @Test
    fun `packets with different fields are combined`() {
        merger.onPacket(cadence85, 0)
        merger.onPacket(power133, 500)
        val readings = merger.readingsAt(1_000)
        assertEquals(85.0, readings.cadenceRpm!!, 0.0)
        assertEquals(133, readings.powerWatts)
        assertNull(readings.speedMps)
    }

    @Test
    fun `each value goes stale on its own after 3 s`() {
        merger.onPacket(cadence85, 0)
        merger.onPacket(power133, 500)
        assertEquals(85.0, merger.readingsAt(3_000).cadenceRpm!!, 0.0)
        val later = merger.readingsAt(3_001)
        assertNull(later.cadenceRpm)
        assertEquals(133, later.powerWatts)
    }

    @Test
    fun `short packets are counted and change nothing`() {
        merger.onPacket(cadence85, 0)
        merger.onPacket(hex("05 00 AA"), 1_000)
        assertEquals(1, merger.shortPacketCount)
        assertEquals(0L, merger.lastPacketAtMs)
        assertNull(merger.readingsAt(3_001).cadenceRpm)
    }

    @Test
    fun `clearing forgets old values`() {
        merger.onPacket(cadence85, 0)
        merger.clear()
        assertNull(merger.lastPacketAtMs)
        assertEquals(Readings(null, null, null, trainerSendsCadence = false), merger.readingsAt(0))
    }

    @Test
    fun `power counts as pedaling only if the trainer sends no cadence`() {
        assertFalse(merger.readingsAt(0).isPedaling)
        merger.onPacket(power133, 0)
        assertTrue(merger.readingsAt(0).isPedaling)
        merger.onPacket(cadence0, 0)
        assertFalse(merger.readingsAt(0).isPedaling)
        merger.onPacket(cadence85, 0)
        assertTrue(merger.readingsAt(0).isPedaling)
    }

    @Test
    fun `stale cadence does not fall back to power`() {
        merger.onPacket(cadence85, 0)
        merger.onPacket(power133, 3_500)
        assertFalse(merger.readingsAt(3_500).isPedaling)
    }
}
