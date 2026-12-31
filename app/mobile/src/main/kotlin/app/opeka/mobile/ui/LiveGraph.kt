package app.opeka.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.opeka.core.ride.RideState
import app.opeka.core.workout.Role
import app.opeka.mobile.data.SampleRow

/** One second of a ride in progress. */
data class TracePoint(val workoutMs: Long, val powerW: Int?, val cadenceRpm: Double?) {
    companion object {
        /** Null for a pause. The workout clock stands still then, so there is no place for it in the graph. */
        fun of(sample: SampleRow): TracePoint? =
            TracePoint(sample.workoutMs, sample.powerW, sample.cadenceRpm).takeIf { sample.state != "paused" }
    }
}

/** The top of the graph for cadence, far above a normal one, so its line stays below the power line. */
const val TOP_RPM = 200.0

/** At least 2 seconds, so a sample that comes a little late leaves no gap. */
private const val SHORTEST_BUCKET_MS = 2_000L
private const val BUCKETS = 300

/**
 * Averages over short, equal times from [fromMs] to [toMs], so a long ride draws quickly and the lines stay readable.
 * A time without a reading ends a line.
 */
internal fun averages(trace: List<TracePoint>, fromMs: Long, toMs: Long, value: (TracePoint) -> Double?): List<List<Pair<Long, Double>>> {
    val length = maxOf(SHORTEST_BUCKET_MS, (toMs - fromMs) / BUCKETS)
    val lines = mutableListOf<MutableList<Pair<Long, Double>>>()
    var before: Long? = null
    trace.filter { it.workoutMs in fromMs..toMs }.groupBy { (it.workoutMs - fromMs) / length }.toSortedMap().forEach { (bucket, points) ->
        val readings = points.mapNotNull(value)
        if (readings.isEmpty()) return@forEach
        if (before != bucket - 1) lines += mutableListOf<Pair<Long, Double>>()
        lines.last() += minOf(fromMs + bucket * length + length / 2, toMs) to readings.average()
        before = bucket
    }
    return lines
}

/**
 * The planned steps with the ridden power and cadence over them. A tap switches between the workout and this step
 * (RIDE-3).
 */
@Composable
fun LiveGraph(ride: RideState, trace: List<TracePoint>, modifier: Modifier = Modifier) {
    var zoomed by rememberSaveable { mutableStateOf(false) }
    val lengths = ride.stepsMs
    val ftp = ride.ftpWatts
    if (lengths.isEmpty() || lengths.sum() == 0L) return
    val starts = lengths.runningFold(0L) { sum, length -> sum + length }
    val onlyStep = ride.stepIndex.takeIf { zoomed && it < lengths.size }
    val from = if (onlyStep == null) 0L else starts[onlyStep]
    val to = if (onlyStep == null) starts.last() else starts[onlyStep + 1]
    // The same height in both views. The room above the hardest step shows power over the target.
    val top = maxOf(100.0, ride.steps.maxOf { maxOf(it.fromPct, it.toPct) }) * 1.2

    Canvas(
        modifier.fillMaxWidth().clipToBounds()
            .clickable(onClickLabel = if (zoomed) "Show the whole workout" else "Show this step") { zoomed = !zoomed }
            .semantics {
                contentDescription = "${if (onlyStep == null) "Whole workout" else "This step"} with power and cadence"
            },
    ) {
        val gap = 2.dp.toPx()
        fun x(ms: Long) = (ms - from).toFloat() / (to - from) * size.width
        fun y(share: Double) = size.height * (1 - share.coerceIn(0.0, 1.0)).toFloat()
        ride.steps.forEachIndexed { index, step ->
            if (starts[index + 1] <= from || starts[index] >= to) return@forEachIndexed
            val left = x(starts[index])
            val right = maxOf(left + 1, x(starts[index + 1]) - gap)
            val block = Path().apply {
                moveTo(left, size.height)
                lineTo(left, y(step.fromPct / top))
                lineTo(right, y(step.toPct / top))
                lineTo(right, size.height)
                close()
            }
            // Dimmed, so both lines stand out from every block.
            drawPath(block, if (step.role == Role.WORK || step.role == Role.TEST) Brick.brick else Brick.easy, alpha = 0.5f)
        }
        fun line(lines: List<List<Pair<Long, Double>>>, share: (Double) -> Double, color: Color, width: Float) = lines.forEach { points ->
            val path = Path()
            points.forEachIndexed { index, (ms, value) ->
                if (index == 0) path.moveTo(x(ms), y(share(value))) else path.lineTo(x(ms), y(share(value)))
            }
            // So a single reading still shows.
            if (points.size == 1) path.lineTo(x(points[0].first) + 1, y(share(points[0].second)))
            drawPath(path, color, style = Stroke(width, join = StrokeJoin.Round))
        }
        line(averages(trace, from, to) { it.cadenceRpm }, { it / TOP_RPM }, Brick.cadence, 1.5.dp.toPx())
        if (ftp != null) {
            line(averages(trace, from, to) { it.powerW?.toDouble() }, { it * 100 / ftp / top }, Brick.power, 2.5.dp.toPx())
        }
        val width = 2.dp.toPx()
        val now = x(ride.workoutMs.coerceIn(from, to))
        drawRect(Brick.text, Offset((now - width / 2).coerceIn(0f, size.width - width), 0f), Size(width, size.height))
    }
}
