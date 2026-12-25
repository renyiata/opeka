package app.opeka.core.ftms

import app.opeka.core.guard.SafeTarget

/**
 * Commands written to the Control Point (`2AD9`), from docs/trainer.md section 3.
 *
 * The FTMS Pause command is left out because the app pauses with the released target.
 */
sealed class ControlCommand(val opCode: Int) {
    abstract fun encode(): ByteArray

    data object RequestControl : ControlCommand(0x00) {
        override fun encode() = byteArrayOf(opCode.toByte())
    }

    data object Reset : ControlCommand(0x01) {
        override fun encode() = byteArrayOf(opCode.toByte())
    }

    /** Takes a [SafeTarget], so watts that skipped TargetGuard cannot be encoded. */
    data class SetTargetPower(val target: SafeTarget) : ControlCommand(0x05) {
        override fun encode() =
            byteArrayOf(opCode.toByte(), target.watts.toByte(), (target.watts shr 8).toByte())
    }

    data object StartOrResume : ControlCommand(0x07) {
        override fun encode() = byteArrayOf(opCode.toByte())
    }

    data object Stop : ControlCommand(0x08) {
        override fun encode() = byteArrayOf(opCode.toByte(), 0x01)
    }
}

enum class ReplyResult(val code: Int) {
    SUCCESS(0x01),
    NOT_SUPPORTED(0x02),
    INVALID_VALUE(0x03),
    FAILED(0x04),
    CONTROL_NOT_PERMITTED(0x05),
}

/** The trainer's reply to one command. */
data class ControlReply(val opCode: Int, val result: ReplyResult) {
    fun answers(command: ControlCommand): Boolean = opCode == command.opCode

    companion object {
        private const val REPLY = 0x80

        /** Returns null if this is not a reply, is too short or has an unknown result. */
        fun parse(bytes: ByteArray): ControlReply? {
            if (bytes.size < 3 || bytes.uint8(0) != REPLY) return null
            val result = ReplyResult.entries.find { it.code == bytes.uint8(2) } ?: return null
            return ControlReply(bytes.uint8(1), result)
        }
    }
}

/** True if a Machine Status (`2ADA`) value says the trainer took control away. */
fun isControlLost(machineStatus: ByteArray): Boolean =
    machineStatus.isNotEmpty() && machineStatus.uint8(0) == 0xFF
