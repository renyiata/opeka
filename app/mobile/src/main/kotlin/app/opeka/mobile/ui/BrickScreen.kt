package app.opeka.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.core.load.durationText
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.checkRpe
import app.opeka.mobile.data.isRampTest
import app.opeka.mobile.data.asksMaxHr
import app.opeka.mobile.data.difficulty

/** The ride and the run of one brick, green above red (UI-3, CAL-9). */
@Composable
fun BrickCard(parts: List<DayWorkout>, open: () -> Unit) = Card(
    onClick = open,
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = Brick.of(LoggedSport.RUN), contentColor = Brick.text),
) {
    val (ride, run) = parts
    Column(Modifier.fillMaxWidth().background(Brick.of(ride.sport)).padding(14.dp), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(checkNotNull(ride.brick).name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            parts.difficulty?.let { DifficultyBars(it) }
        }
        PartRow(listOfNotNull(ride.partOfDay(), "Ride").joinToString(" · "), ride)
    }
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(10.dp)) {
        PartRow("Run", run)
        Box(Modifier.background(Brick.background, RoundedCornerShape(8.dp)).padding(8.dp)) {
            EffortGraph(ride.blocks + run.blocks, Modifier.height(46.dp))
        }
    }
}

@Composable
private fun PartRow(name: String, part: DayWorkout) =
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$name · ${durationText(part.seconds)}", Modifier.weight(1f))
        BrickIcon(BrickIcons.of(part.sport), null)
        PlaceIcon(part)
        if (part.isDone) BrickIcon(BrickIcons.check, "Done")
    }

/**
 * Both parts of a brick. Indoors I ride first and then log the run. Outdoors, and once its day is over, I log both at
 * once. Each part has its own log and rating.
 */
@Composable
fun BrickScreen(
    parts: List<DayWorkout>,
    ui: RideUi,
    log: LogUi,
    trainer: @Composable ColumnScope.(ride: DayWorkout) -> Unit,
    openPart: (String) -> Unit,
    editPart: (String) -> Unit,
    openInjury: () -> Unit,
    save: (List<LoggedWorkout>) -> Unit,
    back: () -> Unit,
    corner: @Composable () -> Unit = {},
) {
    val (ride, run) = parts
    val brick = checkNotNull(ride.brick)
    Page(brick.name, back, corner, parts.map { it.sport }) {
        ui.message?.let { Warning(it) }
        Dim("${ride.day.asLongText()} · ${durationText(parts.sumOf { it.seconds })}")
        Text(brick.purpose)
        Text(brick.how)
        parts.forEach { part ->
            val name = if (part == ride) "Ride" else "Run"
            SectionTitle("$name, ${durationText(part.seconds)}")
            if (part.isDone) {
                Text("Done.")
            } else {
                Steps(part, ui.ftpWatts, log)
            }
            if (part.isDone) {
                OutlinedButton({ openPart(part.id) }) { Text("See the ${name.lowercase()}") }
            } else if (part.day >= log.today) {
                OutlinedButton({ editPart(part.id) }) { Text("Edit ${name.lowercase()}") }
            }
        }
        CleanBikeReminder(ride, log)
        if (parts.all { it.isDone }) return@Page
        if (ride.needsFuel) FuelReminder()
        ExpectedEffort(ride.blocks + run.blocks)
        if (ride.day > log.today) return@Page
        val left = parts.filter { !it.isDone }
        if (left.first().isRidden(log.today)) {
            Text("After the ride, open this again to log the run.")
            trainer(left.first())
        } else {
            if (left.size > 1) {
                // If I did only one of them.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ openPart(ride.id) }) { Text("Log only the ride") }
                    TextButton({ openPart(run.id) }) { Text("Log only the run") }
                }
            }
            LogTogether(left, log, openInjury, save)
        }
    }
}

/** One form after the other, with one Save. */
@Composable
fun ColumnScope.LogTogether(left: List<DayWorkout>, log: LogUi, openInjury: () -> Unit, save: (List<LoggedWorkout>) -> Unit) {
    SectionTitle("Log it")
    val blanks = left.map { it.newLog() }
    val forms = left.zip(blanks) { part, blank ->
        LogForm(
            part.id, part.sport, recorded = false, blank.toInput(), check = part::checkRpe, exercises = log.exercises,
            // The parts of a brick are one session, so I note its food once, with the ride.
            isLong = part.needsFuel && part == left.first(),
            title = (if (part.sport == LoggedSport.RUN) "Run" else "Ride").takeIf { left.size > 1 },
            asksMaxHr = part.asksMaxHr,
            isRampTest = part.isRampTest,
            equipment = log.equipment,
        )
    }
    LogFields(forms, openInjury) { inputs ->
        val logs = inputs.zip(blanks) { input, blank -> input.toLog(blank) }
        if (logs.all { it != null }) save(logs.filterNotNull())
    }
}
