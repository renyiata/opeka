package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.opeka.core.load.StrengthSets
import app.opeka.core.load.durationText
import app.opeka.core.ride.EndReason
import app.opeka.core.strength.WorkoutExercise
import app.opeka.core.workout.InvalidWorkoutException
import app.opeka.core.workout.WorkoutJson
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.sync.ChosenServer
import app.opeka.mobile.sync.RootCertificate
import app.opeka.mobile.sync.SyncProblem
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** The names of the fields the user can enter, by their name in a record. */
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
    "duration_estimated" to "Duration is estimated",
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
    "not_started" to "Did not start",
    "part" to "Part of the day",
    "removed" to "Removed",
)

/** [sport] decides the unit of a distance. */
fun answerText(field: String, value: JsonElement, sport: LoggedSport? = null): String {
    val text = value.jsonPrimitive.contentOrNull ?: return "Blank"
    return when (field) {
        "avg_hr", "max_hr" -> "$text bpm"
        "end_reason", "status", "heat", "water", "rpe_reason", "sport", "location", "side", "kind", "part", "brake_type" -> answerText(field, text) ?: text
        "rpe_confirmed", "reason_needed", "deleted", "per_side", "removed", "walking", "fever", "not_started", "duration_estimated" -> if (text == "true") "Yes" else "No"
        "duration_s" -> durationText(text.toLong())
        "distance_m" -> distanceWithUnit(text.toDouble(), sport ?: LoggedSport.RUN)
        "swim_m" -> distanceWithUnit(text.toDouble(), LoggedSport.SWIM)
        "shoe_id" -> "Other shoes"
        "lifespan_m", "start_m", "checked_m" -> "${roadText(text.toDouble())} ${Shown.units.road.label}"
        "bike_m", "run_m" -> distanceWithUnit(text.toDouble(), LoggedSport.RUN)
        "swim_s", "t1_s", "bike_s", "t2_s", "run_s" -> clockText(text.toLong())
        "priority" -> text.uppercase()
        "elevation_m", "climb_m" -> "${elevationText(text.toDouble())} ${Shown.units.climb.label}"
        "carbs_g" -> "$text g"
        "fluids_ml" -> "${fluidsText(text.toInt())} ${Shown.units.fluids.label}"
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
    SyncProblem.OFFLINE -> "The server can't be reached. Opeka works without it and tries again automatically."
    SyncProblem.NO_PERMISSION ->
        "Opeka may not use the network. Allow Network in Android's Settings > Apps > Opeka > Permissions."
    SyncProblem.CERTIFICATE -> "This is not your server, or its certificate changed. Nothing was sent. If you changed it yourself, tap \"Change server\" in Settings and enter the address again."
    SyncProblem.LOGIN -> "You've been logged out. Log in to the server again to keep syncing."
    SyncProblem.WRONG_PASSWORD -> "Wrong password."
    SyncProblem.TOO_MANY_TRIES -> "Too many wrong passwords. Wait up to 15 minutes, then try again."
    SyncProblem.WRONG_CODE -> "Wrong or expired code. Make a new one on your phone."
    SyncProblem.REJECTED -> "The server did not accept some changes. They are safe on this device. Update the server."
    SyncProblem.NOT_ACCEPTED -> "The server did not accept the change. Update the server."
    SyncProblem.REVIEW_CHANGED -> "The review changed. Look at it again."
    SyncProblem.NO_ROOT ->
        "The server uses its own certificate, but doesn't show which root it comes from. To set it, see https://github.com/renyiata/opeka/blob/main/docs/setup.md"
    SyncProblem.RIDING -> "This needs the server, which waits until the ride is over."
    SyncProblem.SERVER -> "Something went wrong on the server. Your data is still on this device."
}

/** The server in Settings: address, login and sync status (SYS-10). */
@Composable
fun ServerSection(sync: SyncUi, actions: SyncActions) {
    SectionTitle("Server")
    if (sync.address == null) {
        Text("Not connected. Everything stays on this device.")
        Dim("If you connect a server later, it gets your log. Its plan and reviews then replace the ones made here.")
    } else {
        Text(sync.address)
        Fingerprint(sync.certificate)
        Text("Last sync: ${sync.lastSyncAt?.asLocalText() ?: "never"}")
        Text(if (sync.unsynced == 0) "All workouts are synced." else "Not synced yet: ${sync.unsynced}")
    }
    val problem = sync.message ?: sync.problem?.text().takeIf { sync.address != null }
    if (problem != null && !sync.busy) Warning(problem)
    ServerChoice(sync, actions, connected = {
        Button(onClick = actions.syncNow, enabled = !sync.busy) { Text(if (sync.busy) "Syncing" else "Sync now") }
    }) { LoginForm(sync, actions.login) }
    if (sync.address != null && sync.chosen == null && sync.question == null) Disconnect(sync, actions.disconnect)
}

/** Ends the use of the server, after a confirmation (SYS-24). */
@Composable
private fun Disconnect(sync: SyncUi, disconnect: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    if (!asking) {
        OutlinedButton({ asking = true }, enabled = !sync.busy) { Text("Disconnect") }
        return
    }
    Text("Everything you logged stays on this device, and nothing is synced any more.")
    Text(
        "Opeka then makes a new plan on this device, from your log. Workouts that you moved or changed may be back in their " +
            "usual place. Earlier reviews stay only on the server.",
    )
    if (sync.unsynced > 0) Warning("Not synced yet: ${sync.unsynced}. They stay on this device, but the server doesn't have them.")
    Button({ asking = false; disconnect() }, enabled = !sync.busy) { Text("Disconnect from the server") }
    OutlinedButton({ asking = false }) { Text("Stay connected") }
}

/** Another server than before: whose training is on it, and what happens with that on this device (SYS-22). */
@Composable
private fun OtherServer(question: OtherServerQuestion, busy: Boolean, actions: SyncActions) {
    Text("${question.address} is not the server that this device used before. Nothing was sent to it yet.")
    when {
        question.maybeSomeoneElses -> Warning(
            "It has ${question.records} entries, and none of them are on this device. It may belong to someone else. " +
                "If you move your training there, both are mixed, and Opeka can't separate them again.",
        )
        question.records == 0 -> Text("It has no training yet.")
        else -> Text("${question.shared} of its ${question.records} entries are also on this device, so it is probably your own server, moved or restored.")
    }
    val move: @Composable () -> Unit = {
        Dim("Everything on this device is sent there, and what it has comes here.")
        if (question.maybeSomeoneElses) {
            OutlinedButton(actions.moveTraining, enabled = !busy) { Text("Move my training there") }
        } else {
            Button(actions.moveTraining, enabled = !busy) { Text("Move my training there") }
        }
    }
    val use: @Composable () -> Unit = {
        if (question.canReplace) {
            Dim("Opeka first checks that your server so far has everything, and makes a backup there. Then this device has only what is on the other one.")
            if (question.maybeSomeoneElses) {
                Button(actions.useOther, enabled = !busy) { Text("Use what is on that server") }
            } else {
                OutlinedButton(actions.useOther, enabled = !busy) { Text("Use what is on that server") }
            }
        } else {
            Dim("To use only what is on that server, save a backup of this device if you need it, then erase the device at the end of Settings.")
        }
    }
    if (question.maybeSomeoneElses) {
        use()
        move()
    } else {
        move()
        use()
    }
}

/**
 * The server's address, then its certificate if Android doesn't know it, then [login] (SYS-22). [connected] is shown
 * while a login works, with a way to another server.
 */
@Composable
fun ServerChoice(sync: SyncUi, actions: SyncActions, connected: @Composable () -> Unit, login: @Composable (ChosenServer) -> Unit) =
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        var changing by rememberSaveable { mutableStateOf(false) }
        val question = sync.question
        val server = sync.loginAt
        when {
            question != null -> CertificateCheck(question, actions.trust)
            sync.other != null -> OtherServer(sync.other, sync.busy, actions)
            sync.chosen == null && (server == null || changing) -> {
                if (server != null) Dim("If it is another server than now, Opeka asks what to do before it sends anything.")
                AddressForm(sync, actions.connect)
            }
            server != null && (sync.chosen != null || sync.needsLogin) -> {
                if (sync.chosen != null) Text("Server found: ${server.address}")
                login(server)
            }
            else -> connected()
        }
        if (server == null && question == null) return@Column
        if (changing || sync.chosen != null || question != null) {
            OutlinedButton({ changing = false; actions.keepServer() }, enabled = !sync.busy) { Text("Cancel") }
        } else {
            OutlinedButton({ changing = true }, enabled = !sync.busy) { Text("Change server") }
        }
        // The login worked, so the next change starts again.
        LaunchedEffect(sync.address, sync.certificate) { changing = false }
    }

