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

        /** A ride by feel changes in steps of 5 W: from 55% to 200% of its reference of 100 W (P55). */
        val BY_FEEL = 55..200

        val AS_PLANNED = Intensity(100)

        /** Used to restore a saved value. */
        fun of(percent: Int, allowed: IntRange = MIN..MAX): Intensity {
            require(percent in allowed && percent % STEP == 0) { "Intensity $percent% is not allowed" }
            return Intensity(percent)
        }
    }
}
