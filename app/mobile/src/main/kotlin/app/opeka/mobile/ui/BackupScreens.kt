package app.opeka.mobile.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.opeka.core.backup.BackupCrypt
import java.time.LocalDate

private const val ANY_FILE = "application/octet-stream"

/** The backup in Settings, only without a server (SYS-23). */
@Composable
fun BackupSection(today: LocalDate, ui: BackupUi, save: (Uri, String) -> Unit) {
    // Not saveable: Android would write it to disk.
    val password = remember { TextFieldState() }
    val again = remember { TextFieldState() }
    var chosen by remember { mutableStateOf<String?>(null) }
    val create = rememberLauncherForActivityResult(CreateDocument(ANY_FILE)) { file ->
        val with = chosen
        chosen = null
        if (file != null && with != null) save(file, with)
    }
    SectionTitle("Backup")
    Text("Without a server, your data is only on this device. Save an encrypted file, and keep it somewhere else.")
    Dim(ui.last?.let { "Last backup: ${it.asLongText()}." } ?: "No backup yet.")
    OutlinedSecureTextField(password, label = { Text("Password for the file") })
    OutlinedSecureTextField(again, label = { Text("The same password again") })
    Dim("At least ${BackupCrypt.LEAST_PASSWORD_LENGTH} characters. Nobody can open the file without it, so write it down.")
    val typed = password.text.toString()
    if (again.text.isNotEmpty() && again.text.toString() != typed) Dim("The passwords differ.")
    Button(
        onClick = {
            chosen = typed
            password.clearText()
            again.clearText()
            create.launch("opeka-$today.backup")
        },
        enabled = !ui.busy && typed.length >= BackupCrypt.LEAST_PASSWORD_LENGTH && again.text.toString() == typed,
    ) { Text(if (ui.busy) "Saving" else "Save a backup") }
    ui.message?.let { Text(it) }
}

/** Restores a backup at the first start, so nothing on this device can be overwritten. */
@Composable
fun RestoreSection(ui: BackupUi, restore: (Uri, String) -> Unit) {
    val password = remember { TextFieldState() }
    var chosen by remember { mutableStateOf<String?>(null) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { file ->
        val with = chosen
        chosen = null
        if (file != null && with != null) restore(file, with)
    }
    Text("Enter the password of the file, then choose it. The app closes when it is done. Open it again to see your data.")
    OutlinedSecureTextField(password, label = { Text("Password of the file") })
    Button(
        onClick = {
            chosen = password.text.toString()
            open.launch(arrayOf("*/*"))
        },
        enabled = !ui.busy && password.text.isNotEmpty(),
    ) { Text(if (ui.busy) "Restoring" else "Choose the file") }
    ui.message?.let { Warning(it) }
}
