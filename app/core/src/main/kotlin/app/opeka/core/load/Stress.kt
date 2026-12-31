package app.opeka.core.load

import app.opeka.core.workout.WorkoutStep
import kotlin.math.floor
import kotlin.math.pow

/** Load on the TSS scale, requirements section 8: 100 is one hour at threshold. */
object Stress {
    /** Index 0 is RPE 1. */
    private val PER_HOUR = listOf(20, 30, 40, 50, 60, 70, 80, 100, 120, 140)
    private const val WINDOW = 30

    fun fromRpe(seconds: Long, rpe: Double): Double {
        require(rpe in 1.0..10.0) { "RPE must be from 1 to 10" }
        val low = floor(rpe).toInt()
        val atLow = PER_HOUR[low - 1]
        val atHigh = PER_HOUR.getOrElse(low) { atLow }
        return seconds / 3600.0 * (atLow + (rpe - low) * (atHigh - atLow))
    }

    /** [watts] has one value for each second ridden, null if there was no reading. Null if there are too few. */
    fun fromPower(watts: List<Double?>, ftpWatts: Int): Double? {
        val normalized = normalizedPower(watts) ?: return null
        return watts.size / 3600.0 * (normalized / ftpWatts).pow(2) * 100
    }

    fun planned(steps: List<WorkoutStep>): Double? =
        // The targets are in % of FTP instead of watts, so the FTP is 100.
        fromPower(steps.flatMap { step -> List(step.seconds) { step.percentAt(it * 1000L + 500) } }, 100)

    /** The fourth root of the mean fourth power of the 30-second rolling average. Missing seconds are left out. */
    fun normalizedPower(watts: List<Double?>): Double? {
        var sum = 0.0
        var count = 0
        var total = 0.0
        var averages = 0
        watts.forEachIndexed { second, value ->
            if (value != null) {
                sum += value
                count++
            }
            watts.getOrNull(second - WINDOW)?.let {
                sum -= it
                count--
            }
            if (second >= WINDOW - 1 && count > 0) {
                total += (sum / count).coerceAtLeast(0.0).pow(4)
                averages++
            }
        }
        return if (averages == 0) null else (total / averages).pow(0.25)
    }
}
