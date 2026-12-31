package app.opeka.mobile.ui

import android.app.Application
import android.database.SQLException
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import app.opeka.core.ride.RideEngine
import app.opeka.core.ride.RideState
import app.opeka.core.ride.TrainerProblem
import app.opeka.core.workout.Workout
import app.opeka.core.workout.FirstTest
import app.opeka.mobile.ble.SavedTrainer
import app.opeka.mobile.ble.TrainerDiagnostics
import app.opeka.mobile.ble.TrainerScanner
import app.opeka.mobile.data.FtpStore
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.RideStore
import app.opeka.mobile.data.Settings
import app.opeka.mobile.data.UnfinishedRide
import app.opeka.mobile.ride.RideService
import app.opeka.mobile.sync.SyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RideUi(
    val ftpWatts: Int? = null,
    /** The FTP of the other device, while the user has to choose which one is right. */
    val otherFtp: Int? = null,
    /** The first start is over (UI-14). */
    val introduced: Boolean = false,
    /** The tour is still to come (UI-18). */
    val wantsTour: Boolean = false,
    val savedTrainer: SavedTrainer? = null,
    val scanning: Boolean = false,
    val found: List<SavedTrainer> = emptyList(),
    /** False until the settings have been read. */
    val settingsRead: Boolean = false,
    /** False until the database has said whether a ride was interrupted. */
    val ridesRead: Boolean = false,
    /** Also set during a ride. It means "interrupted" only while [ride] is null. */
    val unfinished: UnfinishedRide? = null,
    /** The ride being run. */
    val ride: RideState? = null,
    /** What that ride recorded so far. */
    val trace: List<TracePoint> = emptyList(),
    /** The ride that just ended, until the rider leaves the finish screen. */
    val finished: FinishedRide? = null,
    /** Raw values from the last ride since the app was opened. */
    val diagnostics: TrainerDiagnostics = TrainerDiagnostics(),
    val shortPackets: Int = 0,
    val message: String? = null,
) {
    val loaded get() = settingsRead && ridesRead
    val isFirstStart get() = ftpWatts == null && !introduced && unfinished == null
}

/** [problem] can mean that resistance is still high. */
data class FinishedRide(val id: String, val problem: TrainerProblem? = null)

