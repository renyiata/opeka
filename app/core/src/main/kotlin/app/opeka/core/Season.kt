package app.opeka.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** The plan is counted back from the A race I enter. No date of mine belongs in the code (SYS-17). */
object Season {
    /** The last one is the week of the A race. */
    private const val WEEKS = 39L

    /** Rides at race effort and practice with race food start in this week (P20). */
    private const val RACE_EFFORT_WEEK = 30L

    /** WT-6: no cut from this Monday through the race. */
    fun noCutFrom(aRace: LocalDate): LocalDate =
        aRace.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(WEEKS - RACE_EFFORT_WEEK)
}
