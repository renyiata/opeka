package app.opeka.core.ftms

import app.opeka.core.guard.GuardResult
import app.opeka.core.guard.SafeTarget
import app.opeka.core.guard.TargetGuard
import app.opeka.core.guard.TargetRequest
import app.opeka.core.hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// RIDE-1, RIDE-2: docs/trainer.md section 3
class ControlPointTest {
    private fun target(watts: Double): SafeTarget {
        val guard = TargetGuard(ftpWatts = 400)
        return (guard.check(TargetRequest.Watts(watts), 0) as GuardResult.Send).target
    }

    @Test
    fun `commands match the table`() {
        assertArrayEquals(hex("00"), ControlCommand.RequestControl.encode())
        assertArrayEquals(hex("01"), ControlCommand.Reset.encode())
        assertArrayEquals(hex("07"), ControlCommand.StartOrResume.encode())
        assertArrayEquals(hex("08 01"), ControlCommand.Stop.encode())
    }

    @Test
    fun `target power is little-endian`() {
        assertArrayEquals(hex("05 85 00"), ControlCommand.SetTargetPower(target(133.0)).encode())
        assertArrayEquals(hex("05 2C 01"), ControlCommand.SetTargetPower(target(300.0)).encode())
    }

    @Test
    fun `every reply result is read`() {
        val expected = mapOf(
            "80 05 01" to ReplyResult.SUCCESS,
            "80 05 02" to ReplyResult.NOT_SUPPORTED,
            "80 05 03" to ReplyResult.INVALID_VALUE,
            "80 05 04" to ReplyResult.FAILED,
            "80 05 05" to ReplyResult.CONTROL_NOT_PERMITTED,
        )
        for ((bytes, result) in expected) {
            assertEquals(ControlReply(0x05, result), ControlReply.parse(hex(bytes)))
        }
    }

    @Test
    fun `a reply is matched to its command`() {
        val reply = ControlReply.parse(hex("80 05 01"))!!
        assertTrue(reply.answers(ControlCommand.SetTargetPower(target(133.0))))
        assertFalse(reply.answers(ControlCommand.RequestControl))
    }

    @Test
    fun `malformed replies are ignored`() {
        for (bytes in listOf("", "80", "80 05", "05 05 01", "80 05 00", "80 05 06")) {
            assertNull(bytes, ControlReply.parse(hex(bytes)))
        }
    }

    @Test
    fun `lost control is recognized`() {
        assertTrue(isControlLost(hex("FF")))
        assertFalse(isControlLost(hex("04")))
        assertFalse(isControlLost(hex("")))
    }
}
