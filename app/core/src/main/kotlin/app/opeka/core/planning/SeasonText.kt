package app.opeka.core.planning

import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.max
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The plan as the app shows it (UI-2 to UI-7), in the same format as the server's season.py sends it. It is written out
 * from the saved plan and the library that made it. Nothing here chooses a training value.
 */
@Serializable
data class SeasonOut(
    val reach: ReachOut? = null,
    val workouts: List<WorkoutOut> = emptyList(),
    val started: String? = null,
    val breaks: List<BreakOut> = emptyList(),
    val injury: InjuryOut? = null,
    val weeks: List<WeekOut> = emptyList(),
    val settled: List<SettledOut> = emptyList(),
    val drills: Map<String, JsonObject> = emptyMap(),
    val drillRules: Map<String, List<String>> = emptyMap(),
    val templates: List<WorkoutOut> = emptyList(),
)

/** What a workout of the first weeks changed, for the note on Home (CAL-26). */
@Serializable
data class SettledOut(
    /** The ID of the logged workout. A user stat with this ID undoes the change. */
    val id: String,
    val sport: String,
    /** The day of the next workout in this sport. */
    val until: String,
    val text: String,
)

/** One workout. The run of a brick is a workout of its own, so that each part is logged and rated separately. */
@Serializable
data class WorkoutOut(
    /** The same in every version of the plan: the day, the sport and which one of that day (SYS-5). */
    val id: String,
    val localDate: String,
    val week: Int,
    val part: String,
    val sport: String,
    val name: String,
    val purpose: String? = null,
    val how: String? = null,
    val minutes: Int,
    val rpe: Double? = null,
    val test: Boolean = false,
    val testValues: Map<String, Double> = emptyMap(),
    val hard: Boolean = false,
    val longRun: Boolean = false,
    val place: String? = null,
    val lines: List<String> = emptyList(),
    /** Seconds and RPE, for the graph. */
    val blocks: List<List<Double>> = emptyList(),
    val ride: JsonObject? = null,
    val easyPace: Boolean = false,
    val paces: List<PaceOut> = emptyList(),
    val heartRates: List<HeartRateOut> = emptyList(),
    val drills: List<String> = emptyList(),
    val strength: List<String> = emptyList(),
    val halfSets: Boolean = false,
    val fewerSets: Int? = null,
    val slowerPercent: Double? = null,
    val note: String? = null,
    val brick: BrickOut? = null,
)

@Serializable
data class BrickOut(val id: String, val name: String, val purpose: String, val how: String, val minutes: Int)

@Serializable
data class PaceOut(val effort: String, val fast: Double, val slow: Double? = null)

@Serializable
data class HeartRateOut(val effort: String, val low: Double, val high: Double)

@Serializable
data class WeekOut(
    val monday: String,
    val hard: Int? = null,
    val rest: List<String> = emptyList(),
    val noTest: String? = null,
    /**
     * In % of the usual time, for a workout that repeats (CAL-31): 0 in the week of the A race and the recovery after it.
     * Null in a usual week.
     */
    val share: Double? = null,
)

@Serializable
data class StageOut(val first: String, val last: String, val percent: Double, val easy: Boolean)

@Serializable
data class BreakOut(
    val id: String,
    val sport: String,
    val days: Int,
    val back: String,
    val stages: List<StageOut>,
    val slowerPercent: Double = 0.0,
    val lighterPercent: Double? = null,
    val expectedS: Long? = null,
    val slowerS: Long? = null,
)

@Serializable
data class InjuryOut(val otherSportFrom: Int, val otherSportLocations: List<String>, val healedAtMost: Int, val healedDays: Int, val adviceAfterDays: Int)

@Serializable
data class ReachOut(
    val distance: String,
    val weeks: Int,
    val leastWeeks: Int,
    val rideMin: Int,
    val runMin: Int,
    val fullRideMin: Int,
    val fullRunMin: Int,
)

/** For example 5 min, or 90 s: half minutes come from the weekly adjustment (P33). */
internal fun timeText(seconds: Double): String {
    val whole = seconds.whole()
    if (whole % 60 != 0L) return if (whole < 120) "$whole s" else "${whole / 60} min, ${whole % 60} s"
    val hours = whole / 60 / 60
    val minutes = whole / 60 % 60
    if (hours == 0L) return "$minutes min"
    return if (minutes > 0) "$hours hr, $minutes min" else "$hours hr"
}

