package app.opeka.core.guard

import app.opeka.core.ftms.PowerRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// RIDE-2, RIDE-5: docs/trainer.md section 5
class TargetGuardTest {
    private val guard = TargetGuard(ftpWatts = 140)

    private fun planned(percent: Double, intensity: Int = 100) =
        TargetRequest.Planned(percent, Intensity.of(intensity))

    private fun TargetGuard.send(request: TargetRequest, nowMs: Long = 0): SafeTarget =
        (check(request, nowMs) as GuardResult.Send).target

    // Check 1

    @Test
    fun `negative and non-numeric targets are rejected in every form`() {
        for (bad in listOf(-0.1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            val requests = listOf(
                TargetRequest.Planned(bad),
                TargetRequest.Watts(bad),
                TargetRequest.Release(bad),
                TargetRequest.Planned(95.0, easeIn = EaseIn(bad, 0.5)),
                TargetRequest.Planned(95.0, easeIn = EaseIn(50.0, bad)),
            )
            for (request in requests) assertEquals("$request", GuardResult.Rejected, guard.check(request, 0))
        }
        assertEquals(GuardResult.Rejected, guard.check(TargetRequest.Planned(95.0, easeIn = EaseIn(50.0, 1.1)), 0))
    }

    @Test
    fun `a rejected target keeps the previous one`() {
        guard.send(planned(95.0))
        guard.check(planned(-1.0), 5_000)
        assertEquals(GuardResult.Unchanged, guard.check(planned(95.0), 10_000))
    }

    @Test
    fun `an FTP of 0 is refused`() {
        assertThrows(IllegalArgumentException::class.java) { TargetGuard(ftpWatts = 0) }
    }

    // Check 2

    @Test
    fun `percent of FTP becomes whole watts`() {
        assertEquals(133, guard.send(planned(95.0)).watts)
        assertEquals(85, guard.send(planned(61.0), 1_000).watts)
        assertEquals(88, guard.send(planned(63.0), 2_000).watts)
    }

    @Test
    fun `intensity applies to planned targets only`() {
        assertEquals(126, guard.send(planned(100.0, intensity = 90)).watts)
        assertEquals(50, guard.send(TargetRequest.Watts(50.0), 1_000).watts)
    }

    @Test
    fun `intensity moves by 5 and stays from 50 to 120`() {
        assertEquals(105, Intensity.AS_PLANNED.raised().percent)
        assertEquals(95, Intensity.AS_PLANNED.lowered().percent)
        assertEquals(120, Intensity.of(120).raised().percent)
        assertEquals(50, Intensity.of(50).lowered().percent)
        for (bad in listOf(45, 125, 97)) {
            assertThrows(IllegalArgumentException::class.java) { Intensity.of(bad) }
        }
    }

    // Check 3

    @Test
    fun `targets are capped at 150 percent of FTP`() {
        assertEquals(210, guard.send(planned(150.0)).watts)
        assertEquals(GuardResult.Unchanged, guard.check(planned(151.0), 1_000))
        assertEquals(GuardResult.Unchanged, guard.check(TargetRequest.Watts(500.0), 2_000))
    }

    @Test
    fun `raising intensity never bypasses the cap`() {
        assertEquals(210, guard.send(planned(140.0, intensity = 120)).watts)
    }

    @Test
    fun `a confirmed workout may go over the cap, but intensity can't add to that`() {
        val confirmed = TargetGuard(ftpWatts = 140, overCapConfirmed = true)
        assertEquals(224, confirmed.send(planned(160.0)).watts)
        assertEquals(GuardResult.Unchanged, confirmed.check(planned(160.0, intensity = 120), 1_000))
        assertEquals(210, confirmed.send(planned(140.0, intensity = 120), 2_000).watts)
        assertEquals(GuardResult.Unchanged, confirmed.check(TargetRequest.Watts(500.0), 3_000))
    }

    // TEST-1
    @Test
    fun `a test may go up to 200 percent of FTP and never higher`() {
        val test = TargetGuard(ftpWatts = 140, isTest = true)
        assertEquals(279, test.send(planned(199.0)).watts)
        assertEquals(280, test.send(planned(230.0), 1_000).watts)
        assertEquals(GuardResult.Unchanged, test.check(planned(200.0, intensity = 120), 2_000))
        assertEquals("only planned targets", 210, test.send(TargetRequest.Watts(500.0), 3_000).watts)
    }

    @Test
    fun `rounding never goes over the cap`() {
        // 150% of 141 W is 211.5 W
        assertEquals(211, TargetGuard(ftpWatts = 141).send(planned(150.0)).watts)
        val coarse = TargetGuard(ftpWatts = 140, range = PowerRange(0, 1000, 25))
        assertEquals(200, coarse.send(planned(150.0)).watts)
    }

    // Check 4

    @Test
    fun `targets stay in the trainer's range`() {
        val narrow = TargetGuard(ftpWatts = 140, range = PowerRange(60, 120, 1))
        assertEquals(120, narrow.send(planned(95.0)).watts)
        assertEquals(60, narrow.send(TargetRequest.Release(38.5), 0).watts)
    }

    @Test
    fun `without a readable range the limit is 1000 W`() {
        assertEquals(1000, TargetGuard(ftpWatts = 900).send(TargetRequest.Watts(1200.0)).watts)
    }

    @Test
    fun `targets use the nearest trainer step, counted from its minimum`() {
        val stepped = TargetGuard(ftpWatts = 140, range = PowerRange(3, 998, 5))
        assertEquals(133, stepped.send(TargetRequest.Watts(132.0)).watts)
        assertEquals(128, stepped.send(TargetRequest.Watts(130.0), 1_000).watts)
    }

    @Test
    fun `a negative trainer minimum never gives a negative target`() {
        val odd = TargetGuard(ftpWatts = 140, range = PowerRange(-10, 1000, 25))
        assertEquals(0, odd.send(TargetRequest.Watts(0.0)).watts)
    }

    // Check 5

    @Test
    fun `an unchanged whole-watt target is not sent again`() {
        guard.send(planned(95.0))
        assertEquals(GuardResult.Unchanged, guard.check(planned(95.1), 5_000))
    }

    @Test
    fun `targets are at least 1 s apart`() {
        guard.send(planned(95.0))
        assertEquals(GuardResult.TooSoon, guard.check(planned(55.0), 999))
        assertEquals(77, guard.send(planned(55.0), 1_000).watts)
    }

    // RIDE-6

    @Test
    fun `a release skips the rate limit and is marked as a release`() {
        assertFalse(guard.send(planned(95.0)).isRelease)
        val release = guard.send(TargetRequest.Release(50.0), 1)
        assertEquals(50, release.watts)
        assertTrue(release.isRelease)
        assertEquals(GuardResult.TooSoon, guard.check(planned(95.0), 1_000))
        assertEquals(133, guard.send(planned(95.0), 1_001).watts)
    }

    @Test
    fun `a release still passes the cap`() {
        assertEquals(30, TargetGuard(ftpWatts = 20).send(TargetRequest.Release(50.0)).watts)
    }

    // RIDE-1

    @Test
    fun `the same target is sent again after a reset, but not sooner than 1 s`() {
        guard.send(planned(95.0))
        guard.forgetLastSent()
        assertEquals(GuardResult.TooSoon, guard.check(planned(95.0), 999))
        assertEquals(133, guard.send(planned(95.0), 1_000).watts)
    }

    @Test
    fun `the same release is sent again at once after a reset`() {
        guard.send(TargetRequest.Release(50.0))
        guard.forgetLastSent()
        assertEquals(50, guard.send(TargetRequest.Release(50.0), 1).watts)
    }

    @Test
    fun `easing in moves from the released target to the planned one`() {
        fun eased(fraction: Double) = TargetRequest.Planned(95.0, easeIn = EaseIn(50.0, fraction))
        assertEquals(50, guard.send(eased(0.0)).watts)
        assertEquals(92, guard.send(eased(0.5), 1_000).watts)
        assertEquals(133, guard.send(eased(1.0), 2_000).watts)
    }

    @Test
    fun `easing in ends at the capped target`() {
        val halfway = TargetRequest.Planned(200.0, easeIn = EaseIn(50.0, 0.5))
        assertEquals(130, guard.send(halfway).watts)
    }
}
