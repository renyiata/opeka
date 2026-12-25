package app.opeka.mobile.data

import app.opeka.core.load.Difficulty
import app.opeka.core.load.EffortBlock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/** Whether some part is hard (UI-13), however easy the whole workout is. */
fun List<EffortBlock>.haveHardPart() = any { Difficulty.of(maxOf(it.at(0.0), it.at(1.0))) == Difficulty.HARD }

/** LOG-10: the highest heart rate says something only if I went hard. */
val DayWorkout.asksMaxHr get() = sport != LoggedSport.STRENGTH && (planned?.test == true || blocks.haveHardPart())

/**
 * TEST-6. A check beside threshold heart rate and effort. No zone and no target is ever calculated from it.
 */
class MaxHr(stats: List<UserStat>, today: LocalDate) {
    /** What I entered or accepted. */
    val measured: Int? = stats.lastOrNull { it.stat == Stat.MAX_HR }?.value?.roundToInt()

    /** From my age (P31). It can easily be 10 bpm off. */
    val estimate: Int? = stats.lastOrNull { it.stat == Stat.BIRTH_DATE }?.text
        ?.let { ChronoUnit.YEARS.between(LocalDate.parse(it), today) }
        ?.let { age -> (BASE - PER_YEAR * age).roundToInt() }

    /** The highest wins. Only a ramp test, which goes to the limit, also replaces a higher estimate. */
    fun isBeatenBy(hr: Int, rampTest: Boolean): Boolean = hr > (measured ?: estimate.takeIf { !rampTest } ?: 0)

    private companion object {
        const val BASE = 208
        const val PER_YEAR = 0.7
    }
}

/** TEST-6. Only for the ranges of outdoor rides (P29). No target is ever calculated from it. */
class BikeLthr(stats: List<UserStat>) {
    /** What I entered. It always wins over the estimate. */
    val entered: Int? = stats.lastOrNull { it.stat == Stat.BIKE_HR }?.value?.roundToInt()

    /** From the one for running (P32). */
    val estimate: Int? = stats.lastOrNull { it.stat == Stat.RUN_HR }?.value?.roundToInt()?.let(::estimateFrom)

    companion object {
        private const val BELOW_RUN = 5

        fun estimateFrom(runLthr: Int): Int? = (runLthr - BELOW_RUN).takeIf { it > 0 }
    }
}
