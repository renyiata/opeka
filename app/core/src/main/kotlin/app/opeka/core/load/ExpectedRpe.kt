package app.opeka.core.load

import app.opeka.core.workout.Role
import app.opeka.core.workout.WorkoutStep

/** What an indoor ride should feel like (RPE-1 to RPE-3), and the zone it counts under (RPE-8). */
data class ExpectedRpe(val rpe: Double, val zone: Zone) {
    /** Whether a rating is so unusual that the app asks about it (RPE-5). */
    fun check(reported: Int): RpeCheck = checkRpe(rpe, easy = zone <= Zone.ENDURANCE, reported)

    companion object {
        /** Null if there is no main set, or none of it was ridden. */
        fun of(steps: List<WorkoutStep>): ExpectedRpe? {
            val blocks = steps.filter { it.seconds > 0 && (it.role == Role.WORK || it.role == Role.STEADY) }
            if (blocks.isEmpty()) return null
            val sessionMinutes = steps.sumOf { it.seconds } / 60.0
            val mainSeconds = blocks.sumOf { it.seconds }.toDouble()
            var before = 0
            var weighted = 0.0
            var weights = 0.0
            blocks.forEach { block ->
                val weight = block.seconds * (1 + 2 * (before + block.seconds / 2.0) / mainSeconds)
                weighted += weight * midpoint(block.zone, sessionMinutes)
                weights += weight
                before += block.seconds
            }
            val seconds = blocks.groupBy { it.zone }.mapValues { (_, same) -> same.sumOf { it.seconds } }
            val most = seconds.values.max()
            return ExpectedRpe(weighted / weights, seconds.filterValues { it == most }.keys.max())
        }

        /**
         * The expected RPE of the part that was ridden. If that has no main set, the one of the whole workout counts
         * (requirements section 8).
         */
        fun ofRidden(ridden: List<WorkoutStep>, whole: List<WorkoutStep>): ExpectedRpe? = of(ridden) ?: of(whole)

        /** The middle of the zone's RPE range, higher for long sessions (RPE-1). */
        private fun midpoint(zone: Zone, sessionMinutes: Double): Double {
            val change = when {
                sessionMinutes < 45 -> if (zone.isEasierWhenShort) -1 else 0
                sessionMinutes < 120 -> 0
                else -> if (zone.isHarderWhenLong) 1 else 0
            }
            return (zone.baseRpe + change).coerceAtLeast(LOWEST)
        }

        private const val LOWEST = 1.5
    }
}

enum class RpeCheck {
    USUAL,

    /** Ask for a reason (LOG-7). */
    FAR_HARDER,

    /** Ask to confirm it (LOG-8). */
    FAR_EASIER,
}

private val WorkoutStep.zone get() = Zone.of((fromPct + toPct) / 2)
