package app.opeka.mobile.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import app.opeka.core.load.EffortBlock
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.Review
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** UI-18: something to try on each page. It is made of the app's own cards, but nothing of it is saved or belongs to a plan. */
@Composable
fun TourExample(stop: TourStop) = when (stop) {
    TourStop.HOME -> TodayExample()
    TourStop.MENU -> Unit
    TourStop.CALENDAR -> MoveExample()
    TourStop.ANALYTICS -> ChartExample()
    TourStop.REPORTS -> ReviewExample()
    TourStop.SETTINGS -> SettingsExample()
    TourStop.LAST -> MorningExample()
}

/** [todo], or what it did once I [tried] it. */
@Composable
private fun Example(todo: String, tried: String?, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text("Try this example: $todo", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
    content()
    tried?.let { Text("✓ $it", color = Brick.ok, style = MaterialTheme.typography.bodyLarge) }
}

private val MONDAY = LocalDate.parse("2027-01-04")

/** The template bike-pickups in library/workouts/bike.yaml, at its shortest. */
private val RIDE = DayWorkout(
    "example", MONDAY, LoggedSport.INDOOR_BIKE, "Endurance ride with pickups", 2580, expectedRpe = 4.0, stress = null,
    blocks = listOf(percent(600, 50.0, 65.0)) + List(6) { listOf(percent(30, 100.0), percent(150, 60.0)) }.flatten() + percent(600, 62.0) + percent(300, 60.0, 45.0),
)

private fun percent(seconds: Int, from: Double, to: Double = from) = EffortBlock(seconds, from, to, percent = true)

@Composable
private fun TodayExample() {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    Example("tap the workout.", "Taller and warmer colors mean harder. A real workout also explains each part, and has a button to start or log it.".takeIf { isOpen }) {
        if (isOpen) {
            Text(RIDE.name, fontWeight = FontWeight.Bold)
            EffortGraph(RIDE.blocks, Modifier.height(110.dp), axes = true)
        } else {
            WorkoutCard(RIDE) { isOpen = true }
        }
    }
}

@Composable
private fun MoveExample() {
    val board = remember { DragBoard() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    // By sport and its first day.
    var days by remember { mutableStateOf(EXAMPLE_WEEK) }
    var moved by remember { mutableStateOf<String?>(null) }
    val move = { id: String, to: LocalDate ->
        if (days[id]?.second != to.dayOfWeek) {
            days = days + (id to (days.getValue(id).first to to.dayOfWeek))
            moved = "${days.getValue(id).first.kind.text} is now on ${to.dayOfWeek.long()}. The real calendar asks you first, and warns you if the week gets too hard."
        }
    }
    val size = if (LocalIsTablet.current) 44.dp else 32.dp
    Example("hold a workout for a second, then drag it to another day.", moved) {
        Box(Modifier.onGloballyPositioned { origin = it.boundsInRoot().topLeft }.dragsCards(board, move)) {
            WeekColumns(
                dayModifier = { day ->
                    val date = MONDAY.with(day)
                    val cell = Modifier.isDay(board, date).heightIn(min = size * 2 + 32.dp)
                    if (board.over == date) cell.border(2.dp, Brick.brick, RoundedCornerShape(8.dp)) else cell
                },
            ) { day ->
                days.filterValues { it.second == day }.forEach { (id, planned) ->
                    NamedMedal(
                        planned.first, size,
                        Modifier.alpha(if (board.held == id) 0.4f else 1f).isMovable(board, id).semantics(mergeDescendants = true) {
                            // Dragging needs eyes.
                            customActions = DayOfWeek.entries.filter { it != day }.map { to -> CustomAccessibilityAction("Move to ${to.long()}") { move(id, MONDAY.with(to)); true } }
                        },
                    )
                }
            }
            board.held?.let { id ->
                Box(Modifier.offset { (board.corner - origin).round() }.clearAndSetSemantics { }) { NamedMedal(days.getValue(id).first, size * 1.15f) }
            }
        }
    }
}

private val EXAMPLE_WEEK = mapOf(
    "a" to (LoggedSport.RUN to DayOfWeek.TUESDAY), "b" to (LoggedSport.INDOOR_BIKE to DayOfWeek.THURSDAY), "c" to (LoggedSport.SWIM to DayOfWeek.FRIDAY),
    "d" to (LoggedSport.RUN to DayOfWeek.SATURDAY), "e" to (LoggedSport.INDOOR_BIKE to DayOfWeek.SUNDAY),
)

private fun DayOfWeek.long() = getDisplayName(TextStyle.FULL, Locale.US)

@Composable
private fun ChartExample() {
    val chart = remember {
        val fitness = listOf(18.0, 19.0, 21.0, 22.0, 21.5, 24.0, 26.0, 28.0).mapIndexed { week, value -> MONDAY.plusWeeks(week.toLong()) to value }
        LineChart("Fitness", "", listOf(Series("Fitness", ChartColors.BLUE, fitness)), { "${it.roundToInt()}" }, leastRange = 4.0)
    }
    Example("slide your finger along the line to read a week.", null) {
        LineChartBody(chart, MONDAY, MONDAY.plusWeeks(7))
        Text("A rising line means that your training adds up.", style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ReviewExample() {
    var status by rememberSaveable { mutableStateOf("waiting") }
    val item = Review.Item("example", "more", status, "Run, weekly time", "60 min", "66 min", "Last week felt easier than expected.")
    val done = when (status) {
        "approved" -> "The next week now uses the new time."
        "rejected" -> "Your plan goes on without this change."
        else -> null
    }
    Example("answer this suggestion.", done) {
        if (status == "waiting") ItemCard(item, true) { answer, _ -> status = if (answer == "approve") "approved" else "rejected" } else AnsweredCard(item, true) { status = "waiting" }
    }
}

@Composable
private fun SettingsExample() = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Find(BrickIcons.target, "User stats", "Your time to train, FTP, paces and races. The plan follows them.")
    Find(BrickIcons.of(LoggedSport.INDOOR_BIKE), "Trainer", "Connect your bike trainer for indoor rides.")
    Find(BrickIcons.shield, "Backup or server", "Keep your training safe.")
}

/** WT-1: why Home asks, before it does. */
@Composable
private fun MorningExample() = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Find(BrickIcons.target, "Weight", "Improves the estimate of your race times. On Mondays, your waist can go with it.")
    Find(BrickIcons.rest, "Sleep score and Training Readiness", "If your watch shows them. They help the weekly review tell a tired week from a hard one.")
    Text("None of them is required. You choose what to track, on Home or in Settings.", style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Find(icon: ImageVector, name: String, text: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    BrickIcon(icon, null, 30.dp)
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
        Text(text, color = Brick.dim)
    }
}
