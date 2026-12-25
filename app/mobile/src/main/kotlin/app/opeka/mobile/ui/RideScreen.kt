package app.opeka.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.opeka.core.ride.RideEngine
import app.opeka.core.ride.RideState
import app.opeka.core.ride.RideStatus
import app.opeka.core.workout.ByFeel
import kotlin.math.roundToInt

/**
 * The ride, laid out as in docs/screens/ride.html (RIDE-3). The shape of the window decides the layout, not
 * the device, so every orientation works (RIDE-11). The controls stay in the same place in every state.
 */
@Composable
fun RideScreen(
    ride: RideState,
    onRide: (RideEngine.() -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    trace: List<TracePoint> = emptyList(),
    /** Null where there is no 3D view, as on a phone. */
    world: RideWorld? = null,
) {
    KeepScreenOn()
    var ending by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxSize().background(Brick.background)) {
        val isIn3D = world?.isOn == true
        if (isIn3D) world.view(ride, Modifier.fillMaxSize())
        val look = if (isIn3D) Look.over3D(maxWidth, maxHeight) else Look.of(maxWidth, maxHeight)
        val density = LocalDensity.current
        // Sizes already fit the window. A larger system font would push the controls off it.
        CompositionLocalProvider(
            LocalDensity provides Density(density.density, fontScale = 1f),
            LocalTextStyle provides TextStyle(lineHeight = LINE.em),
        ) {
            val (notice, choices) = messageFor(ride, ending, { ending = it }, onRide)
            if (isIn3D) {
                RideOverlay(ride, trace, look, world, notice, choices, { ending = true }, onRide)
                return@CompositionLocalProvider
            }
            Column(
                Modifier.fillMaxSize().padding(horizontal = look.dp(20), vertical = look.dp(12)),
                verticalArrangement = Arrangement.spacedBy(look.dp(10)),
            ) {
                TopLine(ride, look, world)
                Warnings(ride.warnings() + listOfNotNull(world?.notice), look)
                if (notice != null) MessageBar(notice, choices, look)
                Numbers(ride, look, Modifier.weight(1f).fillMaxWidth())
                val graph = if (look.short) 48.dp else look.dp(if (look.wide) 100 else 96)
                Progress(ride, trace, graph.takeIf { choices.isEmpty() || (look.wide && !look.short) }, look)
                Controls(ride, { ending = true }, onRide, look)
            }
        }
    }
}

@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** Line height, as a multiple of the text size. */
private const val LINE = 1.25f

/** Large figures are a single line and take no more than their font's own height. */
private const val FIGURE_LINE = 1.18f

/** Sizes for one window. The sketches are 1000 x 625 (wide) and 360 x 800 (tall). */
internal class Look(val wide: Boolean, val short: Boolean, val scale: Float) {
    /** A phone on its side is wide but has little height, so text there must not shrink with the numbers. */
    val small = (16 * scale).coerceIn(14f, 26f).sp
    val medium = (20 * scale).coerceIn(16f, 32f).sp

    fun dp(size: Int): Dp = (size * scale).dp

    /**
     * The power figure gives way when a message leaves less room, so the target and the next step stay visible.
     * With a font scale of 1, 1 sp is 1 dp.
     */
    fun powerSize(room: Dp): Float {
        val label = small.value * LINE
        val target = number(30, 22).value * LINE
        val below = if (wide) {
            0f
        } else {
            val figures = label + number(62, 46).value * FIGURE_LINE
            val steps = dp(8).value + 1 + (medium.value + small.value) * LINE
            figures + steps + 2 * dp(12).value
        }
        val left = (room.value - label - target - below) / FIGURE_LINE
        return left.coerceIn(40f, number(150, 100).value)
    }

    fun number(wideSize: Int, tallSize: Int) = ((if (wide) wideSize else tallSize) * scale).sp

