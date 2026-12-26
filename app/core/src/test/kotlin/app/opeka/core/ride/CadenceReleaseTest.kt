package app.opeka.core.ride

import app.opeka.core.ride.CadenceRelease.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// RIDE-6: docs/trainer.md section 6
class CadenceReleaseTest {
    private val release = CadenceRelease(startedAtMs = 0)

    private fun tick(atMs: Long, rpm: Double?, watts: Int? = 100) = release.tick(atMs, rpm, watts)

    /** Rides at 85 rpm until the first 10 s have passed. */
    private fun rideNormally(untilMs: Long = 20_000) {
        for (t in 0..untilMs step 1_000) assertEquals(State.NORMAL, tick(t, 85.0))
    }

    private fun releaseAt(atMs: Long) = assertEquals(State.RELEASED, tick(atMs, 45.0))

    // Low cadence

    @Test
    fun `below 50 rpm for 3 s releases`() {
        for (t in 0L..16_000 step 1_000) tick(t, 60.0)
        assertEquals(State.NORMAL, tick(17_000, 49.5))
        assertEquals(State.NORMAL, tick(19_999, 49.5))
        assertEquals(State.RELEASED, tick(20_000, 49.5))
    }

    @Test
    fun `50 rpm does not release`() {
        for (t in 0L..30_000 step 1_000) assertEquals(State.NORMAL, tick(t, 50.0))
    }

    @Test
    fun `reaching 50 rpm restarts the 3 s`() {
        for (t in 0L..16_000 step 1_000) tick(t, 60.0)
        tick(17_000, 49.0)
        tick(19_000, 50.0)
        tick(19_500, 49.0)
        assertEquals(State.NORMAL, tick(22_499, 49.0))
        assertEquals(State.RELEASED, tick(22_500, 49.0))
    }

    // Sudden drop

    @Test
    fun `a 25 rpm drop within 3 s to below 60 releases at once`() {
        rideNormally()
        assertEquals(State.RELEASED, tick(23_000, 59.5))
    }

    @Test
    fun `a drop of less than 25 rpm does not release`() {
        for (t in 0L..20_000 step 1_000) tick(t, 80.0)
        assertEquals(State.NORMAL, tick(21_000, 55.5))
        assertEquals(State.RELEASED, tick(21_500, 55.0))
    }

    @Test
    fun `a drop to 60 rpm does not release`() {
        for (t in 0L..20_000 step 1_000) tick(t, 95.0)
        assertEquals(State.NORMAL, tick(21_000, 60.0))
    }

    @Test
    fun `a drop slower than 3 s does not release`() {
        rideNormally()
        assertEquals(State.NORMAL, tick(23_001, 59.5))
    }

    // Grace

    @Test
    fun `nothing triggers in the first 10 s`() {
        tick(0, 85.0)
        for (t in 1_000L..9_000 step 1_000) assertEquals(State.NORMAL, tick(t, 0.0, 0))
        assertEquals(State.NORMAL, tick(9_999, 0.0, 0))
        assertEquals(State.PAUSED, tick(10_000, 0.0, 0))
    }

    @Test
    fun `low cadence that started in the first 10 s releases when they end`() {
        for (t in 0L..9_000 step 1_000) assertEquals(State.NORMAL, tick(t, 45.0))
        assertEquals(State.NORMAL, tick(9_999, 45.0))
        releaseAt(10_000)
    }

    @Test
    fun `after a resume and a reconnect, too slow a cadence releases after 3 s`() {
        rideNormally()
        release.pause()
        release.resume(21_000)
        for (t in 21_000L..23_000 step 1_000) assertNotEquals(State.RELEASED, tick(t, 45.0))
        releaseAt(24_000)

        release.reconnected(40_000)
        for (t in 40_000L..42_000 step 1_000) assertNotEquals(State.RELEASED, tick(t, 45.0))
        releaseAt(43_000)
    }