/** Each step as often as it is done. */
internal fun List<PlannedStep>.expanded(): List<PlannedStep> = flatMap { step -> step.steps?.let { inner -> List(checkNotNull(step.count)) { inner }.flatten() } ?: listOf(step) }

/**
 * The expected RPE, from the minutes and zone of each main-set block and the length of the whole session (RPE-1 to
 * RPE-3).
 */
internal fun expectedRpe(rules: Rules, main: List<Pair<Double, String>>, minutes: Double): Double? {
    val rule = rules.rpeBase.values
    val total = main.sumOf { it.first }
    if (total == 0.0) return null
    val change = if (minutes < 45) rule.under45 else if (minutes < 120) rule.from45To119 else rule.from120
    val zones = rule.under45Zones?.takeIf { minutes < 45 } ?: rule.durationZones
    val (first, last) = rule.positionWeight
    var before = 0.0
    var weighted = 0.0
    var weights = 0.0
    for ((length, zone) in main) {
        val weight = length * (first + (last - first) * (before + length / 2) / total)
        val midpoint = rule.midpoint[zone] + (if (zone in zones) change else 0.0)
        weighted += weight * max(midpoint, rule.lowest)
        weights += weight
        before += length
    }
    return (weighted / weights).rounded(3)
}

private val STRENGTH_NAMES = mapOf("lower" to "Lower body", "upper_a" to "Upper body A", "upper_b" to "Upper body B")
private val EFFORT = mapOf("vo2max" to "very hard", "recovery" to "very easy", "endurance" to "easy", "tempo" to "firm", "threshold" to "hard")
private val ROLES = mapOf("warmup" to " warm-up", "cooldown" to " cool-down")

/** The highest target of the ramp test in % of FTP (TEST-1). TargetGuard has the same limit. */
private const val RAMP_TOP = 200.0

/** The threshold heart rate is the average of the last 20 minutes (P5). */
private const val LAST_MINUTES = 20.0

/** Roughly the expected RPE, only for the graph (UI-4). The library has no RPE for these steps. */
private val DRAWN = mapOf("drill" to 2.0, "drills" to 3.0, "stride" to 5.0, "float" to 1.0)

/** The same for the parts of a run or swim test (UI-4). A test still has no expected RPE to compare with. */
private const val DRAWN_WARMUP = 3.0
private const val DRAWN_TEST = 9.0
private const val DRAWN_EASY = 2.0
private const val DRAWN_COOLDOWN = 3.0

/** Writes what to do. [poolPaceS] is per yard. */
internal class Writer(private val library: Library, private val poolPaceS: Double, private val turns: MutableMap<String, Int>, private val metricPool: Boolean = false) {
    private val rules = library.rules.rules
    private val metric = rules.metric?.values?.takeIf { metricPool }
    private val drills = (library.drills.swim.drills + library.drills.run.drills).associateBy { it.id }

    fun write(row: Planned, slot: String): List<WorkoutOut> {
        val common = WorkoutOut(
            id = slotId(slot), localDate = row.day.toString(), week = row.week, part = row.part, sport = row.sport, name = "", minutes = row.minutes,
            hard = row.hard, longRun = row.workout == "run-long", fewerSets = row.fewerSets, slowerPercent = row.slowerPercent, note = row.note,
        )
        if (row.sport == "strength") {
            val parts = row.workout.split("+")
            return listOf(common.copy(name = parts.joinToString(" + ") { STRENGTH_NAMES.getValue(it) }, strength = parts, halfSets = row.halfSets))
        }
        val item = library.items.getValue(row.workout)
        if (item.parts.isNotEmpty()) return brick(row, item, slot, common)
        fun shown(text: String) = if (metric != null && row.sport == "swim") text.inMeters(metric.swimRoundM, row.test) else text
        val named = common.copy(
            name = shown(item.name), purpose = shown(item.purpose), how = shown(item.how), sport = sport(row, row.sport), test = row.test,
        )
        if (row.test) return listOf(test(row, named))
        val made = content(row.sport, row.steps, row, row.minutes.toDouble(), named)
        val rpe = if (row.sport == "swim") item.rpe ?: row.steps.expanded().first { it.role == "work" }.rpe else made.rpe
        return listOf(made.copy(rpe = rpe))
    }

