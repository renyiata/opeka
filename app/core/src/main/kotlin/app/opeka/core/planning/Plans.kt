package app.opeka.core.planning

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable

/** A plan as it was made. The newest approved one applies. */
@Serializable
data class PlanVersion(
    val id: String,
    /** Its first workout is on this day or later. */
    val firstDay: Day,
    /** When the plan of this season began. */
    val started: Day,
    /** The day of the A race, or the last day of a plan without one. */
    val end: Day,
    /** The [StoredLibrary] that made it. */
    val library: String,
    /** What it was made from, without the day. */
    val inputs: PlanInputs,
    /** See [Coach.PLANNER]. */
    val planner: Int,
    val notes: List<String>,
    val workouts: List<Planned>,
    /** The seasons that follow until the plan has a whole year (CAL-28). */
    val later: List<LaterSeason> = emptyList(),
) {
    fun isFrom(inputs: PlanInputs, planner: Int) = this.planner == planner && this.inputs == inputs.withoutDay()
}

/** The input without the day: a plan reaches to the race, so a new day needs no new plan. */
internal fun PlanInputs.withoutDay() = copy(today = LocalDate.EPOCH, started = null)

/**
 * Every day comes from the plan of its time: a newer plan replaces only its first day and later (SYS-5). [approved]:
 * oldest first.
 */
internal fun daysOf(approved: List<PlanVersion>): List<PlanVersion> {
    val found = mutableListOf<PlanVersion>()
    var until: LocalDate? = null
    for (version in approved.asReversed()) {
        val end = until
        if (end != null && version.firstDay >= end) continue
        found += if (end == null) version else version.copy(workouts = version.workouts.filter { it.day < end })
        until = version.firstDay
    }
    return found.asReversed()
}

/** The IDs by which the app knows planned workouts. */
internal class Slots {
    private val seen = HashMap<Pair<LocalDate, String>, Int>()

    /** The day, the sport and which one of that day. */
    fun of(row: Planned): String {
        val number = seen.merge(row.day to row.sport, 1, Int::plus)
        return "${row.day}:${row.sport}:$number"
    }
}

/** The planned workouts by the ID the app logs them with. A brick is included as a whole and with both parts. */
internal fun byId(planned: List<Planned>): Map<String, Planned> {
    val found = LinkedHashMap<String, Planned>()
    val slots = Slots()
    for (row in planned) {
        if (row.sport == "race") continue
        val slot = slots.of(row)
        found[slotId(slot)] = row
        if (row.sport == "brick") listOf("bike", "run").forEach { found[slotId("$slot:$it")] = row }
    }
    return found
}

private val SLOTS = UUID.fromString("6f1f0c0a-52a3-5d0e-9b57-0d3c5c1b7a10")
private val KNOWN = ConcurrentHashMap<String, String>()

/** A UUID version 5. */
internal fun slotId(slot: String): String = KNOWN.getOrPut(slot) {
    val space = ByteBuffer.allocate(16).putLong(SLOTS.mostSignificantBits).putLong(SLOTS.leastSignificantBits).array()
    val hash = ByteBuffer.wrap(MessageDigest.getInstance("SHA-1").digest(space + slot.encodeToByteArray()))
    UUID(hash.getLong() and 0xF000L.inv() or 0x5000L, hash.getLong() and (0x3L shl 62) - 1 or Long.MIN_VALUE).toString()
}

/** The planned minutes of one sport in a workout. A brick counts for both its sports, and for `all`. */
internal fun Planned.minutesOf(sport: String): Double {
    if (this.sport == "brick") {
        val run = steps.filter { it.sport == "run" }.sumOf { checkNotNull(it.minutes) }
        return when (sport) {
            "run" -> run
            "bike" -> minutes - run
            "all" -> minutes.toDouble()
            else -> 0.0
        }
    }
    return if (this.sport == sport || sport == "all" && this.sport in ENDURANCE) minutes.toDouble() else 0.0
}