    @Test
    fun `resistance is back 1500 ms after a pause, but takes 10 s after a release`() {
        rideNormally()
        release.pause()
        release.resume(21_000)
        assertEquals(0.5, release.rampBackFraction(21_750), 1e-9)
        assertEquals(State.RECOVERING, tick(22_499, 80.0))
        assertEquals(State.NORMAL, tick(22_500, 80.0))
        releaseAt(25_500)
        for (t in 26_000L..29_000 step 1_000) tick(t, 70.0)
        assertEquals(State.RECOVERING, tick(38_999, 70.0))
        assertEquals(State.NORMAL, tick(39_000, 70.0))
    }

    // Stale readings

    @Test
    fun `stale cadence is not zero cadence`() {
        rideNormally()
        for (t in 21_000L..40_000 step 1_000) assertEquals(State.NORMAL, tick(t, null, null))
    }

    @Test
    fun `stale cadence restarts the 3 s`() {
        for (t in 0L..16_000 step 1_000) tick(t, 60.0)
        tick(17_000, 45.0)
        tick(19_000, null)
        assertEquals(State.NORMAL, tick(20_000, 45.0))
        releaseAt(23_000)
    }

    // Recovery

    @Test
    fun `65 rpm for 3 s ramps back over 10 s`() {
        rideNormally()
        releaseAt(21_000)
        assertEquals(0.0, release.rampBackFraction(21_000), 0.0)
        assertEquals(State.RELEASED, tick(22_000, 65.0))
        assertEquals(State.RELEASED, tick(24_999, 65.0))
        assertEquals(State.RECOVERING, tick(25_000, 65.0))
        assertEquals(0.5, release.rampBackFraction(30_000), 1e-9)
        assertEquals(State.RECOVERING, tick(34_999, 65.0))
        assertEquals(State.NORMAL, tick(35_000, 65.0))
        assertEquals(1.0, release.rampBackFraction(35_000), 0.0)
    }

    @Test
    fun `64_5 rpm stays released`() {
        rideNormally()
        releaseAt(21_000)
        for (t in 22_000L..40_000 step 1_000) assertEquals(State.RELEASED, tick(t, 64.5))
    }

    @Test
    fun `slowing down while ramping back releases again`() {
        rideNormally()
        releaseAt(21_000)
        for (t in 22_000L..25_000 step 1_000) tick(t, 70.0)
        assertEquals(State.RECOVERING, release.state)
        tick(26_000, 48.0)
        assertEquals(State.RELEASED, tick(29_000, 48.0))
    }

    // Pause

    @Test
    fun `zero cadence for 5 s pauses`() {
        rideNormally()
        assertEquals(State.RELEASED, tick(21_000, 0.0))
        assertEquals(State.RELEASED, tick(25_999, 0.0))
        assertEquals(State.PAUSED, tick(26_000, 0.0))
    }

    @Test
    fun `zero power for 5 s pauses even without cadence`() {
        for (t in 0L..20_000 step 1_000) tick(t, null, 100)
        assertEquals(State.NORMAL, tick(21_000, null, 0))
        assertEquals(State.NORMAL, tick(25_999, null, 0))
        assertEquals(State.PAUSED, tick(26_000, null, 0))
    }

    @Test
    fun `an automatic pause ends at 65 rpm for 3 s`() {
        rideNormally()
        for (t in 21_000L..26_000 step 1_000) tick(t, 0.0, 0)
        assertEquals(State.PAUSED, release.state)
        assertFalse(release.pausedByRider)
        for (t in 27_000L..35_000 step 1_000) assertEquals(State.PAUSED, tick(t, 64.5))
        assertEquals(State.PAUSED, tick(36_000, 65.0))
        assertEquals(State.PAUSED, tick(38_999, 65.0))
        assertEquals(State.RECOVERING, tick(39_000, 65.0))
    }

    @Test
    fun `an automatic pause also ends when Resume is tapped`() {
        rideNormally()
        for (t in 21_000L..26_000 step 1_000) tick(t, 0.0, 0)
        release.resume(27_000)
        assertEquals(State.RECOVERING, release.state)
    }

