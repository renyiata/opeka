package app.opeka.mobile.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import app.opeka.mobile.data.BackupFile
import app.opeka.mobile.data.Settings
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BackupUi(val busy: Boolean = false, val message: String? = null, val last: LocalDate? = null)

class BackupActions(
    val save: (file: Uri, password: String) -> Unit = { _, _ -> },
    val restore: (file: Uri, password: String) -> Unit = { _, _ -> },
)

/** Writes and restores backup files (SYS-23). */
class BackupViewModel(app: Application) : AndroidViewModel(app) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val backup = BackupFile(app)

    private val mutableUi = MutableStateFlow(BackupUi())
    val ui: StateFlow<BackupUi> = mutableUi

    /** True once a backup waits to be used. The app then has to start again. */
    val restart = MutableStateFlow(false)

    init {
        scope.launch { Settings(app).lastBackup.collect { day -> mutableUi.update { it.copy(last = day?.let(LocalDate::parse)) } } }
    }

    fun save(file: Uri, password: String) = busy("Backup saved and checked.") { backup.save(file, password.toCharArray()) }

    fun restore(file: Uri, password: String) = busy(null) {
        backup.restore(file, password.toCharArray())
        restart.value = true
    }

    override fun onCleared() = scope.cancel()

    private fun busy(done: String?, action: suspend () -> Unit) {
        if (mutableUi.value.busy) return
        mutableUi.update { it.copy(busy = true, message = null) }
        scope.launch {
            val message = try {
                withContext(Dispatchers.IO) { action() }
                done
            } catch (e: BackupFile.Failed) {
                e.problem.text()
            }
            mutableUi.update { it.copy(busy = false, message = message) }
        }
    }
}

private fun BackupFile.Problem.text() = when (this) {
    BackupFile.Problem.HAS_SERVER -> "This device uses a server, which makes the backups."
    BackupFile.Problem.NOT_EMPTY -> "This device already has data. A backup can only be restored on an empty one."
    BackupFile.Problem.NO_ACCESS -> "The file could not be read or written. Check the free space, or choose another place."
    BackupFile.Problem.NOT_A_BACKUP -> "This file is not an Opeka backup."
    BackupFile.Problem.TOO_NEW -> "This backup is from a newer version of Opeka. Update the app first."
    BackupFile.Problem.WRONG_PASSWORD -> "Wrong password, or the file is damaged."
    BackupFile.Problem.DAMAGED -> "The backup is damaged and was not used."
}
