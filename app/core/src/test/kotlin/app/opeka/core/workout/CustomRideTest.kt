package app.opeka.core.workout

import app.opeka.core.load.ExpectedRpe
import app.opeka.core.load.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CustomRideTest {
    private fun ride(vararg percents: Int) = customRide("id", "Ride", percents.map { CustomStep(10, it) })

    private fun roles(vararg percents: Int) = ride(*percents).expand().map { it.role }

    // CUST-7
    @Test
    fun `the purpose of a step follows from the steps around it`() {
        assertEquals(listOf(Role.STEADY), roles(65))
        assertEquals(listOf(Role.STEADY, Role.STEADY), roles(65, 65))
        assertEquals(listOf(Role.WARMUP, Role.WORK, Role.RECOVER, Role.WORK, Role.COOLDOWN), roles(50, 95, 55, 95, 50))
        assertEquals("a pause in two parts", listOf(Role.WORK, Role.RECOVER, Role.RECOVER, Role.WORK), roles(95, 50, 50, 95))
        assertEquals("a step up is work", listOf(Role.WARMUP, Role.WORK, Role.WORK), roles(50, 85, 95))
    }

    // CUST-7, RPE-2: easy parts don't make a hard ride look easy
    @Test
    fun `intervals are expected to feel like their zone`() {
        assertEquals(ExpectedRpe(7.5, Zone.THRESHOLD), ExpectedRpe.of(ride(50, 95, 55, 95, 50).expand()))
    }

    // The cap in docs/trainer.md
    @Test
    fun `a step can't go over the cap`() {
        assertThrows(IllegalArgumentException::class.java) { CustomStep(10, 151) }
        assertThrows(IllegalArgumentException::class.java) { CustomStep(0, 50) }
        assertThrows(IllegalArgumentException::class.java) { CustomStep(10, 0) }
    }

    @Test
    fun `it can be saved and read again`() {
        assertEquals(ride(50, 95), WorkoutJson.parse(WorkoutJson.write(ride(50, 95))))
    }
}
