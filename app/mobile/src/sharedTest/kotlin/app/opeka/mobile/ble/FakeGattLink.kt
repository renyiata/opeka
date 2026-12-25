package app.opeka.mobile.ble

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import java.util.UUID

/** A connection that logs every operation. It answers each command with success unless told otherwise. */
class FakeGattLink : GattLink {
    override val notifications = Channel<Notification>(Channel.UNLIMITED)

    val log = mutableListOf<String>()

    /** Result codes for the next commands. Null means no reply. Success when empty. */
    val nextResults = ArrayDeque<Int?>()

    var opens: Boolean? = true
    var isClosed = false
        private set

    val commands get() = log.filter { it.startsWith("write ") }.map { it.removePrefix("write ") }

    override suspend fun open(): Boolean {
        log += "open"
        return opens ?: awaitCancellation()
    }

    override suspend fun read(characteristic: UUID): ByteArray? {
        log += "read ${characteristic.short()}"
        return when (characteristic) {
            Ftms.FEATURE -> hex("00 00 00 00 08 00 00 00")
            Ftms.POWER_RANGE -> hex("00 00 E8 03 01 00")
            else -> null
        }
    }

    override suspend fun write(characteristic: UUID, value: ByteArray): Boolean {
        if (isClosed) return false
        log += "write ${value.hex()}"
        val result = if (nextResults.isEmpty()) 1 else nextResults.removeFirst()
        if (result != null) reply(value[0].toInt(), result)
        return true
    }

    override suspend fun subscribe(characteristic: UUID, indications: Boolean): Boolean {
        log += "${if (indications) "indicate" else "notify"} ${characteristic.short()}"
        return true
    }

    override fun close() {
        isClosed = true
        notifications.close()
    }

    fun reply(opCode: Int, result: Int) =
        notify(Ftms.CONTROL_POINT, byteArrayOf(0x80.toByte(), opCode.toByte(), result.toByte()))

    fun notify(characteristic: UUID, value: ByteArray) {
        notifications.trySend(Notification(characteristic, value))
    }

    private fun UUID.short() = toString().substring(4, 8).uppercase()

    private fun ByteArray.hex() = joinToString(" ") { "%02X".format(it) }
}

fun hex(text: String) = text.split(" ").map { it.toInt(16).toByte() }.toByteArray()