/** Shows the ride that [RideService] owns and passes taps on to it. */
class RideViewModel(app: Application) : AndroidViewModel(app) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val settings = Settings(app)
    private val scanner = TrainerScanner(app)
    private val store = RideStore(RideDatabase.get(app).rides())
    private val ftp = FtpStore(settings, RideDatabase.get(app).sync())
    private var scan: Job? = null

    private val mutableUi = MutableStateFlow(RideUi())
    val ui: StateFlow<RideUi> = mutableUi

    init {
        scope.launch {
            combine(ftp.state, settings.introduced, ::Pair).collect { (state, introduced) ->
                mutableUi.update { it.copy(ftpWatts = state.watts, otherFtp = state.other, introduced = introduced, settingsRead = true) }
                if (ftp.settle(state)) SyncWorker.soon(getApplication())
            }
        }
        scope.launch { settings.wantsTour.collect { wants -> mutableUi.update { it.copy(wantsTour = wants) } } }
        scope.launch { settings.trainer.collect { saved -> mutableUi.update { it.copy(savedTrainer = saved) } } }
        scope.launch {
            store.unfinished.collect { found -> mutableUi.update { it.copy(unfinished = found, ridesRead = true) } }
        }
        scope.launch { watchRide() }
    }

    private suspend fun watchRide() {
        var previous: RideService.ActiveRide? = null
        RideService.active.collectLatest { active ->
            // Read directly: the last state may have been skipped when the ride went away.
            previous?.let { ended ->
                val last = ended.engine.state.value
                val finished = if (last.started) FinishedRide(ended.engine.rideId, last.problem) else null
                mutableUi.update { it.copy(ride = null, trace = emptyList(), finished = finished) }
            }
            previous = active
            if (active == null) return@collectLatest
            coroutineScope {
                launch { active.engine.state.collect { state -> mutableUi.update { it.copy(ride = state, shortPackets = state.shortPackets) } } }
                launch { followTrace(active.engine) }
                launch { active.trainer.diagnostics.collect { raw -> mutableUi.update { it.copy(diagnostics = raw) } } }
            }
        }
    }

    /** Reads what was saved, so the graph is whole again after the app was closed. Only for display. */
    private suspend fun followTrace(engine: RideEngine) {
        var last = -1L
        engine.state.map { it.workoutMs / 1000 }.distinctUntilChanged().conflate().collect {
            val new = try {
                RideDatabase.get(getApplication()).rides().samplesAfter(engine.rideId, last)
            } catch (_: SQLException) {
                return@collect // The ride continues, and the next second tries again.
            }
            if (new.isEmpty()) return@collect
            last = new.last().seq
            mutableUi.update { ui -> ui.copy(trace = ui.trace + new.mapNotNull(TracePoint::of)) }
        }
    }

    fun hasPermissions() = scanner.hasPermissions()

    fun permissionsRefused() = show("Opeka needs the Nearby devices permission to reach the trainer.")

    fun saveFtp(watts: Int) {
        scope.launch {
            ftp.save(watts)
            SyncWorker.soon(getApplication())
        }
    }

    fun leaveFirstStart(withTour: Boolean) {
        scope.launch { settings.setIntroduced(withTour, isNew = true) }
    }

    fun wantTour(wants: Boolean) {
        scope.launch { settings.setWantsTour(wants) }
    }

    fun useOtherFtp() {
        scope.launch { ftp.useOther() }
    }

    fun startScan() {
        if (scan?.isActive == true || !bluetoothReady()) return
        mutableUi.update { it.copy(scanning = true, found = emptyList(), message = null) }
        scan = scope.launch {
            try {
                scanner.scan().collect { trainer ->
                    mutableUi.update { ui ->
                        ui.copy(found = ui.found.filter { it.address != trainer.address } + trainer)
                    }
                }
                show("The scan could not start. Turn Bluetooth off and on, then try again.")
            } finally {
                mutableUi.update { it.copy(scanning = false) }
            }
        }
    }

    fun stopScan() {
        scan?.cancel()
    }

    fun choose(trainer: SavedTrainer) {
        stopScan()
        mutableUi.update { it.copy(found = emptyList()) }
        scope.launch { settings.setTrainer(trainer) }
    }

    /** Rides the custom workout with this ID. */
    fun startWorkout(customId: String, firstTest: FirstTest? = null) {
        val ui = ui.value
        if (!ui.loaded || ui.unfinished != null || ui.savedTrainer == null) return
        launchService(RideService.startIntent(getApplication(), customId, firstTest))
    }

    fun resumeUnfinished() {
        val ride = ui.value.unfinished ?: return
        if (ui.value.savedTrainer == null) {
            show("Choose a trainer first.")
            return
        }
        scope.launch {
            if (store.resumePoint(ride.id) == null) {
                show("This ride can't be resumed. Everything recorded is safe: tap Finish and save.")
            } else {
                launchService(RideService.resumeIntent(getApplication(), ride.id))
            }
        }
    }

    fun finishUnfinished() {
        val ride = ui.value.unfinished ?: return
        // The ride in progress is also unfinished, but only the engine may end that one.
        if (RideService.active.value != null) return
        scope.launch {
            store.finishInterrupted(ride.id)
            SyncWorker.soon(getApplication())
            mutableUi.update { it.copy(message = null, finished = FinishedRide(ride.id)) }
        }
    }

    fun leaveFinish() = mutableUi.update { it.copy(finished = null) }

    /** Runs [action] on the ride in progress, if there is one. */
    fun onRide(action: RideEngine.() -> Unit) {
        RideService.active.value?.engine?.action()
    }

    override fun onCleared() = scope.cancel()

    private fun launchService(intent: Intent) {
        if (!bluetoothReady()) return
        stopScan()
        mutableUi.update { it.copy(message = null, finished = null) }
        getApplication<Application>().startForegroundService(intent)
    }

    private fun bluetoothReady(): Boolean {
        if (!scanner.isBluetoothOn) show("Bluetooth is off. Turn it on and try again.")
        return scanner.isBluetoothOn
    }

    private fun show(message: String?) = mutableUi.update { it.copy(message = message) }
}
