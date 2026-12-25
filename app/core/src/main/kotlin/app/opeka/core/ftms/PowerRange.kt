package app.opeka.core.ftms

/** The trainer's Supported Power Range (`2AD8`), in watts. */
data class PowerRange(val minWatts: Int, val maxWatts: Int, val stepWatts: Int) {
    init {
        require(maxWatts > 0 && maxWatts >= minWatts) { "The power range is empty" }
        require(stepWatts >= 1) { "The power step must be at least 1 W" }
    }

    companion object {
        /** Used when the trainer's own range can't be read (docs/trainer.md section 5). */
        val DEFAULT = PowerRange(minWatts = 0, maxWatts = 1000, stepWatts = 1)

        private const val LENGTH = 6

        /** Returns null if the value is too short or describes an empty range. */
        fun parse(bytes: ByteArray): PowerRange? {
            if (bytes.size < LENGTH) return null
            val min = bytes.sint16(0)
            val max = bytes.sint16(2)
            if (max <= 0 || max < min) return null
            // Keep a usable range even if the step is reported as 0.
            return PowerRange(min, max, bytes.uint16(4).coerceAtLeast(1))
        }
    }
}
