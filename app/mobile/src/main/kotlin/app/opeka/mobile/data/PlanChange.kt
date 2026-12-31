package app.opeka.mobile.data

import app.opeka.core.load.durationText
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * A move or removal of a planned workout (CAL-4). Its record has the ID of that workout, or of the whole brick, which
 * is the same in every version of the plan. So there is one for each, and it stays when the plan changes.
 */
@Serializable
data class PlanChange(
    /** The name of the workout, to show it in a conflict. */
    val name: String,
    /** Null if it stays on its own day. */
    @SerialName("local_date") val newDay: String? = null,
    val part: String? = null,
    val removed: Boolean = false,
    /** Its place in the order of its day, from 0 (CAL-4). Null if the user never changed that order. */
    val place: Int? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.CHANGE
    override val day get() = newDay.orEmpty()
}

/** The ID that a [PlanChange] of this workout has. */
val PlannedWorkout.changeId get() = brick?.id ?: id

/** The same for a workout the user added, whose own ID is that of its own record. */
fun customChangeId(id: String): String = UUID.nameUUIDFromBytes("place/$id".toByteArray()).toString()

val DayWorkout.changeId get() = planned?.changeId ?: customChangeId(id)

fun planChanges(entries: List<LogEntry>): Map<String, PlanChange> =
    entries.mapNotNull { entry -> (entry.record as? PlanChange)?.let { entry.id to it } }.toMap()

/** The plan with moved workouts on their new day. [removed] chooses between the removed ones and all others. */
fun SeasonPlan.changedBy(changes: Map<String, PlanChange>, removed: Boolean = false): SeasonPlan = copy(
    workouts = workouts.mapNotNull { planned ->
        val change = changes[planned.changeId]
        planned.takeIf { (change?.removed == true) == removed }
            ?.copy(day = change?.newDay ?: planned.day, part = change?.part ?: planned.part)
    },
)

/** The available training time (CAL-3), by weekend and part of the day. Null means not entered. */
class TimeToTrain(stats: List<UserStat>) {
    private val newest = stats.associateBy { it.stat }

    fun seconds(day: LocalDate, part: String): Double? {
        val weekend = day.dayOfWeek >= DayOfWeek.SATURDAY
        val stat = when (part) {
            MORNING -> if (weekend) Stat.WEEKEND_MORNING else Stat.WEEKDAY_MORNING
            else -> if (weekend) Stat.WEEKEND_EVENING else Stat.WEEKDAY_EVENING
        }
        return newest[stat]?.value
    }
}

/** Rules that [after] breaks and [before] didn't, in plain words. They are only warnings (CAL-4). */
fun newWarnings(
    before: List<DayWorkout>,
    after: List<DayWorkout>,
    races: List<Race>,
    time: TimeToTrain,
    limits: List<WeekLimits> = emptyList(),
): List<String> {
    val old = before.groupBy { it.day }
    val new = after.groupBy { it.day }
    val touched = (old.keys + new.keys).filter { old[it] != new[it] }
    val days = touched.flatMap { listOf(it.minusDays(1), it, it.plusDays(1)) }.distinct().sorted()
    val weeks = touched.map { it.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }.distinct().sorted()
    return days.flatMap { warnings(it, new, races, time, limits) - warnings(it, old, races, time, limits).toSet() } +
        weeks.flatMap { weekWarnings(it, after, limits) - weekWarnings(it, before, limits).toSet() }
}

private fun weekWarnings(monday: LocalDate, all: List<DayWorkout>, limits: List<WeekLimits>): List<String> {
    val here = all.filter { it.day in monday..monday.plusDays(6) }
    val limit = limits.find { it.monday == monday.toString() }
    val name = "The week of ${monday.format(MONTH_DAY)}"
    val tests = here.filter { it.content?.test == true }
    val found = mutableListOf<String>()
    // Tests are at least 8 weeks apart (TEST-4).
    if (tests.size > 1) found += "$name would have ${tests.size} tests: ${tests.joinToString(" and ") { it.name }}."
    // No test in a recovery or race week (TEST-5).
    for (test in tests) {
        when (limit?.noTest) {
            "recovery" -> found += "${test.name} would be in a recovery week."
            "race" -> found += "${test.name} would be too close to a race."
        }
    }
    // The most hard workouts in a week (P11).
    val hard = here.count { it.sport != LoggedSport.STRENGTH && it.isHard }
    val most = limit?.hard
    if (most != null && hard > most) found += "$name would have $hard hard workouts. The plan has at most $most."
    return found
}

