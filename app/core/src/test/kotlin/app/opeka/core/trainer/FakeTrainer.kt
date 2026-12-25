package app.opeka.core.trainer

import app.opeka.core.ftms.PowerRange
import app.opeka.core.guard.SafeTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A trainer that does what the test tells it to and records every command it receives.
 *
 * Commands succeed unless a result is queued in [nextResults]. The fake answers at once,
 * so it does not model the Bluetooth queue.
 */
class FakeTrainer(var powerRange: PowerRange? = PowerRange.DEFAULT) : Trainer {
    sealed interface Command {
        data object Start : Command

        data class Target(val watts: Int, val isRelease: Boolean) : Command

        data object Stop : Command
    }

    private val mutableConnection = MutableStateFlow<TrainerConnection>(TrainerConnection.Disconnected)
    private val mutableEvents = MutableSharedFlow<TrainerEvent>(extraBufferCapacity = 64)

    override val connection: StateFlow<TrainerConnection> = mutableConnection
    override val events: Flow<TrainerEvent> = mutableEvents

    /** Commands that reached the trainer, in order. */
    val received = mutableListOf<Command>()

    /** Results for the next commands. Success when empty. */
    val nextResults = ArrayDeque<CommandResult>()

    /** While false, [connect] fails, like an unplugged trainer. */
    var reachable = true

    /** While true, [connect] ends without control, like when another app has it. */
    var refuseControl = false

    var connectAttempts = 0
        private set

    override suspend fun connect() {
        connectAttempts++
        mutableConnection.value = when {
            !reachable -> TrainerConnection.Disconnected
            refuseControl -> TrainerConnection.ControlRefused
            else -> TrainerConnection.Ready(powerRange)
        }
    }

    override suspend fun start() = receive(Command.Start)

    override suspend fun setTarget(target: SafeTarget) = receive(Command.Target(target.watts, target.isRelease))

    override suspend fun stop() = receive(Command.Stop)

    override suspend fun disconnect() {
        mutableConnection.value = TrainerConnection.Disconnected
    }

    /** Sends one bike-data packet. A null field is left out of the packet. */
    suspend fun sendData(cadenceRpm: Double? = null, powerWatts: Int? = null) {
        val flags = 0x01 or (if (cadenceRpm != null) 0x04 else 0) or (if (powerWatts != null) 0x40 else 0)
        val fields = listOfNotNull(flags, cadenceRpm?.let { (it * 2).toInt() }, powerWatts)
        val packet = fields.flatMap { listOf(it.toByte(), (it shr 8).toByte()) }.toByteArray()
        mutableEvents.emit(TrainerEvent.BikeData(packet))
    }

    suspend fun loseControl() = mutableEvents.emit(TrainerEvent.ControlLost)

    /** Drops the link without warning. Set [reachable] to false to stop it from reconnecting. */
    fun dropLink() {
        mutableConnection.value = TrainerConnection.Disconnected
    }

    private fun receive(command: Command): CommandResult {
        if (mutableConnection.value !is TrainerConnection.Ready) return CommandResult.NOT_CONNECTED
        received += command
        return nextResults.removeFirstOrNull() ?: CommandResult.SUCCESS
    }
}
