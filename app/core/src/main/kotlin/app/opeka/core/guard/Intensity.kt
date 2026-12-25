package app.opeka.core.guard

/** The rider's mid-ride adjustment, as a percentage of the planned target (RIDE-5). */
@JvmInline
value class Intensity private constructor(val percent: Int) {
    fun raised(most: Int = MAX): Intensity = Intensity((percent + STEP).coerceAtMost(most))

    fun lowered(least: Int = MIN): Intensity = Intensity((percent - STEP).coerceAtLeast(least))

    companion object {
        const val STEP = 5
        const val MIN = 50
        const val MAX = 120

        /** By feel, a step is 5 W: from 5 W to 150 W around a start at 50 W (P55). */
        val BY_FEEL = 55..200

        val AS_PLANNED = Intensity(100)

        /** For restoring a saved value. */
        fun of(percent: Int, allowed: IntRange = MIN..MAX): Intensity {
            require(percent in allowed && percent % STEP == 0) { "Intensity $percent% is not allowed" }
            return Intensity(percent)
        }
    }
}
