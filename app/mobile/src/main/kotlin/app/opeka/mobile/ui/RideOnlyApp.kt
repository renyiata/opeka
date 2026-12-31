package app.opeka.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import app.opeka.core.load.EffortBlock
import app.opeka.core.load.durationText
import app.opeka.core.ride.TrainerProblem
import app.opeka.core.workout.FirstTest
import app.opeka.mobile.data.DayWorkout
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.RideDetail
import app.opeka.mobile.data.haveHardPart
import app.opeka.mobile.data.testedFtp
import kotlin.math.roundToInt

private const val SETTINGS = "settings"
private const val ERASE = "erase"

/**
 * All of the app on a ride-only device (SYS-18, SYS-21): the rides of today, the ride, RPE and heart rates, and the
 * trainer and sync. No text field, dialog, menu, export or sharing belongs in here.
 */
@Composable
fun RideOnlyApp(
    ui: RideUi,
    actions: RideActions,
    log: LogUi,
    history: HistoryActions,
    sync: SyncUi,
    syncActions: SyncActions,
    device: DeviceUi,
    deviceActions: DeviceActions,
    /** The 3D view of the ride in progress. Used only on a tablet (VIEW-1). */
    world: RideWorld? = null,
    view: ViewChoice? = null,
    look: LookChoice = LookChoice(),
) {
    /** The ID of the open ride, [SETTINGS] or [ERASE]. */
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val isTablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
    val finished = ui.finished
    val home = { opened = null }
    CompositionLocalProvider(LocalIsTablet provides isTablet) {
        when {
            ui.ride != null -> RideScreen(ui.ride, actions.onRide, trace = ui.trace, world = world?.takeIf { isTablet })
            finished != null -> {
                val leave = { opened = null; actions.leaveFinish() }
                BackHandler(onBack = leave)
                val detail = rideDetail(history, finished.id)
                RideOnlyFinishScreen(detail, finished.problem, { history.answer(finished.id, it, checkNotNull(detail).summary.answers) }, leave)
            }
            !ui.loaded || !log.loaded -> Unit
            opened == SETTINGS -> {
                BackHandler(onBack = home)
                DisposableEffect(Unit) { onDispose { actions.stopScan() } }
                RideOnlySettings(ui, actions, sync, syncActions, device, deviceActions, view, look, { opened = ERASE }, home)
            }
            opened == ERASE -> {
                val settings = { opened = SETTINGS }
                BackHandler(onBack = settings)
                EraseScreen(device, deviceActions, hasServer = sync.address != null, settings)
            }
            else -> {
                // The next 14 days are stored too, so that it works offline (SYS-18).
                val open = log.workouts.filter { !it.isDone && it.day == log.today }
                val ride = open.find { it.id == opened }
                if (ride == null) {
                    RideOnlyHome(ui, actions, log, open, sync) { opened = it }
                } else {
                    BackHandler(onBack = home)
                    RideOnlyWorkout(ride, ui, log, { opened = SETTINGS }, { actions.startWorkout(ride.id, it) }, home)
                }
            }
        }
    }
}

@Composable
private fun RideOnlyHome(ui: RideUi, actions: RideActions, log: LogUi, rides: List<DayWorkout>, sync: SyncUi, open: (String) -> Unit) =
    Page("Rides", corner = { IconButton({ open(SETTINGS) }) { BrickIcon(BrickIcons.settings, "Settings") } }) {
        ui.message?.let { Warning(it) }
        ui.unfinished?.let { Unfinished(it, actions) }
        if (sync.needsLogin || sync.address == null) Warning("This tablet is not connected. Open Settings and enter a new code. Rides that weren't sent yet are still on this tablet.")
        if (rides.isEmpty()) Text(if (sync.lastSyncAt == null) "Your rides appear after the first sync." else "No indoor ride today.")
        if (rides.isNotEmpty()) SectionTitle("Today")
        rides.forEach { WorkoutCard(it) { open(it.id) } }
    }

@Composable
private fun RideOnlyWorkout(ride: DayWorkout, ui: RideUi, log: LogUi, chooseTrainer: () -> Unit, start: (FirstTest?) -> Unit, back: () -> Unit) =
    Page(ride.name, back, sports = listOf(ride.sport)) {
        ui.message?.let { Warning(it) }
        Dim("${ride.day.asLongText()} · ${durationText(ride.seconds)}")
        SectionTitle("What to do")
        Steps(ride, ui.ftpWatts, log)
        ExpectedEffort(ride.blocks)
        when {
            !ride.isRidden(log.today) -> Dim("You can ride it on its day. To move it, use your phone.")
            else -> StartRide(ride, ui, log, chooseTrainer, start)
        }
    }

