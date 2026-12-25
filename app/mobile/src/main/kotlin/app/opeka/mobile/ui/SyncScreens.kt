package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.opeka.core.load.StrengthSets
import app.opeka.core.load.durationText
import app.opeka.core.ride.EndReason
import app.opeka.core.strength.WorkoutExercise
import app.opeka.core.workout.InvalidWorkoutException
import app.opeka.core.workout.WorkoutJson
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.sync.SyncProblem
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The fields I can enter, by their name in a record. */
val CONFLICT_FIELDS = mapOf(
    "rpe" to "RPE",
    "rpe_reason" to "Reason for the RPE",
    "rpe_confirmed" to "RPE confirmed",
    "reason_needed" to "Reason still needed",
    "avg_hr" to "Average HR",
    "max_hr" to "Highest HR",
    "notes" to "Notes",
    "status" to "Finished",
    "end_reason" to "Reason for stopping early",
    "duration_s" to "Duration",
    "distance_m" to "Distance",
    "elevation_m" to "Elevation",
    "heat" to "Heat",
    "water" to "Water",
    "carbs_g" to "Carbs",
    "fluids_ml" to "Fluids",
    "sodium_mg" to "Sodium",
    "fuel_notes" to "Fuel notes",
    "local_date" to "Day",
    "sport" to "Sport",
    "name" to "Name",
    "target_rpe" to "Planned effort",
    "workout_json" to "Steps or sets",
    "kind" to "Kind",
    "start_date" to "Start date",
    "end_date" to "End date",
    "location" to "Where",
    "side" to "Side",
    "severity" to "Severity",
    "walking" to "Affects walking",
    "fever" to "Fever or chest symptoms",
    "cleared_on" to "Cleared to train hard",
    "not_cleared_on" to "Not cleared yet",
    "deleted" to "Deleted",
    "sets_json" to "Exercises and sets",
    "per_side" to "Per side",
    "sets" to "Sets",
    "reps" to "Reps",
    "hold_s" to "Time",
    "weight" to "Weight",
    "weight_unit" to "Unit",
    "step" to "Increase",
    "upper_a_position" to "Place in Upper body A",
    "upper_b_position" to "Place in Upper body B",
    "lower_position" to "Place in Lower body",
    "score" to "Score",
    "value" to "Value",
    "text" to "Value",
    "weekly_change" to "Change per week",
    "priority" to "Priority",
    "swim_m" to "Swim distance",
    "bike_m" to "Bike distance",
    "run_m" to "Run distance",
    "climb_m" to "Bike climb",
    "swim_s" to "Swim time",
    "t1_s" to "Transition 1",
    "bike_s" to "Bike time",
    "t2_s" to "Transition 2",
    "run_s" to "Run time",
    "part" to "Part of the day",
    "removed" to "Removed",
)

/** [sport] decides the unit of a distance. */
fun answerText(field: String, value: JsonElement, sport: LoggedSport? = null): String {
    val text = value.jsonPrimitive.contentOrNull ?: return "Blank"
    return when (field) {
        "avg_hr", "max_hr" -> "$text bpm"
        "end_reason", "status", "heat", "water", "rpe_reason", "sport", "location", "side", "kind", "part", "brake_type" -> answerText(field, text) ?: text
        "rpe_confirmed", "reason_needed", "deleted", "per_side", "removed", "walking", "fever" -> if (text == "true") "Yes" else "No"
        "duration_s" -> durationText(text.toLong())
        "distance_m" -> (sport ?: LoggedSport.RUN).let { "${distanceText(text.toDouble(), it)} ${distanceUnit(it).label}" }
        "swim_m" -> "${distanceText(text.toDouble(), LoggedSport.SWIM)} yd"
        "shoe_id" -> "Other shoes"
        "lifespan_m", "start_m", "checked_m" -> "${milesText(text.toDouble())} mi"
        "bike_m", "run_m" -> "${distanceText(text.toDouble(), LoggedSport.RUN)} mi"
        "swim_s", "t1_s", "bike_s", "t2_s", "run_s" -> clockText(text.toLong())
        "priority" -> text.uppercase()
        "elevation_m", "climb_m" -> "${elevationText(text.toDouble())} ft"
        "carbs_g" -> "$text g"
        "fluids_ml" -> "${fluidsText(text.toInt())} fl oz"
        "sodium_mg" -> "$text mg"
        "local_date", "start_date", "end_date", "cleared_on", "not_cleared_on" -> LocalDate.parse(text).asShortText()
        "target_rpe" -> "${text.toDouble().roundToInt()}/10"
        "severity" -> "$text/10"
        "workout_json" -> planText(text)
        "sets_json" -> setsText(text)
        "hold_s" -> "$text s"
        "weight", "weekly_change" -> weightText(text.toDouble())
        "upper_a_position", "upper_b_position", "lower_position" -> "${text.toInt() + 1}"
        else -> text
    }
}

