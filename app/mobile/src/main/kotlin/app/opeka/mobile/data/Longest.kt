package app.opeka.mobile.data

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The longest recent workout of one sport, from the logs. It is never saved, so it is always up to date (UI-9). */
data class Longest(val seconds: Long, val distanceM: Double?, val lastDay: LocalDate) {
    /** Null while it is recent. */
    fun daysAgo(today: LocalDate): Long? = ChronoUnit.DAYS.between(lastDay, today).takeIf { it >= DAYS }

    companion object {
        const val DAYS = 14L

        /**
         * The longest one within the last [DAYS], or the last one if that is longer ago. A brick counts for both its
         * sports.
         */
        fun of(workouts: List<DayWorkout>, today: LocalDate, vararg sports: LoggedSport): Longest? {
            val done = workouts.filter { it.isDone && it.sport in sports && it.day <= today }
            val last = done.maxOfOrNull { it.day } ?: return null
            val end = if (ChronoUnit.DAYS.between(last, today) < DAYS) today else last
            val recent = done.filter { it.day > end.minusDays(DAYS) }
            // An indoor ride has no distance, so rides go by time. So does a sport without any logged distance.
            val byDistance = LoggedSport.INDOOR_BIKE !in sports && recent.any { it.log?.distanceM != null }
            val longest = if (byDistance) recent.maxBy { it.log?.distanceM ?: 0.0 } else recent.maxBy { it.seconds }
            return Longest(longest.seconds, longest.log?.distanceM, last)
        }
    }
}
