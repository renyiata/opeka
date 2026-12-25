package app.opeka.mobile.data

import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** A shoe, my chain, my tires or my brakes (GEAR-1). A discarded one keeps only its kind. */
@Serializable
data class Equipment(
    /** One of [SHOE], [CHAIN], [TIRES] and [BRAKES]. */
    val kind: String,
    val name: String,
    /** Only for shoes. */
    @SerialName("lifespan_m") val lifespanM: Double? = null,
    /** The wear when I entered it. The server adds what the logs say since. */
    @SerialName("start_m") val startM: Double = 0.0,
    /** Rides from this day on count for a chain and tires. Shoes count by the runs I chose them for. */
    @SerialName("start_date") val startDay: String? = null,
    /** `disc` or `rim`. Only for brakes. */
    @SerialName("brake_type") val brakeType: String? = null,
    /** The wear when I last said that it is still good. */
    @SerialName("checked_m") val checkedM: Double? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.EQUIPMENT
    override val day get() = startDay.orEmpty()

    /** GEAR-6: what is left of it. */
    fun discarded() = Equipment(kind, "", deleted = true)

    /** GEAR-6: a new one of the same kind, from today on. */
    fun replaced(today: LocalDate) = copy(startM = 0.0, startDay = today.toString(), checkedM = null)

    companion object {
        const val SHOE = "shoe"
        const val CHAIN = "chain"
        const val TIRES = "tires"
        const val BRAKES = "brakes"
    }
}

/** How far a shoe, the chain or the tires went, as the server calculated it (GEAR-3, GEAR-4). */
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
