package app.opeka.mobile.data

import app.opeka.core.uuidV7
import app.opeka.core.workout.CustomStep
import app.opeka.core.workout.WorkoutJson
import app.opeka.core.workout.customRide
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The rating of an injury on one day (PAIN-4). */
@Serializable
data class InjuryCheck(
    @SerialName("injury_id") val injuryId: String,
    @SerialName("local_date") override val day: String,
    val severity: Int,
    /** Whether it affects walking (PAIN-5). Null if it wasn't answered. */
    val walking: Boolean? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.INJURY_CHECK
}

/** An injury of this season with its ratings. The server decides the same way what the plan does: opeka/health.py. */
class InjuryState(
    val id: String,
    val record: InjuryIllness,
    /** Oldest first, one for each day. */
    val ratings: List<Pair<LocalDate, Int>>,
    /** Whether a workout was stopped because of it. */
    private val stopped: Boolean,
    private val rules: SeasonPlan.InjuryRules,
) {
    val latest get() = ratings.lastOrNull()?.second

    /**
     * Whether it was low for a week without a higher rating in between (PAIN-4). A missing answer doesn't count as
     * healed.
     */
    val isHealed: Boolean get() {
        var low: LocalDate? = null
        return ratings.any { (day, rating) ->
            low = if (rating > rules.healedAtMost) null else low ?: day
            low?.let { ChronoUnit.DAYS.between(it, day) >= rules.healedDays } == true
        }
    }

    /** Whether hard workouts wait until the user is cleared. */
    val heldHardWorkouts get() = stopped || (isLeg && ratings.any { it.second > rules.healedAtMost })

    private val isLeg get() = record.location in rules.otherSportLocations

    /**
     * Whether to offer another sport (PAIN-2): the rating is too high, or it was higher after each of the last two
     * [runs].
     */
    fun wantsOtherSport(runs: List<LocalDate>): Boolean {
        val now = latest ?: return false
        if (isLeg && now >= rules.otherSportFrom) return true
        val (first, second) = runs.distinct().sorted().takeLast(2).takeIf { it.size == 2 } ?: return false
        fun at(day: LocalDate) = ratings.lastOrNull { it.first <= day }?.second
        val before = at(first) ?: return false
        val between = at(second) ?: return false
        return before < between && between < now
    }

    /** Whether to suggest medical advice (PAIN-5). */
    fun needsAdvice(today: LocalDate) = ChronoUnit.DAYS.between(LocalDate.parse(record.day), today) > rules.adviceAfterDays
}

