package app.opeka.mobile.data

import app.opeka.core.load.StrengthSets
import app.opeka.core.workout.RepeatPart
import app.opeka.core.workout.RampPart
import app.opeka.core.workout.SteadyPart
import app.opeka.core.workout.TimedPart
import app.opeka.core.workout.Workout
import app.opeka.core.workout.WorkoutJson
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The same workout on one weekday, from a day on (CAL-31). Each of its workouts is an ordinary [CustomWorkout] or
 * [PlanChange]. This record says how to make those of the weeks that the plan gets later.
 */
@Serializable
data class WeeklySeries(
    val kind: Kind,
    /** `swim`, `bike`, `run` or `strength`: a bike ride is the same sport indoors and outdoors. */
    val sport: String,
    /** The day of the first one. For a change, the day on which the plan has it. */
    @SerialName("local_date") override val day: String,
    /** The workout to add, or to do instead of the first one, with its day. Null if they are only removed. */
    @SerialName("custom_json") val customJson: String? = null,
    val conflicts: Conflicts? = null,
    override val deleted: Boolean = false,
) : LogRecord {
    override val type get() = RecordType.SERIES

    val first: LocalDate get() = LocalDate.parse(day)

    /** Null also if a newer version of the app wrote it in another way. */
    fun custom(): CustomWorkout? = try {
        customJson?.let { RecordType.CUSTOM.read(Json.parseToJsonElement(it)) as CustomWorkout }
    } catch (_: SerializationException) {
        null
    }

    /** Null if they also become another workout. */
    fun move(): SeriesMove? = try {
        customJson?.takeIf { kind == Kind.CHANGE }?.let { Json.decodeFromString<SeriesMove>(it) }
    } catch (_: SerializationException) {
        null
    }

    @Serializable
    enum class Kind {
        @SerialName("add")
        ADD,

        @SerialName("change")
        CHANGE,

        @SerialName("remove")
        REMOVE,
    }

    /** What happens on a day that already has a workout. */
    @Serializable
    enum class Conflicts {
        @SerialName("add")
        ADD,

        @SerialName("replace")
        REPLACE,

        @SerialName("skip")
        SKIP,
    }
}

/**
 * The content of [WeeklySeries.customJson] if the workouts only move and otherwise stay as the plan has them (CAL-31).
 */
@Serializable
data class SeriesMove(
    /** The new day of the first one. The others move by as many days. */
    @SerialName("moved_to") val day: String,
    /** Null keeps the part of the day of each. */
    val part: String? = null,
)

/** A record to write: a new one, or a new state for the one with this ID. */
data class RecordWork(val id: String, val record: LogRecord)

/** The server's name for a sport. */
fun LoggedSport.plain() = when (this) {
    LoggedSport.INDOOR_BIKE, LoggedSport.OUTDOOR_BIKE -> "bike"
    else -> name.lowercase()
}

/** The same ID on every device, so two of them never make a workout twice. */
private fun idOf(vararg parts: Any) = UUID.nameUUIDFromBytes(parts.joinToString("/").toByteArray()).toString()

