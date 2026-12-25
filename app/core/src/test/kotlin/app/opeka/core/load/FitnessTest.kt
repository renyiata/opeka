package app.opeka.core.load

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class FitnessTest {
    private val start = LocalDate.parse("2027-01-04")

    // LOAD-1
    @Test
    fun `fitness and fatigue start at 0 and follow the stress`() {
        val days = fitnessDays(mapOf(start to 84.0), start.plusDays(1))
        assertEquals(listOf(2.0, 12.0, 0.0), days[0].let { listOf(it.fitness, it.fatigue, it.form) })
        assertEquals(2 - 2 / 42.0, days[1].fitness, 1e-9)
        assertEquals(12 - 12 / 7.0, days[1].fatigue, 1e-9)
        assertEquals("yesterday's values", -10.0, days[1].form, 1e-9)
        assertEquals(emptyList<FitnessDay>(), fitnessDays(emptyMap(), start))
    }

    // LOAD-2
    @Test
    fun `the load ratio waits for 42 days and nears 1 when nothing changes`() {
        val days = fitnessDays((0L..399).associate { start.plusDays(it) to 50.0 }, start.plusDays(399))
        assertNull(days[41].ratio)
        assertNotNull(days[42].ratio)
        assertEquals(1.0, days.last().ratio!!, 1e-3)
    }

    // WT-2, SLEEP-2
    @Test
    fun `a 7-day average needs 4 readings`() {
        val three = mapOf(start to 1.0, start.plusDays(1) to 2.0, start.plusDays(2) to 3.0)
        assertNull(sevenDayAverage(three, start.plusDays(6)))
        val four = three + (start.plusDays(6) to 6.0)
        assertEquals(3.0, sevenDayAverage(four, start.plusDays(6))!!, 1e-9)
        assertNull("the first is now 8 days old", sevenDayAverage(four, start.plusDays(7)))
    }

    // LOAD-3
    @Test
    fun `time counts under the difficulty of the whole workout`() {
        val shares = timeByDifficulty(listOf(3600L to Difficulty.EASY, 1800L to Difficulty.HARD, 1800L to Difficulty.EASY))
        assertEquals(mapOf(Difficulty.EASY to 0.75, Difficulty.MEDIUM to 0.0, Difficulty.HARD to 0.25), shares)
        assertEquals(emptyMap<Difficulty, Double>(), timeByDifficulty(emptyList()))
    }

    // LOAD-5
    @Test
    fun `best power needs unbroken readings`() {
        val watts = List(60) { 100.0 } + List(60) { 200.0 } + List(60) { 100.0 }
        assertEquals(200.0, bestAverage(watts, 60)!!, 1e-9)
        assertEquals(150.0, bestAverage(watts, 120)!!, 1e-9)
        assertNull(bestAverage(watts, 181))
        assertNull(bestAverage(List(59) { 200.0 } + null + List(59) { 200.0 }, 60))
        assertEquals(200.0, bestAverage(listOf(null) + List(60) { 200.0 }, 60)!!, 1e-9)
    }
}
