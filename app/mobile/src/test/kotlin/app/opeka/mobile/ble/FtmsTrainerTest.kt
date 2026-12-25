package app.opeka.mobile.ble

import app.opeka.core.ftms.PowerRange
import app.opeka.core.guard.GuardResult
import app.opeka.core.guard.TargetGuard
import app.opeka.core.guard.TargetRequest
import app.opeka.core.trainer.CommandResult
import app.opeka.core.trainer.TrainerConnection
import app.opeka.core.trainer.TrainerEvent
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FtmsTrainerTest {
    private val links = mutableListOf<FakeGattLink>()
    private val link get() = links.last()
    private var prepare: (FakeGattLink) -> Unit = {}

    private fun TestScope.newTrainer() = FtmsTrainer(backgroundScope, { currentTime }) {
        FakeGattLink().also { prepare(it); links += it }
    }

    private fun connected(block: suspend TestScope.(FtmsTrainer) -> Unit) = runTest {
        val trainer = newTrainer()
        trainer.connect()
        runCurrent()
        link.log.clear()
        block(trainer)
    }

    private fun target(watts: Double) = send(TargetRequest.Watts(watts))

    private fun release(watts: Double) = send(TargetRequest.Release(watts))

    private fun send(request: TargetRequest) =
        (TargetGuard(ftpWatts = 140).check(request, 0) as GuardResult.Send).target

    private fun <T> TestScope.launched(block: suspend () -> T) =
        async(start = CoroutineStart.UNDISPATCHED) { block() }

    // RIDE-1: the order in docs/trainer.md section 2
    @Test
    fun `setup runs in the documented order`() = runTest {
        val trainer = newTrainer()
        trainer.connect()
        assertEquals(
            listOf(
                "open", "read 2ACC", "read 2AD8", "indicate 2AD9", "notify 2AD2", "notify 2ADA", "write 00",
            ),
            link.log,
        )
        assertEquals(
            TrainerConnection.Ready(PowerRange(0, 1000, 1), supportsPowerTarget = true),
            trainer.connection.value,
        )
    }

    // RIDE-1
    @Test
    fun `a link that never opens gives up after the timeout`() = runTest {
        prepare = { it.opens = null }
        val trainer = newTrainer()
        trainer.connect()
        assertEquals(FtmsTrainer.CONNECT_TIMEOUT_MS, currentTime)
        assertEquals(TrainerConnection.Disconnected, trainer.connection.value)
        assertTrue(link.isClosed)
    }

    // RIDE-1
    @Test
    fun `cancelling a connection attempt closes it`() = runTest {
        prepare = { it.opens = null }
        val trainer = newTrainer()
        val job = launch { trainer.connect() }
        runCurrent()
        job.cancel()
        runCurrent()
        assertTrue(link.isClosed)
        assertEquals(TrainerConnection.Disconnected, trainer.connection.value)
    }

    // RIDE-1
    @Test
    fun `refused control is reported and blocks commands`() = runTest {
        prepare = { it.nextResults += 5 }
        val trainer = newTrainer()
        trainer.connect()
        assertEquals(TrainerConnection.ControlRefused, trainer.connection.value)
        assertEquals(CommandResult.CONTROL_NOT_PERMITTED, trainer.setTarget(target(80.0)))
        assertEquals(listOf("00"), link.commands)
    }

    // RIDE-2: the example in docs/trainer.md section 3
    @Test
    fun `commands are written as documented`() = connected { trainer ->
        assertEquals(CommandResult.SUCCESS, trainer.start())
        assertEquals(CommandResult.SUCCESS, trainer.setTarget(target(133.0)))
        assertEquals(CommandResult.SUCCESS, trainer.stop())
        assertEquals(listOf("07", "05 85 00", "08 01"), link.commands)
    }

    @Test
    fun `a failed command is retried once`() = connected { trainer ->
        link.nextResults += listOf(4, 1)
        assertEquals(CommandResult.SUCCESS, trainer.setTarget(target(80.0)))
        link.nextResults += listOf(4, 4)
        assertEquals(CommandResult.FAILED, trainer.setTarget(target(90.0)))
        assertEquals(listOf("05 50 00", "05 50 00", "05 5A 00", "05 5A 00"), link.commands)
    }

    @Test
    fun `invalid and unsupported commands are not retried`() = connected { trainer ->
        link.nextResults += listOf(3, 2)
        assertEquals(CommandResult.INVALID_VALUE, trainer.setTarget(target(80.0)))
        assertEquals(CommandResult.NOT_SUPPORTED, trainer.setTarget(target(90.0)))
        assertEquals(2, link.commands.size)
    }

    @Test
    fun `without control it asks again and resends once`() = connected { trainer ->
        link.nextResults += listOf(5, 1, 1)
        assertEquals(CommandResult.SUCCESS, trainer.setTarget(target(80.0)))
        assertEquals(listOf("05 50 00", "00", "05 50 00"), link.commands)

        link.nextResults += listOf(5, 5)
        assertEquals(CommandResult.CONTROL_NOT_PERMITTED, trainer.setTarget(target(90.0)))
        runCurrent()
        assertEquals(TrainerConnection.ControlRefused, trainer.connection.value)
    }

    // RIDE-1
    @Test
    fun `two missing replies drop the connection`() = connected { trainer ->
        link.nextResults += listOf(null, null)
        val before = currentTime
        assertEquals(CommandResult.NO_REPLY, trainer.setTarget(target(80.0)))
        runCurrent()
        assertEquals(2 * FtmsTrainer.REPLY_TIMEOUT_MS, currentTime - before)
        assertEquals(TrainerConnection.Disconnected, trainer.connection.value)
        assertTrue(link.isClosed)
        assertEquals(CommandResult.NOT_CONNECTED, trainer.start())
    }

    @Test
    fun `a reply to another command is ignored`() = connected { trainer ->
        link.nextResults += null
        val result = launched { trainer.setTarget(target(80.0)) }
        runCurrent()
        link.reply(opCode = 7, result = 1)
        runCurrent()
        assertFalse(result.isCompleted)
        link.reply(opCode = 5, result = 1)
        runCurrent()
        assertEquals(CommandResult.SUCCESS, result.await())
    }

    // RIDE-6: "Releases go first"
    @Test
    fun `a release replaces a waiting target and goes first`() = connected { trainer ->
        link.nextResults += null
        val inFlight = launched { trainer.start() }
        runCurrent()
        val waiting = launched { trainer.setTarget(target(100.0)) }
        val stop = launched { trainer.stop() }
        val released = launched { trainer.setTarget(release(40.0)) }
        assertEquals(CommandResult.REPLACED, waiting.await())
        assertEquals("the command in flight finishes first", listOf("07"), link.commands)
        link.reply(opCode = 7, result = 1)
        runCurrent()
        assertEquals(listOf("07", "05 28 00", "08 01"), link.commands)
        assertEquals(CommandResult.SUCCESS, inFlight.await())
        assertEquals(CommandResult.SUCCESS, released.await())
        assertEquals(CommandResult.SUCCESS, stop.await())
    }

    // RIDE-6
    @Test
    fun `an unanswered target is not repeated while a release waits`() = connected { trainer ->
        link.nextResults += null
        val high = launched { trainer.setTarget(target(100.0)) }
        runCurrent()
        val released = launched { trainer.setTarget(release(40.0)) }
        advanceTimeBy(FtmsTrainer.REPLY_TIMEOUT_MS + 1)
        runCurrent()
        assertEquals(CommandResult.REPLACED, high.await())
        assertEquals(CommandResult.SUCCESS, released.await())
        assertEquals(listOf("05 64 00", "05 28 00"), link.commands)
    }

    // RIDE-6
    @Test
    fun `a newer target replaces an older one but never a release`() = connected { trainer ->
        link.nextResults += null
        launched { trainer.start() }
        runCurrent()
        val old = launched { trainer.setTarget(target(100.0)) }
        launched { trainer.setTarget(target(101.0)) }
        assertEquals(CommandResult.REPLACED, old.await())
        launched { trainer.setTarget(release(40.0)) }
        launched { trainer.setTarget(target(90.0)) }
        link.reply(opCode = 7, result = 1)
        runCurrent()
        assertEquals(listOf("07", "05 28 00", "05 5A 00"), link.commands)
    }

    // RIDE-1
    @Test
    fun `a drop answers every waiting command`() = connected { trainer ->
        link.nextResults += null
        val inFlight = launched { trainer.start() }
        runCurrent()
        val waiting = launched { trainer.stop() }
        link.close()
        runCurrent()
        assertEquals(CommandResult.NOT_CONNECTED, inFlight.await())
        assertEquals(CommandResult.NOT_CONNECTED, waiting.await())
        assertEquals(TrainerConnection.Disconnected, trainer.connection.value)
    }

    // RIDE-1
    @Test
    fun `each connection uses a new link and closes the old one`() = connected { trainer ->
        trainer.connect()
        assertEquals(2, links.size)
        assertTrue(links.first().isClosed)
        assertFalse(link.isClosed)
        runCurrent()
        assertTrue(trainer.connection.value is TrainerConnection.Ready)
    }

    // RIDE-1: docs/trainer.md section 8, control lost
    @Test
    fun `lost control is requested once`() = connected { trainer ->
        val events = mutableListOf<TrainerEvent>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { trainer.events.collect(events::add) }
        link.notify(Ftms.MACHINE_STATUS, hex("FF"))
        runCurrent()
        assertEquals(listOf("00"), link.commands)
        assertEquals(listOf<TrainerEvent>(TrainerEvent.ControlLost), events)
        assertTrue(trainer.connection.value is TrainerConnection.Ready)

        link.nextResults += 5
        link.notify(Ftms.MACHINE_STATUS, hex("FF"))
        runCurrent()
        assertEquals(listOf("00", "00"), link.commands)
        assertEquals(TrainerConnection.ControlRefused, trainer.connection.value)
    }

    // RIDE-3
    @Test
    fun `bike data is passed on and the first 20 packets are kept`() = connected { trainer ->
        val packet = hex("44 00 C4 09 AA 00 85 00")
        val events = mutableListOf<TrainerEvent>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { trainer.events.collect(events::add) }
        repeat(25) { link.notify(Ftms.BIKE_DATA, packet) }
        runCurrent()
        assertEquals(25, events.size)
        assertArrayEquals(packet, (events.first() as TrainerEvent.BikeData).packet)
        assertEquals(20, trainer.diagnostics.value.packets.size)
        val text = trainer.diagnostics.value.asText().lines()
        assertEquals("2ACC: 00 00 00 00 08 00 00 00", text[0])
        assertEquals("+0 ms: 44 00 C4 09 AA 00 85 00", text[3])
    }
}