    companion object {
        /** Over the 3D view the panels are placed as on a wide window, also when the tablet stands upright. */
        fun over3D(width: Dp, height: Dp) =
            Look(wide = true, short = false, minOf(width / 1000.dp, height / 625.dp).coerceIn(0.5f, 2f))

        fun of(width: Dp, height: Dp): Look {
            val wide = width > height
            val scale = if (wide) minOf(width / 1000.dp, height / 625.dp) else minOf(width / 360.dp, height / 800.dp)
            return Look(wide, short = height < 480.dp, scale.coerceIn(0.5f, 2f))
        }
    }
}

@Composable
internal fun Warnings(warnings: List<String>, look: Look) = warnings.forEach {
    Text("⚠ $it", color = Brick.warn, fontSize = look.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun TopLine(ride: RideState, look: Look, world: RideWorld?) {
    val (text, color) = when {
        ride.withoutTrainer -> "Without trainer" to Brick.dim
        else -> when (ride.status) {
            RideStatus.CONNECTING -> "Connecting" to Brick.warn
            RideStatus.CONTROL_REFUSED -> "No control" to Brick.warn
            RideStatus.SIGNAL_LOST -> "Signal lost" to Brick.warn
            RideStatus.RECONNECTING -> "Reconnecting" to Brick.warn
            RideStatus.FINISHING, RideStatus.FINISHED -> "Ride over" to Brick.dim
            else -> "Trainer connected" to Brick.ok
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(
            ride.workoutName,
            Modifier.weight(1f),
            color = Brick.text,
            fontSize = look.small,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(text, color = Brick.dim, fontSize = look.small, maxLines = 1)
        if (world != null) {
            OutlinedButton({ world.turn(!world.isOn) }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
                Text(if (world.isOn) "Standard view" else "3D view", color = Brick.text, fontSize = look.small, maxLines = 1)
            }
        }
    }
}

/** RIDE-12: by feel, a tap changes watts. */
private fun RideState.stepText() = if (byFeel) "${ByFeel.STEP_WATTS} W" else "5%"

internal class Choice(val text: String, val onClick: () -> Unit)

/** The most urgent message, with the choices that go with it. */
private fun messageFor(
    ride: RideState,
    ending: Boolean,
    setEnding: (Boolean) -> Unit,
    onRide: (RideEngine.() -> Unit) -> Unit,
): Pair<Notice?, List<Choice>> {
    val over = ride.status == RideStatus.FINISHING || ride.status == RideStatus.FINISHED
    val lower = Choice("Lower ${ride.stepText()}") { onRide { lowerIntensity() } }
    val keep = Choice("Keep") { onRide { keepIntensity() } }
    return when {
        ending && !over -> Notice("End the ride?", "Everything so far is saved.") to listOf(
            Choice("End and save") { onRide { end() } },
            Choice("Keep riding") { setEnding(false) },
        )
        ride.offerTrainerChoices -> ride.notice() to listOf(
            Choice("Keep trying") { onRide { keepTrying() } },
            Choice("Continue without trainer") { onRide { continueWithoutTrainer() } },
            Choice("Finish and save") { onRide { end() } },
        )
        ride.status == RideStatus.CONTROL_REFUSED ->
            ride.notice() to listOf(Choice("Try again") { onRide { connect() } })
        ride.offerLowerIntensity && !over -> {
            val ask = if (ride.byFeel) "Lower the target by ${ride.stepText()}?" else "Lower the intensity by 5%?"
            val title = ride.notice()?.title
            if (title == null) {
                Notice(ask) to listOf(lower, keep)
            } else {
                Notice(title, ask) to listOf(lower, keep)
            }
        }
        else -> ride.notice() to emptyList()
    }
}

@Composable
internal fun MessageBar(notice: Notice, choices: List<Choice>, look: Look) =
    Column(
        Modifier.fillMaxWidth()
            .background(Brick.warn, RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontSize = look.medium, fontWeight = FontWeight.SemiBold)) { append(notice.title) }
                notice.detail?.let {
                    append(if (look.wide) "   " else "\n")
                    append(it)
                }
            },
            color = Brick.onWarn,
            fontSize = look.small,
        )
        if (choices.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                choices.forEachIndexed { index, choice ->
                    ControlButton(
                        choice.text, choice.onClick, look, Modifier.weight(1f),
                        background = if (index == 0) Brick.onWarn else Brick.warn,
                        content = if (index == 0) Brick.text else Brick.onWarn,
                        border = Brick.onWarn,
                    )
                }
            }
        }
    }

