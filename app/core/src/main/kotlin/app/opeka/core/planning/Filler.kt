package app.opeka.core.planning

import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val POOL_YARDS = 25

/** One step of a planned workout, with the values that were chosen. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PlannedStep(
    /** Only set in a brick. */
    var sport: String? = null,
    @EncodeDefault val type: String = "steady",
    val role: String? = null,
    var minutes: Double? = null,
    var pct: Double? = null,
    @SerialName("from_pct") var fromPct: Double? = null,
    @SerialName("to_pct") var toPct: Double? = null,
    val zone: String? = null,
    var rpe: Double? = null,
    var yards: Double? = null,
    /** Instead of yards, for a pool in meters (P58). */
    val meters: Double? = null,
    val seconds: Int? = null,
    val count: Int? = null,
    val drills: String? = null,
    val steps: List<PlannedStep>? = null,
) {
    /** What is repeated, or the step itself. */
    val inner get() = steps ?: listOf(this)

    fun deepCopy(): PlannedStep = copy(steps = steps?.map { it.deepCopy() })
}

private fun LibraryStep.toPlanned(): PlannedStep = PlannedStep(
    type = type, role = role, fromPct = fromPct, toPct = toPct, zone = zone, rpe = rpe, seconds = seconds, count = count, drills = drills,
    steps = if (type == LibraryStep.REPEAT) steps.map { it.toPlanned() } else null,
)

@Serializable
data class Planned(
    var day: Day,
    val week: Int,
    var part: String,
    val sport: String,
    /** Its ID in the library, or the name of a race, or the parts of strength. */
    val workout: String,
    val minutes: Int,
    var hard: Boolean = false,
    val test: Boolean = false,
    var place: String? = null,
    var halfSets: Boolean = false,
    var fewerSets: Int? = null,
    var slowerPercent: Double? = null,
    /** Why the workout differs from the usual plan. */
    var note: String? = null,
    val steps: List<PlannedStep> = emptyList(),
    /** The ID of this workout in a saved plan. */
    val id: String = "",
)

/** Chooses the values of a library workout within its ranges (LIB-3). The templates use it too (CUST-2). */
open class Filler(protected val library: Library, private val poolPaceS: Double, metricPool: Boolean = false) {
    private val metric = library.rules.rules.metric?.values?.takeIf { metricPool }
    open val rules: Rules get() = library.rules.rules
    protected var sustained = 0

    /** Only the planner knows the day of a workout. */
    protected open val anyDay: LocalDate get() = LocalDate.EPOCH

    class Filled(val steps: List<PlannedStep>, val minutes: Int)

    /**
     * Chooses a value in every range of a ride or run. None if it doesn't fit the time.
     *
     * `share` shortens the hard blocks, in half minutes, also below their range (ADJ-4). A level below 0 does too, by
     * that many steps. `moved` is added to the target of the hard blocks (FTP-4).
     */
    fun fill(name: String, minutes: Double, level: Double, shortest: Boolean = false, share: Double = 1.0, moved: Double = 0.0): Filled? {
        val item = library.items.getValue(name)
        val steps = item.steps.map { it.toPlanned() }
        val progress = rules.progression.values
        val easy = rules.easyRides.values
        var growing: Pair<PlannedStep, List<Double>>? = null
        var fixed = 0.0
        for ((raw, step) in item.steps.zip(steps)) {
            val count = step.count ?: 1
            for ((source, one) in raw.inner.zip(step.inner)) {
                if (one.seconds != null) {
                    fixed += count * one.seconds / 60.0
                    continue
                }
                val range = checkNotNull(source.minutes)
                val (low, high) = range
                var more = 0.0
                if (source.grows) {
                    growing = one to range
                } else {
                    val wanted = low + level * progress.blockMinutes
                    var length = if (high > low) min(high, wanted) else low
                    if (level < 0) length = if (source.role == "work") max(0.5, floor(wanted * 2) / 2) else low
                    if (share < 1 && source.role == "work") length = max(0.5, floor(length * share * 2) / 2)
                    one.minutes = length
                    more = max(0.0, wanted - high) / progress.blockMinutes
                    fixed += count * length
                }
                source.pct?.let { (least, most) ->
                    one.pct = if (source.role == "work") {
                        min(most, least + more * progress.thenPercentOfFtp + moved)
                    } else {
                        listOf(easy.easy, easy.raceEffort).firstOrNull { it in least..most } ?: least
                    }
                }
            }
        }
        val (one, range) = growing ?: return if (fixed > minutes && !shortest) null else Filled(steps, ceil(fixed).toInt())
        var rest = floor(minutes - fixed)
        if (rest < range[0]) {
            if (!shortest) return null
            rest = ceil(range[0])
        }
        val length = min(rest, range[1])
        one.minutes = length
        return Filled(steps, ceil(fixed + length).toInt())
    }

