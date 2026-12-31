package app.opeka.mobile.data

import app.opeka.core.load.Difficulty
import app.opeka.core.load.EffortBlock
import app.opeka.core.load.ExpectedRpe
import app.opeka.core.load.RpeCheck
import app.opeka.core.load.StrengthSets
import app.opeka.core.load.Stress
import app.opeka.core.load.checkRpe
import app.opeka.core.strength.WorkoutExercise
import app.opeka.core.workout.InvalidWorkoutException
import app.opeka.core.workout.Workout
import app.opeka.core.workout.WorkoutJson
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.ZoneId

/** One workout of one day, still to do or done, as Home, the calendar and the Workout page show it. */
data class DayWorkout(
    /** The ID of the ride or log, or of the planned or custom workout while nothing is logged for it. */
    val id: String,
    val day: LocalDate,
    val sport: LoggedSport,
    val name: String,
    val seconds: Long,
    /** The RPE it was designed for. Null if it is unknown. */
    val expectedRpe: Double?,
    /** Null if there is nothing to calculate it from. */
    val stress: Double?,
    val blocks: List<EffortBlock> = emptyList(),
    /** The ID that a log of it points to: a planned or a custom workout. */
    val planId: String? = null,
    val custom: CustomWorkout? = null,
    val planned: PlannedWorkout? = null,
    /** The template that [custom] was made from. */
    val template: PlannedWorkout? = null,
    /** The exercises of a strength workout. */
    val exercises: List<WorkoutExercise> = emptyList(),
    /** Only set for an indoor ride. */
    val workout: Workout? = null,
    val log: LoggedWorkout? = null,
    val ride: RideSummary? = null,
) {
    /** Instructions, paces, drills and what a test needs. */
    val content get() = planned ?: template

    val isDone get() = log != null || ride != null
    /** How hard the workout is (UI-13). A test is always hard. */
    val difficulty get() = if (content?.test == true) Difficulty.HARD else expectedRpe?.let(Difficulty::of)

    /** Whether to ask for the fuel (FUEL-1). The parts of a brick are one session. */
    val needsFuel get() = needsFuel(sport, brick?.let { it.minutes * 60L } ?: seconds)

    val brick get() = planned?.brick

    /** Whether to show the open water icon (UI-13). */
    val isOpenWater get() = sport == LoggedSport.SWIM && (log?.water ?: content?.place) == "open_water"

    /** The copy of the plan that a log keeps. */
    val planJson: String? get() = custom?.let { RecordType.write(it).toString() } ?: planned?.toJson()
}

/** The difficulty of the whole brick: the average of its parts by their time. */
val List<DayWorkout>.difficulty: Difficulty? get() {
    singleOrNull()?.let { return it.difficulty }
    val known = filter { it.expectedRpe != null }
    if (known.isEmpty()) return null
    return Difficulty.of(known.sumOf { it.seconds * checkNotNull(it.expectedRpe) } / known.sumOf { it.seconds })
}

/** The parts of a brick together, everything else alone, in the same order (CAL-9). */
fun List<DayWorkout>.sessions(): List<List<DayWorkout>> = groupBy { it.brick?.id ?: it.id }.values.toList()

/** Whether the bike goes back on the trainer after this ride (BIKE-2). [this] is in the order of the calendar. */
fun List<DayWorkout>.needsCleanBike(ride: DayWorkout): Boolean {
    if (ride.sport != LoggedSport.OUTDOOR_BIKE) return false
    val next = drop(indexOfFirst { it.id == ride.id } + 1).find { it.sport == LoggedSport.OUTDOOR_BIKE || it.sport == LoggedSport.INDOOR_BIKE }
    return next?.sport == LoggedSport.INDOOR_BIKE && !next.isDone
}

/** Whether a session is long enough to ask for the fuel (FUEL-1). */
fun needsFuel(sport: LoggedSport, seconds: Long) =
    seconds > 90 * 60 && (sport == LoggedSport.RUN || sport == LoggedSport.OUTDOOR_BIKE || sport == LoggedSport.INDOOR_BIKE)

