package app.opeka.mobile.data

import java.security.MessageDigest

/** The samples of one ride as the server stores them. The columns match samples.csv in the export. */
object SamplesCsv {
    val COLUMNS = listOf(
        "ride_id", "seq", "t_ms", "workout_ms", "target_w", "power_w", "cadence_rpm", "speed_mps", "state",
    )

    fun write(samples: List<SampleRow>): ByteArray = buildString {
        append(COLUMNS.joinToString(",")).append("\r\n")
        // No value can hold a comma or a quote, so nothing needs quoting. A missing reading is an empty field.
        samples.forEach { sample -> append(valuesOf(sample).joinToString(",") { it?.toString().orEmpty() }).append("\r\n") }
    }.encodeToByteArray()

    /** Throws an [IllegalArgumentException] if anything is not as expected. */
    fun read(csv: ByteArray, rideId: String): List<SampleRow> {
        val lines = csv.decodeToString(throwOnInvalidSequence = false).removeSuffix("\r\n").split("\r\n")
        require(lines.first() == COLUMNS.joinToString(",")) { "Unexpected columns" }
        return lines.drop(1).map { line ->
            val cells = line.split(",")
            require(cells.size == COLUMNS.size && cells[0] == rideId) { "Unexpected row" }
            SampleRow(
                rideId = rideId,
                seq = cells[1].toLong(),
                tMs = cells[2].toLong(),
                workoutMs = cells[3].toLong(),
                targetW = cells[4].ifEmpty { null }?.toInt(),
                powerW = cells[5].ifEmpty { null }?.toInt(),
                cadenceRpm = cells[6].ifEmpty { null }?.toDouble(),
                speedMps = cells[7].ifEmpty { null }?.toDouble(),
                state = cells[8],
            )
        }
    }

    fun valuesOf(sample: SampleRow): List<Any?> = with(sample) {
        listOf(rideId, seq, tMs, workoutMs, targetW, powerW, cadenceRpm, speedMps, state)
    }

    fun sha256(csv: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(csv).joinToString("") { "%02x".format(it) }
}
