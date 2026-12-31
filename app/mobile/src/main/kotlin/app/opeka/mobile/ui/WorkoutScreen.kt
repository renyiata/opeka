package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.opeka.core.load.StrengthSets
import app.opeka.core.load.durationText
import app.opeka.core.workout.FirstTest
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.RideDetail
import app.opeka.mobile.data.RideRow
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.isRampTest
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json

class WorkoutPageActions(
    val back: () -> Unit,
    val ride: (FirstTest?) -> Unit,
    val chooseTrainer: () -> Unit,
    val change: () -> Unit,
    val openInjury: () -> Unit,
    val save: (LoggedWorkout) -> Unit,
    /** Also saves the accepted results of a test (TEST-2, TEST-3). */
    val saveTest: (LoggedWorkout, List<UserStat>) -> Unit,
    val useFtp: (Int) -> Unit,
    val edit: () -> Unit,
    val delete: () -> Unit,
    /** The remove button of a workout that isn't done. */
    val remove: @Composable () -> Unit = {},
)

/** A workout to do, or one that is done (UI-7). [detail] is only for a recorded ride, and null while loading. */
@Composable
fun WorkoutScreen(workout: DayWorkout, ui: RideUi, log: LogUi, detail: RideDetail?, actions: WorkoutPageActions, startsOnLog: Boolean = false) =
    Page(workout.name, actions.back, { Corner(workout, log, actions) }, listOf(workout.sport)) {
        ui.message?.let { Warning(it) }
        val distance = workout.custom?.distanceM?.takeIf { !workout.isDone }?.let { distanceWithUnit(it, workout.sport) }
        Dim(listOfNotNull(workout.day.asLongText(), distance, durationText(workout.seconds)).joinToString(" · "))
        Marks(workout)
        if (workout.isDone) {
            ExpectedEffort(workout.blocks)
            if (detail != null) FtpResult(detail, log, use = actions.useFtp)
            CleanBikeReminder(workout, log)
            Done(workout, detail)
        } else if (workout.day > log.today) {
            // A future workout can never be logged (LOG-3).
            ToDo(workout, ui, log, actions)
        } else {
            WorkoutTabs(workout.id, startsOnLog, { ToDo(workout, ui, log, actions) }) { ToLog(workout, log, actions) }
        }
    }

/** The buttons at the top right (UI-7). */
@Composable
private fun Corner(workout: DayWorkout, log: LogUi, actions: WorkoutPageActions) {
    var deleting by rememberSaveable(workout.id) { mutableStateOf(false) }
    if (workout.isDone) {
        CornerButton(BrickIcons.pencil, "Edit", actions.edit)
        CornerButton(BrickIcons.trash, "Delete") { deleting = true }
    } else if (workout.day >= log.today) {
        CornerButton(BrickIcons.pencil, "Edit workout", actions.change)
        actions.remove()
    }
    if (deleting) {
        // Deletes a log after a confirmation (LOG-9).
        DeleteDialog(
            "Delete this workout?",
            "What you logged is removed from both devices and all totals. Opeka can't bring it back.",
            cancel = { deleting = false },
        ) {
            deleting = false
            actions.delete()
        }
    }
}

@Composable
private fun Marks(workout: DayWorkout) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(16.dp),
    itemVerticalAlignment = Alignment.CenterVertically,
) {
    val near = Arrangement.spacedBy(7.dp)
    workout.difficulty?.let {
        Row(horizontalArrangement = near, verticalAlignment = Alignment.CenterVertically) {
            DifficultyBars(it)
            Text(it.text())
        }
    }
    if (workout.sport.kind == SportKind.BIKE) {
        Row(horizontalArrangement = near, verticalAlignment = Alignment.CenterVertically) {
            PlaceIcon(workout)
            Text(if (workout.sport == LoggedSport.INDOOR_BIKE) "Indoors" else "Outdoors")
        }
    }
    if (workout.isOpenWater) {
        Row(horizontalArrangement = near, verticalAlignment = Alignment.CenterVertically) {
            PlaceIcon(workout)
            Text("Open water")
        }
    }
    workout.stress?.let { Text("Stress ${it.roundToInt()}") }
}

