package app.opeka.mobile.ui

import app.opeka.core.load.durationText
import app.opeka.core.workout.RepeatPart
import app.opeka.core.workout.Role
import app.opeka.core.workout.TimedPart
import app.opeka.core.workout.Workout
import app.opeka.core.workout.percentOfFtpToWatts
import kotlin.math.roundToInt

/**
 * The instructions for an indoor ride, one line for each part, for example "3 × 10 min at 133 W, with 5 min at 77 W
 * after each."
 */
fun Workout.instructions(ftpWatts: Int): List<String> = steps.map { part ->
    when (part) {
        is TimedPart -> part.text(ftpWatts, withRole = true) + "."
        is RepeatPart -> {
            val (first, rest) = part.steps.first() to part.steps.drop(1)
            val after = rest.joinToString(" and ") { it.text(ftpWatts, withRole = false) }
            "${part.count} × ${first.text(ftpWatts, withRole = false)}" + if (rest.isEmpty()) "." else ", with $after after each."
        }
    }
}

private fun TimedPart.text(ftpWatts: Int, withRole: Boolean): String {
    val step = toStep(repeat = null)
    val from = percentOfFtpToWatts(step.fromPct, ftpWatts).roundToInt()
    val to = percentOfFtpToWatts(step.toPct, ftpWatts).roundToInt()
    val time = if (seconds % 60 == 0) durationText(seconds.toLong()) else (seconds * 1000L).asClock()
    val name = when (role.takeIf { withRole }) {
        Role.WARMUP -> " warm-up"
        Role.COOLDOWN -> " cool-down"
        Role.RECOVER -> " recovery"
        else -> ""
    }
    return "$time$name" + if (from == to) " at $to W" else ", $from to $to W"
}