    private fun sport(row: Planned, sport: String) = if (sport == "bike") (if (row.place == "outdoor") "outdoor_bike" else "indoor_bike") else sport

    private fun brick(row: Planned, item: LibraryWorkout, slot: String, common: WorkoutOut): List<WorkoutOut> {
        val info = BrickOut(slotId(slot), item.name, item.purpose, item.how, row.minutes)
        val run = row.steps.filter { it.sport == "run" }.sumOf { checkNotNull(it.minutes) }
        return listOf(Triple("bike", "Brick ride", row.minutes - run), Triple("run", "Brick run", run)).map { (sport, name, minutes) ->
            val mine = row.steps.filter { it.sport == sport }.map { if (it.role == null) it.copy(role = "steady") else it }
            val base = common.copy(id = slotId("$slot:$sport"), sport = sport(row, sport), name = name, brick = info)
            // The expected RPE depends on the whole session, and the parts of a brick are one session (RPE-1).
            content(sport, mine, row, row.minutes.toDouble(), base).copy(minutes = minutes.whole().toInt())
        }
    }

    // --- What to do ---

    private fun content(sport: String, steps: List<PlannedStep>, row: Planned, session: Double, base: WorkoutOut): WorkoutOut {
        if (sport == "bike") return ride(steps, row, session, base)
        val chosen = mutableListOf<String>()
        val lines = steps.map { line(it, row.week, chosen) }
        val flat = steps.expanded()
        val made = base.copy(lines = lines, drills = chosen, place = row.place, blocks = flat.map(::block))
        if (sport != "run") return made
        val main = flat.filter { it.type == "steady" && it.isMain }.map { checkNotNull(it.minutes) to checkNotNull(it.zone) }
        return made.copy(
            rpe = expectedRpe(rules, main, session),
            easyPace = flat.any { it.zone == "endurance" },
            // VO2 max is uphill, where a pace means nothing.
            paces = flat.mapNotNull { it.zone }.distinct().filter { it != "vo2max" }.map(::pace),
        )
    }

    /** P1 has the slow end of each zone. The next zone begins there. */
    private fun pace(zone: String): PaceOut {
        val zones = rules.zonesRun.values
        val ends = listOf(
            "recovery" to zones.recovery, "endurance" to zones.endurance, "tempo" to zones.tempo, "threshold" to zones.threshold,
            "vo2max" to zones.vo2max, "anaerobic" to zones.anaerobic,
        )
        val at = ends.indexOfFirst { it.first == zone }
        return PaceOut(EFFORT.getValue(zone), checkNotNull(ends[at + 1].second), ends[at].second)
    }

    private fun heartRates(zones: List<String>): List<HeartRateOut> {
        val rule = rules.zonesBikeHr.values
        val ranges = mapOf("endurance" to rule.endurance, "tempo" to rule.tempo, "threshold" to rule.threshold)
        return zones.distinct().mapNotNull { zone -> ranges[zone]?.let { (low, high) -> HeartRateOut(EFFORT.getValue(zone), low, high) } }
    }

    private val PlannedStep.isMain get() = role == "work" || role == "steady"

    private fun ride(steps: List<PlannedStep>, row: Planned, session: Double, base: WorkoutOut): WorkoutOut {
        fun zone(step: PlannedStep) =
            rules.zonesBike.values.of(if (step.type == "steady") checkNotNull(step.pct) else (checkNotNull(step.fromPct) + checkNotNull(step.toPct)) / 2)

        fun text(step: PlannedStep): String {
            val middle = rules.rpeBase.values.midpoint[zone(step)]
            return "${timeText(checkNotNull(step.minutes) * 60)}${ROLES[step.role].orEmpty()} at RPE ${(middle - 0.5).short()}-${(middle + 0.5).short()}"
        }

        val flat = steps.expanded()
        val outdoors = row.place == "outdoor"
        return base.copy(
            rpe = expectedRpe(rules, flat.filter { it.isMain }.map { checkNotNull(it.minutes) to zone(it) }, session),
            // Outdoors there are no watts to follow.
            lines = if (outdoors) steps.map { repeated(it, ::text) } else emptyList(),
            heartRates = if (outdoors) heartRates(flat.map(::zone)) else emptyList(),
            // Uses the ID of the row, because another version of the plan can have other steps for the same day.
            ride = rideJson(row.id, base.name, steps.map(::timed)),
        )
    }