/** On the trainer, today. A ride whose day is over can only be logged. */
fun DayWorkout.isRidden(today: LocalDate) = sport == LoggedSport.INDOOR_BIKE && workout != null && day == today

@Composable
private fun ColumnScope.ToDo(workout: DayWorkout, ui: RideUi, log: LogUi, actions: WorkoutPageActions) {
    ExpectedEffort(workout.blocks)
    val content = workout.content
    content?.purpose?.let { Text(it) }
    content?.how?.let { Text(it) }
    Steps(workout, ui.ftpWatts, log)
    Drills(workout, log)
    if (workout.needsFuel) FuelReminder()
    CleanBikeReminder(workout, log)
    if (workout.isRidden(log.today)) StartRide(workout, ui, log, actions.chooseTrainer, actions.ride)
}

@Composable
private fun ColumnScope.ToLog(workout: DayWorkout, log: LogUi, actions: WorkoutPageActions) {
    val content = workout.content
    if (workout.isRidden(log.today)) Dim("A ride with Opeka makes its own log. Use this only for one without it.")
    when {
        content?.testValues?.isNotEmpty() == true && workout.sport != LoggedSport.INDOOR_BIKE ->
            LogTest(workout, content, log, actions.openInjury, actions.saveTest)
        else -> LogTogether(listOf(workout), log, actions.openInjury) { it.forEach(actions.save) }
    }
}

@Composable
fun StartRide(workout: DayWorkout, ui: RideUi, log: LogUi, chooseTrainer: () -> Unit, ride: (FirstTest?) -> Unit) {
    if (ui.savedTrainer == null) {
        Text("Choose your trainer before the first ride.")
        OutlinedButton(chooseTrainer) { Text("Choose trainer") }
    }
    if (ui.unfinished != null) Text("Resume or save the unfinished ride on Home first.")
    val isReady = ui.savedTrainer != null && ui.unfinished == null
    when {
        // A first test that the user added already says which one it is.
        ui.ftpWatts != null || workout.workout?.referenceWatts != null -> WideButton("Ride", enabled = isReady) { ride(null) }
        !workout.isRampTest -> WideButton("Ride by feel", enabled = isReady) { ride(null) }
        !log.firstTestIsDue -> Text(TOO_EARLY)
        else -> FirstTest.entries.forEach { test ->
            Dim(test.shownText())
            WideButton(test.buttonText(), enabled = isReady) { ride(test) }
        }
    }
}

/** Shown to a beginner instead of the first test (TEST-8). */
const val TOO_EARLY = "Your first FTP test comes after 4 weeks of training. Until then, ride by feel. If you know your FTP, enter it in User stats."

fun FirstTest.buttonText() = if (this == FirstTest.GENTLE) "Ride the gentle test" else "Ride the standard test"

fun FirstTest.shownText() = when (this) {
    FirstTest.GENTLE -> "Gentle, the right one for most: "
    FirstTest.STANDARD -> "Standard, if you ride regularly: "
} + "starts at $startWatts W and adds $stepWatts W each minute, up to $mostWatts W. Stop when you can't hold it. Your FTP is 75% of the best minute."

/**
 * A new log with the planned values (LOG-2). Time and distance count as real once they are saved. A swim is in the
 * pool, which is nearly always right, and the sets have no ticks yet.
 */
fun DayWorkout.newLog() = LoggedWorkout(
    sport = sport,
    day = day.toString(),
    durationS = seconds,
    distanceM = custom?.distanceM,
    water = (if (isOpenWater) "open_water" else "pool").takeIf { sport == LoggedSport.SWIM },
    planId = planId,
    planJson = planJson,
    setsJson = exercises.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) },
)

/** The plan that the log was compared with, also once it is saved (LOG-6). */
val DayWorkout.plannedForLog: LogForm.Planned? get() = when {
    log == null -> LogForm.Planned(seconds, custom?.distanceM)
    custom != null -> LogForm.Planned(custom.durationS, custom.distanceM)
    planned != null -> LogForm.Planned(StrengthSets.of(log.exercises())?.seconds ?: (planned.minutes * 60L))
    else -> null
}

@Composable
private fun Done(workout: DayWorkout, detail: RideDetail?) {
    if (workout.ride != null) {
        if (detail != null) RideFacts(detail)
    } else if (workout.log != null) {
        LogFacts(workout.log)
    }
    if (detail != null) RideRecording(detail)
}

