package app.opeka.mobile.data

import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A shoe, or the chain, tires or brakes (GEAR-1). A discarded one keeps only its kind. */
@Serializable
data class Equipment(
    /** One of [SHOE], [CHAIN], [TIRES] and [BRAKES]. */
    val kind: String,
    val name: String,
    /** Only set for shoes. */
    @SerialName("lifespan_m") val lifespanM: Double? = null,
    /** The wear when it was entered. The server adds the distance from the logs since then. */
    @SerialName("start_m") val startM: Double = 0.0,
    /** Rides from this day on count for a chain and tires. For shoes, the runs they were chosen for count. */
    @SerialName("start_date") val startDay: String? = null,
    /** `disc` or `rim`. Only set for brakes. */
    @SerialName("brake_type") val brakeType: String? = null,
    /** The wear when it was last found to be good. */
    @SerialName("checked_m") val checkedM: Double? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.EQUIPMENT
    override val day get() = startDay.orEmpty()

    /** The deleted form of this part, without its name and values (GEAR-6). */
    fun discarded() = Equipment(kind, "", deleted = true)

    /** A new part of the same kind, from today on (GEAR-6). */
    fun replaced(today: LocalDate) = copy(startM = 0.0, startDay = today.toString(), checkedM = null)

    companion object {
        const val SHOE = "shoe"
        const val CHAIN = "chain"
        const val TIRES = "tires"
        const val BRAKES = "brakes"
    }
}

/** How far a shoe, the chain or the tires have gone, as the server calculated it (GEAR-3, GEAR-4). */
@Serializable
data class Wear(val id: String, @SerialName("wear_m") val wearM: Double, @SerialName("needs_weight") val needsWeight: Boolean = false) {
    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Null if a newer server sent something this version can't read. */
        fun read(json: String?): List<Wear>? = try {
            json?.let { JSON.decodeFromString<List<Wear>>(it) }
        } catch (_: SerializationException) {
            null
        }
    }
}