/**
 * All workouts that are done, and every planned one that isn't, on the day it was moved to, also if that day is over. A
 * custom workout whose day passed without a log is left out, as if it never existed (CUST-6), and the planned one it
 * replaced is back.
 *
 * [rideStress] has the stress from recorded power for each ride that has any (requirements section 8).
 */
fun dayWorkouts(
    entries: List<LogEntry>,
    rides: List<RideSummary>,
    rideStress: Map<String, Double>,
    today: LocalDate,
    zone: ZoneId,
    plan: SeasonPlan? = null,
): List<DayWorkout> {
    val logged = entries.mapNotNull { entry -> (entry.record as? LoggedWorkout)?.let { loggedDay(entry.id, it) } }
    val ridden = rides.map { riddenDay(it, rideStress[it.id], zone) }
    val done = logged + ridden
    val doneFor = done.mapNotNull { it.planId }.toSet()
    val open = entries.mapNotNull { entry ->
        (entry.record as? CustomWorkout)
            ?.takeIf { LocalDate.parse(it.day) >= today && entry.id !in doneFor }
            ?.let { customDay(entry.id, it) }
    }
    // By the ID, which a workout keeps in every version of the plan. So a completed workout stays completed (SYS-5).
    val taken = doneFor + (done + open).mapNotNull { it.custom?.replacesId }
    val lifts = lifts(entries)
    val changes = planChanges(entries)
    val mine = plan?.changedBy(changes)
    val place = plan?.workouts.orEmpty().withIndex().associate { (index, it) -> it.id to index }
    val planned = mine?.workouts.orEmpty().filter { it.id !in taken }.map { plannedDay(it, lifts) }
    val parts = mine?.workouts.orEmpty().associate { it.id to it.part }
    fun isEvening(it: DayWorkout) = (parts[it.planId] ?: it.planned?.part ?: parts[it.custom?.replacesId]) != MORNING
    val ofPlan = plan?.workouts.orEmpty().associate { it.id to it.changeId }
    // A changed workout takes over the place of the planned one.
    fun placeOf(it: DayWorkout) = listOf(it.planId?.let(::customChangeId), ofPlan[it.planId], ofPlan[it.custom?.replacesId])
        .firstNotNullOfOrNull { id -> changes[id]?.place } ?: Int.MAX_VALUE
    // The user's own order comes first (CAL-4), then that of the plan (CAL-11). The IDs of the others grow with time.
    return (done + open + planned).sortedWith(
        compareBy({ it.day }, ::placeOf, ::isEvening, { place[it.planId] ?: place[it.custom?.replacesId] ?: Int.MAX_VALUE }, { it.id }),
    )
}

/** Workouts that were removed from today on and can be put back (CAL-4). */
fun removedWorkouts(entries: List<LogEntry>, today: LocalDate, plan: SeasonPlan?): List<DayWorkout> =
    plan?.changedBy(planChanges(entries), removed = true)?.workouts.orEmpty()
        .filter { LocalDate.parse(it.day) >= today }.map { plannedDay(it, lifts(entries)) }

/** Every planned workout from [first] until the day [end], on the day it was moved to, also if it is done (REV-11). */
fun SeasonPlan.plannedIn(first: LocalDate, end: LocalDate, changes: Map<String, PlanChange>, lifts: List<Pair<String, Exercise>>): List<DayWorkout> =
    changedBy(changes).workouts.filter { LocalDate.parse(it.day) in first..<end }.map { plannedDay(it, lifts) }

private fun lifts(entries: List<LogEntry>) = entries.mapNotNull { entry -> (entry.record as? Exercise)?.let { entry.id to it } }

private fun plannedDay(planned: PlannedWorkout, lifts: List<Pair<String, Exercise>>): DayWorkout {
    val exercises = planned.exercises(lifts)
    val sets = StrengthSets.of(exercises)
    val seconds = sets?.seconds ?: (planned.minutes * 60L)
    val rpe = sets?.rpe ?: planned.rpe
    val workout = planned.rideOrNull()
    return DayWorkout(
        id = planned.id,
        day = LocalDate.parse(planned.day),
        sport = planned.sport,
        name = planned.name,
        seconds = seconds,
        expectedRpe = rpe,
        // Only an indoor ride follows its watts (requirements section 8).
        stress = workout?.takeIf { !planned.test && planned.sport == LoggedSport.INDOOR_BIKE }?.let { Stress.planned(it.expand()) }
            ?: sets?.stress ?: rpe?.let { stress(planned.sport, seconds, it) },
        blocks = sets?.blocks() ?: planned.effort(),
        planId = planned.id,
        planned = planned,
        exercises = exercises,
        workout = workout,
    )
}

