package app.opeka.core.strength

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

fun LocalDate.monday(): LocalDate = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** The strength score of the charts (STR-18). */
object StrengthScore {
    const val START = 100.0

    private class Week(val oneRepMax: Double, val lifted: Double) {
        fun changeFrom(last: Week) =
            0.75 * (oneRepMax / last.oneRepMax - 1) + 0.25 * (lifted / last.lifted - 1)
    }

    /**
     * The score after each week that counts, by its Monday. [today]'s week is left out until it is over: half a week has
     * half the lifting, and the score would dip. So would recovery weeks, which [isLeftOut] says by their Monday.
     */
    fun weekly(workouts: List<Pair<LocalDate, List<WorkoutExercise>>>, today: LocalDate, isLeftOut: (LocalDate) -> Boolean = { false }): List<Pair<LocalDate, Double>> {
        val weeks = workouts.filter { (day, _) -> day < today.monday() && !isLeftOut(day.monday()) }.groupBy({ it.first.monday() }, { it.second }).toSortedMap()
        val seen = mutableSetOf<String>()
        val last = mutableMapOf<String, Week>()
        var score = START
        val result = mutableListOf<Pair<LocalDate, Double>>()
        weeks.forEach { (monday, done) ->
            val exercises = done.flatten().groupBy { it.exerciseId }.mapNotNull { (id, same) -> weekOf(same)?.let { id to it } }
            val changes = mutableListOf<Double>()
            exercises.forEach { (id, week) ->
                // The first week is ignored, the second is the baseline, and the third is the first to count.
                if (seen.add(id)) return@forEach
                last.put(id, week)?.let { changes += week.changeFrom(it) }
            }
            if (changes.isNotEmpty()) score *= 1 + changes.average()
            if (last.isNotEmpty()) result += monday to score
        }
        return result
    }

    /** Null if nothing in it counts: holds, bodyweight and per-side exercises have no comparable one-rep max. */
    private fun weekOf(exercises: List<WorkoutExercise>): Week? {
        val sets = exercises.filter { it.kind == ExerciseKind.WEIGHT && !it.perSide }.flatMap { exercise ->
            exercise.sets.filter { it.done }.mapNotNull { set ->
                val weight = set.weight?.takeIf { it > 0 } ?: return@mapNotNull null
                val reps = set.reps?.takeIf { it > 0 } ?: return@mapNotNull null
                (exercise.weightUnit ?: return@mapNotNull null).toKilograms(weight) to reps
            }
        }
        if (sets.isEmpty()) return null
        return Week(sets.maxOf { (weight, reps) -> weight * (1 + reps / 30.0) }, sets.sumOf { (weight, reps) -> weight * reps })
    }
}
