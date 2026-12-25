package app.opeka.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
        Text("First the app syncs, compares everything on this tablet with the server and makes a backup. Nothing is removed yet.")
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
            Text("Everything is safe: ${check.rides} rides and ${check.records} other entries are the same on the server, and a new backup has them.")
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

private fun Check.Blocked.text(): String = when (obstacle) {
    Obstacle.UNFINISHED_RIDE -> "There is an unfinished ride. Resume it or save it first."
    Obstacle.NOT_CONNECTED -> "This tablet has data that was never sent. Connect it to the server first."
    Obstacle.DECLINED -> "$count rides are only on this tablet, because you chose not to upload them. They would be lost."
    Obstacle.UNSENT -> "$count entries are not on the server yet. Sync first."
    Obstacle.DIFFERENT -> "$count entries are not the same on the server. Nothing was removed. Sync both devices, then check again."
}
