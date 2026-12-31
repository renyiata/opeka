package app.opeka.core.planning

import java.time.LocalDate

/** One swim, ride or run, compared with its expected effort (RPE-4). */
internal class Rated(
    val day: LocalDate,
    val sport: String,
    /** `easy` or a hard zone. Null if a custom workout doesn't say. */
    val zone: String?,
    val expected: Double?,
    val rated: Int?,
    /** The workout was cut short or lowered as too hard. */
    val cut: Boolean,
    val brick: Boolean,
    val row: WorkoutEntry,
) {
    val difference: Double? get() = if (expected == null || rated == null) null else rated - expected
}

/** Compares the logs with how each workout should feel (RPE-1 to RPE-4), like the server's logged.py. */
internal class Judge(private val rules: Rules, private val items: Map<String, LibraryWorkout>, private val planned: Map<String, Planned>) {
    constructor(library: Library, planned: Map<String, Planned>) : this(library.rules.rules, library.items, planned)

    fun judge(row: WorkoutEntry): Rated? {
        if (row.sport == "strength" || row.localDate == null) return null
        val (copy, content) = row.copy to row.content
        val isTest = content.has("test")
        val mine = planned[row.planId.orEmpty()]
        val name = if (mine != null && "template_json" !in copy) mine.workout else content.text("id")
        var zone = items[name]?.takeIf { !isTest }?.adjustedZone()
        val isBrick = content.has("brick")
        if (isBrick) zone = "easy"
        var expected = if ("rpe" in content) content.number("rpe") else copy.number("target_rpe")
        if (!row.workoutJson.isNullOrEmpty() && !isTest && !isBrick && !row.isWithoutFtp) {
            ridden(row)?.let { (rpe, ridden) ->
                expected = rpe
                zone = ridden
            }
        }
        if (zone == null && expected.let { it != null && it < rules.rpeBase.values.midpoint.tempo - 0.5 }) zone = "easy"
        val isSwim = row.sport == "swim" && !isTest
        return Rated(
            day = row.day, sport = row.plain, zone = if (isSwim) "easy" else zone, expected = expected.takeIf { !isTest }, rated = row.rpe,
            cut = row.status == "partial" && row.endReason == "too_hard" || row.wasLowered, brick = mine?.sport == "brick" || isBrick, row = row,
        )
    }

    /**
     * The expected RPE of the part that was ridden (RPE-1 to RPE-3, RPE-8). If that part has no main set, of the whole
     * ride.
     */
    private fun ridden(row: WorkoutEntry): Pair<Double, String>? {
        val steps = ridden(row.steps)?.map { step ->
            val percent = step.pct ?: (((step.fromPct ?: 0.0) + (step.toPct ?: 0.0)) / 2)
            Triple((step.seconds ?: return null) / 60.0, step.role ?: return null, percent)
        } ?: return null
        var left = (row.workoutMs ?: 0) / 60_000.0
        val done = mutableListOf<Triple<Double, String, Double>>()
        for (step in steps) {
            if (left > 0) done += step.copy(first = minOf(step.first, left))
            left -= step.first
        }
        return effort(done) ?: effort(steps)
    }

    private fun effort(steps: List<Triple<Double, String, Double>>): Pair<Double, String>? {
        val main = steps.filter { it.second == "work" || it.second == "steady" }.map { it.first to rules.zonesBike.values.of(it.third) }
        val rpe = expectedRpe(rules, main, steps.sumOf { it.first }) ?: return null
        val names = rules.zonesBike.values.ends.map { it.first } + "anaerobic"
        val total = main.groupBy({ it.second }, { it.first }).mapValues { it.value.sum() }
        val most = total.keys.maxWith(compareBy({ total.getValue(it) }, { names.indexOf(it) }))
        return rpe to if (most == "recovery" || most == "endurance") "easy" else most
    }
}

/** For example `runs`, `runs and rides`. */
internal fun List<String>.andText() = if (size == 1) single() else "${dropLast(1).joinToString()} and ${last()}"

/** For example 9:05 or 3:20:00. */
internal fun clockText(value: Double): String {
    val whole = value.whole()
    val (hours, rest) = whole / 3600 to whole % 3600
    fun two(number: Long) = number.toString().padStart(2, '0')
    return if (hours > 0) "$hours:${two(rest / 60)}:${two(rest % 60)}" else "${rest / 60}:${two(rest % 60)}"
}

/** This week and those before it, back to [first]. */
internal fun LocalDate.weeksBack(first: LocalDate) = generateSequence(this) { it.minusWeeks(1) }.takeWhile { it >= first }
