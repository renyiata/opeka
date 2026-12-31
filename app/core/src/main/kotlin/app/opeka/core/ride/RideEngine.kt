package app.opeka.core.ride

import app.opeka.core.ftms.PowerRange
import app.opeka.core.ftms.Readings
import app.opeka.core.ftms.ReadingsMerger
import app.opeka.core.guard.EaseIn
import app.opeka.core.guard.GuardResult
import app.opeka.core.guard.Intensity
import app.opeka.core.guard.SafeTarget
import app.opeka.core.guard.TargetGuard
import app.opeka.core.guard.TargetRequest
import app.opeka.core.ride.RideEvent.Type
import app.opeka.core.trainer.CommandResult
import app.opeka.core.trainer.Trainer
import app.opeka.core.trainer.TrainerConnection
import app.opeka.core.trainer.TrainerEvent
import app.opeka.core.uuidV7
import app.opeka.core.workout.Role
import app.opeka.core.workout.Workout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Runs one workout on the trainer and records it (docs/trainer.md section 8).
 *
 * Everything runs in [scope], which must use a single thread. Call the functions from that thread too.
 * [nowMs] must never go backwards; [unixMs] is the wall clock.
 */
class RideEngine private constructor(
    private val trainer: Trainer,
    private val workout: Workout,
    private val ftpWatts: Int,
    private val resumeFrom: ResumePoint?,
    log: RideLog,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val unixMs: () -> Long,
) {
    /** A new ride. It is recorded from the moment it starts. */
    constructor(
        trainer: Trainer,
        workout: Workout,
        ftpWatts: Int,
        log: RideLog,
        scope: CoroutineScope,
        nowMs: () -> Long,
        unixMs: () -> Long,
    ) : this(trainer, workout, workout.referenceWatts ?: ftpWatts, null, log, scope, nowMs, unixMs)

    /** Continues a ride after the app stopped (RIDE-7). It uses the FTP the ride started with. */
    constructor(
        trainer: Trainer,
        resumeFrom: ResumePoint,
        log: RideLog,
        scope: CoroutineScope,
        nowMs: () -> Long,
        unixMs: () -> Long,
    ) : this(trainer, resumeFrom.workout, resumeFrom.ftpWatts, resumeFrom, log, scope, nowMs, unixMs)

    private val mutableState = MutableStateFlow(RideState(workout.name, ftpWatts = ftpWatts, byFeel = workout.isByFeel, hasFtp = workout.referenceWatts == null))
    val state: StateFlow<RideState> = mutableState

    val rideId: String = resumeFrom?.rideId ?: uuidV7(unixMs()).toString()

    private val clock = WorkoutClock(workout.expand(), resumeFrom?.snapshot?.position)
    private val isTest = workout.isTest
    private val byFeel = workout.isByFeel
    private val intensities = if (byFeel) Intensity.BY_FEEL else Intensity.MIN..Intensity.MAX
    private val inRamp get() = clock.step?.role == Role.TEST
    private val writer = RideWriter(log, scope) { failing ->
        if (failing != savingFails) {
            savingFails = failing
            mutableState.value = mutableState.value.copy(savingFails = failing)
        }
    }
    private val merger = ReadingsMerger()
    private var guard = TargetGuard(ftpWatts, isTest = isTest)
    private var cadence = CadenceRelease(nowMs())
    private var timing = ReconnectTiming(nowMs())
    private var intensity = resumeFrom?.let { Intensity.of(it.snapshot.intensityPercent, intensities) } ?: Intensity.AS_PLANNED

    private var started = false
    private var ended = false
    private var completed: Boolean? = null
    private var startedAtUnixMs = 0L
    private var startedAtMs = 0L
    private var nextSeq = 0L
    private var nextSampleTMs = 0L
    private val newEvents = mutableListOf<RideEvent>()

    private var seenConnection: TrainerConnection = TrainerConnection.Disconnected
    private var watchingSinceMs = 0L
    private var lastTickMs = nowMs()
    private var startRequested = false
    private var trainerStarted = false
    private var targetsSupported = true
    private var withoutTrainer = false
    private var sentWatts: Int? = null
    private var releaseWatts = 0.0
    private var problem: TrainerProblem? = null
    private var savingFails = false
    private var lowerOfferAnswered = false
    private var hideChoicesUntilMs = 0L

    private val jobs = mutableListOf<Job>()
    private var connector: Job? = null

    /** Connects. A new ride waits for pedaling or [start]. A resumed one continues as after a lost connection. */
    fun begin() {
        resumeFrom?.let(::restore)
        jobs += scope.launch(start = CoroutineStart.UNDISPATCHED) { trainer.events.collect(::onEvent) }
        jobs += scope.launch(start = CoroutineStart.UNDISPATCHED) { trainer.connection.collect { tick() } }
        jobs += scope.launch {
            while (true) {
                tick()
                delay(TICK_MS)
            }
        }
        // A resumed ride can already be at its end.
        if (ended) jobs.forEach { it.cancel() }
        connect()
    }

    /** Tries again after control was refused. */
    fun connect() {
        if (ended || withoutTrainer || connector?.isActive == true) return
        connector = scope.launch { trainer.keepConnected() }
    }

    /** Starts without waiting for pedaling. The trainer must be connected. */
    fun start() {
        if (!started && !ended && trainer.connection.value is TrainerConnection.Ready) {
            startRide()
            tick()
        }
    }

    /** Ends the ramp of a test: releases resistance immediately and continues with the cool-down (TEST-1). */
    fun stopTest() = whileRiding {
        if (!inRamp) return@whileRiding
        if (!isEased()) rememberRelease()
        cadence.release()
        endRamp(by = "rider")
    }

    /** A pause would let the rider recover, so in the ramp of a test it ends the ramp. */
    fun pause() = whileRiding {
        if (inRamp) {
            stopTest()
            return@whileRiding
        }
        if (cadence.state == CadenceRelease.State.PAUSED && cadence.pausedByRider) return@whileRiding
        pauseNow(cause = "rider")
    }

    fun resume() = whileRiding {
        if (cadence.state != CadenceRelease.State.PAUSED) return@whileRiding
        cadence.resume(nowMs())
        record(Type.RESUME, "by" to "rider")
    }

    fun skip() = whileRiding {
        if (inRamp) {
            stopTest()
            return@whileRiding
        }
        record(
            Type.SKIP,
            "step" to clock.position.stepIndex,
            "step_elapsed_ms" to clock.position.stepElapsedMs,
        )
        clock.skip()
        onNewStep()
    }

    fun extend() = whileRiding {
        if (inRamp) return@whileRiding
        clock.extend()
        record(Type.EXTEND, "step" to clock.position.stepIndex, "added_ms" to WorkoutClock.EXTENSION_MS)
    }

    fun raiseIntensity() = whileRiding { changeIntensity(intensity.raised(intensities.last)) }

    fun lowerIntensity() = whileRiding {
        lowerOfferAnswered = true
        changeIntensity(intensity.lowered(intensities.first))
    }

    /** The rider turned down the offer to lower the intensity. It can come back in a later step. */
    fun keepIntensity() = whileRiding { lowerOfferAnswered = true }

    /** Hides the choices for another 2 minutes while the app keeps reconnecting. */
    fun keepTrying() = whileRiding { hideChoicesUntilMs = nowMs() + ReconnectTiming.OFFER_CHOICES_MS }

    /** Runs the clock with no targets and no readings. Possible only once the choices are offered. */
    fun continueWithoutTrainer() = whileRiding {
        val phase = timing.phase
        if (withoutTrainer || phase !is ReconnectTiming.Phase.Reconnecting || !phase.offerChoices) return@whileRiding
        withoutTrainer = true
        problem = null
        connector?.cancel()
        scope.launch { trainer.disconnect() }
        cadence.reconnected(nowMs())
        record(Type.CONTINUE_WITHOUT_TRAINER)
    }

    /** Ends the ride early, or leaves before it has started, in which case nothing is saved. */
    fun end(reason: EndReason? = null) {
        if (ended) return
        if (started && inRamp) recordRampEnd(by = "rider")
        finish(reason)
    }

    /** Returns once the ride is over, saved and disconnected. */
    suspend fun awaitFinished() {
        state.first { it.status == RideStatus.FINISHED }
    }

    private inline fun whileRiding(action: () -> Unit) {
        if (!started || ended) return
        action()
        tick()
    }

    private fun restore(from: ResumePoint) {
        val now = nowMs()
        // The time without the app is part of the ride. If the wall clock was set back, continue from the last sample.
        val tMs = maxOf(from.lastTMs + 1, unixMs() - from.startedAtUnixMs)
        started = true
        startedAtUnixMs = from.startedAtUnixMs
        startedAtMs = now - tMs
        nextSeq = (from.lastSeq ?: -1) + 1
        nextSampleTMs = tMs
        lastTickMs = now
        watchingSinceMs = now
        cadence = CadenceRelease(now)
        timing = ReconnectTiming(now, connected = false)
        if (from.snapshot.pause != RideSnapshot.Pause.NONE) {
            cadence.restorePause(byRider = from.snapshot.pause == RideSnapshot.Pause.BY_RIDER)
        }
        rememberRelease()
        record(Type.APP_RESTART, "gap_ms" to tMs - from.lastTMs)
    }

    private fun startRide() {
        val now = nowMs()
        started = true
        startedAtUnixMs = unixMs()
        startedAtMs = now
        lastTickMs = now
        watchingSinceMs = now
        cadence = CadenceRelease(now)
        timing = ReconnectTiming(now)
        writer.start(NewRide(rideId, workout, ftpWatts, startedAtUnixMs, snapshot()))
    }

    private fun pauseNow(cause: String) {
        if (!isEased()) rememberRelease()
        cadence.pause()
        record(Type.PAUSE, "by" to cause)
    }

    private fun changeIntensity(next: Intensity) {
        if (next == intensity || isTest) return
        record(Type.INTENSITY, "from_pct" to intensity.percent, "to_pct" to next.percent)
        intensity = next
    }

    private fun onNewStep() {
        cadence.stepChanged()
        lowerOfferAnswered = false
        if (inRamp && clock.steps.getOrNull(clock.position.stepIndex - 1)?.role != Role.TEST) record(Type.TEST_START)
    }

    private fun endRamp(by: String) {
        recordRampEnd(by)
        while (inRamp) clock.skip()
        onNewStep()
    }

    private fun recordRampEnd(by: String) = record(Type.TEST_END, "by" to by)

    private fun onEvent(event: TrainerEvent) {
        if (withoutTrainer) return
        when (event) {
            is TrainerEvent.BikeData -> {
                merger.onPacket(event.packet, nowMs())
                // Do not wait for the next tick: a release should start as soon as the data calls for it.
                tick()
            }
            TrainerEvent.ControlLost -> guard.forgetLastSent()
        }
    }

    private fun onConnection(connection: TrainerConnection) {
        when (connection) {
            is TrainerConnection.Ready -> {
                merger.clear()
                // A new guard has sent nothing, so the first target after a reconnect is always sent.
                guard = TargetGuard(ftpWatts, connection.powerRange ?: PowerRange.DEFAULT, isTest = isTest)
                watchingSinceMs = nowMs()
                startRequested = false
                trainerStarted = false
            }
            TrainerConnection.ControlRefused ->
                if (started && cadence.state != CadenceRelease.State.PAUSED) pauseNow(cause = "control_refused")
            else -> {
                startRequested = false
                trainerStarted = false
            }
        }
    }

    private fun tick() {
        if (ended) return
        // Checked here, so no tick can use a new connection before it has been set up.
        val connection = trainer.connection.value
        if (connection != seenConnection) {
            seenConnection = connection
            if (!withoutTrainer) onConnection(connection)
        }
        val now = nowMs()
        val readings = if (withoutTrainer) NO_READINGS else merger.readingsAt(now)
        if (!started && connection is TrainerConnection.Ready && readings.isPedaling) startRide()
        val sinceLastTickMs = now - lastTickMs
        // Set first: sending can cause another tick, which must not count this time again.
        lastTickMs = now
        if (started) {
            updateRide(now, sinceLastTickMs, readings)
            if (clock.isOver) {
                finish(reason = null)
                return
            }
            if (!withoutTrainer) {
                reconnectIfSilent(now)
                sendTarget(now)
            }
            save(now, readings)
        }
        publish(now, readings)
    }

    private fun updateRide(now: Long, sinceLastTickMs: Long, readings: Readings) {
        if (!withoutTrainer) updateConnection(now, readings)
        updateCadence(now, readings)

        if (!isAway() && cadence.state != CadenceRelease.State.PAUSED) {
            val stepBefore = clock.position.stepIndex
            val wasInRamp = inRamp
            clock.advance(sinceLastTickMs)
            if (wasInRamp && !inRamp) recordRampEnd(by = "limit")
            if (clock.position.stepIndex != stepBefore) onNewStep()
        }
    }

    private fun updateConnection(now: Long, readings: Readings) {
        val link = trainer.connection.value
        val wasAway = isAway()
        val wasEased = isEased()
        val wasReconnecting = timing.phase is ReconnectTiming.Phase.Reconnecting
        timing.tick(
            nowMs = now,
            linkUp = link is TrainerConnection.Ready || link is TrainerConnection.ControlRefused,
            lastPacketAtMs = merger.lastPacketAtMs,
            isPedaling = readings.isPedaling,
            ridePaused = cadence.state == CadenceRelease.State.PAUSED,
        )
        val isReconnecting = timing.phase is ReconnectTiming.Phase.Reconnecting
        if (!wasReconnecting && isReconnecting) {
            hideChoicesUntilMs = 0
            record(Type.DISCONNECT)
        }
        if (wasReconnecting && !isReconnecting) record(Type.RECONNECT)
        if (!wasEased && isEased()) rememberRelease()
        if (wasAway && !isAway()) cadence.reconnected(now)
    }

    private fun updateCadence(now: Long, readings: Readings) {
        val before = cadence.state
        val wasEased = isEased()
        // While away there is nothing to judge: standing still then must not pause the ride.
        if (isAway()) {
            cadence.tick(now, null, null)
        } else {
            cadence.tick(now, readings.cadenceRpm, readings.powerWatts, plannedWatts())
        }
        if (!wasEased && isEased()) rememberRelease()

        val after = cadence.state
        if (after == before) return
        when {
            after == CadenceRelease.State.RELEASED -> record(Type.CADENCE_RELEASE)
            after == CadenceRelease.State.PAUSED -> record(Type.PAUSE, "by" to "stopped_pedaling")
            before == CadenceRelease.State.PAUSED -> record(Type.RESUME, "by" to "pedaling")
        }
        // Resistance is released already. The next target is the cool-down's.
        if (inRamp && (after == CadenceRelease.State.RELEASED || after == CadenceRelease.State.PAUSED)) endRamp(by = "cadence")
    }

    /** The link can look healthy while no data arrives. Drop it, and [keepConnected] starts again. */
    private fun reconnectIfSilent(now: Long) {
        if (trainer.connection.value !is TrainerConnection.Ready) return
        val lastSign = maxOf(watchingSinceMs, merger.lastPacketAtMs ?: watchingSinceMs)
        if (now - lastSign >= ReconnectTiming.RECONNECT_MS) scope.launch { trainer.disconnect() }
    }

    private fun sendTarget(now: Long) {
        if (trainer.connection.value !is TrainerConnection.Ready || !targetsSupported) return
        if (!trainerStarted) {
            if (!startRequested) startTrainer()
            return
        }
        val request = if (isEased()) {
            TargetRequest.Release(releaseWatts)
        } else {
            val easeIn = EaseIn(releaseWatts, cadence.rampBackFraction(now))
                .takeIf { cadence.state == CadenceRelease.State.RECOVERING }
            val percent = clock.percent ?: return
            if (byFeel) {
                TargetRequest.Planned(percentByFeel(percent, intensity.percent), Intensity.AS_PLANNED, easeIn)
            } else {
                TargetRequest.Planned(percent, intensity, easeIn)
            }
        }
        val checked = guard.check(request, now)
        if (checked is GuardResult.Send) send(checked.target)
    }

    private fun startTrainer() {
        startRequested = true
        val usedGuard = guard
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = trainer.start()
            // The link may have been replaced while waiting.
            if (guard !== usedGuard || result == CommandResult.NOT_CONNECTED || result == CommandResult.NO_REPLY) {
                return@launch
            }
            if (result != CommandResult.SUCCESS) problem = TrainerProblem.START_REFUSED
            trainerStarted = true
            tick()
        }
    }

    // Not awaited, so a release can overtake a target that is still waiting.
    private fun send(target: SafeTarget) {
        sentWatts = target.watts
        val usedGuard = guard
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            when (trainer.setTarget(target)) {
                CommandResult.SUCCESS -> if (problem == TrainerProblem.TARGET_FAILED) problem = null
                CommandResult.REPLACED -> Unit
                // The trainer keeps its previous target. Sending the same value again would not help.
                CommandResult.INVALID_VALUE -> problem = TrainerProblem.TARGET_REJECTED
                CommandResult.NOT_SUPPORTED -> {
                    targetsSupported = false
                    problem = TrainerProblem.TARGETS_NOT_SUPPORTED
                }
                CommandResult.FAILED -> {
                    problem = TrainerProblem.TARGET_FAILED
                    usedGuard.forgetLastSent()
                }
                CommandResult.CONTROL_NOT_PERMITTED, CommandResult.NO_REPLY, CommandResult.NOT_CONNECTED ->
                    usedGuard.forgetLastSent()
            }
        }
    }

    private fun record(type: Type, vararg data: Pair<String, Any>) {
        newEvents += RideEvent(
            id = uuidV7(unixMs()).toString(),
            tMs = nowMs() - startedAtMs,
            type = type,
            data = data.associate { (key, value) -> key to value.toString() },
        )
    }

    /** Saves a sample when a new second has begun, and events immediately. Missed seconds are not filled in. */
    private fun save(now: Long, readings: Readings) {
        val tMs = now - startedAtMs
        val sample = if (tMs >= nextSampleTMs) sampleAt(tMs, readings) else null
        if (sample == null && newEvents.isEmpty()) return
        writer.save(rideId, RideUpdate(sample, newEvents.toList(), snapshot()))
        newEvents.clear()
    }

    private fun sampleAt(tMs: Long, readings: Readings): RideSample {
        nextSampleTMs = (tMs / SAMPLE_MS + 1) * SAMPLE_MS
        val canSetTarget = !withoutTrainer && trainerStarted && trainer.connection.value is TrainerConnection.Ready
        return RideSample(
            seq = nextSeq++,
            tMs = tMs,
            workoutMs = clock.position.workoutMs,
            targetWatts = sentWatts.takeIf { canSetTarget },
            powerWatts = readings.powerWatts,
            cadenceRpm = readings.cadenceRpm,
            speedMps = readings.speedMps,
            state = status(),
        )
    }

    private fun snapshot() = RideSnapshot(
        position = clock.position,
        intensityPercent = intensity.percent,
        pause = when {
            cadence.state != CadenceRelease.State.PAUSED -> RideSnapshot.Pause.NONE
            cadence.pausedByRider -> RideSnapshot.Pause.BY_RIDER
            else -> RideSnapshot.Pause.AUTOMATIC
        },
    )

    private fun finish(reason: EndReason?) {
        val now = nowMs()
        val isComplete = clock.isOver
        if (started) {
            completed = isComplete
            val readings = if (withoutTrainer) NO_READINGS else merger.readingsAt(now)
            save(now, readings)
            val endedAt = startedAtUnixMs + (now - startedAtMs)
            writer.finish(rideId, RideEnd(isComplete, endedAt, reason.takeUnless { isComplete }))
        }
        ended = true
        connector?.cancel()
        publish(now, readings = null)
        // Saving is already on its way, and neither it nor the trainer waits for the other.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            releaseAndDisconnect()
            // Say now if resistance may still be high: saving can take longer.
            mutableState.value = mutableState.value.copy(problem = problem)
            if (started) writer.awaitSaved()
            mutableState.value = mutableState.value.copy(status = RideStatus.FINISHED)
        }
        // Last, because this can be running inside one of them.
        jobs.forEach { it.cancel() }
    }

    private suspend fun releaseAndDisconnect() {
        if (started && !withoutTrainer) {
            problem = TrainerProblem.NOT_RELEASED_AT_END
            if (trainer.connection.value is TrainerConnection.Ready) {
                if (!isEased()) rememberRelease()
                val released = when (val checked = guard.check(TargetRequest.Release(releaseWatts), nowMs())) {
                    is GuardResult.Send -> trainer.setTarget(checked.target) == CommandResult.SUCCESS
                    else -> true
                }
                if (released) problem = null
                trainer.stop()
            }
        }
        trainer.disconnect()
    }

    /** What the guard will allow of the planned target, before any release or ramp back. */
    private fun plannedWatts(): Double? = clock.percent?.let { plannedWatts(it, ftpWatts, intensity.percent, isTest, byFeel) }

    /** True from losing the trainer until the ramp back starts. */
    private fun isAway() = !withoutTrainer && when (timing.phase) {
        ReconnectTiming.Phase.Connected, ReconnectTiming.Phase.SignalLost -> false
        else -> true
    }

    /** True while the trainer should hold the released target. */
    private fun isEased() = isAway() ||
        cadence.state == CadenceRelease.State.RELEASED ||
        cadence.state == CadenceRelease.State.PAUSED

    private fun rememberRelease() {
        releaseWatts = CadenceRelease.releasedWatts(sentWatts?.toDouble() ?: plannedWatts() ?: 0.0)
    }

    private fun publish(now: Long, readings: Readings?) {
        val phase = timing.phase
        mutableState.value = RideState(
            workoutName = workout.name,
            status = status(),
            started = started,
            paused = started && cadence.state == CadenceRelease.State.PAUSED,
            readings = readings,
            ftpWatts = ftpWatts,
            steps = clock.steps,
            stepsMs = clock.stepsMs,
            stepIndex = clock.position.stepIndex,
            stepFraction = clock.stepFraction,
            step = clock.step,
            nextStep = clock.nextStep,
            stepLeftMs = clock.stepLeftMs,
            workoutMs = clock.position.workoutMs,
            workoutLeftMs = clock.workoutLeftMs,
            position = clock.position,
            clockRuns = started && !ended && !isAway() && cadence.state != CadenceRelease.State.PAUSED,
            plannedWatts = plannedWatts(),
            sentWatts = sentWatts,
            intensityPercent = intensity.percent,
            offerLowerIntensity = !isTest && cadence.shouldOfferLowerIntensity && !lowerOfferAnswered &&
                intensity.percent > intensities.first,
            offerTrainerChoices = !withoutTrainer && now >= hideChoicesUntilMs &&
                (phase as? ReconnectTiming.Phase.Reconnecting)?.offerChoices == true,
            withoutTrainer = withoutTrainer,
            countdownSeconds = (phase as? ReconnectTiming.Phase.Countdown)?.secondsLeft,
            supportsPowerTarget = (trainer.connection.value as? TrainerConnection.Ready)?.supportsPowerTarget,
            shortPackets = merger.shortPacketCount,
            problem = problem,
            savingFails = savingFails,
            completed = completed,
            byFeel = byFeel,
            hasFtp = workout.referenceWatts == null,
        )
    }

    private fun status(): RideStatus {
        val link = trainer.connection.value
        val phase = timing.phase
        return when {
            ended -> RideStatus.FINISHING
            withoutTrainer -> pausedStatus() ?: RideStatus.RIDING
            link is TrainerConnection.ControlRefused -> RideStatus.CONTROL_REFUSED
            !started -> if (link is TrainerConnection.Ready) RideStatus.READY else RideStatus.CONNECTING
            phase is ReconnectTiming.Phase.Reconnecting -> RideStatus.RECONNECTING
            phase is ReconnectTiming.Phase.WaitingForPedaling -> RideStatus.WAITING_FOR_PEDALING
            phase is ReconnectTiming.Phase.Countdown -> RideStatus.COUNTDOWN
            phase is ReconnectTiming.Phase.SignalLost -> RideStatus.SIGNAL_LOST
            cadence.state == CadenceRelease.State.RELEASED -> RideStatus.RELEASED
            cadence.state == CadenceRelease.State.RECOVERING -> RideStatus.RECOVERING
            else -> pausedStatus() ?: RideStatus.RIDING
        }
    }

    private fun pausedStatus() = when {
        cadence.state != CadenceRelease.State.PAUSED -> null
        cadence.pausedByRider -> RideStatus.PAUSED_BY_RIDER
        else -> RideStatus.PAUSED
    }

    companion object {
        const val TICK_MS = 250L
        const val SAMPLE_MS = 1_000L

        private val NO_READINGS = Readings(null, null, null, trainerSendsCadence = false)
    }
}
