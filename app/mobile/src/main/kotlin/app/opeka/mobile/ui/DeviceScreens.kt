package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.opeka.mobile.sync.ChosenServer
import app.opeka.mobile.sync.RideOnlySwitch.Check
import app.opeka.mobile.sync.RideOnlySwitch.Obstacle

private const val CODE_DIGITS = 8

/** On the phone: the code for the tablet (SYS-19). */
@Composable
fun AddTabletScreen(device: DeviceUi, actions: DeviceActions, back: () -> Unit) = Page("Add a ride-only tablet", back) {
    DisposableEffect(Unit) { onDispose { actions.forgetCode() } }
    Text(
        "A ride-only tablet gets the indoor rides of the next 14 days and your FTP, and sends back what you ride. " +
            "It gets nothing else, and you don't enter your password on it.",
    )
    device.message?.let { Warning(it) }
    if (device.code != null) {
        Text("Enter this code on the tablet:")
        Text(device.code.chunked(4).joinToString(" "), style = MaterialTheme.typography.displaySmall)
        Dim("It works once, for 5 minutes.")
    }
    Button(actions.newCode, enabled = !device.busy) { Text(if (device.code == null) "Show a code" else "Show a new code") }
}

/** On the tablet: checks that nothing would be lost, asks, then takes the code (SYS-20). */
@Composable
fun BecomeRideOnlyScreen(device: DeviceUi, actions: DeviceActions, sync: SyncUi, syncActions: SyncActions, back: () -> Unit) = Page("Use this tablet only for rides", back) {
    var agreed by remember { mutableStateOf(false) }
    val check = device.check
    if (check == null || check is Check.Blocked) {
        Text(
            "This tablet then has only your upcoming indoor rides and your FTP. Everything else stays on the server and " +
                "your phone.",
        )
        Text("First, Opeka syncs, compares everything on this tablet with the server and makes a backup. Nothing is removed yet.")
    }
    device.message?.let { Warning(it) }
    when {
        check is Check.Blocked -> {
            Warning(check.text())
            if (check.obstacle == Obstacle.DECLINED) Button(actions.uploadDeclined, enabled = !device.busy) { Text("Upload them now") }
            OutlinedButton(actions.check, enabled = !device.busy) { Text(if (device.busy) "Checking" else "Check again") }
        }
        check !is Check.Safe -> Button(actions.check, enabled = !device.busy) { Text(if (device.busy) "Checking" else "Check this tablet") }
        !agreed && check.rides + check.records > 0 -> {
            Text(check.text())
            Warning("The next step removes all of it from this tablet. It stays on the server and your phone.")
            Button({ agreed = true }) { Text("Remove it from this tablet") }
        }
        else -> {
            sync.message?.takeIf { !sync.busy }?.let { Warning(it) }
            val code: @Composable (ChosenServer) -> Unit = { server ->
                Text("On your phone, open Settings and tap \"Add a ride-only tablet\". Enter the code here.")
                Text("The app closes when it is done. Open it again to ride.")
                CodeEntry(device.busy) { actions.enroll(server, it) }
            }
            // A tablet that was in use stays with its server, which was just compared with it.
            val now = sync.address
            if (now != null) code(ChosenServer(now, sync.certificate)) else ServerChoice(sync, syncActions, connected = {}, login = code)
        }
    }
}

@Composable
fun CodeEntry(busy: Boolean, enroll: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    // Not saveable: Android would write it to disk.
    var code by remember { mutableStateOf("") }
    PadField("Code", code.chunked(4).joinToString(" "), selected = true) {}
    NumberPad(code, CODE_DIGITS) { code = it }
    Button({ enroll(code); code = "" }, enabled = code.length == CODE_DIGITS && !busy) { Text(if (busy) "Connecting" else "Connect") }
}

/** Erases this device, for example before giving it away (SYS-24). The same screen on both kinds of device. */
@Composable
fun EraseScreen(device: DeviceUi, actions: DeviceActions, hasServer: Boolean, back: () -> Unit) = Page("Erase this device", back) {
    DisposableEffect(Unit) { onDispose { actions.leaveErase() } }
    val check = device.eraseCheck
    // Each new answer asks again.
    var unchecked by remember(check, device.message, hasServer) { mutableStateOf(false) }
    Text("This removes everything that Opeka has on this device: workouts, plan, values, settings and the login. The app closes and then starts as new.")
    Text(if (hasServer) "What is on your server and other devices stays." else "This device has no server, so its data is nowhere else, unless you saved a backup.")
    device.message?.let { Warning(it) }
    if (check is Check.Blocked) Warning(check.text())
    if (check is Check.Safe) {
        Text(check.text())
        Button({ actions.erase(true) }, enabled = !device.busy) { Text("Erase this device now") }
        return@Page
    }
    if (hasServer) {
        Dim("First, Opeka compares everything here with the server, which also makes a backup. Nothing is removed yet.")
        Button(actions.checkErase, enabled = !device.busy) { Text(if (device.busy) "Checking" else if (check == null && device.message == null) "Check this device" else "Check again") }
    }
    // Without the check there is a second, clear confirmation.
    val maySkip = !hasServer || check != null || device.message != null
    if (maySkip && !unchecked) OutlinedButton({ unchecked = true }, enabled = !device.busy) { Text("Erase without a check") }
    if (maySkip && unchecked) {
        Warning("Workouts and values that are only on this device are lost for good. Nobody can bring them back.")
        Button({ actions.erase(false) }, enabled = !device.busy) { Text("Lose them and erase this device") }
        OutlinedButton({ unchecked = false }) { Text("Cancel") }
    }
}

private fun counted(count: Int, one: String, more: String) = "$count ${if (count == 1) one else more}"

private fun Check.Safe.text(): String {
    if (rides + records == 0) return "Nothing on this device is missing on the server."
    val parts = listOfNotNull(
        counted(rides, "ride", "rides").takeIf { rides > 0 },
        counted(records, "other entry", "other entries").takeIf { records > 0 },
    )
    return "Everything is safe. On the server and in a backup: ${parts.joinToString(" and ")}."
}

fun Check.Blocked.text(): String = when (obstacle) {
    Obstacle.UNFINISHED_RIDE -> "There is an unfinished ride. Resume it or save it first."
    Obstacle.NOT_CONNECTED -> "This device has data that was never sent to a server."
    Obstacle.DECLINED -> "Only on this device: ${counted(count, "ride", "rides")} that you chose not to upload. They would be lost."
    Obstacle.UNSENT -> "Not on the server yet: ${counted(count, "entry", "entries")}. Sync first."
    Obstacle.NOT_BACKED_UP -> "On the server, but not in a backup yet: ${counted(count, "ride", "rides")}. The server makes a backup every night, so check again tomorrow."
    Obstacle.DIFFERENT -> "Not the same on the server: ${counted(count, "entry", "entries")}. Nothing was removed. Sync both devices, then check again."
}
