package app.opeka.mobile.data

import java.time.DayOfWeek
import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The race distances with their usual course, in meters (CAL-19). */
enum class RaceDistance(val wire: String, val title: String, val swimM: Double, val bikeM: Double, val runM: Double) {
    SPRINT("sprint", "Sprint", 750.0, 20_000.0, 5_000.0),
    OLYMPIC("olympic", "Olympic", 1_500.0, 40_000.0, 10_000.0),
    HALF("half", "70.3", 1_931.2128, 90_123.264, 21_097.5),
    FULL("full", "140.6", 3_862.4256, 180_246.528, 42_195.0),
    ;

    companion object {
        fun of(wire: String): RaceDistance? = entries.find { it.wire == wire }
    }
}

/** A race of the season. A blank distance is not known yet; a flat course has a climb of zero. */
@Serializable
data class Race(
    val name: String,
    @SerialName("local_date") override val day: String,
    /** `a`, `b` or `c`. */
    val priority: String,
    @SerialName("swim_m") val swimM: Double? = null,
    @SerialName("bike_m") val bikeM: Double? = null,
    @SerialName("run_m") val runM: Double? = null,
    /** The climb of the bike course. */
    @SerialName("climb_m") val climbM: Double? = null,
    /** The times of the finished race (RACE-1). Blank before the race, and for a part without a known time. */
    @SerialName("swim_s") val swimS: Long? = null,
    @SerialName("t1_s") val t1S: Long? = null,
    @SerialName("bike_s") val bikeS: Long? = null,
    @SerialName("t2_s") val t2S: Long? = null,
    @SerialName("run_s") val runS: Long? = null,
    /** The user was not at the start, so the plan needs no recovery (CAL-17). Null means they were. */
    @SerialName("not_started") val notStarted: Boolean? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.RACE
    val isWhole get() = swimM != null && bikeM != null && runM != null && climbM != null

    /** In the order of the race. */
    val splits get() = listOf(swimS, t1S, bikeS, t2S, runS)
    val hasResult get() = splits.any { it != null }

    /** Home asks for the splits on race day and for 3 days after it (RACE-1). */
    fun asksForSplits(today: LocalDate) = !hasResult && notStarted != true && today in LocalDate.parse(day)..LocalDate.parse(day).plusDays(ASK_DAYS)

    companion object {
        const val A = "a"
        const val B = "b"
        const val C = "c"
        private const val ASK_DAYS = 3L

        /**
         * The coming A races, today included. A season ends on the day of its A race, and the next one starts the day
         * after, so there should be exactly one (CAL-16).
         */
        fun comingARaces(races: List<Race>, today: LocalDate): List<Race> =
            races.filter { it.priority == A && !it.deleted && LocalDate.parse(it.day) >= today }

        fun aRaceDays(races: List<Race>): List<LocalDate> =
            races.filter { it.priority == A && !it.deleted }.map { LocalDate.parse(it.day) }.sorted()
    }
}
