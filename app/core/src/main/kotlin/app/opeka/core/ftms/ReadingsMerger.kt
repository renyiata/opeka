package app.opeka.core.ftms

/** Current trainer readings. Null means missing or stale, never zero. */
data class Readings(
    val speedMps: Double?,
    val cadenceRpm: Double?,
    val powerWatts: Int?,
    /** False until the trainer has sent cadence at least once on this connection. */
    val trainerSendsCadence: Boolean,
) {
    /** docs/trainer.md section 8: power counts only if the trainer sends no cadence. */
    val isPedaling: Boolean
        get() = if (trainerSendsCadence) (cadenceRpm ?: 0.0) > 0 else (powerWatts ?: 0) > 0
}

/**
 * Combines packets that each hold only some fields (docs/trainer.md section 4).
 *
 * Times come from the caller and must be from a clock that never goes backwards.
 */
class ReadingsMerger {
    private data class Timed<T>(val value: T, val atMs: Long)

    private var speed: Timed<Double>? = null
    private var cadence: Timed<Double>? = null
    private var power: Timed<Int>? = null

    /** When the last readable packet arrived, or null if none has. */
    var lastPacketAtMs: Long? = null
        private set

    /** Packets ignored because they were too short for their flags. */
    var shortPacketCount: Int = 0
        private set

    fun onPacket(bytes: ByteArray, nowMs: Long) {
        val data = IndoorBikeData.parse(bytes)
        if (data == null) {
            shortPacketCount++
            return
        }
        lastPacketAtMs = nowMs
        data.speedMps?.let { speed = Timed(it, nowMs) }
        data.cadenceRpm?.let { cadence = Timed(it, nowMs) }
        data.powerWatts?.let { power = Timed(it, nowMs) }
    }

    fun readingsAt(nowMs: Long): Readings = Readings(
        speedMps = speed.freshAt(nowMs),
        cadenceRpm = cadence.freshAt(nowMs),
        powerWatts = power.freshAt(nowMs),
        trainerSendsCadence = cadence != null,
    )

    /** Call after a reconnect, so old values are not mistaken for new ones. */
    fun clear() {
        speed = null
        cadence = null
        power = null
        lastPacketAtMs = null
    }

    private fun <T> Timed<T>?.freshAt(nowMs: Long): T? =
        this?.takeIf { nowMs - it.atMs <= STALE_AFTER_MS }?.value

    companion object {
        const val STALE_AFTER_MS = 3_000L
    }
}
