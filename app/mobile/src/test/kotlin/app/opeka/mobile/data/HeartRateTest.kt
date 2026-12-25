package app.opeka.mobile.data

import app.opeka.core.load.EffortBlock
import app.opeka.core.workout.SampleWorkouts
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartRateTest {
    private val today = LocalDate.parse("2027-01-05")
    private val born = UserStat(Stat.BIRTH_DATE.wire, "2027-01-01", text = "1987-01-06")

    // TEST-6, P31
    @Test
    fun `max HR is an estimate from my age until I have one`() {
        assertEquals("39 until tomorrow", 181, MaxHr(listOf(born), today).estimate)
        assertEquals(180, MaxHr(listOf(born), today.plusDays(1)).estimate)
        assertNull(MaxHr(emptyList(), today).estimate)
    }

    // TEST-6
    @Test
    fun `the highest wins, and only a ramp test lowers the estimate`() {
        val estimated = MaxHr(listOf(born), today)
        assertFalse(estimated.isBeatenBy(175, rampTest = false))
        assertTrue(estimated.isBeatenBy(175, rampTest = true))
        assertTrue(estimated.isBeatenBy(182, rampTest = false))
        val measured = MaxHr(listOf(born, UserStat(Stat.MAX_HR.wire, "2027-01-02", 178.0)), today)
        assertFalse(measured.isBeatenBy(178, rampTest = true))
        assertTrue(measured.isBeatenBy(179, rampTest = false))
        assertTrue(MaxHr(emptyList(), today).isBeatenBy(150, rampTest = false))
    }

    // TEST-6, P32
    @Test
    fun `bike LTHR is 5 bpm below the one for running until I enter one`() {
        val run = UserStat(Stat.RUN_HR.wire, "2027-01-02", 165.0)
        assertNull(BikeLthr(emptyList()).estimate)
        assertEquals(null to 160, BikeLthr(listOf(run)).let { it.entered to it.estimate })
        assertEquals(158, BikeLthr(listOf(UserStat(Stat.BIKE_HR.wire, "2027-01-01", 158.0), run)).entered)
    }

    // LOG-10
    @Test
    fun `a workout is intense if any part of it is`() {
        assertTrue(listOf(EffortBlock.ofEffort(600, 3.0), EffortBlock.ofEffort(90, 8.5)).haveHardPart())
        assertFalse(listOf(EffortBlock.ofEffort(600, 3.0), EffortBlock.ofEffort(300, 7.0)).haveHardPart())
        val threshold = SampleWorkouts.load().first { it.id == "sample-threshold-3x10" }
        assertFalse(EffortBlock.ofSteps(threshold.expand()).haveHardPart())
    }
}