/** The steps of a ride or the sets of a strength workout, for example "10 min at 50%, 20 min at 95%". */
private fun planText(json: String): String = try {
    WorkoutJson.parse(json).expand().joinToString(", ") { step ->
        val (from, to) = step.fromPct.roundToInt() to step.toPct.roundToInt()
        "${durationText(step.seconds.toLong())} at " + if (from == to) "$from%" else "$from to $to%"
    }
} catch (_: InvalidWorkoutException) {
    try {
        Json.decodeFromString<StrengthSets>(json).let { "${it.sets.size} exercises, ${it.sets.sum()} sets" }
    } catch (_: IllegalArgumentException) {
        "Can't be shown"
    }
}

/** For example "Squat: 8 × 100 lb, 8 × 100 lb". */
private fun setsText(json: String): String = try {
    Json.decodeFromString<List<WorkoutExercise>>(json).joinToString("; ") { "${it.name}: ${it.doneText()}" }
} catch (_: IllegalArgumentException) {
    "Can't be shown"
}

/** A choice as saved, for example "open_water", in the words of the forms. */
fun answerText(field: String, value: String?): String? = when {
    value == null -> null
    field == "end_reason" -> EndReason.entries.find { it.name.lowercase() == value }?.text() ?: value
    else -> value.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

fun SyncProblem.text(): String = when (this) {
    SyncProblem.OFFLINE -> "The server can't be reached. The app works without it and tries again by itself."
    SyncProblem.NO_PERMISSION ->
        "Opeka may not use the network. Allow Network in Android's Settings > Apps > Opeka > Permissions."
    SyncProblem.CERTIFICATE -> "This is not your server, or its certificate changed. Nothing was sent. Update the app if you renewed the certificate."
    SyncProblem.LOGIN -> "Log in to the server again. Nothing is lost."
    SyncProblem.WRONG_PASSWORD -> "Wrong password."
    SyncProblem.TOO_MANY_TRIES -> "Too many wrong passwords. Wait up to 15 minutes, then try again."
    SyncProblem.WRONG_CODE -> "Wrong or expired code. Make a new one on your phone."
    SyncProblem.REJECTED -> "The server did not accept some changes. They are safe on this device. Update the server."
    SyncProblem.NOT_ACCEPTED -> "The server did not accept the change. Update the server."
    SyncProblem.REVIEW_CHANGED -> "The review changed. Look at it again."
    SyncProblem.RIDING -> "This needs the server, which waits until the ride is over."
    SyncProblem.SERVER -> "The server gave an unexpected answer. Everything is safe on this device."
}

/** SYS-10 */
@Composable
fun ServerSection(sync: SyncUi, actions: SyncActions) {
    SectionTitle("Server")
    if (sync.address == null) {
        Text("Not connected. Everything stays on this device.")
    } else {
        Text(sync.address)
        Text("Last sync: ${sync.lastSyncAt?.asLocalText() ?: "never"}")
        Text(if (sync.unsynced == 0) "All workouts are synced." else "Not synced yet: ${sync.unsynced}")
    }
    val problem = sync.message ?: sync.problem?.text().takeIf { sync.address != null }
    if (problem != null && !sync.busy) Warning(problem)
    if (sync.address == null || sync.needsLogin) {
        LoginForm(sync, actions.login)
    } else {
        Button(onClick = actions.syncNow, enabled = !sync.busy) { Text(if (sync.busy) "Syncing" else "Sync now") }
    }
}

@Composable
private fun LoginForm(sync: SyncUi, login: (String) -> Unit) {
    // Not saveable: Android would write it to disk.
    val password = remember { TextFieldState() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedSecureTextField(password, label = { Text("Password") })
        Button(
            onClick = {
                login(password.text.toString())
                password.clearText()
            },
            enabled = password.text.isNotEmpty() && !sync.busy,
        ) { Text(if (sync.busy) "Logging in" else "Log in") }
    }
}

/** Shown once, after the first login. */
@Composable
fun EarlierRidesScreen(count: Int, upload: (Boolean) -> Unit) = Page("Earlier rides") {
    Text(
        "This device has ${if (count == 1) "1 ride" else "$count rides"} from before you connected. New rides sync by " +
            "themselves. What about the earlier ones?",
    )
    Warning("This choice is final. The server keeps an uploaded ride's data, even if you delete the ride later.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { upload(false) }) { Text("Keep only on this device") }
        OutlinedButton(onClick = { upload(true) }) { Text("Upload") }
    }
}

/** SYS-6 */
@Composable
fun ConflictScreen(sync: SyncUi, settle: (ConflictUi, Boolean) -> Unit, back: () -> Unit) =
    Page("Choose what to keep", back) {
        sync.message?.let { Warning(it) }
        if (sync.conflicts.isEmpty()) Text("There is nothing left to choose.")
        sync.conflicts.forEach { conflict ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                    Text(conflict.name, style = MaterialTheme.typography.titleMedium)
                    Dim(conflict.time)
                    Text("${conflict.field} now: ${conflict.current}")
                    Text("The other answer: ${conflict.other}")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ settle(conflict, false) }, enabled = !sync.busy) { Text("Keep it") }
                        OutlinedButton({ settle(conflict, true) }, enabled = !sync.busy) { Text("Use the other") }
                    }
                }
            }
        }
    }
