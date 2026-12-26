package app.opeka.core.ride

import app.opeka.core.ftms.PowerRange
import app.opeka.core.ride.RideEvent.Type
import app.opeka.core.trainer.CommandResult
import app.opeka.core.trainer.FakeTrainer
import app.opeka.core.trainer.FakeTrainer.Command
import app.opeka.core.workout.FirstTest
import app.opeka.core.workout.ByFeel
import app.opeka.core.workout.SampleWorkouts
import app.opeka.core.workout.RampPart
import app.opeka.core.workout.Role
import app.opeka.core.workout.Sport
import app.opeka.core.workout.SteadyPart
import app.opeka.core.workout.Workout
import app.opeka.core.workout.WorkoutPart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RideEngineTest {
    private val trainer = FakeTrainer()
    private val log = FakeRideLog()
    private val epoch = 1_800_000_000_000L

    private val threshold = SampleWorkouts.load().first { it.id == "sample-threshold-3x10" }

    private fun workout(vararg parts: WorkoutPart) = Workout(1, "test", 1, "Test", Sport.BIKE, parts.toList())

    /** At FTP 200: 160 W for 10 minutes, then 100 W for 5 minutes. */
    private val twoSteps = workout(SteadyPart(Role.WORK, 600, 80.0), SteadyPart(Role.RECOVER, 300, 50.0))

    private fun ride(
        workout: Workout = twoSteps,
        ftp: Int = 200,
        pedalAtOnce: Boolean = true,
        block: suspend TestScope.(RideEngine) -> Unit,
    ) = runTest {
        val engine = RideEngine(trainer, workout, ftp, log, backgroundScope, { currentTime }, { epoch + currentTime })
        engine.begin()
        runCurrent()
        if (pedalAtOnce) pedal(1)
        block(engine)
    }

    /** One packet a second, like a trainer in use. */
    private suspend fun TestScope.pedal(seconds: Int, rpm: Double = 85.0, watts: Int = 150) = repeat(seconds) {
        trainer.sendData(rpm, watts)
        pass(1)
    }

    private fun TestScope.pass(seconds: Int) {
        advanceTimeBy(seconds * 1_000L)
        runCurrent()
    }

    private val targets get() = trainer.received.filterIsInstance<Command.Target>()
    private val RideEngine.now get() = state.value

    private fun eventTypes() = log.events.map { it.type }

    // RIDE-2, RIDE-7
    @Test
    fun `the threshold workout runs to its end and is saved as completed`() = ride(threshold, ftp = 140) { engine ->
        pedal(65 * 60 + 5)
        assertEquals(RideStatus.FINISHED, engine.now.status)
        assertEquals(true, engine.now.completed)
        assertEquals(RideEnd(completed = true, epoch + 65 * 60_000, reason = null), log.end)
        assertEquals(140, log.ride!!.ftpWatts)

        val planned = targets.filter { !it.isRelease }.map { it.watts }
        assertEquals((70..105).toList(), planned.take(36))
        assertEquals(listOf(133, 77, 133, 77, 133, 77), planned.drop(36).take(6))
        assertEquals((63..84).reversed().toList(), planned.drop(42))
        assertEquals(listOf(Command.Target(32, isRelease = true), Command.Stop), trainer.received.takeLast(2))

        val seconds = log.samples.map { it.tMs / 1000 }
        assertEquals("one sample for each second", seconds.indices.map { it.toLong() }, seconds)
        assertEquals(seconds, log.samples.map { it.seq })
        assertEquals(emptyList<Type>(), eventTypes())
    }

    // RIDE-1
    @Test
    fun `nothing is sent or saved before pedaling starts`() = ride(pedalAtOnce = false) { engine ->
        pedal(60, rpm = 0.0, watts = 0)
        assertEquals(RideStatus.READY, engine.now.status)
        assertEquals(emptyList<Command>(), trainer.received)
        assertNull(log.ride)
        pedal(1)
        assertEquals(RideStatus.RIDING, engine.now.status)
        assertEquals(listOf(Command.Start, Command.Target(160, isRelease = false)), trainer.received)
        assertEquals(epoch + 60_000, log.ride!!.startedAtUnixMs)
    }

    // RIDE-4
    @Test
    fun `Start begins the ride without pedaling, but only with a trainer`() {
        trainer.reachable = false
        ride(pedalAtOnce = false) { engine ->
            engine.start()
            assertFalse(engine.now.started)
            trainer.reachable = true
            pass(5)
            engine.start()
            assertTrue(engine.now.started)
        }
    }

    // RIDE-1
    @Test
    fun `a quiet trainer is not disconnected before the ride starts`() = ride(pedalAtOnce = false) {
        pass(60)
        assertEquals(1, trainer.connectAttempts)
    }

    @Test
    fun `leaving before the start saves nothing`() = ride(pedalAtOnce = false) { engine ->
        engine.end()
        runCurrent()
        assertEquals(RideStatus.FINISHED, engine.now.status)
        assertNull(engine.now.completed)
        assertNull(engine.now.problem)
        assertNull(log.ride)
        assertEquals(emptyList<Command>(), trainer.received)
    }

    // VIEW-5, VIEW-9: the 3D view moves with it
    @Test
    fun `the state says where the clock is and whether it runs`() = ride(pedalAtOnce = false) { engine ->
        suspend fun check(isRunning: Boolean, what: suspend () -> Unit) {
            what()
            val before = engine.now.position!!.workoutMs
            assertEquals(isRunning, engine.now.clockRuns)
            pass(1)
            assertEquals(isRunning, engine.now.position!!.workoutMs > before)
            assertEquals(engine.now.workoutMs, engine.now.position!!.workoutMs)
        }
        check(false) { pass(2) }
        check(true) { pedal(5) }
        check(false) { engine.pause() }
        check(true) { engine.resume(); pedal(2) }
        check(false) { trainer.reachable = false; trainer.dropLink(); pass(12) }
        engine.end()
        assertFalse(engine.now.clockRuns)
    }

    // RIDE-4
    @Test
    fun `pause releases at once and stops the clock until Resume is tapped`() = ride { engine ->
        pedal(30)
        engine.pause()
        assertEquals(Command.Target(50, isRelease = true), trainer.received.last())
        val left = engine.now.stepLeftMs
        pedal(30)
        assertEquals("pedaling does not end it", RideStatus.PAUSED_BY_RIDER, engine.now.status)
        assertEquals(left, engine.now.stepLeftMs)
        engine.resume()
        pedal(1)
        assertEquals(RideStatus.RECOVERING, engine.now.status)
        assertTrue(targets.last().watts in 51..159)
        pedal(2)
        assertEquals(RideStatus.RIDING, engine.now.status)
        assertEquals(160, targets.last().watts)
        assertEquals(listOf(Type.PAUSE, Type.RESUME), eventTypes())
        assertEquals(mapOf("by" to "rider"), log.events.first().data)
        assertEquals("64 s with both ends, pause included", 65, log.samples.size)
    }

    // RIDE-4
    @Test
    fun `skip goes to the next step at once, and skipping the last one completes the ride`() = ride { engine ->
        pedal(30)
        engine.skip()
        assertEquals(100, targets.last().watts)
        assertEquals(Role.RECOVER, engine.now.step!!.role)
        engine.skip()
        runCurrent()
        assertEquals(RideStatus.FINISHED, engine.now.status)
        assertTrue(log.end!!.completed)
        assertEquals(listOf(Type.SKIP, Type.SKIP), eventTypes())
        assertEquals("0", log.events.first().data["step"])
    }

    // RIDE-4
    @Test
    fun `extending a ramp adds a minute without a jump`() =
        ride(workout(RampPart(Role.WARMUP, 600, 50.0, 80.0))) { engine ->
            pedal(300)
            val before = engine.now
            engine.extend()
            assertEquals(before.stepLeftMs + 60_000, engine.now.stepLeftMs)
            assertEquals(before.plannedWatts!!, engine.now.plannedWatts!!, 0.1)
            pedal(357)
            assertEquals(160, targets.last().watts)
            assertEquals((100..160).toList(), targets.map { it.watts })
            assertEquals(listOf(Type.EXTEND), eventTypes())
        }

    // RIDE-5
    @Test
    fun `intensity changes the target, stays for later steps and is recorded`() = ride { engine ->
        pedal(5)
        engine.lowerIntensity()
        pedal(2)
        assertEquals(152, targets.last().watts)
        engine.skip()
        pedal(2)
        assertEquals(95, targets.last().watts)
        assertEquals(mapOf("from_pct" to "100", "to_pct" to "95"), log.events.first().data)
        assertEquals(95, log.updates.last().snapshot.intensityPercent)
    }

    // RIDE-5
    @Test
    fun `raising the intensity never passes 150 percent of FTP`() =
        ride(workout(SteadyPart(Role.WORK, 600, 140.0))) { engine ->
            repeat(10) { engine.raiseIntensity() }
            pedal(3)
            assertEquals(120, engine.now.intensityPercent)
            assertEquals(300, targets.last().watts)
            assertEquals(300.0, engine.now.plannedWatts!!, 0.0)
            assertEquals("taps at the limit change nothing", 4, log.events.size)
        }

    // RIDE-6
    @Test
    fun `slow pedaling releases while the clock runs, and spinning up ramps back`() = ride { engine ->
        pedal(12)
        val left = engine.now.stepLeftMs
        pedal(5, rpm = 45.0)
        assertEquals(RideStatus.RELEASED, engine.now.status)
        assertEquals(Command.Target(50, isRelease = true), trainer.received.last())
        assertEquals(left - 5_000, engine.now.stepLeftMs)
        pedal(16, rpm = 70.0)
        assertEquals(RideStatus.RIDING, engine.now.status)
        val back = targets.map { it.watts }.dropWhile { it != 50 }
        assertEquals("the ramp back never drops", back.sorted(), back)
        assertEquals(160, back.last())
        assertEquals(listOf(Type.CADENCE_RELEASE), eventTypes())
    }

    // RIDE-6
    @Test
    fun `the second release in a step offers a lower intensity but does not apply it`() = ride { engine ->
        pedal(12)
        repeat(2) {
            assertFalse(engine.now.offerLowerIntensity)
            pedal(5, rpm = 45.0)
            pedal(15, rpm = 80.0)
        }
        assertTrue(engine.now.offerLowerIntensity)
        assertEquals(100, engine.now.intensityPercent)
        engine.lowerIntensity()
        assertFalse(engine.now.offerLowerIntensity)
        assertEquals(95, engine.now.intensityPercent)
    }

    // RIDE-6
    @Test
    fun `coasting below 100 W keeps the target and the clock, and a real stop still pauses`() =
        ride(workout(SteadyPart(Role.STEADY, 600, 45.0))) { engine ->
            pedal(15)
            val sent = trainer.received.size
            val left = engine.now.stepLeftMs
            pedal(4, rpm = 0.0, watts = 0)
            pedal(3, rpm = 100.0, watts = 0)
            assertEquals(RideStatus.RIDING, engine.now.status)
            assertEquals("the target stays", sent, trainer.received.size)
            assertEquals(left - 7_000, engine.now.stepLeftMs)
            pedal(8, rpm = 0.0, watts = 0)
            assertEquals(RideStatus.PAUSED, engine.now.status)
            assertEquals(Command.Target(45, isRelease = true), trainer.received.last())
            assertEquals(listOf(Type.PAUSE), eventTypes())
        }

    // RIDE-6
    @Test
    fun `stopping pauses, and spinning up resumes`() = ride { engine ->
        pedal(12)
        pedal(6, rpm = 0.0, watts = 0)
        assertEquals(RideStatus.PAUSED, engine.now.status)
        assertTrue(targets.last().isRelease)
        pedal(4, rpm = 70.0)
        assertEquals(RideStatus.RECOVERING, engine.now.status)
        assertEquals(listOf(Type.PAUSE, Type.RESUME), eventTypes().filter { it != Type.CADENCE_RELEASE })
    }

    // RIDE-1
    @Test
    fun `after a drop it records nulls, holds the released target, counts down and ramps back`() = ride { engine ->
        pedal(15)
        trainer.reachable = false
        trainer.dropLink()
        val workoutMs = engine.now.workoutMs
        pass(20)
        assertEquals(RideStatus.RECONNECTING, engine.now.status)
        assertEquals(workoutMs, engine.now.workoutMs)
        // At 0, 1, 3, 8 and 18 s, plus the first connection.
        assertEquals(6, trainer.connectAttempts)
        val away = log.samples.last()
        assertEquals(RideStatus.RECONNECTING, away.state)
        assertEquals(listOf(null, null, null), listOf(away.targetWatts, away.powerWatts, away.cadenceRpm))
        trainer.received.clear()

        trainer.reachable = true
        pedal(12, rpm = 0.0, watts = 0)
        assertEquals(listOf(Command.Start, Command.Target(50, isRelease = true)), trainer.received)
        assertEquals(RideStatus.WAITING_FOR_PEDALING, engine.now.status)
        pedal(2)
        assertEquals(RideStatus.COUNTDOWN, engine.now.status)
        pedal(5)
        assertEquals("all of it is back within 3 s after the countdown", 160, targets.last().watts)
        pedal(10)
        assertEquals(RideStatus.RIDING, engine.now.status)
        assertEquals(160, targets.last().watts)
        assertEquals(listOf(Type.DISCONNECT, Type.RECONNECT), eventTypes())
        assertEquals(log.samples.indices.map { it.toLong() }, log.samples.map { it.seq })
    }

    // RIDE-1
    @Test
    fun `silence on an open link forces a reconnect`() = ride { engine ->
        pedal(12)
        pass(3)
        assertEquals(RideStatus.SIGNAL_LOST, engine.now.status)
        assertEquals(1, trainer.connectAttempts)
        pass(2)
        assertEquals(2, trainer.connectAttempts)
        pass(6)
        assertEquals("still silent, so try again", 3, trainer.connectAttempts)
    }

    /** Drops the link at a moment set up by [reach], then checks that the ride gets back to its target. */
    private fun dropAt(target: Int = 160, reach: suspend TestScope.(RideEngine) -> Unit) = ride { engine ->
        pedal(15)
        reach(engine)
        trainer.dropLink()
        pass(1)
        val samples = log.samples.size
        pedal(25)
        assertEquals(RideStatus.RIDING, engine.now.status)
        assertEquals(target, targets.last().watts)
        assertEquals(samples + 25, log.samples.size)
    }

    // RIDE-1
    @Test
    fun `a drop while released returns to the target`() = dropAt { pedal(5, rpm = 45.0) }

    // RIDE-1
    @Test
    fun `a drop while ramping back returns to the target`() = dropAt {
        pedal(5, rpm = 45.0)
        pedal(6, rpm = 80.0)
        assertEquals(RideStatus.RECOVERING, it.now.status)
    }

    // RIDE-1
    @Test
    fun `a drop after the rider stopped returns to the target`() = dropAt { pedal(7, rpm = 0.0, watts = 0) }

    // RIDE-1
    @Test
    fun `a second drop during the countdown returns to the target`() = dropAt {
        trainer.dropLink()
        pass(1)
        pedal(2)
        assertEquals(RideStatus.COUNTDOWN, it.now.status)
    }

    // RIDE-1
    @Test
    fun `a drop right after a step change returns to the new target`() = dropAt(target = 100) { it.skip() }

    // RIDE-1
    @Test
    fun `a ride the rider paused before the drop stays paused`() = ride { engine ->
        pedal(12)
        engine.pause()
        trainer.dropLink()
        pass(2)
        pedal(20)
        assertEquals(RideStatus.PAUSED_BY_RIDER, engine.now.status)
        assertEquals(50, targets.last().watts)
    }

    // RIDE-1
    @Test
    fun `after 2 minutes the ride can go on without the trainer`() = ride { engine ->
        pedal(12)
        trainer.reachable = false
        trainer.dropLink()
        pass(119)
        engine.continueWithoutTrainer()
        assertFalse("not offered yet", engine.now.withoutTrainer)
        pass(2)
        assertTrue(engine.now.offerTrainerChoices)
        engine.keepTrying()
        assertFalse(engine.now.offerTrainerChoices)
        pass(121)
        assertTrue(engine.now.offerTrainerChoices)

        engine.continueWithoutTrainer()
        runCurrent()
        trainer.reachable = true
        trainer.received.clear()
        val attempts = trainer.connectAttempts
        val workoutMs = engine.now.workoutMs
        pass(30)
        assertEquals(RideStatus.RIDING, engine.now.status)
        assertEquals(workoutMs + 30_000, engine.now.workoutMs)
        engine.pause()
        pass(5)
        assertEquals(workoutMs + 30_000, engine.now.workoutMs)
        engine.resume()
        pass(900)
        assertTrue(log.end!!.completed)
        assertNull(engine.now.problem)
        assertEquals(emptyList<Command>(), trainer.received)
        assertEquals(attempts, trainer.connectAttempts)
        val without = log.samples.last()
        assertEquals(listOf(null, null, null), listOf(without.targetWatts, without.powerWatts, without.cadenceRpm))
        assertTrue(Type.CONTINUE_WITHOUT_TRAINER in eventTypes())
    }

    // RIDE-1
    @Test
    fun `refused control pauses the ride until it is given back and Resume is tapped`() = ride { engine ->
        pedal(12)
        trainer.refuseControl = true
        trainer.dropLink()
        pass(2)
        assertEquals(RideStatus.CONTROL_REFUSED, engine.now.status)
        val attempts = trainer.connectAttempts
        pass(60)
        assertEquals("it does not fight the other app", attempts, trainer.connectAttempts)
        trainer.refuseControl = false
        engine.connect()
        pedal(10)
        assertEquals(RideStatus.PAUSED_BY_RIDER, engine.now.status)
        engine.resume()
        pedal(12)
        assertEquals(160, targets.last().watts)
    }

    // RIDE-1
    @Test
    fun `a failed target and lost control both cause a resend`() = ride(pedalAtOnce = false) { engine ->
        trainer.nextResults += listOf(CommandResult.SUCCESS, CommandResult.FAILED)
        trainer.sendData(85.0, 150)
        runCurrent()
        assertEquals(TrainerProblem.TARGET_FAILED, engine.now.problem)
        pedal(2)
        assertEquals(listOf(160, 160), targets.map { it.watts })
        assertNull(engine.now.problem)
        trainer.loseControl()
        pedal(2)
        assertEquals(listOf(160, 160, 160), targets.map { it.watts })
    }

    // RIDE-2
    @Test
    fun `the trainer's own range limits the target`() {
        trainer.powerRange = PowerRange(minWatts = 25, maxWatts = 90, stepWatts = 5)
        ride {
            assertEquals(90, targets.single().watts)
            assertEquals(90, log.samples.last().targetWatts)
        }
    }

    // RIDE-4, LOG-6
    @Test
    fun `ending early releases, stops, disconnects and saves a partial ride with its reason`() = ride { engine ->
        pedal(12)
        engine.end(EndReason.TIME)
        engine.end(EndReason.PAIN)
        runCurrent()
        assertEquals(listOf(Command.Target(50, isRelease = true), Command.Stop), trainer.received.takeLast(2))
        assertEquals(RideStatus.FINISHED, engine.now.status)
        assertEquals(RideEnd(completed = false, epoch + 13_000, EndReason.TIME), log.end)
        val sent = trainer.received.size
        pass(60)
        assertEquals(sent, trainer.received.size)
        assertEquals(1, trainer.connectAttempts)
    }

    // RIDE-7
    @Test
    fun `ending without a connection saves the ride and warns about resistance`() = ride { engine ->
        pedal(12)
        trainer.reachable = false
        trainer.dropLink()
        pass(1)
        engine.end()
        runCurrent()
        assertEquals(TrainerProblem.NOT_RELEASED_AT_END, engine.now.problem)
        assertEquals(false, log.end!!.completed)
    }

    // RIDE-7
    @Test
    fun `when saving fails nothing is dropped, and the trainer is still released`() = ride { engine ->
        pedal(10)
        log.failing = true
        pedal(10)
        assertTrue(engine.now.savingFails)
        engine.end()
        pass(1)
        assertEquals(RideStatus.FINISHING, engine.now.status)
        assertEquals(Command.Stop, trainer.received.last())
        assertNull(log.end)
        log.failing = false
        pass(1)
        assertEquals(RideStatus.FINISHED, engine.now.status)
        assertNotNull(log.end)
        assertEquals((0L..21L).toList(), log.samples.map { it.seq })
    }

    // RIDE-3
    @Test
    fun `stale readings are saved as null, not zero`() = ride {
        pedal(12)
        pass(3)
        assertEquals(RideStatus.SIGNAL_LOST, log.samples.last().state)
        assertNull(log.samples.last().powerWatts)
        assertNull(log.samples.last().cadenceRpm)
    }

    // RIDE-7
    @Test
    fun `the ride can be rebuilt from the state saved at any second`() {
        val short = workout(
            RampPart(Role.WARMUP, 30, 50.0, 80.0),
            SteadyPart(Role.WORK, 40, 80.0),
            SteadyPart(Role.RECOVER, 20, 50.0),
        )
        ride(short) { engine ->
            pedal(14)
            engine.extend()
            engine.lowerIntensity()
            pedal(20)
            engine.pause()
            pedal(3)
            engine.resume()
            pedal(8)
            pedal(7, rpm = 0.0, watts = 0)
            pedal(5)
        }
        log.updates.indices.forEach { index ->
            val point = log.resumePointAfter(index)
            val saved = point.snapshot
            val resumedLog = log.copyUpTo(index)
            resumed(point, resumedLog, FakeTrainer(), goneMs = 60_000) { engine, _ ->
                assertEquals(saved.position.workoutMs, engine.now.workoutMs)
                assertEquals(saved.intensityPercent, engine.now.intensityPercent)
                assertEquals(saved.pause != RideSnapshot.Pause.NONE, engine.now.paused)
                engine.end()
                runCurrent()
                assertEquals(saved.position, resumedLog.updates.last().snapshot.position)
                val seqs = resumedLog.samples.map { it.seq }
                assertEquals(seqs.indices.map { it.toLong() }, seqs)
            }
        }
    }

    // RIDE-7
    @Test
    fun `a resumed ride marks the gap, waits for pedaling and ramps back`() {
        ride { pedal(100) }
        val point = log.resumePointAfter(log.updates.lastIndex)
        val resumedLog = log.copyUpTo(log.updates.lastIndex)
        val before = resumedLog.samples.size
        resumed(point, resumedLog, trainer, goneMs = 300_000) { engine, pedalMore ->
            trainer.received.clear()
            pedalMore(3, 0.0)
            assertEquals(RideStatus.WAITING_FOR_PEDALING, engine.now.status)
            assertTrue(targets.all { it.isRelease && it.watts == 50 })
            pedalMore(18, 85.0)
            assertEquals(RideStatus.RIDING, engine.now.status)
            assertEquals(160, targets.last().watts)

            val gap = resumedLog.events.first()
            assertEquals(Type.APP_RESTART, gap.type)
            assertEquals("300000", gap.data["gap_ms"])
            assertEquals("nothing is filled in", point.lastTMs + 300_000, resumedLog.samples[before].tMs)
            assertEquals(point.lastSeq!! + 1, resumedLog.samples[before].seq)
        }
    }

    // RIDE-7
    @Test
    fun `a wall clock set back does not reorder the samples`() {
        ride { pedal(20) }
        val point = log.resumePointAfter(log.updates.lastIndex)
        val resumedLog = log.copyUpTo(log.updates.lastIndex)
        resumed(point, resumedLog, trainer, goneMs = -3_600_000) { _, pedalMore ->
            pedalMore(5, 85.0)
            val times = resumedLog.samples.map { it.tMs }
            assertEquals(times.distinct().sorted(), times)
        }
    }

    /** Opens the app again [goneMs] after the last sample, on a device that has restarted its own clock. */
    private fun resumed(
        point: ResumePoint,
        log: FakeRideLog,
        trainer: FakeTrainer,
        goneMs: Long,
        block: suspend TestScope.(RideEngine, suspend (Int, Double) -> Unit) -> Unit,
    ) = runTest {
        trainer.dropLink()
        val openedAt = point.startedAtUnixMs + point.lastTMs + goneMs
        val engine = RideEngine(trainer, point, log, backgroundScope, { currentTime }, { openedAt + currentTime })
        engine.begin()
        runCurrent()
        block(engine) { seconds, rpm ->
            repeat(seconds) {
                trainer.sendData(rpm, if (rpm > 0) 150 else 0)
                pass(1)
            }
        }
    }

    // RIDE-3
    @Test
    fun `the state holds what the profile and the next step need`() = ride { engine ->
        pedal(299)
        assertEquals(2, engine.now.steps.size)
        assertEquals(0, engine.now.stepIndex)
        assertEquals(0.5, engine.now.stepFraction, 0.01)
        assertEquals(80.0, engine.now.plannedPercent!!, 0.001)
        engine.lowerIntensity()
        assertEquals(76.0, engine.now.plannedPercent!!, 0.001)
        assertEquals("next step at 95%", 95.0, engine.now.wattsFor(engine.now.nextStep!!.toPct)!!, 0.001)
        assertEquals("never above 150% of FTP", 300.0, engine.now.wattsFor(200.0)!!, 0.001)
        engine.skip()
        assertEquals(1, engine.now.stepIndex)
        assertEquals(0.0, engine.now.stepFraction, 0.01)
    }

    /** At FTP 200: 2 minutes at 100 W, a ramp of 100, 112, 124... W, then 5 minutes at 100 W. */
    private val rampTest = workout(
        SteadyPart(Role.WARMUP, 120, 50.0),
        *Array(26) { SteadyPart(Role.TEST, 60, 50.0 + 6 * it) },
        SteadyPart(Role.COOLDOWN, 300, 50.0),
    )

    private fun event(type: Type) = log.events.single { it.type == type }

    // TEST-1
    @Test
    fun `a ramp test rises every minute, and Stop releases at once and starts the cool-down`() = ride(rampTest) { engine ->
        pedal(120)
        assertTrue(engine.now.inRamp)
        pedal(4 * 60)
        assertEquals(listOf(100, 112, 124, 136, 148), targets.map { it.watts }.distinct())
        engine.stopTest()
        runCurrent()
        assertEquals(Command.Target(50, isRelease = true), trainer.received.last())
        assertEquals(Role.COOLDOWN, engine.now.step!!.role)
        assertEquals(RideStatus.RELEASED, engine.now.status)
        pedal(20)
        assertEquals("the cool-down returns gradually", 100, targets.last().watts)
        assertTrue(targets.takeLastWhile { !it.isRelease }.all { it.watts <= 100 })
        assertEquals("rider", event(Type.TEST_END).data["by"])
        assertEquals(4 * 60.0, (event(Type.TEST_END).tMs - event(Type.TEST_START).tMs) / 1000.0, 2.0)
        pedal(300)
        assertEquals(true, engine.now.completed)
    }

    // TEST-1, RIDE-6
    @Test
    fun `the ramp ends by itself when cadence collapses and never comes back`() = ride(rampTest) { engine ->
        pedal(120 + 600)
        pedal(3, rpm = 45.0)
        assertEquals(Role.COOLDOWN, engine.now.step!!.role)
        assertTrue(targets.last().isRelease)
        assertEquals("cadence", event(Type.TEST_END).data["by"])
        pedal(60)
        assertEquals(100, targets.last().watts)
        assertTrue(targets.takeLastWhile { !it.isRelease }.all { it.watts <= 100 })
    }

    // TEST-1
    @Test
    fun `the ramp stops at 200 percent of FTP and goes to the cool-down`() = ride(rampTest) { engine ->
        pedal(120 + 26 * 60 + 15, watts = 400)
        assertEquals(400, targets.maxOf { it.watts })
        assertEquals("limit", event(Type.TEST_END).data["by"])
        assertEquals(100, targets.last().watts)
        assertEquals(RideStatus.RIDING, engine.now.status)
    }

    // TEST-1, RIDE-5
    @Test
    fun `a test can't be made easier, harder or longer, and Pause in the ramp ends it`() = ride(rampTest) { engine ->
        pedal(150)
        engine.raiseIntensity()
        engine.lowerIntensity()
        engine.extend()
        assertEquals(100, engine.now.intensityPercent)
        assertEquals(60_000L, engine.now.stepsMs[1])
        engine.pause()
        runCurrent()
        assertFalse(engine.now.inRamp)
        assertTrue(targets.last().isRelease)
    }

    // TEST-1, LOG-6
    @Test
    fun `ending the ride in the ramp also ends the ramp`() = ride(rampTest) { engine ->
        pedal(200)
        engine.end()
        runCurrent()
        assertEquals("rider", event(Type.TEST_END).data["by"])
        assertEquals(false, log.end!!.completed)
    }

    private val byFeel = ByFeel.of(twoSteps, "feel")

    // RIDE-12
    @Test
    fun `by feel starts at 50 W and changes by 5 W, never above 150 W`() = ride(byFeel, ftp = 300) { engine ->
        assertEquals(50, targets.last().watts)
        assertEquals(100, log.ride!!.ftpWatts)
        engine.raiseIntensity()
        pedal(2)
        assertEquals(55, targets.last().watts)
        repeat(3) { engine.lowerIntensity() }
        pedal(2)
        assertEquals(40, targets.last().watts)
        repeat(60) { engine.raiseIntensity() }
        pedal(2)
        assertEquals(150, targets.last().watts)
        assertEquals(150.0, engine.now.plannedWatts!!, 0.0)
        assertNull("150 W is no share of an FTP", engine.now.plannedPercent)
        repeat(60) { engine.lowerIntensity() }
        pedal(2)
        assertEquals(5, targets.last().watts)
    }

    // RIDE-12, RIDE-6
    @Test
    fun `by feel, resistance is released as in any other ride`() = ride(byFeel) { engine ->
        repeat(10) { engine.raiseIntensity() }
        pedal(5)
        assertEquals(100, targets.last().watts)
        pedal(4, rpm = 40.0)
        assertEquals(RideStatus.RELEASED, engine.now.status)
        assertTrue(targets.last().isRelease)
        assertTrue(targets.last().watts <= 50)
    }

    // RIDE-12, RIDE-7
    @Test
    fun `a ride by feel goes on at the power I had set`() = runTest {
        val snapshot = RideSnapshot(WorkoutClock(byFeel.expand(), null).position, 170, RideSnapshot.Pause.NONE)
        val point = ResumePoint("ride", byFeel, 100, epoch, snapshot, 5, 5_000)
        val engine = RideEngine(trainer, point, log, backgroundScope, { currentTime }, { epoch + 6_000 + currentTime })
        engine.begin()
        runCurrent()
        pedal(20)
        assertEquals(120, targets.last().watts)
    }

    // TEST-8
    @Test
    fun `the gentle first test ends at 200 W, and the standard one at 400 W`() {
        FirstTest.entries.forEach { test ->
            trainer.received.clear()
            ride(test.workout("first")) { engine ->
                pedal(600 + 16 * 60 + 15, watts = test.mostWatts)
                assertEquals(test.mostWatts, targets.maxOf { it.watts })
                assertEquals("limit", log.events.last { it.type == Type.TEST_END }.data["by"])
                assertEquals(test.startWatts, targets.last().watts)
                assertEquals(RideStatus.RIDING, engine.now.status)
            }
        }
    }
}
