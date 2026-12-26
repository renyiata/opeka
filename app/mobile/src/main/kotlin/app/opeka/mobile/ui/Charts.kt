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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.opeka.core.load.Difficulty
import app.opeka.core.load.durationText
import app.opeka.mobile.data.LoggedSport
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

private val LEFT = 46.dp
private val PLOT_HEIGHT = 170.dp

@Composable
fun ChartCard(title: String, about: String?, content: @Composable () -> Unit) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
        SectionTitle(title)
        about?.let { Text(it, color = Brick.dim, style = MaterialTheme.typography.bodyMedium) }
        content()
    }
}

/** Drag, or tap, to read one day. With [open], a tap opens the entries instead. */
@Composable
fun LineChartCard(chart: LineChart, first: LocalDate, today: LocalDate, open: (() -> Unit)? = null) = ChartCard(chart.title, chart.about) {
    LineChartBody(chart, first, today, open)
}

/** The chart alone, for a card that has its own title. */
@Composable
fun LineChartBody(chart: LineChart, first: LocalDate, today: LocalDate, open: (() -> Unit)? = null) {
    val values = chart.series.flatMap { it.points }.filter { it.second != null }
    if (values.isEmpty()) {
        Dim("Nothing in this period.")
        // An entry from before the period can still be corrected.
        if (open != null) OutlinedButton(open) { Text("Entries") }
        return
    }
    var picked by remember(chart.title, first) { mutableStateOf<LocalDate?>(null) }
    val days = remember(values) { values.map { it.first }.distinct().sorted() }
    val shown = picked?.takeIf { it in days }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        shown?.let { Text(it.asShortText(), style = MaterialTheme.typography.bodyMedium) }
        chart.series.filter { series -> series.points.any { it.second != null } }.forEach { series ->
            val value = if (shown == null) series.points.lastOrNull { it.second != null } else series.points.lastOrNull { it.first == shown }
            val number = value?.second?.let(chart.text) ?: "--"
            ColorKey(series.color, if (chart.series.size == 1) number else "${series.name} $number")
        }
    }
    shown?.let(chart.detail)?.let { Text(it) }

    val lowest = values.minOf { checkNotNull(it.second) }
    val highest = values.maxOf { checkNotNull(it.second) }
    val scale = checkNotNull(chart.range())
    val low = scale.start
    val range = scale.endInclusive - low
    val length = ChronoUnit.DAYS.between(first, today).toFloat()
    val measurer = rememberTextMeasurer()
    val labels = MaterialTheme.typography.labelMedium.copy(color = Brick.dim)
    val pick by rememberUpdatedState { x: Float, left: Float, width: Int ->
        val day = first.plusDays(((x - left) / (width - left) * length).roundToInt().toLong())
        picked = days.minBy { abs(ChronoUnit.DAYS.between(it, day)) }
    }
    val opened by rememberUpdatedState(open)
    Canvas(
        Modifier.fillMaxWidth().height(PLOT_HEIGHT)
            .semantics {
                contentDescription = "${chart.title}, from ${chart.text(lowest)} to ${chart.text(highest)}"
                if (open != null) onClick("Open the entries") { open(); true }
            }
            .pointerInput(first) { detectTapGestures { at -> opened?.invoke() ?: pick(at.x, LEFT.toPx(), size.width) } }
            .pointerInput(first) {
                // Only sideways, so the page still scrolls.
                detectHorizontalDragGestures { touch, _ ->
                    touch.consume()
                    pick(touch.position.x, LEFT.toPx(), size.width)
                }
            },
    ) {
        val left = LEFT.toPx()
        val right = size.width - 6.dp.toPx()
        val top = 8.dp.toPx()
        val bottom = size.height - 24.dp.toPx()
        fun x(day: LocalDate) = left + (right - left) * ChronoUnit.DAYS.between(first, day) / length
        fun y(value: Double): Float {
            val share = ((value - low) / range).toFloat()
            return if (chart.inverted) top + (bottom - top) * share else bottom - (bottom - top) * share
        }
        for (share in listOf(0.0, 0.5, 1.0)) {
            val value = low + range * share
            gridLine(measurer, labels, chart.text(value), y(value), left)
        }
        dayLabels(measurer, labels, listOf(first, today), ::x, left)
        shown?.let { drawLine(Brick.dim, Offset(x(it), top), Offset(x(it), bottom), 1.dp.toPx()) }
        chart.series.forEach { series ->
            val path = Path()
            var before: Offset? = null
            series.points.forEach { (day, value) ->
                val at = value?.let { Offset(x(day), y(it)) }
                val last = before
                if (at != null && !series.dots) {
                    when {
                        last == null -> path.moveTo(at.x, at.y)
                        series.steps -> {
                            path.lineTo(at.x, last.y)
                            path.lineTo(at.x, at.y)
                        }
                        else -> path.lineTo(at.x, at.y)
                    }
                }
                before = at
            }
            drawPath(path, series.color, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
            val known = series.points.mapNotNull { (day, value) -> value?.let { Offset(x(day), y(it)) } }
            val points = if (series.dots || !series.steps && !series.daily) known else known.takeLast(1)
            points.forEach { dot(it, series.color) }
        }
    }
}