    /** A swim is planned by distance. The pool pace only turns it into time (P2). */
    fun swimItem(name: String, minutes: Double, week: Int, shortest: Boolean = false): Planned? {
        val item = library.items.getValue(name)
        val pace = poolPaceS / 6000 // minutes per yard
        val file = library.workouts.swim
        val drills = checkNotNull(file.drills)
        val hold = rules.workouts.values.sustainedEffortMaxRpe
        val allowed = file.sustainedEffortSteps.filter { (_, rpe) -> rpe <= hold }
        val steps = item.steps.map { it.toPlanned() }
        var time = 0.0
        var yards = 0.0
        var growing: Triple<PlannedStep, Int, List<Double>>? = null
        for ((raw, step) in item.steps.zip(steps)) {
            val count = if (step.steps != null) checkNotNull(step.count) else 1
            for ((source, one) in raw.inner.zip(step.inner)) {
                val range = source.yards
                when {
                    one.type == "drill" -> {
                        // 4 x (25 yd drill, 25 yd swim), as the library file says.
                        val sets = 4 * checkNotNull(one.count)
                        time += sets * (drills.minutesPer25Yards + POOL_YARDS * pace + drills.restSeconds / 60.0)
                        yards += sets * 2 * POOL_YARDS
                    }
                    one.type == "rest" -> time += count * checkNotNull(one.seconds) / 60.0
                    range == null -> error("$name has a step without yards")
                    range.isEmpty() -> {
                        val (length, rpe) = allowed[min(sustained, allowed.size - 1)]
                        one.yards = length
                        one.rpe = rpe
                        time += length * pace
                        yards += length
                    }
                    source.grows -> growing = Triple(one, count, range)
                    else -> {
                        one.yards = range[0]
                        time += count * range[0] * pace
                        yards += count * range[0]
                    }
                }
            }
        }
        growing?.let { (one, count, range) ->
            val most = rules.longestSessions.values.swimYards - yards // The longest swim (TIME-7), without the parts that are already there.
            var lengths = floor(min((minutes - time) / pace, most) / count / POOL_YARDS)
            if (lengths * POOL_YARDS < range[0]) {
                if (!shortest) return null
                lengths = floor(range[0] / POOL_YARDS)
            }
            val length = min(lengths * POOL_YARDS, range[1])
            one.yards = length
            time += count * length * pace
        }
        val (swum, seconds) = metric?.let { inMeters(steps, time, pace, it) } ?: (steps to time)
        return Planned(anyDay, week, "morning", "swim", name, ceil(seconds).toInt(), hard = (item.rpe ?: 0.0) >= 5, steps = swum, place = "pool")
    }

    /**
     * The same swim with each distance in whole there-and-back lengths, and how long it takes then (P58). [pace] is in
     * minutes per yard.
     */
    private fun inMeters(steps: List<PlannedStep>, before: Double, pace: Double, metric: Metric): Pair<List<PlannedStep>, Double> {
        var time = before
        fun changed(step: PlannedStep, count: Int): PlannedStep {
            if (step.type == "drill") time += 4 * checkNotNull(step.count) * (metric.drillM / METERS_PER_YARD - POOL_YARDS) * pace
            if (step.steps != null) return step.copy(steps = step.steps.map { changed(it, checkNotNull(step.count)) })
            val yards = step.yards ?: return step
            val meters = poolMeters(yards, metric.swimRoundM)
            time += count * (meters / METERS_PER_YARD - yards) * pace
            return step.copy(yards = null, meters = meters)
        }
        return steps.map { changed(it, 1) } to time
    }

    fun openWater(minutes: Double, week: Int): Planned {
        val item = library.items.getValue("swim-open-water")
        val steps = item.steps.map { it.toPlanned() }
        val left = minutes - item.steps.filter { !it.grows }.sumOf { checkNotNull(it.minutes)[0] }
        for ((source, step) in item.steps.zip(steps)) {
            val (low, high) = checkNotNull(source.minutes)
            step.minutes = if (source.grows) min(max(floor(left), low), high) else low
        }
        return Planned(anyDay, week, "morning", "swim", item.id, ceil(steps.sumOf { it.minutes ?: 0.0 }).toInt(), place = "open_water", steps = steps)
    }

    companion object {
        /** How long the ramp test takes if the FTP is still right (P4). */
        fun rampMinutes(rules: Rules): Double {
            val rule = rules.testBike.values
            val steps = ceil((10_000 / rule.ftpPercentOfBestMinute - rule.startPercent) / rule.stepPercent)
            return rule.warmupMinutes + steps * rule.stepSeconds / 60 + rule.cooldownMinutes
        }
    }
}
