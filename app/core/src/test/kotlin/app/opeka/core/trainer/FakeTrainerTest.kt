package app.opeka.core.trainer

import app.opeka.core.ftms.PowerRange
import app.opeka.core.ftms.ReadingsMerger
import app.opeka.core.guard.GuardResult
import app.opeka.core.guard.TargetGuard
import app.opeka.core.guard.TargetRequest
import app.opeka.core.trainer.FakeTrainer.Command
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

// RIDE-1, RIDE-2: later ride tests rely on this fake, so check that it behaves
class FakeTrainerTest {
    private val trainer = FakeTrainer()

    private fun target(watts: Double) =
        (TargetGuard(ftpWatts = 140).check(TargetRequest.Watts(watts), 0) as GuardResult.Send).target

    @Test
    fun `commands are recorded and return the scripted result`() = runTest {
        trainer.connect()
        trainer.nextResults += listOf(CommandResult.SUCCESS, CommandResult.FAILED)
        assertEquals(CommandResult.SUCCESS, trainer.start())
        assertEquals(CommandResult.FAILED, trainer.setTarget(target(80.0)))
        assertEquals(CommandResult.SUCCESS, trainer.stop())
        assertEquals(listOf(Command.Start, Command.Target(80, isRelease = false), Command.Stop), trainer.received)
    }

    @Test
    fun `a dropped link refuses commands until it reconnects`() = runTest {
        trainer.connect()
        trainer.dropLink()
        trainer.reachable = false
        trainer.connect()
        assertEquals(CommandResult.NOT_CONNECTED, trainer.start())
        trainer.reachable = true
        trainer.connect()
        assertEquals(TrainerConnection.Ready(PowerRange.DEFAULT), trainer.connection.value)
        assertEquals(CommandResult.SUCCESS, trainer.start())
        assertEquals(3, trainer.connectAttempts)
    }

    @Test
    fun `its packets can be read like real ones`() = runTest {
        val merger = ReadingsMerger()
        val reader = launch(start = CoroutineStart.UNDISPATCHED) {
            merger.onPacket((trainer.events.first() as TrainerEvent.BikeData).packet, 0)
        }
        trainer.sendData(cadenceRpm = 85.0, powerWatts = 133)
        reader.join()
        val readings = merger.readingsAt(0)
        assertEquals(85.0, readings.cadenceRpm!!, 0.0)
        assertEquals(133, readings.powerWatts)
    }
}
