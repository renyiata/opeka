package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.opeka.mobile.BuildConfig

/** Asked once, because no personal value has a default (SYS-17). */
@Composable
fun FirstStartScreen(saveFtp: (Int) -> Unit, becomeRideOnly: () -> Unit) = Page("Welcome") {
    Text("Enter your FTP. Every target is a percentage of it. You can change it later in Settings > User stats.")
    FtpEntry(saveFtp)
    if (LocalIsTablet.current) {
        HorizontalDivider()
        Text("Or use this tablet only for rides. It then gets no other data, and you don't enter your password here.")
        OutlinedButton(becomeRideOnly) { Text("Set up as a ride-only tablet") }
    }
}

/** After the update to version 0.5, if the two devices had different ones. */
@Composable
fun WhichFtpScreen(here: Int, other: Int, useThis: () -> Unit, useOther: () -> Unit) = Page("Which FTP is right?") {
    Text("Your devices have different FTPs. Choose the one to use on both. Past rides keep the one they used.")
    WideButton("$here W, from this device", onClick = useThis)
    WideButton("$other W, from the other device", onClick = useOther)
}

@Composable
fun SettingsScreen(
    ui: RideUi,
    log: LogUi,
    logActions: LogActions,
    actions: RideActions,
    sync: SyncUi,
    syncActions: SyncActions,
    openStats: () -> Unit,
    openExercises: () -> Unit,
    /** To make this tablet ride-only, or on the phone to add one (SYS-19). */
    openRideOnly: () -> Unit,
) =
    Page("Settings") {
        ui.message?.let { Warning(it) }
        if (log.racesNeedMe) Warning("Enter the races of your season under User stats.")
        OutlinedButton(openStats) { Text("User stats") }
        OutlinedButton(openExercises) { Text("Strength exercises") }

        HorizontalDivider()
        ReviewSection(log, logActions.add)

        HorizontalDivider()
        TrainerSection(ui, actions)

        HorizontalDivider()
        ServerSection(sync, syncActions)
        if (sync.address != null && !sync.needsLogin) {
            OutlinedButton(openRideOnly) { Text(if (LocalIsTablet.current) "Use this tablet only for rides" else "Add a ride-only tablet") }
        }

        if (BuildConfig.DEBUG) {
            HorizontalDivider()
            RawValues(ui)
        }
    }

@Composable
fun TrainerSection(ui: RideUi, actions: RideActions) {
    SectionTitle("Trainer")
    Text(ui.savedTrainer?.label() ?: "Not chosen.")
    if (ui.scanning) {
        OutlinedButton(onClick = actions.stopScan) { Text("Stop looking") }
        if (ui.found.isEmpty()) Text("Searching for trainers. Pedal to wake your trainer.")
    } else {
        OutlinedButton(onClick = actions.scan) { Text("Find trainer") }
    }
    ui.found.forEach { trainer ->
        OutlinedButton(onClick = { actions.choose(trainer) }) { Text("Use ${trainer.label()}") }
    }
}

@Composable
private fun FtpEntry(onSave: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val watts = text.toIntOrNull()?.takeIf { it > 0 }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { typed -> text = typed.filter { it in '0'..'9' }.take(4) },
            label = { Text("New FTP (W)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Button(
            onClick = {
                watts?.let(onSave)
                text = ""
            },
            enabled = watts != null,
        ) { Text("Save FTP") }
    }
}

/** For the checklist in docs/trainer.md section 9. Only in the debug build. */
@Composable
private fun RawValues(ui: RideUi) {
    var shown by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { shown = !shown }) {
        Text(if (shown) "Hide raw trainer values" else "Show raw trainer values")
    }
    if (!shown) return
    Text(
        "From the last ride since the app was opened. Packets hold your power and cadence, so replace the readings " +
            "before sharing them.",
    )
    Text("Short packets ignored: ${ui.shortPackets}")
    SelectionContainer {
        Text(ui.diagnostics.asText(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}
