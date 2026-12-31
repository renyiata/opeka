package app.opeka.core.route

import app.opeka.core.ride.WorkoutPosition
import app.opeka.core.workout.Role
import app.opeka.core.workout.WorkoutStep
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Turns a workout into a road. The same input always gives the same road (VIEW-13), and a change during the ride keeps
 * every bend where it was.
 *
 * `world/preview/generator.ts` does the same for the browser preview. Change both together, and raise [VERSION] when
 * the road of an unchanged workout changes.
 */
class RouteGenerator(private val config: ViewConfig = ViewConfig.DEFAULT, private val speedMps: Double = config.speedMps) {
    /**
     * Where the vehicle is. The workout clock leaves out pauses and skipped parts, so a skip continues on the road
     * where it happened, and the position never depends on measured speed or power (VIEW-5).
     */
    fun metersAt(position: WorkoutPosition): Double = meters(position.workoutMs)

    /** The road as it is now. Make a new one after a skip, an extension or a change of the intensity (VIEW-9). */
    fun route(steps: List<WorkoutStep>, position: WorkoutPosition, intensityPercent: Int, seed: Int): Route {
        require(steps.isNotEmpty()) { "The workout has no steps" }
        val stretches = stretches(steps, position)
        val endM = meters(stretches.last().toMs)
        val known = stretches.first().step == 0
        return Route(
            version = VERSION,
            seed = seed,
            speedMps = speedMps,
            fromM = meters(stretches.first().fromMs),
            endM = endM,
            startM = if (known) round(meters(startMs(steps, stretches))) else null,
            finishM = finishMs(steps, stretches, position)?.let { round(meters(it)) },
            slopes = slopes(stretches, intensityPercent),
            headings = headings(seed, endM + 2 * config.viewM),
            scenery = scenery(seed, endM),
            intervals = stretches.filter { steps[it.step].role == Role.WORK && it.isStart }.map { round(meters(it.fromMs)) },
        )
    }

    /** A piece of road on which the target follows one line. Times are on the workout clock. */
    private class Stretch(val step: Int, val fromMs: Long, val toMs: Long, val fromPct: Double, val toPct: Double, val isStart: Boolean = true) {
        val ms get() = toMs - fromMs
    }

    private fun stretches(steps: List<WorkoutStep>, position: WorkoutPosition): List<Stretch> {
        val found = mutableListOf<Stretch>()
        val current = position.stepIndex
        // Rides from old versions don't know how long their first steps took.
        var ms = 0L
        if (position.doneStepsMs.size == current) {
            position.doneStepsMs.forEachIndexed { index, done ->
                found += Stretch(index, ms, ms + done, steps[index].fromPct, steps[index].percentAt(done))
                ms += done
            }
        } else {
            ms = position.workoutMs - position.stepElapsedMs
        }
        for (index in current until steps.size) {
            val step = steps[index]
            val fullMs = if (index == current) position.stepDurationMs else step.seconds * 1000L
            val lineFromMs = if (index == current) position.lineFromMs else 0
            // An extension starts a new line in the middle of the step.
            if (lineFromMs > 0) found += Stretch(index, ms, ms + lineFromMs, step.fromPct, position.lineFromPct)
            found += Stretch(index, ms + lineFromMs, ms + fullMs, if (lineFromMs > 0) position.lineFromPct else step.fromPct, step.toPct, lineFromMs == 0L)
            ms += fullMs
        }
        if (found.isEmpty()) found += Stretch(steps.size, ms, ms, 0.0, 0.0)
        return found
    }

    /**
     * When the warm-up ends (VIEW-7). It uses the ridden times, so skipping the rest of the warm-up moves it to the new
     * step.
     */
    private fun startMs(steps: List<WorkoutStep>, stretches: List<Stretch>): Long {
        val warmup = steps.takeWhile { it.role == Role.WARMUP }.size
        return stretches.lastOrNull { it.step < warmup }?.toMs ?: 0
    }

    /** When the last main part ends (VIEW-7). Null while a test has no fixed end. */
    private fun finishMs(steps: List<WorkoutStep>, stretches: List<Stretch>, position: WorkoutPosition): Long? {
        val lastTest = steps.indexOfLast { it.role == Role.TEST }
        // The ramp ends when the rider stops, so its end is known only afterwards.
        if (lastTest >= position.stepIndex) return null
        val last = listOf(lastTest, steps.indexOfLast { it.role == Role.WORK }, steps.indexOfLast { it.role == Role.STEADY })
            .firstOrNull { it >= 0 } ?: steps.lastIndex
        return stretches.lastOrNull { it.step == last }?.toMs
    }

