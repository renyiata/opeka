package app.opeka.core.ftms

/** The fields this app uses from one Indoor Bike Data packet (`2AD2`). Null means not in this packet. */
data class IndoorBikeData(
    val speedMps: Double?,
    val cadenceRpm: Double?,
    val powerWatts: Int?,
) {
    companion object {
        private const val FLAGS_LENGTH = 2

        /** Every field in packet order, from the table in docs/trainer.md section 4. */
        private enum class Field(val bit: Int, val length: Int, val presentWhenSet: Boolean = true) {
            SPEED(0, 2, presentWhenSet = false),
            AVERAGE_SPEED(1, 2),
            CADENCE(2, 2),
            AVERAGE_CADENCE(3, 2),
            DISTANCE(4, 3),
            RESISTANCE(5, 2),
            POWER(6, 2),
            AVERAGE_POWER(7, 2),
            ENERGY(8, 5),
            HEART_RATE(9, 1),
            METABOLIC_EQUIVALENT(10, 1),
            ELAPSED_TIME(11, 2),
            REMAINING_TIME(12, 2),
            ;

            fun isIn(flags: Int): Boolean = ((flags shr bit) and 1 == 1) == presentWhenSet
        }

        /** Returns null if the packet is shorter than its flags say. */
        fun parse(bytes: ByteArray): IndoorBikeData? {
            if (bytes.size < FLAGS_LENGTH) return null
            val flags = bytes.uint16(0)
            val offsets = mutableMapOf<Field, Int>()
            var end = FLAGS_LENGTH
            for (field in Field.entries) {
                if (field.isIn(flags)) {
                    offsets[field] = end
                    end += field.length
                }
            }
            if (bytes.size < end) return null
            return IndoorBikeData(
                // 0.01 km/h to m/s
                speedMps = offsets[Field.SPEED]?.let { bytes.uint16(it) / 360.0 },
                cadenceRpm = offsets[Field.CADENCE]?.let { bytes.uint16(it) / 2.0 },
                powerWatts = offsets[Field.POWER]?.let { bytes.sint16(it) },
            )
        }
    }
}