fun LocalDate.monday(): LocalDate = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** Applies the [WeeklySeries] to the calendar. Everything here only returns what to write. */
class SeriesPlanner(
    private val entries: List<LogEntry>,
    /** The workouts as the calendar shows them. */
    private val workouts: List<DayWorkout>,
    private val plan: SeasonPlan?,
    private val today: LocalDate,
    /** Rounds to a distance that the user would enter, in their unit. */
    private val rounded: (meters: Double, LoggedSport) -> Double = { meters, _ -> meters },
) {
    private val shares = plan?.weeks.orEmpty().associate { it.monday to it.share }
    private val changes = planChanges(entries)
    private val customs = entries.mapNotNull { entry -> (entry.record as? CustomWorkout)?.let { entry.id to it } }.toMap()
    private val done = workouts.filter { it.isDone }.mapNotNull { it.planId }.toSet()
    private val replaced = (customs.values.mapNotNull { it.replacesId } + workouts.mapNotNull { it.custom?.replacesId }).toSet()
    private val races = entries.mapNotNull { (it.record as? Race)?.day }.toSet()
    private val all = entries.mapNotNull { entry -> (entry.record as? WeeklySeries)?.let { entry.id to it } }.sortedBy { it.first }

    /** The length in percent of a normal week. 0 in the week of an A race and the recovery after it. */
    private fun shareOn(day: LocalDate) = shares[day.monday().toString()] ?: 100.0

    private val lastMonday: LocalDate get() = plan?.weeks?.lastOrNull()?.let { LocalDate.parse(it.monday) } ?: today.monday().plusWeeks(YEAR)

    val isNeeded get() = all.isNotEmpty()

    /**
     * Workouts that are missing, or whose length no longer fits their week. Empty once they are written. Deleted ones
     * ([gone]) are not made again.
     */
    fun due(gone: Set<String>): List<RecordWork> = all.flatMap { (id, series) ->
        when (series.kind) {
            WeeklySeries.Kind.ADD -> added(id, series, gone)
            WeeklySeries.Kind.CHANGE -> changed(id, series, gone)
            WeeklySeries.Kind.REMOVE -> plannedOf(series).filter { !it.test && !isMine(it) }.map { RecordWork(it.id, (changes[it.id] ?: PlanChange(it.name)).copy(removed = true)) }
        }
    }

    /** What the plan itself has on that weekday. A brick is no workout of one sport. */
    private fun plannedOf(series: WeeklySeries) = plan?.workouts.orEmpty().filter {
        val day = LocalDate.parse(it.day)
        day >= series.first && day >= today && day.dayOfWeek == series.first.dayOfWeek && it.sport.plain() == series.sport &&
            it.brick == null && it.id !in done && it.id !in replaced
    }

    /** Whether the user moved it, removed it or put it back. A new place in the day alone doesn't count. */
    private fun isMine(planned: PlannedWorkout) = changes[planned.id]?.let { it.removed || it.newDay != null || it.place == null } == true

    private fun added(id: String, series: WeeklySeries, gone: Set<String>): List<RecordWork> {
        val base = series.custom() ?: return emptyList()
        // All of them may have moved to another weekday since.
        val shift = ChronoUnit.DAYS.between(series.first, LocalDate.parse(base.day))
        val days = generateSequence(series.first) { it.plusWeeks(1) }.takeWhile { it.monday() <= lastMonday }.map { it to it.plusDays(shift) }.filter { (_, day) -> day >= today }
        return days.toList().flatMap { (first, day) ->
            val own = idOf(id, first)
            val known = customs[own]
            when {
                own in gone || own in done -> emptyList()
                known != null -> listOfNotNull(refreshed(own, known, base, day))
                shareOn(day) == 0.0 || day.toString() in races -> emptyList()
                else -> placed(own, base.on(day), series.conflicts, workouts.filter { it.day == day })
            }
        }
    }

    private fun placed(id: String, custom: CustomWorkout, conflicts: WeeklySeries.Conflicts?, here: List<DayWorkout>): List<RecordWork> {
        if (here.isEmpty() || conflicts == WeeklySeries.Conflicts.ADD) return listOf(RecordWork(id, custom))
        if (conflicts != WeeklySeries.Conflicts.REPLACE) return emptyList()
        val free = here.filter { !it.isDone && it.content?.test != true }
        val victim = free.find { it.sport.plain() == custom.sport.plain() } ?: free.firstOrNull()
        val mine = victim?.custom
        return listOfNotNull(
            RecordWork(id, custom.copy(replacesId = mine?.replacesId ?: victim?.planned?.id)),
            mine?.let { RecordWork(victim.id, it.copy(deleted = true)) },
        )
    }

    private fun changed(id: String, series: WeeklySeries, gone: Set<String>): List<RecordWork> {
        series.move()?.let { move ->
            val shift = ChronoUnit.DAYS.between(series.first, LocalDate.parse(move.day))
            return plannedOf(series).filter { !isMine(it) }.mapNotNull { moved(it, LocalDate.parse(it.day).plusDays(shift), move.part) }
        }
        val base = series.custom() ?: return emptyList()
        val shift = ChronoUnit.DAYS.between(series.first, LocalDate.parse(base.day))
        val kept = customs.mapNotNull { (own, custom) ->
            if (custom.replacesId == null || own != idOf(id, custom.replacesId) || own in done) return@mapNotNull null
            refreshed(own, custom, base, LocalDate.parse(custom.day))
        }
        // A test that the plan gets later stays a test.
        val new = plannedOf(series).filter { !it.test && !isMine(it) }.mapNotNull { planned ->
            val day = LocalDate.parse(planned.day).plusDays(shift)
            val own = idOf(id, planned.id)
            if (own in gone || day < today || shareOn(day) == 0.0) return@mapNotNull null
            RecordWork(own, base.on(day).copy(replacesId = planned.id))
        }
        return kept + new
    }

    /** Adapts the workouts after the plan changed, for example for a new race. The user's own changes stay. */
    private fun refreshed(id: String, now: CustomWorkout, base: CustomWorkout, day: LocalDate): RecordWork? {
        if (day < today || now.day != day.toString()) return null
        val wanted = base.on(day).copy(replacesId = now.replacesId)
        val isUntouched = (SHARES + shares.values.filterNotNull()).any { base.on(day, it).copy(replacesId = now.replacesId) == now }
        return when {
            !isUntouched || now == wanted -> null
            shareOn(day) == 0.0 -> RecordWork(id, now.copy(deleted = true))
            else -> RecordWork(id, wanted)
        }
    }

    private fun CustomWorkout.on(day: LocalDate, share: Double = shareOn(day)) =
        copy(day = day.toString(), replacesId = null).let { if (share == 0.0) it else it.shortened(share, rounded) }

    /** Workouts of the same kind as [one] from its day on, in the order of the days: the same sport on that weekday. */
    fun sameKind(one: DayWorkout): List<DayWorkout> = workouts.filter {
        !it.isDone && it.day >= one.day && it.day >= today && it.day.dayOfWeek == one.day.dayOfWeek &&
            it.sport.plain() == one.sport.plain() && it.brick == null
    }

    /**
     * Whether a new weekly workout meets another workout somewhere, except the one [without] that becomes the first of
     * them.
     */
    fun conflictsOf(custom: CustomWorkout, without: DayWorkout? = null): List<DayWorkout> {
        val first = LocalDate.parse(custom.day)
        return workouts.filter { it.id != without?.id && !it.isDone && it.day >= first && it.day.dayOfWeek == first.dayOfWeek && shareOn(it.day) > 0 && it.day.toString() !in races }
    }

    /** Changes [one] and all of its kind to [made], or removes them if that is null. [newId] is for a new [WeeklySeries]. */
    fun changeAll(one: DayWorkout, made: CustomWorkout?, newId: String): List<RecordWork> {
        val shift = made?.let { ChronoUnit.DAYS.between(one.day, LocalDate.parse(it.day)) } ?: 0
        // A series that is already on this weekday continues with the new content.
        val before = shownWith(one)
        val native = before.find { (_, it) -> it.kind != WeeklySeries.Kind.ADD && it.first.dayOfWeek == one.day.dayOfWeek }
        val id = native?.first ?: newId
        val whole = WeeklySeries(if (made == null) WeeklySeries.Kind.REMOVE else WeeklySeries.Kind.CHANGE, one.sport.plain(), one.day.toString(), made?.let(::write))
        val earlier = before.filter { it != native }.map { (own, it) ->
            val day = it.firstFrom(one.day)
            val away = ChronoUnit.DAYS.between(it.first, checkNotNull(it.shownDay()))
            RecordWork(
                own,
                when {
                    made != null -> it.copy(day = day.toString(), customJson = write(made.copy(day = day.plusDays(away + shift).toString())))
                    it.kind == WeeklySeries.Kind.ADD -> it.copy(deleted = true)
                    else -> it.copy(kind = WeeklySeries.Kind.REMOVE, sport = it.sport, day = day.toString(), customJson = null)
                },
            )
        }
        val each = sameKind(one).flatMap { if (made == null) removed(it) else listOfNotNull(edited(it, made, it.day.plusDays(shift), id)) }
        return listOfNotNull(RecordWork(id, whole).takeIf { native != null || !isClaimed(one) }) + earlier + each
    }

    /**
     * Moves [one] to [day] and all of its kind by as many days. Their content stays. [part] is for those of the plan.
     */
    fun moveAll(one: DayWorkout, day: LocalDate, part: String?, newId: String): List<RecordWork> {
        val shift = ChronoUnit.DAYS.between(one.day, day)
        val series = shownWith(one).filter { (_, it) -> it.kind != WeeklySeries.Kind.REMOVE }.map { (own, it) ->
            val first = it.firstFrom(one.day)
            val target = first.plusDays(ChronoUnit.DAYS.between(it.first, checkNotNull(it.shownDay())) + shift).toString()
            val content = it.custom()?.let { made -> write(made.copy(day = target)) } ?: Json.encodeToString(SeriesMove(target, part))
            RecordWork(own, it.copy(day = first.toString(), customJson = content))
        }
        val whole = WeeklySeries(WeeklySeries.Kind.CHANGE, one.sport.plain(), one.day.toString(), Json.encodeToString(SeriesMove(day.toString(), part)))
        val each = sameKind(one).mapNotNull { other ->
            val target = other.day.plusDays(shift)
            val mine = other.custom
            when {
                mine == null -> other.planned?.let { moved(it, target, part) }
                canHave(target) -> RecordWork(other.id, mine.copy(day = target.toString()))
                else -> null
            }
        }
        return listOfNotNull(RecordWork(newId, whole).takeIf { !isClaimed(one) }) + series + each
    }

    /** Makes [one] the first of a workout for every week, as [made]. */
    fun repeat(one: DayWorkout, made: CustomWorkout, conflicts: WeeklySeries.Conflicts?, newId: String): List<RecordWork> {
        val day = LocalDate.parse(made.day)
        return listOfNotNull(
            RecordWork(newId, WeeklySeries(WeeklySeries.Kind.ADD, made.sport.plain(), made.day, write(made), conflicts)),
            RecordWork(idOf(newId, day), made.on(day).copy(replacesId = one.custom?.replacesId ?: one.planned?.id)),
            one.custom?.let { RecordWork(one.id, it.copy(deleted = true)) },
        )
    }

    /** The series that added something on the weekday of [one], in its sport. */
    private fun shownWith(one: DayWorkout) =
        all.filter { (_, it) -> it.shownDay()?.dayOfWeek == one.day.dayOfWeek && (it.custom()?.sport?.plain() ?: it.sport) == one.sport.plain() }

    /**
     * Whether a series already changes the workouts that the plan has on this weekday. A second one would do it twice.
     */
    private fun isClaimed(one: DayWorkout) =
        all.any { (_, it) -> it.kind != WeeklySeries.Kind.ADD && it.first.dayOfWeek == one.day.dayOfWeek && it.sport == one.sport.plain() }

    /** Its first day that isn't before the week of [day]. */
    private fun WeeklySeries.firstFrom(day: LocalDate) = first.plusWeeks(ChronoUnit.WEEKS.between(first.monday(), day.monday()).coerceAtLeast(0))

    private fun WeeklySeries.shownDay(): LocalDate? =
        if (kind == WeeklySeries.Kind.REMOVE) first else (custom()?.day ?: move()?.day)?.let(LocalDate::parse)

    /** The week of an A race and past days stay as they are. */
    private fun canHave(day: LocalDate) = day >= today && shareOn(day) != 0.0 && day.toString() !in races

    private fun moved(planned: PlannedWorkout, day: LocalDate, part: String?): RecordWork? {
        val before = changes[planned.id] ?: PlanChange(planned.name)
        return RecordWork(planned.id, before.copy(newDay = day.toString(), part = part ?: before.part, removed = false, place = null)).takeIf { canHave(day) }
    }

    private fun edited(one: DayWorkout, made: CustomWorkout, day: LocalDate, series: String): RecordWork? {
        if (!canHave(day)) return null
        val mine = one.custom
        if (mine != null) return RecordWork(one.id, made.on(day).copy(replacesId = mine.replacesId))
        val planned = one.planned ?: return null
        return RecordWork(idOf(series, planned.id), made.on(day).copy(replacesId = planned.id))
    }

    private fun removed(one: DayWorkout): List<RecordWork> {
        val planned = one.planned ?: one.custom?.replacesId?.let { id -> plan?.workouts?.find { it.id == id } }
        return listOfNotNull(
            one.custom?.let { RecordWork(one.id, it.copy(deleted = true)) },
            // The other part of a brick stays.
            planned?.takeIf { it.brick == null }?.let { RecordWork(it.id, (changes[it.id] ?: PlanChange(it.name)).copy(removed = true)) },
        )
    }

    companion object {
        /** The plan covers at most a year (SYS-2). */
        private const val YEAR = 52L

        /** A full week is always included, even before the plan has an easier one there. */
        private val SHARES = listOf(100.0)

        fun write(custom: CustomWorkout) = RecordType.write(custom).toString()
    }
}