    private fun rideJson(id: String, name: String, steps: List<JsonObject>) = buildJsonObject {
        put("schema", 1)
        put("id", id)
        put("version", 1)
        put("name", name)
        put("sport", "bike")
        put("steps", JsonArray(steps))
    }

    private fun timed(step: PlannedStep): JsonObject = step.steps?.let { inner ->
        buildJsonObject {
            put("type", "repeat")
            put("count", step.count)
            put("steps", JsonArray(inner.map(::timed)))
        }
    } ?: JsonObject(WIRE.encodeToJsonElement(step.copy(minutes = null, sport = null)).jsonObject + ("seconds" to JsonPrimitive((checkNotNull(step.minutes) * 60).whole())))

    private fun line(step: PlannedStep, week: Int, chosen: MutableList<String>): String = when (step.type) {
        "drills" -> {
            val mine = nextDrills("run", week, null).also(chosen::addAll)
            "${timeText(checkNotNull(step.minutes) * 60)} of drills: ${mine.joinToString(", ") { drills.getValue(it).name }}."
        }
        "drill" -> {
            val mine = nextDrills("swim", week, step.count).also(chosen::addAll)
            "Drills: ${mine.joinToString(", then ") { "${drills.getValue(it).name} (${amount(drills.getValue(it))})" }}."
        }
        else -> repeated(step, ::text)
    }

    private fun amount(drill: Drill) = metric?.let { drill.amount.inMeters(it.swimRoundM) } ?: drill.amount

    private fun repeated(step: PlannedStep, text: (PlannedStep) -> String): String {
        val steps = step.steps ?: return "${text(step)}."
        val between = steps.drop(1).filter { it.type == "rest" || it.role == "recover" || it.role == "steady" }
        val work = steps.take(1) + steps.drop(1).filter { it !in between }
        val done = work.joinToString(", then ", transform = text)
        return "${step.count} × ${if (work.size > 1) "($done)" else done}" +
            if (between.isEmpty()) "." else ", with ${between.joinToString(" and ", transform = text)} after each."
    }

    private fun text(step: PlannedStep): String {
        when (step.type) {
            "rest" -> return "${timeText(checkNotNull(step.seconds).toDouble())} rest"
            "stride" -> return "${timeText(checkNotNull(step.seconds).toDouble())} stride"
            "float" -> return "${timeText(checkNotNull(step.minutes) * 60)} of floating and calm breathing"
        }
        val length = step.yards?.let { "${it.shown()} yd" } ?: step.meters?.let { "${it.shown()} m" } ?: timeText(checkNotNull(step.minutes) * 60)
        val effort = step.zone?.takeIf { step.role !in ROLES }?.let { " ${EFFORT.getValue(it)}" }.orEmpty()
        val rpe = checkNotNull(step.rpe)
        // The normal range of the zone, as on an outdoor ride.
        val usual = step.zone != null && rpe == rules.rpeBase.values.midpoint[step.zone]
        val shown = if (usual) "${(rpe - 0.5).short()}-${(rpe + 0.5).short()}" else rpe.short()
        return "$length${ROLES[step.role].orEmpty()}$effort at RPE $shown"
    }

    /** The drills take turns, from the stage the plan has reached. A run has all of them. */
    private fun nextDrills(sport: String, week: Int, count: Int?): List<String> {
        val file = if (sport == "run") library.drills.run else library.drills.swim
        val stage = file.stages.lastOrNull { it.fromWeek <= week } ?: return emptyList()
        val choice = stage.drills + file.extra.filter { it.fromWeek <= week }.flatMap { it.drills }
        if (count == null) return choice
        val start = turns.getOrDefault(sport, 0)
        turns[sport] = start + count
        return List(count) { choice[(start + it) % choice.size] }
    }

