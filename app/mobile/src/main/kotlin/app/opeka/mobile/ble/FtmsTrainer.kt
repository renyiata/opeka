package app.opeka.mobile.ble

import app.opeka.core.ftms.ControlCommand
import app.opeka.core.ftms.ControlReply
import app.opeka.core.ftms.MachineFeatures
import app.opeka.core.ftms.PowerRange
import app.opeka.core.ftms.ReplyResult
import app.opeka.core.ftms.isControlLost
import app.opeka.core.guard.SafeTarget
import app.opeka.core.trainer.CommandResult
import app.opeka.core.trainer.Trainer
import app.opeka.core.trainer.TrainerConnection
import app.opeka.core.trainer.TrainerEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Speaks FTMS over a [GattLink]: setup, one command at a time, replies and retries
 * (docs/trainer.md sections 2 and 3). It does not reconnect by itself; see `keepConnected`.
 *
 * [scope] must use a single thread, and every function must be called from it.
 */
class FtmsTrainer(
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val newLink: () -> GattLink,
) : Trainer {
    private class Waiting(val command: ControlCommand) {
        val result = CompletableDeferred<CommandResult>()
        val isTarget get() = command is ControlCommand.SetTargetPower
        val isRelease get() = command is ControlCommand.SetTargetPower && command.target.isRelease
    }

    private class Session(val link: GattLink) {
        val replies = Channel<ControlReply>(Channel.UNLIMITED)
        val queue = ArrayDeque<Waiting>()
        val wake = Channel<Unit>(Channel.CONFLATED)
        var reader: Job? = null
        var worker: Job? = null
    }

    private val mutableConnection = MutableStateFlow<TrainerConnection>(TrainerConnection.Disconnected)
    private val mutableEvents = MutableSharedFlow<TrainerEvent>(extraBufferCapacity = 64)
    private val mutableDiagnostics = MutableStateFlow(TrainerDiagnostics())

    override val connection: StateFlow<TrainerConnection> = mutableConnection
    override val events: Flow<TrainerEvent> = mutableEvents
    val diagnostics: StateFlow<TrainerDiagnostics> = mutableDiagnostics

    private var session: Session? = null

    override suspend fun connect() {
        session?.let(::end)
        val current = Session(newLink())
        session = current
        mutableConnection.value = TrainerConnection.Connecting
        val result = try {
            setUp(current)
        } catch (e: CancellationException) {
            end(current)
            throw e
        }
        if (session !== current) return
        if (result == null) {
            end(current)
            return
        }
        mutableConnection.value = result
        current.worker = scope.launch { work(current) }
    }

    override suspend fun start() = submit(ControlCommand.StartOrResume)

    override suspend fun setTarget(target: SafeTarget) = submit(ControlCommand.SetTargetPower(target))

    override suspend fun stop() = submit(ControlCommand.Stop)

    override suspend fun disconnect() {
        session?.let(::end)
    }

    /** The order matters and is given in docs/trainer.md section 2. Returns null if the link failed. */
    private suspend fun setUp(current: Session): TrainerConnection? {
        val link = current.link
        if (withTimeoutOrNull(CONNECT_TIMEOUT_MS) { link.open() } != true) return null
        val feature = link.read(Ftms.FEATURE)
        val range = link.read(Ftms.POWER_RANGE)
        mutableDiagnostics.value = mutableDiagnostics.value.copy(feature = feature, powerRange = range)

        current.reader = scope.launch(start = CoroutineStart.UNDISPATCHED) { readNotifications(current) }
        if (!link.subscribe(Ftms.CONTROL_POINT, indications = true)) return null
        if (!link.subscribe(Ftms.BIKE_DATA, indications = false)) return null
        // Without Machine Status the app still works: lost control shows up in the next reply.
        link.subscribe(Ftms.MACHINE_STATUS, indications = false)

        return when (perform(current, Waiting(ControlCommand.RequestControl))) {
            CommandResult.SUCCESS -> TrainerConnection.Ready(
                powerRange = range?.let(PowerRange::parse),
                supportsPowerTarget = feature?.let(MachineFeatures::parse)?.supportsPowerTarget,
            )
            CommandResult.NO_REPLY, CommandResult.NOT_CONNECTED -> null
            else -> TrainerConnection.ControlRefused
        }
    }

    private suspend fun readNotifications(current: Session) {
        for (notification in current.link.notifications) {
            when (notification.characteristic) {
                Ftms.CONTROL_POINT -> ControlReply.parse(notification.value)?.let { current.replies.trySend(it) }
                Ftms.BIKE_DATA -> {
                    capture(notification.value)
                    mutableEvents.emit(TrainerEvent.BikeData(notification.value))
                }
                Ftms.MACHINE_STATUS -> if (isControlLost(notification.value)) onControlLost(current)
            }
        }
        end(current)
    }

    private fun capture(packet: ByteArray) {
        val current = mutableDiagnostics.value
        if (current.packets.size < TrainerDiagnostics.PACKETS_KEPT) {
            mutableDiagnostics.value =
                current.copy(packets = current.packets + TrainerDiagnostics.Packet(nowMs(), packet))
        }
    }

    /** Asks for control back once. If that is refused, the state says so. */
    private suspend fun onControlLost(current: Session) {
        if (mutableConnection.value !is TrainerConnection.Ready) return
        if (current.queue.none { it.command == ControlCommand.RequestControl }) {
            current.queue.addFirst(Waiting(ControlCommand.RequestControl))
            current.wake.trySend(Unit)
        }
        mutableEvents.emit(TrainerEvent.ControlLost)
    }

    private suspend fun submit(command: ControlCommand): CommandResult {
        val current = session
        when (mutableConnection.value) {
            is TrainerConnection.Ready -> Unit
            TrainerConnection.ControlRefused -> return CommandResult.CONTROL_NOT_PERMITTED
            else -> return CommandResult.NOT_CONNECTED
        }
        if (current == null) return CommandResult.NOT_CONNECTED

        val waiting = Waiting(command)
        if (waiting.isTarget) {
            // An older target is out of date. Only a newer release may replace a waiting release.
            val outdated = current.queue.filter { it.isTarget && (waiting.isRelease || !it.isRelease) }
            current.queue.removeAll(outdated)
            outdated.forEach { it.result.complete(CommandResult.REPLACED) }
        }
        if (waiting.isRelease) current.queue.addFirst(waiting) else current.queue.addLast(waiting)
        current.wake.trySend(Unit)
        return waiting.result.await()
    }

    private suspend fun work(current: Session) {
        while (true) {
            val next = current.queue.removeFirstOrNull()
            if (next == null) {
                current.wake.receive()
                continue
            }
            try {
                val result = perform(current, next)
                next.result.complete(result)
                when (result) {
                    // The trainer has stopped answering, so start over with a new connection.
                    CommandResult.NO_REPLY -> end(current)
                    CommandResult.CONTROL_NOT_PERMITTED -> refuse(current)
                    CommandResult.SUCCESS, CommandResult.REPLACED, CommandResult.NOT_CONNECTED -> Unit
                    else -> if (next.command == ControlCommand.RequestControl) refuse(current)
                }
            } finally {
                next.result.complete(CommandResult.NOT_CONNECTED)
            }
        }
    }

    private fun refuse(current: Session) {
        if (session !== current) return
        mutableConnection.value = TrainerConnection.ControlRefused
        current.queue.forEach { it.result.complete(CommandResult.CONTROL_NOT_PERMITTED) }
        current.queue.clear()
    }

    /** Sends one command, with the retries from docs/trainer.md section 3. */
    private suspend fun perform(current: Session, waiting: Waiting): CommandResult {
        val first = exchange(current, waiting.command)
        return when (first) {
            CommandResult.FAILED, CommandResult.NO_REPLY -> {
                val releaseWaits = current.queue.any { it.isRelease }
                // Repeating a higher target now would delay the release.
                if (waiting.isTarget && releaseWaits) return CommandResult.REPLACED
                exchange(current, waiting.command)
            }
            CommandResult.CONTROL_NOT_PERMITTED -> {
                if (waiting.command == ControlCommand.RequestControl) return first
                when (val control = exchange(current, ControlCommand.RequestControl)) {
                    CommandResult.SUCCESS -> exchange(current, waiting.command)
                    CommandResult.NO_REPLY, CommandResult.NOT_CONNECTED -> control
                    else -> CommandResult.CONTROL_NOT_PERMITTED
                }
            }
            else -> first
        }
    }

    private suspend fun exchange(current: Session, command: ControlCommand): CommandResult {
        // A late reply to an earlier command must not count as the answer to this one.
        do {
            val late = current.replies.tryReceive()
        } while (late.isSuccess)
        val sentAtMs = nowMs()
        val result = withTimeoutOrNull(REPLY_TIMEOUT_MS) {
            if (!current.link.write(Ftms.CONTROL_POINT, command.encode())) return@withTimeoutOrNull null
            var reply: ControlReply
            do {
                reply = current.replies.receiveCatching().getOrNull()
                    ?: return@withTimeoutOrNull CommandResult.NOT_CONNECTED
            } while (!reply.answers(command))
            reply.result.toCommandResult()
        }
        if (result != null && result != CommandResult.NOT_CONNECTED) {
            val tookMs = nowMs() - sentAtMs
            val before = mutableDiagnostics.value
            mutableDiagnostics.value = before.copy(
                lastReplyMs = tookMs,
                slowestReplyMs = maxOf(tookMs, before.slowestReplyMs ?: 0),
            )
        }
        return result ?: CommandResult.NO_REPLY
    }

    /** Closes this connection and answers everything still waiting. */
    private fun end(ending: Session) {
        if (session === ending) {
            session = null
            mutableConnection.value = TrainerConnection.Disconnected
        }
        ending.replies.close()
        ending.queue.forEach { it.result.complete(CommandResult.NOT_CONNECTED) }
        ending.queue.clear()
        ending.link.close()
        ending.reader?.cancel()
        ending.worker?.cancel()
    }

    private fun ReplyResult.toCommandResult() = when (this) {
        ReplyResult.SUCCESS -> CommandResult.SUCCESS
        ReplyResult.NOT_SUPPORTED -> CommandResult.NOT_SUPPORTED
        ReplyResult.INVALID_VALUE -> CommandResult.INVALID_VALUE
        ReplyResult.FAILED -> CommandResult.FAILED
        ReplyResult.CONTROL_NOT_PERMITTED -> CommandResult.CONTROL_NOT_PERMITTED
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val REPLY_TIMEOUT_MS = 3_000L
    }
}
