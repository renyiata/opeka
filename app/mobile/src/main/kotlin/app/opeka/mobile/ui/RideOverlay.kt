package app.opeka.mobile.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.core.ride.RideEngine
import app.opeka.core.ride.RideState
import app.opeka.core.ride.RideStatus
import app.opeka.core.route.TimeOfDay
import app.opeka.core.route.Weather
import app.opeka.core.route.WorldLook
import app.opeka.core.route.WorldTheme

/** The 3D view of the ride on a tablet, and its switch (VIEW-1). [view] only draws. */
class RideWorld(
    val isOn: Boolean,
    val look: WorldLook,
    val turn: (on: Boolean) -> Unit,
    val choose: (WorldTheme, TimeOfDay, Weather) -> Unit,
    /** Why the standard screen is shown instead. */
    val notice: String? = null,
    val view: @Composable (RideState, Modifier) -> Unit,
)

/** How long the name of the workout and the trainer's state stay after the start. */
private const val TOP_LINE_MS = 5_000L

/** Below this width, nine controls beside each other would be cut off. In 3D the layout is always the wide one. */
private val ONE_ROW = 900.dp

/** See-through enough for the world behind it, and dark enough to read over snow and midday sun (VIEW-8). */
private const val PANEL_ALPHA = 0.78f

/**
 * The same numbers, warnings and choices as on the standard screen, on dark panels over the 3D view (VIEW-8). Laid out
 * as in docs/screens/virtual-ride.html.
 */
@Composable
internal fun RideOverlay(
    ride: RideState,
    trace: List<TracePoint>,
    look: Look,
    world: RideWorld,
    message: Message,
    onRide: (RideEngine.() -> Unit) -> Unit,
) = Column(Modifier.fillMaxSize().padding(look.dp(14)), Arrangement.spacedBy(look.dp(8))) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(look.dp(8)), Alignment.Top) {
        Box(Modifier.weight(1f)) {
            // The line comes back when something is wrong with the trainer.
            val isShown = !ride.started || ride.workoutMs < TOP_LINE_MS || ride.withoutTrainer || ride.status in TROUBLE
            // The full name, or Kotlin would choose the version for a column.
            androidx.compose.animation.AnimatedVisibility(isShown, enter = fadeIn(), exit = fadeOut(tween(durationMillis = 800))) {
                Panel(look, Modifier.fillMaxWidth()) { TopLine(ride, look, null, Modifier.fillMaxWidth().heightIn(min = 32.dp)) }
            }
        }
        ViewSwitch(world, look, Brick.background.copy(alpha = PANEL_ALPHA))
    }
    val warnings = ride.warnings()
    if (warnings.isNotEmpty()) Panel(look, Modifier.fillMaxWidth()) { Warnings(warnings, look) }
    if (message.notice != null && !message.isPopup) MessageBar(message, look, alpha = 0.9f)
    if (!ride.started) {
        Panel(look, Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(look.dp(8))) {
                val (theme, time, weather) = world.look
                Label("World", look)
                WorldTheme.entries.chunked(4).forEach { some ->
                    PickRow(look) { some.forEach { Pick(it.label, it == theme, look) { world.choose(it, time, weather) } } }
                }
                val times: @Composable RowScope.() -> Unit = {
                    Label("Time of day", look)
                    theme.times.forEach { Pick(it.wire.replaceFirstChar(Char::uppercase), it == time, look) { world.choose(theme, it, weather) } }
                }
                val weathers: @Composable RowScope.() -> Unit = {
                    Label("Weather", look)
                    theme.weathers.forEach { Pick(it.wire.replaceFirstChar(Char::uppercase), it == weather, look) { world.choose(theme, time, it) } }
                }
                BoxWithConstraints {
                    if (maxWidth >= ONE_ROW) {
                        PickRow(look) {
                            times()
                            weathers()
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(look.dp(8))) {
                            PickRow(look, times)
                            PickRow(look, weathers)
                        }
                    }
                }
            }
        }
    }
    Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
        Panel(look) {
            Label("Power", look, Brick.power)
            Figure("${ride.readings?.powerWatts ?: "--"}", "W", look.number(92, 92).value, look.number(26, 26).value)
            Target(ride, look, size = 24)
        }
        Panel(look, Modifier.width(look.dp(280))) {
            Label("Left in step", look)
            Figure(ride.stepLeftMs.asClock(), null, look.number(44, 44).value, 0f)
            Cadence(ride, look, size = 44)
            Steps(ride, look)
        }
    }
    Panel(look, Modifier.fillMaxWidth()) {
        Progress(ride, trace, look.dp(44), look)
        ByFeelControls(ride, onRide, look)
    }
}

private val TROUBLE = setOf(RideStatus.CONTROL_REFUSED, RideStatus.SIGNAL_LOST, RideStatus.RECONNECTING, RideStatus.FINISHING, RideStatus.FINISHED)

@Composable
private fun Panel(look: Look, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.background(Brick.background.copy(alpha = PANEL_ALPHA), RoundedCornerShape(look.dp(10))).padding(horizontal = look.dp(14), vertical = look.dp(8)),
    content = content,
)

@Composable
private fun PickRow(look: Look, content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(look.dp(10)), Alignment.CenterVertically, content)

@Composable
private fun RowScope.Pick(text: String, isChosen: Boolean, look: Look, onClick: () -> Unit) = ControlButton(
    text, onClick, look, Modifier.weight(1f),
    background = if (isChosen) Brick.brick else Brick.panel,
    content = if (isChosen) Brick.onBrick else Brick.text,
)
