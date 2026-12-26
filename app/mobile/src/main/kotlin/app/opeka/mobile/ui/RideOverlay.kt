package app.opeka.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.opeka.core.ride.RideEngine
import app.opeka.core.ride.RideState
import app.opeka.core.route.TimeOfDay
import app.opeka.core.route.WorldLook
import app.opeka.core.route.WorldTheme

/** The 3D view of the ride on a tablet, and its switch (VIEW-1). [view] only draws. */
class RideWorld(
    val isOn: Boolean,
    val look: WorldLook,
    val turn: (on: Boolean) -> Unit,
    val choose: (WorldTheme, TimeOfDay) -> Unit,
    /** Why the standard screen is shown instead. */
    val notice: String? = null,
    val view: @Composable (RideState, Modifier) -> Unit,
)

/**
 * The same numbers, warnings and controls as on the standard screen, on dark panels over the 3D view (VIEW-8). Laid out
 * as in docs/screens/virtual-ride.html.
 */
@Composable
internal fun RideOverlay(
    ride: RideState,
    trace: List<TracePoint>,
    look: Look,
    world: RideWorld,
    notice: Notice?,
    choices: List<Choice>,
    askToEnd: () -> Unit,
    onRide: (RideEngine.() -> Unit) -> Unit,
) = Column(Modifier.fillMaxSize().padding(look.dp(14)), Arrangement.spacedBy(look.dp(8))) {
    Panel(look, Modifier.fillMaxWidth()) {
        TopLine(ride, look, world)
        Warnings(ride.warnings(), look)
    }
    if (notice != null) MessageBar(notice, choices, look)
    if (!ride.started) {
        Panel(look, Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(look.dp(10)), Alignment.CenterVertically) {
                val (theme, time) = world.look
                Label("World", look)
                WorldTheme.entries.forEach { Pick(it.label, it == theme, look) { world.choose(it, time) } }
                Label("Time of day", look)
                theme.times.forEach { Pick(it.wire.replaceFirstChar(Char::uppercase), it == time, look) { world.choose(theme, it) } }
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
        Spacer(Modifier.height(look.dp(6)))
        Controls(ride, askToEnd, onRide, look)
    }
}

@Composable
private fun Panel(look: Look, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.background(Brick.background.copy(alpha = 0.88f), RoundedCornerShape(look.dp(10))).padding(horizontal = look.dp(14), vertical = look.dp(8)),
    content = content,
)

@Composable
private fun RowScope.Pick(text: String, isChosen: Boolean, look: Look, onClick: () -> Unit) = ControlButton(
    text, onClick, look, Modifier.weight(1f),
    background = if (isChosen) Brick.brick else Brick.panel,
    content = if (isChosen) Brick.onBrick else Brick.text,
)
