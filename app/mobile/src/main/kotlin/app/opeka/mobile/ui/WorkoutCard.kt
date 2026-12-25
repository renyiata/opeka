package app.opeka.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.opeka.core.load.Difficulty
import app.opeka.core.load.EffortBlock
import app.opeka.core.load.durationText
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.LoggedSport

/** UI-3 */
@Composable
fun WorkoutCard(workout: DayWorkout, open: () -> Unit) = WorkoutCard(
    workout.name, workout.sport, listOfNotNull(workout.partOfDay(), durationText(workout.seconds)).joinToString(" · "),
    workout.difficulty, workout.blocks, { PlaceIcon(workout) }, workout.planned?.note, open,
)

/** "Morning" or "Evening". Null for a workout I added. */
fun DayWorkout.partOfDay() = planned?.part?.replaceFirstChar { it.uppercase() }

@Composable
private fun WorkoutCard(
    name: String,
    sport: LoggedSport,
    time: String,
    difficulty: Difficulty?,
    blocks: List<EffortBlock>,
    place: @Composable () -> Unit,
    /** Why it differs from the usual plan. */
    note: String?,
    open: () -> Unit,
) = Card(
    onClick = open,
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = Brick.of(sport), contentColor = Brick.text),
) {
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(time)
            }
            BrickIcon(BrickIcons.of(sport), sport.kind.text)
            place()
            difficulty?.let { DifficultyBars(it) }
        }
        CardGraph(blocks)
        note?.let { Text(it) }
    }
}

/** The effort graph of a card, on Home and for templates. Nothing if there is no expected effort. */
@Composable
fun CardGraph(blocks: List<EffortBlock>, modifier: Modifier = Modifier) {
    if (blocks.isEmpty()) return
    Box(modifier.background(Brick.background, RoundedCornerShape(8.dp)).padding(8.dp)) {
        EffortGraph(blocks, Modifier.height(46.dp))
    }
}

/** Also marks a swim in open water, because the pool is the default (UI-13). */
@Composable
fun PlaceIcon(workout: DayWorkout, size: Dp = 26.dp) =
    if (workout.isOpenWater) BrickIcon(BrickIcons.openWater, "Open water", size) else PlaceIcon(workout.sport, size)

/** A house for indoors, a sun for outdoors, and nothing for sports other than cycling (UI-13). */
@Composable
fun PlaceIcon(sport: LoggedSport, size: Dp = 26.dp) = when (sport) {
    LoggedSport.INDOOR_BIKE -> BrickIcon(BrickIcons.home, "Indoors", size)
    LoggedSport.OUTDOOR_BIKE -> BrickIcon(BrickIcons.sun, "Outdoors", size)
    else -> Unit
}

/** The four sports as I choose between them. A bike ride is then indoors or outdoors. */
enum class SportKind(val text: String, val sport: LoggedSport) {
    SWIM("Swim", LoggedSport.SWIM),
    BIKE("Bike", LoggedSport.INDOOR_BIKE),
    RUN("Run", LoggedSport.RUN),
    STRENGTH("Strength", LoggedSport.STRENGTH),
}

val LoggedSport.kind
    get() = when (this) {
        LoggedSport.SWIM -> SportKind.SWIM
        LoggedSport.RUN -> SportKind.RUN
        LoggedSport.OUTDOOR_BIKE, LoggedSport.INDOOR_BIKE -> SportKind.BIKE
        LoggedSport.STRENGTH -> SportKind.STRENGTH
    }
