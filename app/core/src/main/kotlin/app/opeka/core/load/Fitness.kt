package app.opeka.core.load

import java.time.LocalDate

/** Fitness, fatigue and form on one day (LOAD-1, LOAD-2). */
data class FitnessDay(
    val day: LocalDate,
    /** The 42-day average stress. */
    val fitness: Double,
    /** The 7-day average stress. */
    val fatigue: Double,
    /** Yesterday's fitness minus yesterday's fatigue. */
    val form: Double,
    /** Fatigue divided by fitness. Null for the first 42 days, when both still start from 0. */
    val ratio: Double?,
)

private const val FITNESS_DAYS = 42
private const val FATIGUE_DAYS = 7

/**
 * Every day from the first workout to [today]. Each day moves both averages toward its stress by 1/42 and 1/7 of the
 * difference, so recent days weigh more. Both are 0 before the first workout.
 */
fun fitnessDays(stress: Map<LocalDate, Double>, today: LocalDate): List<FitnessDay> {
    val first = stress.keys.minOrNull() ?: return emptyList()
    var fitness = 0.0
    var fatigue = 0.0
    return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= today }.mapIndexed { index, day ->
        val form = fitness - fatigue
        val load = stress[day] ?: 0.0
        fitness += (load - fitness) / FITNESS_DAYS
        fatigue += (load - fatigue) / FATIGUE_DAYS
        FitnessDay(day, fitness, fatigue, form, (fatigue / fitness).takeIf { index >= FITNESS_DAYS && fitness > 0 })
    }.toList()
}

/** The average over the 7 days that end on [day]. Null with fewer than 4 readings (WT-2, SLEEP-2). */
fun sevenDayAverage(readings: Map<LocalDate, Double>, day: LocalDate): Double? =
    (0L..6L).mapNotNull { readings[day.minusDays(it)] }.takeIf { it.size >= 4 }?.average()

/** The part of the time at each difficulty (LOAD-3). Empty without any time. */
fun timeByDifficulty(workouts: List<Pair<Long, Difficulty>>): Map<Difficulty, Double> {
    val total = workouts.sumOf { it.first }
    if (total == 0L) return emptyMap()
    return Difficulty.entries.associateWith { level -> workouts.filter { it.second == level }.sumOf { it.first } / total.toDouble() }
}

/**
 * The best average power over [seconds] in a row (LOAD-5). [watts] has one value for each second, null where there was
 * no reading or a pause. A stretch with a null in it doesn't count, because its average isn't known.
 */
fun bestAverage(watts: List<Double?>, seconds: Int): Double? {
    var sum = 0.0
    var inARow = 0
    var best: Double? = null
    watts.forEachIndexed { index, value ->
        if (value == null) {
            sum = 0.0
            inARow = 0
            return@forEachIndexed
        }
        sum += value
        inARow++
        if (inARow > seconds) sum -= checkNotNull(watts[index - seconds])
        if (inARow >= seconds) best = maxOf(best ?: 0.0, sum / seconds)
    }
    return best
}