@Composable
internal fun Cadence(ride: RideState, look: Look, size: Int? = null) {
    Label("Cadence", look, Brick.cadence)
    val rpm = ride.readings?.cadenceRpm?.roundToInt()
    Figure("${rpm ?: "--"}", "rpm", (size?.let { look.number(it, it) } ?: look.number(62, 46)).value, look.number(24, 16).value)
}

@Composable
private fun Numbers(ride: RideState, look: Look, modifier: Modifier) = BoxWithConstraints(modifier) {
    val powerSize = look.powerSize(maxHeight)
    val power: @Composable (Modifier) -> Unit = { place ->
        Column(place) {
            Label("Power", look, Brick.power)
            Figure("${ride.readings?.powerWatts ?: "--"}", "W", powerSize, look.number(34, 24).value)
            Target(ride, look)
        }
    }
    val left: @Composable (Modifier) -> Unit = { place ->
        Column(place) {
            Label("Left in step", look)
            Figure(ride.stepLeftMs.asClock(), null, look.number(62, 46).value, 0f)
        }
    }
    val cadence: @Composable (Modifier) -> Unit = { place ->
        Column(place) { Cadence(ride, look) }
    }
    val pair: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(look.dp(12))) {
            left(Modifier.weight(1f))
            cadence(Modifier.weight(1f))
        }
    }
    if (look.wide) {
        Row(Modifier.fillMaxSize(), Arrangement.spacedBy(look.dp(26)), Alignment.CenterVertically) {
            power(Modifier.weight(1.35f))
            Column(Modifier.weight(1f), Arrangement.spacedBy(look.dp(10))) {
                if (look.short) {
                    pair()
                } else {
                    left(Modifier)
                    cadence(Modifier)
                }
                Steps(ride, look)
            }
        }
    } else {
        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(look.dp(12), Alignment.CenterVertically)) {
            power(Modifier)
            pair()
            Steps(ride, look)
        }
    }
}

@Composable
internal fun Label(text: String, look: Look, color: Color = Brick.dim) = Text(text, color = color, fontSize = look.small, maxLines = 1)

@Composable
internal fun Figure(value: String, unit: String?, size: Float, unitSize: Float) = Text(
    buildAnnotatedString {
        append(value)
        if (unit != null) {
            withStyle(SpanStyle(color = Brick.dim, fontSize = unitSize.sp, fontWeight = FontWeight.Medium)) {
                append(" $unit")
            }
        }
    },
    color = Brick.text,
    maxLines = 1,
    softWrap = false,
    // Digits of equal width, so numbers do not jump around as they change.
    style = TextStyle(
        fontSize = size.sp,
        lineHeight = TextUnit.Unspecified,
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum",
    ),
)

@Composable
internal fun Target(ride: RideState, look: Look, size: Int? = null) {
    val planned = ride.plannedWatts?.roundToInt()
    val percent = ride.plannedPercent?.roundToInt()
    val (watts, note) = when {
        ride.status == RideStatus.RELEASED -> ride.sentWatts to "released"
        ride.status == RideStatus.RECOVERING -> planned to "now ${ride.sentWatts ?: "--"} W"
        else -> planned to percent?.let { "$it%" }
    }
    Text(
        buildAnnotatedString {
            append("Target ")
            withStyle(SpanStyle(color = Brick.brick, fontWeight = FontWeight.Bold)) { append("${watts ?: "--"} W") }
            if (note != null) append(" · $note")
        },
        color = Brick.text,
        fontSize = size?.let { look.number(it, it) } ?: look.number(30, 22),
        maxLines = 1,
    )
}

