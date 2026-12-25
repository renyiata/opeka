package app.opeka.core.trainer

import app.opeka.core.ftms.PowerRange
import app.opeka.core.guard.SafeTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * A smart trainer. The Android app implements this over Bluetooth; tests use a fake.
 *
 * The implementation sends one command at a time and handles replies, timeouts and retries
 * (docs/trainer.md section 3). A command returns its final result and does not throw when the link fails.
 */
interface Trainer {
    val connection: StateFlow<TrainerConnection>

    val events: Flow<TrainerEvent>

    /** Connects and completes the setup in docs/trainer.md section 2, up to being given control. */
    suspend fun connect()

    suspend fun start(): CommandResult

    /**
     * Sends a target. A release replaces any target still waiting and goes to the front of the queue;
     * a command already in flight finishes first. Any other target replaces only an older waiting target
     * that is not a release.
     */
    suspend fun setTarget(target: SafeTarget): CommandResult

    suspend fun stop(): CommandResult

    suspend fun disconnect()
}

sealed interface TrainerConnection {
    data object Disconnected : TrainerConnection

    data object Connecting : TrainerConnection

    /**
     * Connected with control. [powerRange] is null if the trainer's range can't be read, and
     * [supportsPowerTarget] is null if its feature list can't be read.
     */
    data class Ready(
        val powerRange: PowerRange?,
        val supportsPowerTarget: Boolean? = null,
    ) : TrainerConnection

    /** Connected, but another app has control. Tell the rider to close other training apps. */
    data object ControlRefused : TrainerConnection
}

sealed interface TrainerEvent {
    /** One raw Indoor Bike Data packet, to pass to ReadingsMerger. */
    class BikeData(val packet: ByteArray) : TrainerEvent

    /** The trainer took control away (`FF` in Machine Status). */
    data object ControlLost : TrainerEvent
}

enum class CommandResult {
    SUCCESS,
    NOT_SUPPORTED,
    INVALID_VALUE,
    FAILED,
    CONTROL_NOT_PERMITTED,
    NO_REPLY,
    NOT_CONNECTED,

    /** A release or a newer target took this target's place, so it was not sent or not retried. */
    REPLACED,
}