    /** The slope of each stretch (VIEW-6). */
    private fun slopes(stretches: List<Stretch>, intensityPercent: Int): List<RoutePoint> {
        val road = stretches.filter { it.ms > 0 }
        if (road.isEmpty()) return listOf(RoutePoint(round(meters(stretches.last().toMs)), 0.0))
        fun pct(stretch: Stretch, ms: Double) =
            (stretch.fromPct + (stretch.toPct - stretch.fromPct) * (ms - stretch.fromMs) / stretch.ms) * intensityPercent / 100.0
        // The join after each stretch reaches this far into both of its neighbors.
        val joins = road.zipWithNext { a, b -> min(config.joinSeconds * 500, min(a.ms, b.ms) / 2.0) }
        val points = mutableListOf<RoutePoint>()
        fun add(ms: Double, value: Double) {
            val point = RoutePoint(round(ms / 1000 * speedMps), round(value))
            if (points.lastOrNull()?.m != point.m) points += point
        }
        road.forEachIndexed { index, stretch ->
            val from = stretch.fromMs + (joins.getOrNull(index - 1) ?: 0.0)
            val to = stretch.toMs - (joins.getOrNull(index) ?: 0.0)
            add(from, config.slope.of(pct(stretch, from)))
            // Where a ramp passes a limit, the slope stops changing there.
            val (a, b) = pct(stretch, from) to pct(stretch, to)
            listOf(config.slope.min, config.slope.max)
                .map { config.slope.levelAtPct + it / config.slope.perPct }
                .filter { a != b && it > min(a, b) && it < maxOf(a, b) }
                .map { from + (to - from) * (it - a) / (b - a) }
                .sorted()
                .forEach { add(it, config.slope.of(pct(stretch, it))) }
            add(to, config.slope.of(pct(stretch, to)))
        }
        return points
    }

    /** Bends only add variety. The road never turns far from its first direction, so it can't cross itself. */
    private fun headings(seed: Int, untilM: Double): List<RoutePoint> {
        val random = Mulberry(seed)
        val points = mutableListOf(RoutePoint(0.0, 0.0), RoutePoint(config.bends.minM / 2, 0.0))
        while (points.last().m < untilM) {
            val length = config.bends.minM + random.next() * (config.bends.maxM - config.bends.minM)
            val isStraight = random.next() < config.bends.straightPart
            val heading = (random.next() * 2 - 1) * config.bends.maxDeg
            points += RoutePoint(round(points.last().m + length), if (isStraight) points.last().value else round(heading))
        }
        return points
    }

    /** The kinds of scenery along the road (VIEW-11). */
    private fun scenery(seed: Int, untilM: Double): List<RoutePoint> {
        val random = Mulberry(seed xor SCENERY)
        val kinds = config.scenery.kinds
        val points = mutableListOf(RoutePoint(0.0, (random.next() * kinds).toInt().toDouble()))
        while (true) {
            val minutes = config.scenery.minMinutes + random.next() * (config.scenery.maxMinutes - config.scenery.minMinutes)
            val m = round(points.last().m + minutes * 60 * speedMps)
            // Never the same one twice in a row.
            val kind = (points.last().value.toInt() + 1 + (random.next() * (kinds - 1)).toInt()) % kinds
            if (m >= untilM) return points
            points += RoutePoint(m, kind.toDouble())
        }
    }

    private fun meters(ms: Long) = ms / 1000.0 * speedMps

    companion object {
        const val VERSION = 1
        private const val SCENERY = 0x5CE4E

        /** To the millimeter, so the JSON stays short. */
        private fun round(value: Double) = (value * 1000).roundToLong() / 1000.0
    }
}

/**
 * The Mulberry32 random number generator. Kotlin's own one may change between versions, and TypeScript has another one.
 */
internal class Mulberry(private var state: Int) {
    /** A number from 0 to below 1. */
    fun next(): Double {
        state += 0x6D2B79F5
        var t = (state xor (state ushr 15)) * (state or 1)
        t = (t + (t xor (t ushr 7)) * (t or 61)) xor t
        return (t xor (t ushr 14)).toUInt().toDouble() / 4294967296.0
    }
}