private fun DrawScope.dot(at: Offset, color: Color) {
    drawCircle(Brick.panel, 5.dp.toPx(), at)
    drawCircle(color, 3.5.dp.toPx(), at)
}

private fun DrawScope.gridLine(measurer: TextMeasurer, style: TextStyle, label: String, y: Float, left: Float) {
    drawLine(Brick.line, Offset(left, y), Offset(size.width, y), 1.dp.toPx())
    val text = measurer.measure(label, style)
    drawText(text, topLeft = Offset(left - text.size.width - 6.dp.toPx(), y - text.size.height / 2f))
}

private fun DrawScope.dayLabels(measurer: TextMeasurer, style: TextStyle, days: List<LocalDate>, x: (LocalDate) -> Float, left: Float) =
    days.forEach { day ->
        val text = measurer.measure(day.asShortText(), style)
        val at = (x(day) - text.size.width / 2f).coerceIn(left, size.width - text.size.width)
        drawText(text, topLeft = Offset(at, size.height - text.size.height))
    }

@Composable
fun ColorKey(color: Color, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(10.dp).background(color, CircleShape))
    Text(text, style = MaterialTheme.typography.bodyMedium)
}

/** What the bars of [VolumeCard] show (LOAD-6). */
enum class Volume(val text: String) { TIME("Time"), DISTANCE("Distance"), STRESS("Stress") }

