package app.opeka.core.ride

import app.opeka.core.workout.Workout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * Where a ride is stored (RIDE-7). The app implements it with Room; tests use a fake.
 *
 * Each call saves everything it is given or throws and saves nothing. After an exception the same call
 * is made again, so saving the same thing twice must do no harm.
 */
interface RideLog {
    suspend fun start(ride: NewRide)

    suspend fun save(rideId: String, update: RideUpdate)

    suspend fun finish(rideId: String, end: RideEnd)
}

data class NewRide(
    val id: String,
    val workout: Workout,
    val ftpWatts: Int,
    val startedAtUnixMs: Long,
    val snapshot: RideSnapshot,
)

/** One second of a ride, with any events since the last update and the state needed to continue from here. */
data class RideUpdate(val sample: RideSample?, val events: List<RideEvent>, val snapshot: RideSnapshot)

/** Null means there was no fresh reading, never zero. */
data class RideSample(
    val seq: Long,
    /** Since the start of the ride, pauses included. */
    val tMs: Long,
    val workoutMs: Long,
    /** The target the trainer was last given. Null while it can't be given one. */
    val targetWatts: Int?,
    val powerWatts: Int?,
    val cadenceRpm: Double?,
    val speedMps: Double?,
    val state: RideStatus,
)

data class RideEvent(val id: String, val tMs: Long, val type: Type, val data: Map<String, String> = emptyMap()) {
    enum class Type {
        PAUSE,
        RESUME,
        SKIP,
        EXTEND,
        INTENSITY,
        CADENCE_RELEASE,

        /** The ramp of a test began or ended (TEST-1). */
        TEST_START,
        TEST_END,
        DISCONNECT,
        RECONNECT,
        CONTINUE_WITHOUT_TRAINER,

        /** The app stopped and the ride was resumed. No samples exist for the time in between. */
        APP_RESTART,
    }
}

/** The engine state saved with every sample. */
@Serializable
data class RideSnapshot(
    val position: WorkoutPosition,
    val intensityPercent: Int,
    val pause: Pause,
) {
    enum class Pause { NONE, AUTOMATIC, BY_RIDER }
}

data class RideEnd(val completed: Boolean, val endedAtUnixMs: Long, val reason: EndReason?)

/** Why a ride was cut short (LOG-6). */
enum class EndReason { TOO_HARD, PAIN, ILLNESS, TIME, EQUIPMENT }

/** An unfinished ride found when the app started. */
data class ResumePoint(
    val rideId: String,
    val workout: Workout,
    val ftpWatts: Int,
    val startedAtUnixMs: Long,
    val snapshot: RideSnapshot,
    /** Null if the app stopped before the first sample. */
    val lastSeq: Long?,
    val lastTMs: Long,
)

/**
 * Saves in order without holding up the ride. If saving fails, for example because storage is full, it keeps
 * everything and tries again until it works.
 */
internal class RideWriter(
    private val log: RideLog,
    scope: CoroutineScope,
    private val onFailing: (Boolean) -> Unit,
) {
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val worker: Job = scope.launch {
        for (write in queue) keepTrying(write)
    }

    fun start(ride: NewRide) = add { log.start(ride) }

    fun save(rideId: String, update: RideUpdate) = add { log.save(rideId, update) }

    fun finish(rideId: String, end: RideEnd) {
        add { log.finish(rideId, end) }
        queue.close()
    }

    /** Returns once everything has been saved. Call only after [finish]. */
    suspend fun awaitSaved() = worker.join()

    private fun add(write: suspend () -> Unit) {
        queue.trySend(write)
    }

    private suspend fun keepTrying(write: suspend () -> Unit) {
        while (true) {
            try {
                write()
                onFailing(false)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onFailing(true)
                delay(RETRY_MS)
            }
        }
    }

    private companion object {
        const val RETRY_MS = 1_000L
    }
}