    // RIDE-4
    @Test
    fun `a pause the rider tapped ends only when Resume is tapped`() {
        rideNormally()
        release.pause()
        for (t in 21_000L..60_000 step 1_000) assertEquals(State.PAUSED, tick(t, 90.0))
        assertTrue(release.pausedByRider)
        release.resume(61_000)
        assertEquals(State.RECOVERING, release.state)
        assertFalse(release.pausedByRider)
    }

    // RIDE-1
    @Test
    fun `a reconnect does not end a pause`() {
        rideNormally()
        release.pause()
        release.reconnected(30_000)
        assertEquals(State.PAUSED, release.state)
    }

    // Offer and released target

    @Test
    fun `two releases in one step offer a lower intensity`() {
        rideNormally()
        releaseAt(21_000)
        assertFalse(release.shouldOfferLowerIntensity)
        for (t in 22_000L..25_000 step 1_000) tick(t, 85.0)
        releaseAt(26_000)
        assertTrue(release.shouldOfferLowerIntensity)
        release.stepChanged()
        assertFalse(release.shouldOfferLowerIntensity)
    }

    @Test
    fun `the released target is half the current one, up to 50 W`() {
        assertEquals(38.5, CadenceRelease.releasedWatts(77.0), 0.0)
        assertEquals(50.0, CadenceRelease.releasedWatts(100.0), 0.0)
        assertEquals(50.0, CadenceRelease.releasedWatts(133.0), 0.0)
    }

    /** Ticks once a second after the first 10 s at 85 rpm, and returns the state after each reading. */
    private fun coast(plannedWatts: Double, vararg readings: Pair<Double?, Int?>): List<CadenceRelease.State> {
        val release = CadenceRelease(startedAtMs = 0)
        (0L..15L).forEach { release.tick(it * 1_000, 85.0, 90, plannedWatts) }
        return readings.mapIndexed { i, (rpm, watts) -> release.tick((16L + i) * 1_000, rpm, watts, plannedWatts) }
    }

    private val zero = 0.0 to 0

    // RIDE-6
    @Test
    fun `below 100 W, readings of 0 pause only after 7 s`() {
        val states = coast(99.9, *Array(8) { zero })
        assertEquals(List(7) { CadenceRelease.State.NORMAL } + CadenceRelease.State.PAUSED, states)
    }

    // RIDE-6
    @Test
    fun `at 100 W a drop to 0 rpm still releases at once`() {
        assertEquals(CadenceRelease.State.RELEASED, coast(100.0, zero).last())
    }

    // RIDE-6
    @Test
    fun `below 100 W, any movement starts the 7 s again`() {
        val states = coast(80.0, *Array(6) { zero }, 78.0 to 17, *Array(7) { zero })
        assertEquals(setOf(CadenceRelease.State.NORMAL), states.toSet())
    }

    // RIDE-6
    @Test
    fun `no power while pedaling fast pauses at 100 W but not below`() {
        val spinning = Array(20) { 105.0 to 0 }
        assertEquals(CadenceRelease.State.NORMAL, coast(80.0, *spinning).last())
        assertTrue(CadenceRelease.State.PAUSED in coast(100.0, *spinning))
    }

    // RIDE-6
    @Test
    fun `below 100 W, slow pedaling still releases`() {
        assertEquals(CadenceRelease.State.RELEASED, coast(80.0, 45.0 to 40).last())
        // Already too slow before the zeros.
        val gradual = coast(80.0, 65.0 to 60, 65.0 to 60, 65.0 to 60, 65.0 to 60, 48.0 to 40, zero, zero, zero)
        assertEquals(CadenceRelease.State.RELEASED, gradual.last())
    }

    // RIDE-6
    @Test
    fun `below 100 W, a trainer without cadence pauses after 7 s without power`() {
        val states = coast(80.0, *Array(8) { null to 0 })
        assertEquals(CadenceRelease.State.NORMAL, states[6])
        assertEquals(CadenceRelease.State.PAUSED, states[7])
    }
}