private fun PlannedWorkout.effort(): List<EffortBlock> =
    rideOrNull()?.let { EffortBlock.ofSteps(it.expand()) } ?: blocks.map { (seconds, rpe) -> EffortBlock.ofEffort(seconds.toInt(), rpe) }

private fun PlannedWorkout.setsNow(usual: Int) = ((if (halfSets) (usual + 1) / 2 else usual) - (fewerSets ?: 0)).coerceAtLeast(1)

/** The user's exercises with their current targets. In easier weeks, half the sets, rounded up (STR-8, STR-12). */
private fun PlannedWorkout.exercises(lifts: List<Pair<String, Exercise>>): List<WorkoutExercise> = strength.flatMap { wire ->
    val which = StrengthWorkout.entries.find { it.wire == wire } ?: return@flatMap emptyList()
    lifts.filter { (_, it) -> it.position(which) != null }
        .sortedWith(compareBy({ (_, it) -> it.position(which) }, { (id, _) -> id }))
        .map { (id, exercise) -> exercise.copy(sets = setsNow(exercise.sets)).toDo(id, lower = which == StrengthWorkout.LOWER) }
}

fun customDay(id: String, custom: CustomWorkout): DayWorkout {
    val workout = custom.rideOrNull()
    val steps = workout?.expand().orEmpty()
    val template = custom.templateJson?.let(PlannedWorkout::read)
    val isTest = template?.test == true || workout?.isTest == true
    // Calculated from the sets with the current formula, because the saved effort can be from before STR-17 changed.
    val rpe = if (isTest) null else custom.strengthOrNull()?.rpe ?: custom.targetRpe ?: ExpectedRpe.of(steps)?.rpe
    return DayWorkout(
        id = id,
        day = LocalDate.parse(custom.day),
        sport = custom.sport,
        name = CUSTOM_PREFIX + custom.name,
        seconds = custom.durationS,
        expectedRpe = rpe,
        stress = when {
            isTest -> null
            steps.isEmpty() -> custom.strengthOrNull()?.stress ?: rpe?.let { stress(custom.sport, custom.durationS, it) }
            else -> Stress.planned(steps)
        },
        blocks = when {
            steps.isNotEmpty() -> EffortBlock.ofSteps(steps)
            else -> custom.strengthOrNull()?.blocks() ?: template?.effort()?.takeIf { it.isNotEmpty() }
                ?: listOfNotNull(rpe?.let { EffortBlock.ofEffort(custom.durationS.toInt(), it) })
        },
        planId = id,
        custom = custom,
        template = template,
        exercises = custom.strengthOrNull()?.exercises.orEmpty(),
        workout = workout ?: template?.rideOrNull(),
    )
}

private fun stress(sport: LoggedSport, seconds: Long, rpe: Double) =
    if (sport == LoggedSport.STRENGTH) StrengthSets.stressOfTime(seconds, rpe) else Stress.fromRpe(seconds, rpe)

/** [planned] is for logs without a note of which exercises were for the lower body (STR-20). */
private fun LoggedWorkout.stress(rpe: Double, planned: List<String>): Double {
    val exercises = if (sport == LoggedSport.STRENGTH) exercises() else emptyList()
    val isLower = StrengthWorkout.LOWER.wire in planned
    val allLower = isLower && planned.size == 1
    val sets = exercises.sumOf { one -> StrengthSets.countOf(one.copy(lower = one.lower || allLower), one.sets.count { it.done }) }
    if (sets > 0) return StrengthSets.stressOfSets(sets, rpe)
    return stress(sport, durationS, rpe) * if (isLower) StrengthSets.LOWER_BODY else 1
}

