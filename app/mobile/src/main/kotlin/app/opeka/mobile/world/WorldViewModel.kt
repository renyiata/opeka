package app.opeka.mobile.world

import android.app.Application
import android.database.SQLException
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import app.opeka.core.route.OnTarget
import app.opeka.core.route.RouteGenerator
import app.opeka.core.route.TimeOfDay
import app.opeka.core.route.ViewPreset
import app.opeka.core.route.ViewSetup
import app.opeka.core.route.ViewToggle
import app.opeka.core.route.Weather
import app.opeka.core.route.WorldLook
import app.opeka.core.route.WorldTheme
import app.opeka.mobile.data.RideDatabase
import app.opeka.mobile.data.RideWorldRow
import app.opeka.mobile.data.Settings
import app.opeka.mobile.ride.RideService
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WorldUi(
    /** Null without a ride, and until the settings and the saved world are read. */
    val world: RideWorldRow? = null,
    /** On for every new ride, then the user's choice until its end (VIEW-1). */
    val wanted: Boolean = false,
    /** It stopped during this ride. */
    val failed: Boolean = false,
    val notice: String? = null,
    /** Runs in both views, so the glow is already right when 3D comes back (VIEW-10). */
    val onTarget: OnTarget = OnTarget(),
    /** Null where there is no 3D view (VIEW-1). */
    val setup: ViewSetup? = null,
) {
    val isOn get() = world != null && wanted && !failed
    val look: WorldLook
        get() {
            val theme = WorldTheme.of(world?.theme)
            return WorldLook(
                theme,
                world?.let { TimeOfDay.of(it.time) }?.takeIf { it in theme.times } ?: theme.times.first(),
                world?.let { Weather.of(it.weather) }?.takeIf { it in theme.weathers } ?: theme.weathers.first(),
                setup = setup ?: ViewSetup(ViewPreset.HIGH),
            )
        }
}

/** Whether a ride is shown in 3D, and in which world (VIEW-1, VIEW-4, VIEW-13). It can't change anything about the ride. */
class WorldViewModel(app: Application) : AndroidViewModel(app) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val settings = Settings(app)

    private val mutableUi = MutableStateFlow(WorldUi())
    val ui: StateFlow<WorldUi> = mutableUi

    init {
        // A phone has no 3D view (VIEW-1).
        if (app.resources.configuration.smallestScreenWidthDp >= 600) follow()
    }

    private fun follow() {
        val usual = ViewPreset.defaultFor(getApplication<Application>().resources.configuration.smallestScreenWidthDp)
        scope.launch {
            combine(settings.viewPreset, settings.viewOff) { preset, off -> ViewSetup(preset ?: usual, off) }.collect { setup -> mutableUi.update { it.copy(setup = setup) } }
        }
        if (RideService.active.value == null) WebViewStart.begin(getApplication())
        scope.launch {
            // While a ride goes on, only the screen was closed, not the app.
            var isAfterCrash = false
            if (RideService.active.value == null && settings.turnWorldOffAfterCrash()) {
                isAfterCrash = true
                mutableUi.update { it.copy(notice = "The app closed during the 3D view, so this is the standard view.") }
            }
            launch { settings.wantsWorld.collect { wanted -> mutableUi.update { it.copy(wanted = wanted) } } }
            RideService.active.collectLatest { active ->
                if (active == null) {
                    // A notice from the start of the app waits for its ride.
                    mutableUi.update { if (it.world == null) it else WorldUi(wanted = it.wanted, setup = it.setup) }
                    return@collectLatest
                }
                val rideId = active.engine.rideId
                val saved = saved(rideId)
                // After a crash the first ride stays on the standard screen, or a broken 3D view could prevent every
                // ride. Once per ride: reopening the screen before the world is saved must not undo the user's choice.
                val isNew = saved == null && rideId != lastRideId
                lastRideId = rideId
                if (isNew && !isAfterCrash) settings.setWantsWorld(true)
                isAfterCrash = false
                val onTarget = OnTarget()
                launch { active.engine.state.collect { onTarget.isOn(it, SystemClock.elapsedRealtime()) } }
                mutableUi.update { it.copy(world = saved ?: newWorld(rideId), failed = false, onTarget = onTarget) }
                active.engine.state.first { it.started }
                if (saved == null) {
                    mutableUi.value.world?.let {
                        save(it)
                        settings.setLastTheme(it.theme)
                    }
                }
            }
        }
    }

    fun turn(on: Boolean) {
        mutableUi.update { it.copy(wanted = on, failed = false, notice = null) }
        lasting.launch {
            settings.setWantsWorld(on)
            if (!on) settings.markWorldShown(false)
        }
    }

    fun choosePreset(preset: ViewPreset) {
        lasting.launch { settings.setViewPreset(preset) }
    }

    fun turnPart(toggle: ViewToggle, on: Boolean) {
        lasting.launch { settings.setViewOff(toggle, !on) }
    }

    /**
     * Works only before the start (VIEW-11, VIEW-12). A time or weather that the theme doesn't have becomes its first.
     */
    fun choose(theme: WorldTheme, time: TimeOfDay, weather: Weather) {
        if (RideService.active.value?.engine?.state?.value?.started != false) return
        val times = theme.times
        val weathers = theme.weathers
        mutableUi.update {
            it.copy(
                world = it.world?.copy(
                    theme = theme.wire,
                    time = (if (time in times) time else times.first()).wire,
                    weather = (if (weather in weathers) weather else weathers.first()).wire,
                ),
            )
        }
    }

    fun stopped() {
        mutableUi.update { it.copy(failed = true, notice = "The 3D view stopped. Your ride continues.") }
        lasting.launch { settings.markWorldShown(false) }
    }

    /** Notes that 3D is on. It stays noted in the background too, until 3D is off again or the ride has ended (VIEW-4). */
    suspend fun mark() {
        lasting.launch {
            settings.markWorldShown(true)
            if (rideEnd?.isActive != true) {
                rideEnd = lasting.launch {
                    RideService.active.first { it == null }
                    settings.markWorldShown(false)
                }
            }
        }.join()
    }

    override fun onCleared() = scope.cancel()

    private suspend fun newWorld(rideId: String): RideWorldRow {
        val theme = WorldTheme.next(settings.lastTheme.first(), Random)
        return RideWorldRow(rideId, theme.wire, theme.times.random().wire, theme.weathers.random().wire, Random.nextInt(), RouteGenerator.VERSION)
    }

    // Without a saved world the ride only gets other bends after a restart.

    private suspend fun saved(rideId: String) = try {
        RideDatabase.get(getApplication()).rides().world(rideId)
    } catch (_: SQLException) {
        null
    }

    private suspend fun save(world: RideWorldRow) = try {
        RideDatabase.get(getApplication()).rides().saveWorld(world)
    } catch (_: SQLException) {
        Unit
    }

    private companion object {
        /**
         * Continues after the screen is closed, or a normal end would look like a crash. One at a time, so the notes
         * stay in order, and never on the main thread.
         */
        val lasting = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        var rideEnd: Job? = null

        /** The last ride that a screen of this process has seen. Only for the main thread. */
        var lastRideId: String? = null
    }
}