/** The questions about injuries and illnesses for the cards on Home (PAIN-1 to PAIN-5). */
class Health(
    private val today: LocalDate,
    marks: List<Pair<String, InjuryIllness>>,
    checks: List<InjuryCheck>,
    workouts: List<DayWorkout>,
    plan: SeasonPlan?,
) {
    private val rules = plan?.injury
    private val season = plan?.started?.let(LocalDate::parse)

    /** What began before the season counts as over. Oldest first. */
    private val mine = if (rules == null || season == null) emptyList() else {
        marks.filter { (_, it) -> it.kind != "travel" && LocalDate.parse(it.day) in season..today }.sortedWith(compareBy({ it.second.day }, { it.first }))
    }

    /** The kind, sport and day of each workout that was stopped, or rated far too hard, because of one. */
    private val stops = if (rules == null || season == null) emptyList() else {
        workouts.filter { it.isDone && it.day >= season && it.sport != LoggedSport.STRENGTH }.mapNotNull { one -> one.stoppedFor()?.let { it to one.day } }
    }

    private val belongs = stops.mapNotNull { (kind, day) ->
        val same = mine.filter { it.second.kind == kind }
        (same.lastOrNull { LocalDate.parse(it.second.day) <= day } ?: same.firstOrNull())?.first
    }.toSet()

    private val injuries = rules?.let { rules ->
        mine.filter { it.second.kind == "injury" }.map { (id, record) ->
            val first = listOfNotNull(record.severity?.let { LocalDate.parse(record.day) to it })
            // If a day has two, from two devices, the last one counts.
            val ratings = (first + checks.filter { it.injuryId == id }.map { LocalDate.parse(it.day) to it.severity }).toMap()
            InjuryState(id, record, ratings.toList().sortedBy { it.first }, id in belongs, rules)
        }
    }.orEmpty()

    private val runs = workouts.filter { it.isDone && it.sport == LoggedSport.RUN }.map { it.day }

    /** `injury` or `illness`, if a workout was stopped for one and there is no entry of it yet. */
    val unlogged: String? = stops.map { it.first }.firstOrNull { kind -> mine.none { it.second.kind == kind } }

    /** Asked once a day, on days with a workout. */
    val toCheck: List<InjuryState> = injuries.filter { one ->
        !one.isHealed && one.ratings.none { it.first == today } && workouts.any { it.day == today }
    }

    val illnesses: List<Pair<String, InjuryIllness>> = mine.filter { it.second.kind == "illness" && it.second.endDay == null }

    /** An injury that is over, or an illness with a fever, before hard workouts return. "Not yet" asks again after a week. */
    val toClear: List<Pair<String, InjuryIllness>> = mine.filter { (id, it) ->
        val isOver = if (it.kind == "illness") it.fever == true && it.endDay != null else injuries.any { one -> one.id == id && one.isHealed && one.heldHardWorkouts }
        val asked = it.notClearedOn?.let(LocalDate::parse)
        isOver && it.clearedOn == null && (asked == null || ChronoUnit.DAYS.between(asked, today) >= checkNotNull(rules).healedDays)
    }

    /** The injury that offers another sport instead of today's run, and that run (PAIN-2). */
    val otherSport: Pair<InjuryState, DayWorkout>? = injuries.firstOrNull { !it.isHealed && it.wantsOtherSport(runs) }?.let { injury ->
        workouts.firstOrNull { it.day == today && !it.isDone && it.planned != null && it.sport == LoggedSport.RUN && it.content?.test != true }?.let { injury to it }
    }

    private companion object {
        /** The app before Opeka 0.1.0 used "pain" for an injury. */
        fun DayWorkout.stoppedFor(): String? {
            val reasons = listOf(log?.endReason, log?.rpeReason, ride?.answers?.reason?.name?.lowercase(), ride?.answers?.rpeReason)
            return when {
                "injury" in reasons || "pain" in reasons -> "injury"
                "illness" in reasons -> "illness"
                else -> null
            }
        }
    }
}

/** An easy ride as long as the run, at the target of the plan's easy rides (PAIN-2). Null if the server sent none. */
fun SeasonPlan.easyRide(run: DayWorkout): CustomWorkout? {
    val steps = templates.find { it.id == EASY_RIDE && it.sport == LoggedSport.INDOOR_BIKE }?.rideOrNull()?.expand() ?: return null
    val percent = steps.maxByOrNull { it.seconds }?.fromPct?.roundToInt() ?: return null
    val ride = customRide(uuidV7().toString(), "Easy ride", listOf(CustomStep(run.wholeMinutes, percent)))
    return CustomWorkout(LoggedSport.INDOOR_BIKE, ride.name, run.day.toString(), run.wholeMinutes * 60L, workoutJson = WorkoutJson.write(ride), replacesId = run.id)
}

/** An easy swim as long as the run (PAIN-2). */
fun SeasonPlan.easySwim(run: DayWorkout): CustomWorkout? = templates.find { it.id == EASY_SWIM }?.rpe?.let {
    CustomWorkout(LoggedSport.SWIM, "Easy swim", run.day.toString(), run.wholeMinutes * 60L, targetRpe = it, replacesId = run.id)
}

private val DayWorkout.wholeMinutes get() = (seconds / 60.0).roundToInt().coerceIn(1, CustomStep.MAX_MINUTES)

private const val EASY_RIDE = "bike-endurance"
private const val EASY_SWIM = "swim-technique"
