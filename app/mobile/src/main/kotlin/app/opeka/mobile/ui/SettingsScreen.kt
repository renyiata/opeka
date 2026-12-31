package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.opeka.mobile.BuildConfig

/** Shown after the update to database version 5, if the two devices had different FTPs. */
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
    /** Makes this tablet ride-only, or on the phone adds one (SYS-19). */
    openRideOnly: () -> Unit,
    backup: BackupUi = BackupUi(),
    backupActions: BackupActions = BackupActions(),
    /** Null where there is no 3D view (VIEW-1). */
    view: ViewChoice? = null,
    look: LookChoice = LookChoice(),
    reminders: ReminderChoice = ReminderChoice(),
    showTour: () -> Unit = {},
    openErase: () -> Unit = {},
) =
    Page("Settings") {
        ui.message?.let { Warning(it) }
        if (log.racesNeedMe) Warning("Enter your A race, or what you train for, under User stats.")
        OutlinedButton(openStats) { Text("User stats") }
        OutlinedButton(openExercises) { Text("Strength exercises") }

        HorizontalDivider()
        ReviewSection(log, logActions.add)

        HorizontalDivider()
        MorningSection(log.morningOff, logActions.chooseMorning)

        HorizontalDivider()
        ReminderSection(reminders)

        HorizontalDivider()
        TrainerSection(ui, actions)

        HorizontalDivider()
        LookSection(look)

        if (view != null) {
            HorizontalDivider()
            ViewSection(view)
        }

        HorizontalDivider()
        ServerSection(sync, syncActions)
        if (sync.address != null && !sync.needsLogin) {
            OutlinedButton(openRideOnly) { Text(if (LocalIsTablet.current) "Use this tablet only for rides" else "Add a ride-only tablet") }
        }

        // A server makes its own backups, and a copy from here could be older than what it has.
        if (sync.address == null) {
            HorizontalDivider()
            BackupSection(log.today, backup, backupActions.save)
        }

        HorizontalDivider()
        SectionTitle("Help")
        OutlinedButton(showTour) { Text("Show the tour again") }

        HorizontalDivider()
        SectionTitle("This device")
        OutlinedButton(openErase) { Text("Erase this device") }
        Dim("For example before you give it away.")

        if (BuildConfig.DEBUG) {
            HorizontalDivider()
            RawValues(ui)
        }
    }

class LookChoice(val isLight: Boolean = false, val choose: (light: Boolean) -> Unit = {})

/** The choice of the dark or light look (UI-16). */
@Composable
fun LookSection(look: LookChoice) {
    SectionTitle("Appearance")
    Choice(listOf("dark" to "Dark", "light" to "Light"), if (look.isLight) "light" else "dark") { it?.let { chosen -> look.choose(chosen == "light") } }
    Dim("The ride screen is always dark.")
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
