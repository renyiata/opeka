package app.opeka.mobile.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** How long the A race would take now, as the server last calculated it (TIME-1). It never changes a workout. */
@Serializable
data class RaceEstimate(
    val race: String? = null,
    /** The values that are still missing. */
    val missing: List<String> = emptyList(),
    /** The parts by `swim`, `bike` and `run`. */
    val parts: Map<String, Part> = emptyMap(),
    @SerialName("transitions_s") val transitionsS: Long? = null,
    /** Null unless every part is known. */
    val total: Range? = null,
    /** Best first (TIME-2). */
    val ranking: List<Rank> = emptyList(),
    val check: List<Check> = emptyList(),
) {
    @Serializable
    data class Part(
        @SerialName("expected_s") val expectedS: Long,
        @SerialName("poor_s") val poorS: Long,
        /** How many past races correct it (RACE-3). */
        val races: Int = 0,
    )

    @Serializable
    data class Range(@SerialName("expected_s") val expectedS: Long, @SerialName("poor_s") val poorS: Long)

    @Serializable
    data class Rank(val sport: String)

    /** A result so far from the estimate that it may be a typing mistake. */
    @Serializable
    data class Check(val race: String, val sport: String)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Null if there is none, or a newer server sent something this version can't read. */
        fun read(json: String?): RaceEstimate? = try {
            json?.let { JSON.decodeFromString<RaceEstimate>(it) }
        } catch (_: SerializationException) {
            null
        }
    }
}