@Composable
private fun AddressForm(sync: SyncUi, connect: (String) -> Unit) {
    var address by rememberSaveable { mutableStateOf(sync.address.orEmpty()) }
    OutlinedTextField(
        value = address,
        onValueChange = { address = it },
        label = { Text("Server address") },
        placeholder = { Text("opeka.example.com") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
    )
    Button({ connect(address) }, enabled = address.isNotBlank() && !sync.busy) { Text(if (sync.busy) "Connecting" else "Next") }
}

/** The fingerprint of the root certificate saved for the server, to compare with the server's (SYS-22). */
@Composable
fun Fingerprint(certificate: String?) {
    if (certificate == null) return
    Dim("SHA-256 fingerprint of its certificate:")
    FingerprintLines(remember(certificate) { RootCertificate.of(certificate).fingerprint })
}

@Composable
private fun FingerprintLines(fingerprint: String) =
    Text(fingerprint.split(":").chunked(8).joinToString("\n") { it.joinToString(":") }, fontFamily = FontFamily.Monospace)

@Composable
private fun CertificateCheck(question: CertificateQuestion, trust: (Boolean) -> Unit) {
    Text("${question.server.address} uses its own certificate. Is this its SHA-256 fingerprint?")
    FingerprintLines(question.fingerprint)
    Warning("Compare it with the one on your server. If it differs, someone may be between you and the server.")
    Button({ trust(true) }) { Text("It is the same") }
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
        "This device has ${if (count == 1) "1 ride" else "$count rides"} from before you connected. New rides sync " +
            "automatically. What about the earlier ones?",
    )
    Warning("This choice is final. The server keeps an uploaded ride's data, even if you delete the ride later.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { upload(false) }) { Text("Keep only on this device") }
        OutlinedButton(onClick = { upload(true) }) { Text("Upload") }
    }
}

/** Lets the user settle a conflict (SYS-6). */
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
