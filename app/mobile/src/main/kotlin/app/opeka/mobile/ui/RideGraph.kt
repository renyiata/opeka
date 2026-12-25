package app.opeka.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.opeka.mobile.data.SampleRow
import kotlin.math.abs
import kotlin.math.roundToInt

/** A longer wait than this between samples is a gap, for example while the app was stopped. */
private const val GAP_MS = 2_500L

private val WATT_STEPS = listOf(10, 25, 50, 100, 200, 500, 1_000)
private val MINUTE_STEPS = listOf(1, 2, 5, 10, 15, 30, 60)

/** Unbroken runs of readings. A missing reading or sample ends a run, so the graph never bridges a gap. */
internal fun runsOf(samples: List<SampleRow>, value: (SampleRow) -> Int?): List<List<Pair<Long, Int>>> {
    val runs = mutableListOf<MutableList<Pair<Long, Int>>>()
    var lastTMs: Long? = null
    for (sample in samples) {
        val reading = value(sample)
        if (reading == null) {
            lastTMs = null
            continue
        }
        if (lastTMs == null || sample.tMs - lastTMs > GAP_MS) runs += mutableListOf<Pair<Long, Int>>()
        runs.last() += sample.tMs to reading
        lastTMs = sample.tMs
    }
    return runs
}

/** Power and target over the whole ride, pauses included. Tap or drag to read one moment. */
@Composable
fun RideGraph(samples: List<SampleRow>, modifier: Modifier = Modifier) {
    if (samples.size < 2) {
        Text("Too short for a graph.", modifier, color = Brick.dim)
        return
    }
    val power = remember(samples) { runsOf(samples) { it.powerW } }
    val target = remember(samples) { runsOf(samples) { it.targetW } }
    val cadence = remember(samples) { runsOf(samples) { it.cadenceRpm?.roundToInt() } }
    val endMs = samples.last().tMs.coerceAtLeast(1)
    val highest = samples.maxOf { maxOf(it.powerW ?: 0, it.targetW ?: 0) }.coerceAtLeast(1)
    val wattStep = WATT_STEPS.firstOrNull { highest <= it * 4 } ?: ((highest + 3) / 4)
    val top = (highest + wattStep - 1) / wattStep * wattStep
    val minutes = (endMs / 60_000).toInt()
    val minuteStep = MINUTE_STEPS.firstOrNull { minutes <= it * 6 } ?: (minutes / 6 + 1)

    var picked by remember(samples) { mutableStateOf<SampleRow?>(null) }
    val measurer = rememberTextMeasurer()
    val labels = MaterialTheme.typography.labelMedium.copy(color = Brick.dim)

    Column(modifier, Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val shown = picked
            Key(Brick.power, "Power" + shown?.let { " ${it.powerW ?: "--"} W" }.orEmpty())
            Key(Brick.brick, "Target" + shown?.let { " ${it.targetW ?: "--"} W" }.orEmpty())
            Key(Brick.cadence, "Cadence" + shown?.let { " ${it.cadenceRpm?.roundToInt() ?: "--"} rpm" }.orEmpty())
            if (shown != null) Text("at ${shown.tMs.asClock()}", style = MaterialTheme.typography.bodyMedium)
        }
        val leftSpace = 36.dp
        Canvas(
            Modifier.fillMaxWidth().height(220.dp)
                .semantics { contentDescription = "Power, target and cadence over ${endMs.asClock()}, up to $highest W" }
                .pointerInput(samples) {
                    detectTapGestures { picked = nearest(samples, it.x, leftSpace.toPx(), size.width, endMs) }
                }
                .pointerInput(samples) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        picked = nearest(samples, change.position.x, leftSpace.toPx(), size.width, endMs)
                    }
                },
        ) {
            val left = leftSpace.toPx()
            val bottom = size.height - 20.dp.toPx()
            val above = 8.dp.toPx()
            fun x(tMs: Long) = left + (size.width - left) * tMs / endMs
            fun y(watts: Int) = bottom - (bottom - above) * watts / top

            // Cadence has its own scale, on the right.
            fun rpm(value: Int) = bottom - (bottom - above) * (value / TOP_RPM).coerceAtMost(1.0).toFloat()

            for (watts in 0..top step wattStep) {
                drawLine(Brick.line, Offset(left, y(watts)), Offset(size.width, y(watts)), 1.dp.toPx())
                val text = measurer.measure("$watts", labels)
                drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), y(watts) - text.size.height / 2f))
            }
            for (value in listOf(60, 90)) {
                val text = measurer.measure("$value rpm", labels.copy(color = Brick.cadence))
                drawText(text, topLeft = Offset(size.width - text.size.width, rpm(value) - text.size.height / 2f))
            }
            for (minute in 0..minutes step minuteStep) {
                val text = measurer.measure(if (minute == 0) "0 min" else "$minute", labels)
                val at = (x(minute * 60_000L) - text.size.width / 2f)
                    .coerceIn(left, size.width - text.size.width)
                drawText(text, topLeft = Offset(at, size.height - text.size.height))
            }
            fun draw(runs: List<List<Pair<Long, Int>>>, color: Color, y: (Int) -> Float = ::y) = runs.forEach { run ->
                val path = Path()
                run.forEachIndexed { index, (tMs, watts) ->
                    if (index == 0) path.moveTo(x(tMs), y(watts)) else path.lineTo(x(tMs), y(watts))
                }
                // So a single reading still shows.
                if (run.size == 1) path.lineTo(x(run[0].first) + 1, y(run[0].second))
                drawPath(path, color, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
            }
            draw(cadence, Brick.cadence, ::rpm)
            draw(power, Brick.power)
            draw(target, Brick.brick)
            picked?.let { drawLine(Brick.text, Offset(x(it.tMs), above), Offset(x(it.tMs), bottom), 1.dp.toPx()) }
        }
    }
}

private fun nearest(samples: List<SampleRow>, x: Float, left: Float, width: Int, endMs: Long): SampleRow {
    val tMs = ((x - left) / (width - left) * endMs).toLong()
    return samples.minBy { abs(it.tMs - tMs) }
}

@Composable
private fun Key(color: Color, text: String) =
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 14.dp, height = 3.dp).background(color))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
