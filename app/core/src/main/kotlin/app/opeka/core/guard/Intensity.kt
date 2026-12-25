package app.opeka.core.guard

/** The rider's mid-ride adjustment, as a percentage of the planned target (RIDE-5). */
@JvmInline
value class Intensity private constructor(val percent: Int) {
    fun raised(): Intensity = Intensity((percent + STEP).coerceAtMost(MAX))

    fun lowered(): Intensity = Intensity((percent - STEP).coerceAtLeast(MIN))

    companion object {
        const val STEP = 5
        const val MIN = 50
        const val MAX = 120

        val AS_PLANNED = Intensity(100)

        /** For restoring a saved value. */
        fun of(percent: Int): Intensity {
            require(percent in MIN..MAX && percent % STEP == 0) { "Intensity $percent% is not allowed" }
            return Intensity(percent)
        }
    }
}
