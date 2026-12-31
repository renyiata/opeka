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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.core.load.durationText
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.asksMaxHr
import app.opeka.mobile.data.checkRpe
import app.opeka.mobile.data.difficulty
import app.opeka.mobile.data.isRampTest

/** The ride and the run of one brick, green above red (UI-3, CAL-9). */
@Composable
fun BrickCard(parts: List<DayWorkout>, open: () -> Unit) = SportCard(LoggedSport.RUN, open, Modifier.fillMaxWidth()) {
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
        Box(Modifier.graphBox()) {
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
 * Both parts of a brick. Indoors, the user rides first and then logs the run. Outdoors, and once its day is over, both
 * are logged together. Each part has its own log and rating.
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
    startsOnLog: Boolean = false,
    /** Opens the log of one part. */
    logPart: (String) -> Unit = openPart,
    /** The button that removes the brick. */
    remove: @Composable () -> Unit = {},
) {
    val (ride, run) = parts
    val brick = checkNotNull(ride.brick)
    var editing by rememberSaveable { mutableStateOf(false) }
    val open = parts.filter { !it.isDone && it.day >= log.today }
    val corner = @Composable {
        if (open.isNotEmpty()) CornerButton(BrickIcons.pencil, "Edit workout") { if (open.size > 1) editing = true else editPart(open.single().id) }
        remove()
    }
    if (editing) EditPartDialog(parts, { editing = false }) { editing = false; editPart(it) }
    Page(brick.name, back, corner, parts.map { it.sport }) {
        ui.message?.let { Warning(it) }
        Dim("${ride.day.asLongText()} · ${durationText(parts.sumOf { it.seconds })}")
        ExpectedEffort(ride.blocks + run.blocks)
        Text(brick.purpose)
        Text(brick.how)
        val left = parts.filter { !it.isDone }
        val canLog = left.isNotEmpty() && ride.day <= log.today
        val whatToDo = @Composable {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                parts.forEach { part ->
                    val name = if (part == ride) "Ride" else "Run"
                    SectionTitle("$name, ${durationText(part.seconds)}")
                    if (part.isDone) {
                        Text("Done.")
                        OutlinedButton({ openPart(part.id) }) { Text("See the ${name.lowercase()}") }
                    } else {
                        Steps(part, ui.ftpWatts, log)
                    }
                }
                CleanBikeReminder(ride, log)
                if (left.isNotEmpty() && ride.needsFuel) FuelReminder()
            }
            if (canLog && left.first().isRidden(log.today)) {
                Text("After the ride, open this again to log the run.")
                trainer(left.first())
            }
        }
        if (!canLog) {
            whatToDo()
            return@Page
        }
        WorkoutTabs(brick.id, startsOnLog, { whatToDo() }) {
            if (left.size > 1) {
                // For a brick with only one part done.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ logPart(ride.id) }) { Text("Log only the ride") }
                    TextButton({ logPart(run.id) }) { Text("Log only the run") }
                }
            }
            LogTogether(left, log, openInjury, save)
        }
    }
}

/** One form after the other, with one Save. */
@Composable
fun ColumnScope.LogTogether(left: List<DayWorkout>, log: LogUi, openInjury: () -> Unit, save: (List<LoggedWorkout>) -> Unit) {
    val blanks = left.map { it.newLog() }
    val forms = left.zip(blanks) { part, blank ->
        LogForm(
            part.id, part.sport, recorded = false, blank.toInput(), check = part::checkRpe, exercises = log.exercises,
            // The parts of a brick are one session, so its fuel is entered once, with the ride.
            isLong = part.needsFuel && part == left.first(),
            title = (if (part.sport == LoggedSport.RUN) "Run" else "Ride").takeIf { left.size > 1 },
            asksMaxHr = part.asksMaxHr,
            isRampTest = part.isRampTest,
            equipment = log.equipment,
            planned = part.plannedForLog,
        )
    }
    LogFields(forms, openInjury) { inputs ->
        val logs = inputs.zip(blanks) { input, blank -> input.toLog(blank) }
        if (logs.all { it != null }) save(logs.filterNotNull())
    }
}