    private fun block(step: PlannedStep): List<Double> {
        if (step.type == "rest") return listOf(checkNotNull(step.seconds).toDouble(), 0.0)
        if (step.type == "drill") {
            val rule = checkNotNull(library.workouts.swim.drills)
            val yards = metric?.let { it.drillM / METERS_PER_YARD } ?: 25.0
            val each = rule.minutesPer25Yards * 60 + yards * poolPaceS + rule.restSeconds
            return listOf((4 * checkNotNull(step.count) * each).rounded(), DRAWN.getValue("drill"))
        }
        val seconds = step.yards?.let { it * poolPaceS } ?: step.meters?.let { it / METERS_PER_YARD * poolPaceS } ?: step.seconds?.toDouble() ?: (checkNotNull(step.minutes) * 60)
        return listOf(seconds.rounded(), step.rpe?.takeIf { it != 0.0 } ?: DRAWN.getValue(step.type))
    }

    // --- Tests ---

    /** The content of a test, as written in the rules (TEST-1 to TEST-3). */
    private fun test(row: Planned, base: WorkoutOut): WorkoutOut = when (row.sport) {
        "bike" -> {
            val ramp = rules.testBike.values
            base.copy(
                place = row.place,
                lines = listOf(
                    "${ramp.warmupMinutes.short()} min warm-up at ${ramp.warmupPercent.short()}% of FTP.",
                    "Then start at ${ramp.startPercent.short()}% of FTP and add ${ramp.stepPercent.short()}% after each " +
                        "${timeText(ramp.stepSeconds.toDouble())}, until you can no longer hold the target.",
                    "${ramp.cooldownMinutes.short()} min cool-down at ${ramp.cooldownPercent.short()}% of FTP.",
                ),
                ride = rampTest(row, ramp),
                testValues = mapOf("ftp_percent" to ramp.ftpPercentOfBestMinute),
            )
        }
        "run" -> {
            val run = rules.testRun.values
            base.copy(
                place = row.place,
                lines = listOf(
                    "${run.warmupMinutes.short()} min warm-up, easy. Press Lap at the end.",
                    "${run.testMinutes.short()} min as fast as you can hold evenly. Press Lap after the first " +
                        "${(run.testMinutes - LAST_MINUTES).short()} min, and again at the end.",
                    "${run.cooldownMinutes.short()} min cool-down, easy.",
                ),
                testValues = mapOf("minutes" to run.testMinutes, "hr_minutes" to LAST_MINUTES),
                blocks = listOf(
                    listOf((run.warmupMinutes * 60).rounded(), DRAWN_WARMUP),
                    listOf((run.testMinutes * 60).rounded(), DRAWN_TEST),
                    listOf((run.cooldownMinutes * 60).rounded(), DRAWN_COOLDOWN),
                ),
            )
        }
        else -> {
            val swim = rules.testSwim.values
            val (first, second) = swim.orderYards
            val warmup = swim.warmupYards?.takeIf { it > 0 }
            val (unit, name) = if (metric == null) "yd" to "yards" else "m" to "meters"
            val pace = if (metric == null) poolPaceS else poolPaceS / METERS_PER_YARD
            base.copy(
                place = row.place,
                lines = listOfNotNull(
                    warmup?.let { "$it $unit warm-up at RPE ${DRAWN_EASY.short()}." },
                    "$first $unit as fast as you can hold evenly. Press Lap at the start and at the end.",
                    "${swim.easyMinutesBetween.short()} min easy.",
                    "$second $unit as fast as you can hold evenly. Press Lap at the start and at the end.",
                ),
                testValues = mapOf(
                    "first_$name" to first.toDouble(), "second_$name" to second.toDouble(), "pool_pace_over" to rules.poolPace.values.secondsOverThreshold,
                ),
                blocks = listOfNotNull(
                    warmup?.let { listOf((it * pace).rounded(), DRAWN_EASY) },
                    listOf((first * pace).rounded(), DRAWN_TEST),
                    listOf((swim.easyMinutesBetween * 60).rounded(), DRAWN_EASY),
                    listOf((second * pace).rounded(), DRAWN_TEST),
                ),
            )
        }
    }

