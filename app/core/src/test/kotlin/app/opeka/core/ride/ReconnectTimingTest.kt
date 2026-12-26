package app.opeka.core.ride

import app.opeka.core.ride.ReconnectTiming.Phase
import org.junit.Assert.assertEquals
import org.junit.Test

// RIDE-1: docs/trainer.md section 7
class ReconnectTimingTest {
    private val timing = ReconnectTiming(startedAtMs = 0)

    private fun tick(
        atMs: Long,
        lastPacketAtMs: Long? = atMs,
        linkUp: Boolean = true,
        isPedaling: Boolean = true,
        ridePaused: Boolean = false,
    ) = timing.tick(atMs, linkUp, lastPacketAtMs, isPedaling, ridePaused)

    private val lost = Phase.Reconnecting(offerChoices = false)

    @Test
    fun `no data for 3 s warns and for 5 s reconnects`() {
        assertEquals(Phase.Connected, tick(10_000))
        assertEquals(Phase.Connected, tick(12_999, lastPacketAtMs = 10_000))
        assertEquals(Phase.SignalLost, tick(13_000, lastPacketAtMs = 10_000))
        assertEquals(Phase.SignalLost, tick(14_999, lastPacketAtMs = 10_000))
        assertEquals(lost, tick(15_000, lastPacketAtMs = 10_000))
    }

    @Test
    fun `data within 5 s clears the warning without a countdown`() {
        tick(10_000)
        assertEquals(Phase.SignalLost, tick(14_000, lastPacketAtMs = 10_000))
        assertEquals(Phase.Connected, tick(14_500))
    }

    @Test
    fun `a trainer that never sends data is also lost after 5 s`() {
        assertEquals(Phase.SignalLost, tick(4_999, lastPacketAtMs = null))
        assertEquals(lost, tick(5_000, lastPacketAtMs = null))
    }

    @Test
    fun `a reported disconnect reconnects at once`() {
        tick(10_000)
        assertEquals(lost, tick(10_500, lastPacketAtMs = 10_400, linkUp = false))
    }

    @Test
    fun `data from before the drop does not count as back`() {
        tick(10_500, lastPacketAtMs = 10_400, linkUp = false)
        assertEquals(lost, tick(11_000, lastPacketAtMs = 10_400))
        assertEquals(lost, tick(11_500, lastPacketAtMs = null))
        assertEquals(Phase.Countdown(3), tick(12_000))
    }

    @Test
    fun `the countdown waits for pedaling, then runs 3 s`() {
        tick(10_000, linkUp = false)
        assertEquals(Phase.WaitingForPedaling, tick(12_000, isPedaling = false))
        assertEquals(Phase.WaitingForPedaling, tick(30_000, isPedaling = false))
        assertEquals(Phase.Countdown(3), tick(31_000))
        assertEquals(Phase.Countdown(2), tick(32_000))
        assertEquals(Phase.Countdown(1), tick(33_999))
        assertEquals(Phase.Connected, tick(34_000))
    }

    @Test
    fun `stopping during the countdown starts it again`() {
        tick(10_000, linkUp = false)
        tick(12_000)
        assertEquals(Phase.WaitingForPedaling, tick(14_000, isPedaling = false))
        assertEquals(Phase.Countdown(3), tick(15_000))
    }

    @Test
    fun `a second drop during the countdown reconnects again`() {
        tick(10_000, linkUp = false)
        tick(12_000)
        assertEquals(lost, tick(13_000, linkUp = false))
    }

    @Test
    fun `a paused ride needs no countdown`() {
        tick(10_000, linkUp = false, ridePaused = true)
        assertEquals(Phase.Connected, tick(12_000, ridePaused = true))
    }

    @Test
    fun `choices are offered after 2 minutes`() {
        tick(10_000, linkUp = false)
        assertEquals(lost, tick(129_999, linkUp = false))
        assertEquals(Phase.Reconnecting(offerChoices = true), tick(130_000, linkUp = false))
        assertEquals(Phase.Countdown(3), tick(140_000))
    }

    @Test
    fun `retries wait 0, 1, 2, 5 and 10 s, then 10 s each`() {
        val seconds = (0..6).map { ReconnectTiming.retryDelayMs(it) / 1_000 }
        assertEquals(listOf(0L, 1L, 2L, 5L, 10L, 10L, 10L), seconds)
    }

    // RIDE-7
    @Test
    fun `a resumed ride returns like one that lost its trainer`() {
        val resumed = ReconnectTiming(startedAtMs = 0, connected = false)
        assertEquals(Phase.Reconnecting(false), resumed.tick(0, false, null, isPedaling = false, ridePaused = false))
        assertEquals(Phase.WaitingForPedaling, resumed.tick(2_000, true, 1_900, isPedaling = false, ridePaused = false))
        assertEquals(Phase.Countdown(3), resumed.tick(3_000, true, 2_900, isPedaling = true, ridePaused = false))
    }
}