private fun loggedDay(id: String, log: LoggedWorkout): DayWorkout {
    val plan = log.planJson?.let(::customOrNull)?.let { customDay(id, it) }
    // Always from what was really done. A skipped RPE counts as the one it was designed for.
    val planned = log.planJson?.let(PlannedWorkout::read)
    val designed = plan?.expectedRpe ?: planned?.rpe ?: StrengthSets.of(log.exercises())?.rpe?.takeIf { planned != null }
    val rpe = log.rpe?.toDouble() ?: designed
    return DayWorkout(
        id = id,
        day = LocalDate.parse(log.day),
        sport = log.sport,
        name = plan?.name ?: planned?.name ?: log.sport.text(),
        seconds = log.durationS,
        expectedRpe = designed,
        stress = rpe?.let { log.stress(it, planned?.strength.orEmpty()) },
        blocks = plan?.blocks ?: planned?.effort().orEmpty(),
        planId = log.planId,
        custom = plan?.custom,
        template = plan?.template,
        planned = planned,
        log = log,
    )
}

private fun riddenDay(ride: RideSummary, fromPower: Double?, zone: ZoneId): DayWorkout {
    val plan = ride.planJson?.let(::customOrNull)
    val planned = ride.planJson?.let(PlannedWorkout::read)
    // Without an FTP, only the plan says how hard it should feel (P55).
    val byFeel = ride.workout?.isByFeel == true
    val designed = ride.expected?.rpe ?: if (byFeel) planned?.rpe ?: plan?.let { customDay(ride.id, it).expectedRpe } else null
    val rpe = ride.rpe?.toDouble() ?: designed
    val seconds = ride.workoutMs / 1000
    return DayWorkout(
        id = ride.id,
        // Rides from before the app stored the day.
        day = ride.localDate ?: ride.startedAt.atZone(zone).toLocalDate(),
        sport = LoggedSport.INDOOR_BIKE,
        name = plan?.let { CUSTOM_PREFIX + it.name } ?: ride.workoutName,
        seconds = seconds,
        expectedRpe = designed,
        stress = fromPower ?: rpe?.let { Stress.fromRpe(seconds, it) },
        blocks = ride.workout?.let { EffortBlock.ofSteps(it.expand()) }.orEmpty(),
        planId = ride.planId,
        custom = plan,
        template = plan?.templateJson?.let(PlannedWorkout::read),
        planned = planned,
        workout = ride.workout,
        ride = ride,
    )
}

/** Whether to ask about an unusual RPE (LOG-7, LOG-8). Null means there is nothing to compare with. */
fun DayWorkout.checkRpe(reported: Int): RpeCheck? =
    ride?.expected?.check(reported)
        ?: expectedRpe?.let { checkRpe(it, easy = sport != LoggedSport.STRENGTH && Difficulty.of(it) == Difficulty.EASY, reported) }

/** The start of the name of every custom workout (CUST-4). */
const val CUSTOM_PREFIX = "CUSTOM - "

fun LoggedSport.text() = when (this) {
    LoggedSport.SWIM -> "Swim"
    LoggedSport.RUN -> "Run"
    LoggedSport.OUTDOOR_BIKE, LoggedSport.INDOOR_BIKE -> "Bike"
    LoggedSport.STRENGTH -> "Strength"
}

fun CustomWorkout.rideOrNull(): Workout? = workoutJson?.takeIf { sport == LoggedSport.INDOOR_BIKE }?.let {
    try {
        WorkoutJson.parse(it)
    } catch (_: InvalidWorkoutException) {
        null
    }
}

fun CustomWorkout.strengthOrNull(): StrengthSets? = workoutJson?.takeIf { sport == LoggedSport.STRENGTH }?.let {
    try {
        Json.decodeFromString<StrengthSets>(it)
    } catch (_: IllegalArgumentException) { // SerializationException is one of these.
        null
    }
}

/** The copy of the plan in a log or ride. Null for a workout that the user made up. */
fun contentOf(planJson: String): PlannedWorkout? =
    PlannedWorkout.read(planJson) ?: customOrNull(planJson)?.templateJson?.let(PlannedWorkout::read)

private fun customOrNull(json: String): CustomWorkout? = try {
    RecordType.CUSTOM.read(Json.parseToJsonElement(json)) as CustomWorkout
} catch (_: SerializationException) {
    null
}