    /** The steps of the ramp test, up to the highest target the app allows. Riders stop long before that. */
    private fun rampTest(row: Planned, ramp: RampTest): JsonObject {
        fun step(role: String, seconds: Double, percent: Double) = buildJsonObject {
            put("type", "steady")
            put("role", role)
            put("seconds", seconds.whole())
            put("pct", percent)
        }

        val count = ((RAMP_TOP - ramp.startPercent) / ramp.stepPercent).toInt() + 1
        val steps = listOf(step("warmup", ramp.warmupMinutes * 60, ramp.warmupPercent)) +
            List(count) { step("test", ramp.stepSeconds.toDouble(), ramp.startPercent + it * ramp.stepPercent) } +
            step("cooldown", ramp.cooldownMinutes * 60, ramp.cooldownPercent)
        return rideJson(row.id, library.items.getValue(row.workout).name, steps)
    }
}

/** What a drill needs besides its ID. */
internal fun Drill.shown(): JsonObject =
    JsonObject((WIRE.encodeToJsonElement(this) as JsonObject).filterKeys { it != "id" && it != "sources" }.filterValues { it != JsonNull })

/** Changes the texts of a swim drill to meters. Those of a run drill have no yards. */
internal fun JsonObject.inMeters(metric: Metric?): JsonObject {
    fun changed(value: JsonElement): JsonElement = when (value) {
        is JsonPrimitive -> if (value.isString) JsonPrimitive(value.content.inMeters(checkNotNull(metric).swimRoundM)) else value
        is JsonArray -> JsonArray(value.map(::changed))
        is JsonObject -> JsonObject(value.mapValues { changed(it.value) })
    }
    return if (metric == null) this else JsonObject(mapValues { changed(it.value) })
}

/** For the warnings when a workout is moved. The planner keeps to the same limits. */
internal fun weekLimits(library: Rules, version: PlanVersion): List<WeekOut> =
    limitsOf(library, version.inputs, version.started, version.firstDay, version.end) + version.later.flatMap { limitsOf(library, it.inputs, it.started, it.started, it.end) }

/** The limits for the weeks of one season. */
private fun limitsOf(library: Rules, inputs: PlanInputs, started: LocalDate, firstDay: LocalDate, end: LocalDate): List<WeekOut> {
    val shape = Shape.of(library, inputs.goal, end, null)
    val rules = shape.rules
    fun weekOf(day: LocalDate) = daysBetween(shape.week1, day).floorDiv(7) + 1
    fun dayOf(week: Int, day: Int = 0) = shape.week1.plusDays((week - 1) * 7L + day).toString()

    val level = rules.levels.values[inputs.goal.level]
    val easyUntil = if (level == null) 9 else max(9, weekOf(started) + level.easyWeeksAtStart)
    val calendar = rules.calendar.values
    val hard = rules.hardSessions.values.maxPerWeek
    // Recovery weeks that were approved in a weekly review.
    val easier = Shape.easierWeeks(rules, inputs.goal, weekOf(started), inputs.after?.distance, recovers = inputs.after?.skipped != true)
    val recovery = easier.scheduled + easier.afterRace.keys + inputs.adjustments.filter { it.change == "recovery" }.map { weekOf(it.monday) }
    // The races of this season (CAL-16).
    val races = inputs.races.map { weekOf(it.day) to it.priority }.filter { (week, _) -> week in 1..shape.lastWeek }
    val raceWeeks = races.map { it.first }.toSet()
    val shorter = Shape.isWeekendShorter(inputs.available)

    fun most(week: Int): Int? = when {
        races.any { (race, priority) -> race == week && priority != "a" } -> rules.bAndCRaceWeeks.values.hardSessions
        week in rules.taper.values.percent -> hard.taper
        week in easier.afterRace -> 0
        week in recovery -> hard.recovery
        Shape.isBetween(rules, inputs.goal, week) -> 2 // One hard ride and one hard run (P56).
        week < easyUntil -> null
        week < 13 -> hard.weeks9To12
        week < 17 -> hard.weeks13To16
        else -> hard.buildAndPeak
    }

    /** How much of the usual time this week has (CAL-31). Null in a usual week. */
    fun share(week: Int): Double? = when {
        week in easier.afterRace || inputs.goal.kind == "race" && week == shape.lastWeek -> 0.0
        week in rules.taper.values.percent -> rules.taper.values.percent.getValue(week)
        week in recovery || races.any { (race, priority) -> race == week && priority != "a" } -> {
            val name = calendar.phases.all.first { (_, weeks) -> week <= weeks[1] }.first
            100 - rules.recoveryWeek.values[if (name == "base" || name == "peak" || name == "taper") name else "build"]
        }
        else -> null
    }

    val isBefore = inputs.after != null || Shape.isBetween(rules, inputs.goal, weekOf(started))
    return ((if (isBefore) weekOf(firstDay) else max(1, weekOf(firstDay)))..shape.lastWeek).map { week ->
        val layout = Shape.layoutOf(rules, shorter && week !in raceWeeks && week - 1 !in raceWeeks)
        val isBeforeRace = races.any { (race, priority) -> race - week in 0..calendar.noTestWeeksBefore[priority] }
        WeekOut(dayOf(week), most(week), Shape.restDays(layout).map { dayOf(week, it) }, if (isBeforeRace) "race" else if (week in recovery) "recovery" else null, share(week))
    }
}