/**
 * The workout for an easier week with [percent] of a normal one: strength has half the sets, everything else less time
 * or distance.
 */
fun CustomWorkout.shortened(percent: Double, rounded: (meters: Double, LoggedSport) -> Double): CustomWorkout {
    if (percent >= 100) return this
    val share = percent / 100
    val ride = rideOrNull()
    val sets = strengthOrNull()
    // The instructions of its template are for the full length.
    val plain = copy(templateJson = null)
    return when {
        ride != null -> ride.shortened(share).let { short -> plain.copy(durationS = short.expand().sumOf { it.seconds.toLong() }, workoutJson = WorkoutJson.write(short)) }
        sets != null -> {
            val fewer = sets.exercises?.map { it.copy(targetSets = (it.targetSets + 1) / 2).fresh() }
            val half = StrengthSets(sets.sets.map { (it + 1) / 2 }, fewer)
            plain.copy(durationS = half.seconds, workoutJson = Json.encodeToString(half))
        }
        distanceM != null -> {
            val meters = rounded(distanceM * share, sport)
            plain.copy(distanceM = meters, durationS = (durationS * meters / distanceM).roundToLong().coerceAtLeast(60))
        }
        else -> plain.copy(durationS = ((durationS * share / FIVE_MINUTES).roundToLong() * FIVE_MINUTES).coerceIn(minOf(FIVE_MINUTES, durationS), durationS))
    }
}

/** Fewer repeats where there are some, and shorter steps elsewhere. The efforts stay. */
private fun Workout.shortened(share: Double): Workout {
    fun TimedPart.shorter(): TimedPart {
        val less = ((seconds * share / STEP).roundToInt() * STEP).coerceIn(minOf(STEP, seconds), seconds)
        return when (this) {
            is SteadyPart -> copy(seconds = less)
            is RampPart -> copy(seconds = less)
        }
    }
    return copy(
        // A new ID, because a ride keeps pointing to the steps it was ridden with.
        id = idOf(id, share),
        steps = steps.map { part ->
            when (part) {
                is RepeatPart -> if (part.count > 1) part.copy(count = (part.count * share).roundToInt().coerceAtLeast(1)) else part.copy(steps = part.steps.map { it.shorter() })
                is TimedPart -> part.shorter()
            }
        },
    )
}

private const val FIVE_MINUTES = 300L

/** In seconds. */
private const val STEP = 30
