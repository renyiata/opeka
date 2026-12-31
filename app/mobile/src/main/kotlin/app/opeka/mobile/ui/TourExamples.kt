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
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
import app.opeka.mobile.data.RideAnswers
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/**
 * What the tour shows on each page (UI-18). It moves without the user, and nothing of it is saved or belongs to a plan.
 */
@Composable
fun TourExample(stop: TourStop) = when (stop) {
    TourStop.HOME -> CardGraph(RIDE.blocks)
    TourStop.WORKOUT -> WorkoutExample()
    TourStop.LOG -> LogExample()
    TourStop.MENU, TourStop.CALENDAR -> Unit
    TourStop.CHANGE -> MoveExample()
    TourStop.ANALYTICS -> ChartExample()
    TourStop.REPORTS -> ReviewExample()
    TourStop.SETTINGS -> SettingsExample()
    TourStop.LAST -> MorningExample()
}

/** False at first, and true after a while. */
@Composable
private fun after(ms: Long): Boolean {
    var isOver by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(ms)
        isOver = true
    }
    return isOver
}

@Composable
private fun WorkoutExample() = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(RIDE.name, Modifier.weight(1f), fontWeight = FontWeight.Bold)
        CompositionLocalProvider(LocalContentColor provides Brick.brick) {
            BrickIcon(BrickIcons.pencil, null)
            BrickIcon(BrickIcons.trash, null)
        }
    }
    EffortGraph(RIDE.blocks, Modifier.height(90.dp), axes = true)
    Text("1. Warm up for 10 minutes.\n2. Ride 30 seconds hard and 2:30 easy, 6 times.")
}

@Composable
private fun LogExample() {
    val isRated = after(3_500)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("43 min", style = MaterialTheme.typography.titleLarge)
        RatingSlider("How hard was the session?", if (isRated) 4 else null, RideAnswers.RPE_RANGE, {}, color = ::effortColor)
    }
}

private val MONDAY = LocalDate.parse("2027-01-04")

/** The template bike-pickups in library/workouts/bike.yaml, at its shortest. */
private val RIDE = DayWorkout(
    "example", MONDAY, LoggedSport.INDOOR_BIKE, "Endurance ride with pickups", 2580, expectedRpe = 4.0, stress = null,
    blocks = listOf(percent(600, 50.0, 65.0)) + List(6) { listOf(percent(30, 100.0), percent(150, 60.0)) }.flatten() + percent(600, 62.0) + percent(300, 60.0, 45.0),
)

private fun percent(seconds: Int, from: Double, to: Double = from) = EffortBlock(seconds, from, to, percent = true)

@Composable
private fun MoveExample() {
    val isMoved = after(3_000)
    val size = if (LocalIsTablet.current) 44.dp else 32.dp
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WeekColumns(dayModifier = { Modifier.heightIn(min = size * 2 + 32.dp) }) { day ->
            EXAMPLE_WEEK.values.forEach { (sport, first) ->
                val isIt = sport == LoggedSport.SWIM
                if (day == if (isIt && isMoved) DayOfWeek.WEDNESDAY else first) NamedMedal(sport, size)
            }
        }
        Text(if (isMoved) "✓ The swim is now on Wednesday." else "The swim is on Friday.", color = if (isMoved) Brick.ok else Brick.dim)
    }
}

private val EXAMPLE_WEEK = mapOf(
    "a" to (LoggedSport.RUN to DayOfWeek.TUESDAY), "b" to (LoggedSport.INDOOR_BIKE to DayOfWeek.THURSDAY), "c" to (LoggedSport.SWIM to DayOfWeek.FRIDAY),
    "d" to (LoggedSport.RUN to DayOfWeek.SATURDAY), "e" to (LoggedSport.INDOOR_BIKE to DayOfWeek.SUNDAY),
)

@Composable
private fun ChartExample() {
    val chart = remember {
        val fitness = listOf(18.0, 19.0, 21.0, 22.0, 21.5, 24.0, 26.0, 28.0).mapIndexed { week, value -> MONDAY.plusWeeks(week.toLong()) to value }
        LineChart("Fitness", "", listOf(Series("Fitness", ChartColors.BLUE, fitness)), { "${it.roundToInt()}" }, leastRange = 4.0)
    }
    LineChartBody(chart, MONDAY, MONDAY.plusWeeks(7))
}

@Composable
private fun ReviewExample() {
    val isApproved = after(4_000)
    val item = Review.Item("example", "more", if (isApproved) "approved" else "waiting", "Run, weekly time", "60 min", "66 min", "Last week felt easier than expected.")
    if (isApproved) AnsweredCard(item, true) {} else ItemCard(item, true) { _, _ -> }
}

@Composable
private fun SettingsExample() = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Find(BrickIcons.target, "User stats", "Your time to train, FTP, paces and races. The plan follows them.")
    Find(BrickIcons.of(LoggedSport.INDOOR_BIKE), "Trainer", "Connect your bike trainer for indoor rides.")
    Find(BrickIcons.shield, "Backup or server", "Keep your training safe.")
}

/** Explains why Home asks, before it does (WT-1). */
@Composable
private fun MorningExample() = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Find(BrickIcons.target, "Weight", "Improves the estimate of your race times. On Mondays, your waist can go with it.")
    Find(BrickIcons.rest, "Sleep score and Training Readiness", "If your watch shows them. They help the weekly review tell a tired week from a hard one.")
}

@Composable
private fun Find(icon: ImageVector, name: String, text: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    BrickIcon(icon, null, 30.dp)
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
        Text(text, color = Brick.dim)
    }
}