/** Time or stress of each sport, in bars. Tap one to read it. */
@Composable
fun VolumeCard(bars: List<VolumeBar>, unit: String, show: Volume, choose: (Volume) -> Unit) = ChartCard("Training per $unit", null) {
    Choice(Volume.entries.map { it.name to it.text }, show.name) { it?.let { choose(Volume.valueOf(it)) } }
    // Swimming alone is in the unit of the pool. Beside other sports, its bar needs the same scale as theirs.
    val onlySwims = bars.all { it.meters.keys.all { sport -> sport == SportKind.SWIM } }
    val distance = if (onlySwims) Shown.units.swim else Shown.units.road
    fun values(bar: VolumeBar) = when (show) {
        Volume.TIME -> bar.seconds.mapValues { it.value.toDouble() }
        Volume.DISTANCE -> bar.meters.mapValues { distance.fromStored(it.value) }
        Volume.STRESS -> bar.stress
    }
    val sports = ChartColors.SPORTS.filter { (sport) -> bars.any { sport in values(it) } }
    if (sports.isEmpty()) {
        Dim("Nothing in this period.")
        return@ChartCard
    }
    fun text(value: Double) = when (show) {
        Volume.TIME -> durationText(value.toLong())
        Volume.DISTANCE -> (if (onlySwims) "${value.roundToInt()}" else plain((value * 10).roundToInt() / 10.0)) + " ${distance.label}"
        Volume.STRESS -> "${value.roundToInt()}"
    }
    fun text(sport: SportKind, value: Double) =
        if (show == Volume.DISTANCE && sport == SportKind.SWIM) distanceWithUnit(distance.toStored(value), LoggedSport.SWIM) else text(value)
    if (show == Volume.DISTANCE && SportKind.BIKE in bars.flatMap { it.seconds.keys }) Dim("Indoor rides have no distance.")
    var picked by remember(unit, bars.size) { mutableStateOf<Int?>(null) }
    val shown = picked?.let(bars::getOrNull)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        shown?.let { Text((if (unit == "day") "" else "From ") + it.first.asShortText(), style = MaterialTheme.typography.bodyMedium) }
        sports.forEach { (sport, color) ->
            ColorKey(color, sport.text + shown?.let { bar -> " " + (values(bar)[sport]?.let { text(sport, it) } ?: "--") }.orEmpty())
        }
    }
    // Even numbers, so the middle line has one too.
    val step = when (show) {
        Volume.TIME -> 2 * 3600.0
        Volume.DISTANCE -> if (onlySwims) 1000.0 else 10.0
        Volume.STRESS -> 20.0
    }
    val top = ceil(bars.maxOf { values(it).values.sum() }.coerceAtLeast(1.0) / step) * step
    val measurer = rememberTextMeasurer()
    val labels = MaterialTheme.typography.labelMedium.copy(color = Brick.dim)
    Canvas(
        Modifier.fillMaxWidth().height(PLOT_HEIGHT)
            .semantics { contentDescription = "Training per $unit, up to ${text(bars.maxOf { values(it).values.sum() })}" }
            .pointerInput(bars.size) {
                detectTapGestures {
                    val left = LEFT.toPx()
                    picked = ((it.x - left) / (size.width - left) * bars.size).toInt().coerceIn(bars.indices)
                }
            },
    ) {
        val left = LEFT.toPx()
        val bottom = size.height - 24.dp.toPx()
        val above = 8.dp.toPx()
        val room = (size.width - left) / bars.size
        val width = minOf(24.dp.toPx(), room * 0.7f)
        val gap = 2.dp.toPx()
        fun height(value: Double) = ((bottom - above) * value / top).toFloat()
        for (share in listOf(0.0, 0.5, 1.0)) {
            val label = if (show == Volume.TIME) "${(top * share / 3600).roundToInt()} hr" else text(top * share)
            gridLine(measurer, labels, label, bottom - height(top * share), left)
        }
        fun x(index: Int) = left + room * index + room / 2
        bars.forEachIndexed { index, bar ->
            var y = bottom
            if (index == picked) drawRect(Brick.line, Offset(left + room * index, above), Size(room, bottom - above))
            sports.forEach { (sport, color) ->
                val tall = values(bar)[sport]?.let(::height) ?: return@forEach
                drawRect(color, Offset(x(index) - width / 2, y - tall), Size(width, (tall - gap).coerceAtLeast(1f)))
                y -= tall
            }
        }
        val ends = listOf(bars.first().first, bars.last().first)
        dayLabels(measurer, labels, ends.distinct(), { day -> x(bars.indexOfFirst { it.first == day }) }, left)
    }
}

/** LOAD-3 */
@Composable
fun DifficultyCard(shares: Map<Difficulty, Double>) = ChartCard("Time by difficulty", "Share of training time") {
    if (shares.isEmpty()) {
        Dim("Nothing in this period.")
        return@ChartCard
    }
    val gap = 2.dp
    Canvas(Modifier.fillMaxWidth().height(26.dp)) {
        var x = 0f
        shares.forEach { (level, share) ->
            val width = (size.width * share).toFloat()
            if (width > 0) drawRect(ChartColors.DIFFICULTY.getValue(level), Offset(x, 0f), Size((width - gap.toPx()).coerceAtLeast(1f), size.height))
            x += width
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        shares.forEach { (level, share) ->
            ColorKey(ChartColors.DIFFICULTY.getValue(level), "${level.text()} ${(share * 100).roundToInt()}%")
        }
    }
}