private val MONTH_DAY = DateTimeFormatter.ofPattern("MMMM d", Locale.ENGLISH)

/** Whether the plan rests on this day (CAL-21). */
private fun isRestDay(day: LocalDate, limits: List<WeekLimits>): Boolean {
    val monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
    val rest = limits.find { it.monday == monday }?.rest ?: return day.dayOfWeek == DayOfWeek.MONDAY
    return day.toString() in rest
}

private fun warnings(
    day: LocalDate,
    all: Map<LocalDate, List<DayWorkout>>,
    races: List<Race>,
    time: TimeToTrain,
    limits: List<WeekLimits>,
): List<String> {
    val here = all[day].orEmpty()
    if (here.isEmpty()) return emptyList()
    val name = day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    val next = all[day.plusDays(1)].orEmpty()
    val found = mutableListOf<String>()

    fun racesOn(date: LocalDate) = races.filter { it.day == date.toString() }
    racesOn(day).forEach { found += "$name is the day of ${it.name}." }
    // Nothing on the day before a race (CAL-13).
    racesOn(day.plusDays(1)).forEach { race ->
        if (race.priority == Race.A) {
            found += "$name is the day before your A race, which should have no training."
        } else if (here.any { it.planned?.part == EVENING }) {
            found += "$name is the evening before ${race.name}, which should have no training."
        }
    }
    // The rest day stays free (CAL-6).
    if (isRestDay(day, limits)) found += "$name is your rest day."
    // No hard or long run right before or after another hard workout for the legs (CAL-7).
    val hardRun = next.any { it.sport == LoggedSport.RUN && (it.isHard || it.content?.longRun == true) }
    if (hardRun && here.any { it.sport == LoggedSport.RUN || (it.isRide && it.isHard) || it.isLegs }) {
        found += "$name is the day before a hard or long run. It should have no run, hard ride or leg strength."
    }
    if (here.any { it.isLegs } && next.any { it.isRide && it.isHard }) found += "$name has leg strength, and the next day has a hard ride."
    // On one day, what needs fresh legs comes first (CAL-11).
    if (here.any { it.isLegs && it.planned?.part == MORNING } && here.any { it.planned?.part == EVENING && it.needsFreshLegs }) {
        found += "$name would have leg strength before a hard or long workout."
    }
    // The available time of each part of the day (CAL-3).
    for (part in listOf(MORNING, EVENING)) {
        val planned = here.filter { it.planned?.part == part }.sumOf { it.seconds }
        val limit = time.seconds(day, part) ?: continue
        if (planned > limit) found += "$name $part would have ${durationText(planned)} of training, and you have ${limitText(limit)}."
    }
    val whole = listOf(MORNING, EVENING).mapNotNull { time.seconds(day, it) }
    val total = here.sumOf { it.seconds }
    // A workout the user added has no part of the day.
    if (whole.size == 2 && here.any { it.planned == null } && total > whole.sum()) {
        found += "$name would have ${durationText(total)} of training, and you have ${limitText(whole.sum())}."
    }
    return found
}

private fun limitText(seconds: Double) = if (seconds == 0.0) "no time" else durationText(seconds.toLong())

val DayWorkout.isHard get() = content?.let { it.hard || it.test } ?: ((expectedRpe ?: 0.0) >= HARD_FROM)
/** Threshold counts as hard (P11), whatever its bars show. */
private const val HARD_FROM = 7

private val DayWorkout.needsFreshLegs get() = (sport == LoggedSport.RUN && (isHard || content?.longRun == true)) || (isRide && isHard)
private val DayWorkout.isRide get() = sport == LoggedSport.INDOOR_BIKE || sport == LoggedSport.OUTDOOR_BIKE
private val DayWorkout.isLegs get() = planned?.strength.orEmpty().contains(StrengthWorkout.LOWER.wire) || exercises.any { it.lower }

const val MORNING = "morning"
const val EVENING = "evening"
