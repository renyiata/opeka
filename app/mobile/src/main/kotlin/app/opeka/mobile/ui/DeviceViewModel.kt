package app.opeka.mobile.ui

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.Settings
import app.opeka.mobile.sync.KeystoreCipher
import app.opeka.mobile.sync.RideOnlySwitch
import app.opeka.mobile.sync.RideOnlySync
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
    /** The same check, before erasing this device (SYS-24). */
    val eraseCheck: RideOnlySwitch.Check? = null,
    /** On a ride-only tablet: how many rides wait for the user to decide about another server (SYS-20). */
    val ridesForOther: Int? = null,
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
    /** The answer to [DeviceUi.ridesForOther]. */
    val sendToOther: (Boolean) -> Unit = {},
    val checkErase: () -> Unit = {},
    /** Not checked: only after the second confirmation. */
    val erase: (isChecked: Boolean) -> Unit = {},
    val leaveErase: () -> Unit = {},
)

/** What a device may do: making this one ride-only, or a code for another (SYS-18 to SYS-20). */
class DeviceViewModel(app: Application) : AndroidViewModel(app) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val switch by lazy { SyncWorker.defaultSwitch(app) }

    /** Only in memory: if the app stops before the user decided, the tablet stays with its server. */
    private var other: RideOnlySync.OtherServer? = null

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
            val found = SyncWorker.newRideOnlySync(getApplication()).enroll(server, code, Build.MODEL)
            other = found
            mutableUi.update { it.copy(ridesForOther = found?.rides) }
            if (found == null) syncRides()
            return@busy
        }
        val blocked = switch.enroll(server, code, Build.MODEL)
        if (blocked != null) mutableUi.update { it.copy(check = blocked) } else restart.value = true
    }

    /** What to do with the rides that were not sent to the server before. */
    fun sendToOther(send: Boolean) = busy {
        val found = other ?: return@busy
        val sync = SyncWorker.newRideOnlySync(getApplication())
        if (send) sync.use(found) else sync.cancel(found)
        other = null
        mutableUi.update { it.copy(ridesForOther = null) }
        if (send) syncRides()
    }

    private suspend fun syncRides() {
        SyncWorker.regularly(getApplication())
        SyncWorker.syncNow(getApplication())
    }

    fun checkErase() = busy {
        mutableUi.update { it.copy(eraseCheck = null) }
        val found = switchCheck()
        mutableUi.update { it.copy(eraseCheck = found) }
    }

    private suspend fun switchCheck() =
        if (RideDatabase.isRideOnly(getApplication())) SyncWorker.newRideOnlySync(getApplication()).check() else switch.check()

    fun erase(isChecked: Boolean) = busy {
        val blocked = SyncWorker.defaultServerChange(getApplication()).erase(isChecked)
        mutableUi.update { it.copy(eraseCheck = blocked) }
    }

    fun leaveErase() = mutableUi.update { it.copy(eraseCheck = null, message = null) }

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