@Composable
internal fun Steps(ride: RideState, look: Look) = Column {
    HorizontalDivider(Modifier.padding(bottom = look.dp(8)), color = Brick.line)
    Text(ride.step?.label() ?: "Done", color = Brick.text, fontSize = look.medium, maxLines = 1)
    Text(ride.nextStepText(), color = Brick.dim, fontSize = look.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
/** Without a [graph] height there is no room for the graph. */
internal fun Progress(ride: RideState, trace: List<TracePoint>, graph: Dp?, look: Look) = Column {
    if (graph != null) LiveGraph(ride, trace, Modifier.height(graph))
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
        Label("${ride.workoutMs.asClock()} elapsed", look)
        Label(if (ride.hasFtp) "Intensity ${ride.intensityPercent}%" else if (ride.byFeel) "By feel" else "First test", look)
        Label("${ride.workoutLeftMs.asClock()} left", look)
    }
}

@Composable
internal fun Controls(ride: RideState, askToEnd: () -> Unit, onRide: (RideEngine.() -> Unit) -> Unit, look: Look) {
    val over = ride.status == RideStatus.FINISHING || ride.status == RideStatus.FINISHED
    val riding = ride.started && !over
    val main: @Composable (Modifier) -> Unit = { place ->
        ControlButton(
            when {
                !ride.started -> "Start"
                ride.inRamp -> "Stop test"
                ride.paused -> "Resume"
                else -> "Pause"
            },
            {
                onRide {
                    when {
                        !ride.started -> start()
                        ride.inRamp -> stopTest()
                        ride.paused -> resume()
                        else -> pause()
                    }
                }
            },
            look,
            place,
            enabled = when {
                ride.started -> !over && ride.status != RideStatus.CONTROL_REFUSED
                else -> ride.status == RideStatus.READY
            },
            background = Brick.brick,
            content = Brick.onBrick,
        )
    }
    val others: List<@Composable RowScope.() -> Unit> = listOf(
        { ControlButton("−${ride.stepText()}", { onRide { lowerIntensity() } }, look, Modifier.weight(1f), riding && !ride.isTest) },
        { ControlButton("+${ride.stepText()}", { onRide { raiseIntensity() } }, look, Modifier.weight(1f), riding && !ride.isTest) },
        { ControlButton("+1 min", { onRide { extend() } }, look, Modifier.weight(1f), riding && !ride.inRamp) },
        { ControlButton("Skip step", { onRide { skip() } }, look, Modifier.weight(1f), riding && !ride.inRamp) },
        {
            // Before the start there is nothing to save, so one tap is enough.
            val end = if (ride.started) askToEnd else ({ onRide { end() } })
            ControlButton(if (ride.started) "End ride" else "Cancel", end, look, Modifier.weight(1f), !over)
        },
    )
    val gap = Arrangement.spacedBy(look.dp(10))
    if (look.wide) {
        Row(Modifier.fillMaxWidth(), gap) {
            main(Modifier.weight(1.6f))
            others.forEach { it() }
        }
    } else {
        Column(verticalArrangement = gap) {
            main(Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), gap) { others.take(2).forEach { it() } }
            Row(Modifier.fillMaxWidth(), gap) { others.drop(2).forEach { it() } }
        }
    }
}

@Composable
internal fun ControlButton(
    text: String,
    onClick: () -> Unit,
    look: Look,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    background: Color = Brick.panel,
    content: Color = Brick.text,
    border: Color = Brick.line,
) = Button(
    onClick = onClick,
    // At least 48 dp: these are tapped while pedaling.
    modifier = modifier.height(look.dp(if (look.wide) 64 else 56).coerceAtLeast(48.dp)),
    enabled = enabled,
    shape = RoundedCornerShape(10.dp),
    colors = ButtonDefaults.buttonColors(
        containerColor = background,
        contentColor = content,
        disabledContainerColor = Brick.panel,
        disabledContentColor = Brick.easy,
    ),
    border = BorderStroke(1.dp, border),
    contentPadding = PaddingValues(horizontal = 6.dp),
) {
    Text(
        text,
        fontSize = look.small,
        lineHeight = 1.em,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        maxLines = 3,
    )
}
