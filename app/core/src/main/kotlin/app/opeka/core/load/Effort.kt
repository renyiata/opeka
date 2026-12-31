package app.opeka.core.load

import app.opeka.core.strength.WorkoutExercise
import app.opeka.core.workout.WorkoutStep
import kotlinx.serialization.Serializable

/** One block of an effort graph, on the RPE scale from 0 to 10 (UI-4). 0 is rest. */
data class EffortBlock(val seconds: Int, val fromPct: Double, val toPct: Double, private val percent: Boolean) {
    /** The effort at [fraction] of the block, from 0 to 1. A ramp in % of FTP bends where it enters another zone. */
    fun at(fraction: Double): Double {
        val value = fromPct + (toPct - fromPct) * fraction
        return if (percent) effortOf(value) else value
    }

    val isFlat get() = fromPct == toPct

    companion object {
        fun ofEffort(seconds: Int, effort: Double) = EffortBlock(seconds, effort, effort, percent = false)

        fun ofSteps(steps: List<WorkoutStep>) = steps.map { EffortBlock(it.seconds, it.fromPct, it.toPct, percent = true) }
    }
}

/** The sets of each exercise in a strength workout, in order (STR-17). */
@Serializable
data class StrengthSets(
    val sets: List<Int>,
    /** The exercises. Null in workouts from before server 0.4, which only have the number of sets. */
    val exercises: List<WorkoutExercise>? = null,
) {
    init {
        require(sets.isNotEmpty() && sets.all { it > 0 }) { "Every exercise needs a set" }
    }

    fun blocks(): List<EffortBlock> = sets.flatMapIndexed { exercise, count ->
        (1..count).flatMap { set ->
            val isLast = set == count
            listOfNotNull(
                EffortBlock.ofEffort(SET_SECONDS, SET_RPE),
                EffortBlock.ofEffort(REST_SECONDS + if (isLast) CHANGE_SECONDS else 0, 0.0)
                    .takeUnless { isLast && exercise == sets.lastIndex },
            )
        }
    }

    val seconds: Long get() = blocks().sumOf { it.seconds.toLong() }

    val rpe: Double get() = SET_RPE

    val stress: Double get() = stressOfSets(exercises?.sumOf { countOf(it, it.targetSets) } ?: sets.sum(), SET_RPE)

    companion object {
        /** Null if there is nothing to do. */
        fun of(exercises: List<WorkoutExercise>): StrengthSets? =
            exercises.filter { it.targetSets > 0 }.takeIf { it.isNotEmpty() }?.let { some -> StrengthSets(some.map { it.targetSets }, some) }

        /** Leg strength can cause injuries on hard runs, so its load has a safety margin (STR-20). */
        const val LOWER_BODY = 2

        /** [sets] as the load counts them. */
        fun countOf(exercise: WorkoutExercise, sets: Int) = if (exercise.lower) sets * LOWER_BODY else sets

        /** Only the working time counts, not the rest (requirements section 8). */
        fun stressOfSets(count: Int, rpe: Double) = Stress.fromRpe(count * SET_SECONDS.toLong(), rpe)

        /** For a log that doesn't say which sets were done: each set and its rest take 2.5 minutes. */
        fun stressOfTime(seconds: Long, rpe: Double) = Stress.fromRpe(seconds, rpe) * SET_SECONDS / (SET_SECONDS + REST_SECONDS)

        private const val SET_SECONDS = 30
        private const val REST_SECONDS = 120
        private const val CHANGE_SECONDS = 60
        private const val SET_RPE = 7.0
    }
}

/** Whether a rating is far from what was expected (RPE-5). [easy] is a recovery or endurance session. */
fun checkRpe(expected: Double, easy: Boolean, reported: Int): RpeCheck = when {
    reported - expected > UNUSUAL -> RpeCheck.FAR_HARDER
    easy && reported >= HARD_FOR_EASY -> RpeCheck.FAR_HARDER
    expected - reported > UNUSUAL -> RpeCheck.FAR_EASIER
    else -> RpeCheck.USUAL
}

private const val UNUSUAL = 4
private const val HARD_FOR_EASY = 8
