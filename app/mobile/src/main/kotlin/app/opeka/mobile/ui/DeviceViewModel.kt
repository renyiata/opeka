package app.opeka.mobile.ui

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.Settings
import app.opeka.mobile.sync.KeystoreCipher
import app.opeka.mobile.sync.RideOnlySwitch
import app.opeka.mobile.sync.ChosenServer
import app.opeka.mobile.sync.ServerApi
import app.opeka.mobile.sync.ServerSettings
import app.opeka.mobile.sync.SyncException
import app.opeka.mobile.sync.SyncProblem
import app.opeka.mobile.sync.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DeviceUi(
    /** The code for the tablet, while it works (SYS-19). It is never saved. */
    val code: String? = null,
    /** What the check of this device found. Null until it ran (SYS-20). */
    val check: RideOnlySwitch.Check? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

class DeviceActions(
    val newCode: () -> Unit = {},
    val forgetCode: () -> Unit = {},
    val check: () -> Unit = {},
    val uploadDeclined: () -> Unit = {},
    /** Call this only after a safe check and with the user's agreement. */
    val enroll: (server: ChosenServer, code: String) -> Unit = { _, _ -> },
)

/** What a device may do: making this one ride-only, or a code for another (SYS-18 to SYS-20). */
class DeviceViewModel(app: Application) : AndroidViewModel(app) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val switch by lazy { SyncWorker.defaultSwitch(app) }

    private val mutableUi = MutableStateFlow(DeviceUi())
    val ui: StateFlow<DeviceUi> = mutableUi

    /** True once this device became ride-only. The app then has to start again, without the old data. */
    val restart = MutableStateFlow(false)

    fun newCode() = busy {
        val server = ServerSettings(Settings(getApplication()), KeystoreCipher).current() ?: throw SyncException(SyncProblem.LOGIN)
        val made = ServerApi().newCode(server)
        mutableUi.update { it.copy(code = made.code) }
        scope.launch {
            delay(made.validS * 1000L)
            mutableUi.update { if (it.code == made.code) it.copy(code = null) else it }
        }
    }

    fun forgetCode() = mutableUi.update { it.copy(code = null, message = null) }

    fun check() = busy {
        val found = switch.check()
        mutableUi.update { it.copy(check = found) }
    }

    fun uploadDeclined() = busy {
        switch.uploadDeclined()
        val found = switch.check()
        mutableUi.update { it.copy(check = found) }
    }

    fun enroll(server: ChosenServer, code: String) = busy {
        if (RideDatabase.isRideOnly(getApplication())) {
            SyncWorker.newRideOnlySync(getApplication()).enroll(server, code, Build.MODEL)
            SyncWorker.regularly(getApplication())
            SyncWorker.syncNow(getApplication())
            return@busy
        }
        val blocked = switch.enroll(server, code, Build.MODEL)
        if (blocked != null) mutableUi.update { it.copy(check = blocked) } else restart.value = true
    }

    override fun onCleared() = scope.cancel()

    private fun busy(action: suspend () -> Unit) {
        if (mutableUi.value.busy) return
        mutableUi.update { it.copy(busy = true, message = null) }
        scope.launch {
            val message = try {
                withContext(Dispatchers.IO) { action() }
                null
            } catch (e: SyncException) {
                e.problem.text()
            }
            mutableUi.update { it.copy(busy = false, message = message) }
        }
    }
}