/** The templates for an extra workout (CUST-2). [filler] knows only the library and the pool pace. */
internal class Templates(private val library: Library, private val poolPaceS: Double, private val week: Int, private val metricPool: Boolean) {
    private val filler = Filler(library, poolPaceS, metricPool)

    /**
     * One template, or two for a ride that also exists outdoors. [last]: the newest planned one. [now]: the current
     * length of the sessions.
     */
    fun of(item: LibraryWorkout, last: Planned?, now: Double): List<WorkoutOut> {
        val isTest = item.test != null
        val (steps, minutes) = when {
            isTest -> emptyList<PlannedStep>() to if (item.sport == "bike") ceil(Filler.rampMinutes(library.rules.rules)).toInt() else 0
            last != null -> last.steps to last.minutes
            else -> filled(item, now)
        }
        val places = when (item.sport) {
            "bike" -> item.places.map { place -> place.takeIf { it != "indoor" } }
            "swim" -> item.places
            else -> listOf(null)
        }
        val hard = if (item.sport == "swim") (item.rpe ?: 0.0) >= 5 else item.zone in HARD
        return places.map { place ->
            val row = Planned(LocalDate.EPOCH, week, "", item.sport, item.id, minutes, hard, isTest, place, steps = steps, id = item.id)
            // Counts the drill turns separately, so the drills of the plan stay as they are.
            val written = Writer(library, poolPaceS / 100, mutableMapOf(), metricPool).write(row, "").single()
            val length = if (written.minutes == 0) ceil(written.blocks.sumOf { it[0] } / 60).toInt() else written.minutes
            written.copy(id = item.id, localDate = "", minutes = length)
        }
    }

    /** Blocks as in the first one of the plan (P21), and the whole as close to the usual length as its range allows. */
    private fun filled(item: LibraryWorkout, minutes: Double): Pair<List<PlannedStep>, Int> {
        if (item.sport == "swim") {
            val made = if ("open_water" in item.places) {
                filler.openWater(minutes, 0)
            } else {
                filler.swimItem(item.id, minutes, 0) ?: checkNotNull(filler.swimItem(item.id, minutes, 0, shortest = true))
            }
            return made.steps to made.minutes
        }
        val made = filler.fill(item.id, minutes, 0.0) ?: checkNotNull(filler.fill(item.id, minutes, 0.0, shortest = true))
        return made.steps to made.minutes
    }

    companion object {
        /** The days that show how long swims, rides and runs are now (UI-9). */
        const val FITNESS_DAYS = 14L

        /** These templates are as long as the longest recent workout, all others as the average. */
        val LONG = setOf("bike-long", "bike-long-tempo", "bike-race-effort", "run-long", "swim-long")

        /** The hard zones, as in the planner (P11). */
        private val HARD = setOf("tempo", "threshold", "vo2max")
    }
}

/** The steps of a ride as it was planned then. Null if they can't be read. */
internal fun ridden(json: JsonObject): List<PlannedStep>? = try {
    (json["steps"] as? JsonArray)?.let { steps -> WIRE.decodeFromJsonElement<List<PlannedStep>>(steps as JsonElement) }?.expanded()
} catch (_: IllegalArgumentException) {
    null
}