@Composable
private fun RideOnlySettings(
    ui: RideUi,
    actions: RideActions,
    sync: SyncUi,
    syncActions: SyncActions,
    device: DeviceUi,
    deviceActions: DeviceActions,
    view: ViewChoice?,
    look: LookChoice,
    openErase: () -> Unit,
    back: () -> Unit,
) = Page("Settings", back) {
    ui.message?.let { Warning(it) }
    TrainerSection(ui, actions)
    HorizontalDivider()
    LookSection(look)
    if (view != null) {
        HorizontalDivider()
        ViewSection(view)
    }
    HorizontalDivider()
    SectionTitle("Server")
    sync.address?.let { Text(it) }
    Fingerprint(sync.certificate)
    Text("Last sync: ${sync.lastSyncAt?.asLocalText() ?: "never"}")
    Text(if (sync.unsynced == 0) "All rides are sent." else "Not sent yet: ${sync.unsynced}")
    Dim("This tablet is only for rides. A ride is removed from it once the server has it in a backup.")
    val problem = device.message ?: sync.message ?: sync.problem?.text()
    if (problem != null && !sync.busy && !device.busy) Warning(problem)
    if (device.ridesForOther != null) {
        Text("This is not the server that this tablet used before. ${device.ridesForOther} rides were not sent to the earlier one yet.")
        Warning("Send them to this server only if it is yours.")
        Button({ deviceActions.sendToOther(true) }, enabled = !device.busy) { Text("Use this server and send them") }
        OutlinedButton({ deviceActions.sendToOther(false) }, enabled = !device.busy) { Text("Stay with the earlier server") }
        return@Page
    }
    ServerChoice(sync, syncActions, connected = {
        OutlinedButton(syncActions.syncNow, enabled = !sync.busy) { Text(if (sync.busy) "Syncing" else "Sync now") }
    }) { server ->
        Text("On your phone, open Settings and tap \"Add a ride-only tablet\". Enter the code here.")
        CodeEntry(device.busy) { deviceActions.enroll(server, it) }
    }
    HorizontalDivider()
    OutlinedButton(openErase) { Text("Erase this device") }
}

private enum class Answer(val title: String, val digits: Int) {
    RPE("How hard was it? (1-10)", 2),
    HR("Average HR (bpm)", 3),
    MAX_HR("Highest HR (bpm)", 3),
}

/** The ride is already saved, so leaving loses nothing. It never asks why (SYS-21). */
@Composable
fun RideOnlyFinishScreen(ride: RideDetail?, problem: TrainerProblem?, save: (RideAnswers) -> Unit, leave: () -> Unit) = Page("Ride saved") {
    // This comes first: resistance may still be high while the rider is on the bike.
    problem?.let { Warning(it.text()) }
    if (ride != null) {
        ride.testedFtp()?.let {
            SectionTitle("Test result")
            Text("FTP: ${it.value.roundToInt()} W. Accept it on your phone to use it.")
        }
        RideFacts(ride)
        // Not saveable: Android would write them to disk.
        var values by remember(ride.summary.id) { mutableStateOf(mapOf<Answer, String>()) }
        var typing by remember { mutableStateOf(Answer.RPE) }
        val asksMaxHr = ride.summary.workout?.let { EffortBlock.ofSteps(it.expand()).haveHardPart() } == true
        TwoColumns(
            {
                Answer.entries.filter { it != Answer.MAX_HR || asksMaxHr }.forEach { one ->
                    PadField(one.title, values[one].orEmpty(), typing == one) { typing = one }
                }
                if (!ride.summary.completed) Dim("You stopped early. Your phone asks for the reason.")
            },
            {
                NumberPad(values[typing].orEmpty(), typing.digits) { typed ->
                    val isRpe = typing == Answer.RPE
                    if (typed.isEmpty() || !isRpe || typed.toInt() in RideAnswers.RPE_RANGE) values = values + (typing to typed)
                }
            },
        )
        fun number(one: Answer) = values[one]?.toIntOrNull()?.takeIf { it > 0 }
        WideButton("Save", enabled = Answer.entries.any { number(it) != null }) {
            save(ride.summary.answers.copy(rpe = number(Answer.RPE), avgHr = number(Answer.HR), maxHr = number(Answer.MAX_HR)))
            leave()
        }
    }
    OutlinedButton(leave) { Text("Skip") }
}