@Composable
fun DeleteDialog(title: String, text: String, cancel: () -> Unit, yes: String = "Delete it", no: String = "Keep it", delete: () -> Unit) = AlertDialog(
    onDismissRequest = cancel,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = { Button(delete) { Text(yes) } },
    dismissButton = { TextButton(cancel) { Text(no) } },
)

@Composable
private fun LogFacts(log: LoggedWorkout) {
    Text(endText(log.status == RideRow.COMPLETED, answerText("end_reason", log.endReason)))
    Facts {
        Fact("Duration", durationText(log.durationS) + if (log.durationEstimated == true) " (estimated)" else "")
        log.distanceM?.let { Fact("Distance", distanceWithUnit(it, log.sport)) }
        log.elevationM?.let { Fact("Elevation", "${elevationText(it)} ${Shown.units.climb.label}") }
        log.rpe?.let { Fact("RPE", "$it") }
        log.avgHr?.let { Fact("Average HR", "$it bpm") }
        log.maxHr?.let { Fact("Highest HR", "$it bpm") }
        answerText("heat", log.heat)?.let { Fact("Heat", it) }
        answerText("water", log.water)?.let { Fact("Water", it) }
        FuelFacts(log.carbsG, log.fluidsMl, log.sodiumMg)
    }
    if (log.setsJson != null) {
        SectionTitle("Exercises")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            log.exercises().forEach { Text("${it.name}: ${it.doneText()}") }
        }
    }
    Notes("Notes", log.notes)
    Notes("Fuel notes", log.fuelNotes)
}

/** What was recorded, with the FTP of the time. Something missing shows as dashes, never 0. */
@Composable
fun RideFacts(ride: RideDetail) {
    val summary = ride.summary
    Text(endText(summary.completed, summary.endReason?.text()))
    Facts {
        Fact("Workout time", summary.workoutMs.asClock())
        Fact("Average power", "${ride.averagePower?.roundToInt() ?: "--"} W")
        Fact("Average cadence", "${ride.averageCadence?.roundToInt() ?: "--"} rpm")
        summary.ftp?.let { Fact("FTP used", "$it W") }
        summary.rpe?.let { Fact("RPE", "$it") }
        summary.avgHr?.let { Fact("Average HR", "$it bpm") }
        summary.maxHr?.let { Fact("Highest HR", "$it bpm") }
        FuelFacts(summary.carbsG, summary.fluidsMl, summary.sodiumMg)
    }
    Notes("Notes", summary.notes)
    Notes("Fuel notes", summary.fuelNotes)
}

@Composable
private fun RideRecording(ride: RideDetail) {
    if (ride.awaitsSamples) {
        Dim("The graph and averages have not arrived from the other device yet.")
    } else {
        RideGraph(ride.samples, Modifier.fillMaxWidth())
    }
    if (ride.summary.onlyHere) Dim("Only on this device.")
    if (ride.events.isEmpty()) return
    SectionTitle("Events")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ride.events.forEach { event ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(event.tMs.asClock(), Modifier.widthIn(min = 56.dp), color = Brick.dim)
                Text(event.text(ride.summary.workout?.isByFeel == true))
            }
        }
    }
}

private fun endText(completed: Boolean, reason: String?) = when {
    completed -> "Workout completed."
    reason != null -> "Cut short: ${reason.lowercase()}."
    else -> "Cut short."
}

@Composable
private fun Notes(title: String, text: String?) {
    if (text == null) return
    SectionTitle(title)
    Text(text)
}

@Composable
private fun FuelFacts(carbsG: Int?, fluidsMl: Int?, sodiumMg: Int?) {
    carbsG?.let { Fact("Carbs", "$it g") }
    fluidsMl?.let { Fact("Fluids", "${fluidsText(it)} ${Shown.units.fluids.label}") }
    sodiumMg?.let { Fact("Sodium", "$it mg") }
}

@Composable
private fun Facts(content: @Composable () -> Unit) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(28.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) { content() }

@Composable
private fun Fact(name: String, value: String) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    Dim(name)
    Text(value, style = MaterialTheme.typography.titleLarge)
}
