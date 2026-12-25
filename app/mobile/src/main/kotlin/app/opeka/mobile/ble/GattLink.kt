package app.opeka.mobile.ble

import kotlinx.coroutines.channels.ReceiveChannel
import java.util.UUID

/** The Fitness Machine Service, from docs/trainer.md section 1. */
object Ftms {
    val SERVICE = uuid("1826")
    val FEATURE = uuid("2ACC")
    val BIKE_DATA = uuid("2AD2")
    val POWER_RANGE = uuid("2AD8")
    val CONTROL_POINT = uuid("2AD9")
    val MACHINE_STATUS = uuid("2ADA")
    val CLIENT_CONFIG = uuid("2902")

    private fun uuid(short: String): UUID = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")
}

class Notification(val characteristic: UUID, val value: ByteArray)

/**
 * One Bluetooth connection, used once and then thrown away. All ids are characteristics of [Ftms.SERVICE].
 *
 * Android allows one operation at a time, so callers must wait for each to finish. None of them throw
 * when the link fails.
 */
interface GattLink {
    /** Notifications and indications, in order. Closed when the connection ends. */
    val notifications: ReceiveChannel<Notification>

    /** Connects and discovers services. False if that fails or the device has no [Ftms.SERVICE]. */
    suspend fun open(): Boolean

    /** Null if the value can't be read. */
    suspend fun read(characteristic: UUID): ByteArray?

    /** Writes with response. */
    suspend fun write(characteristic: UUID, value: ByteArray): Boolean

    suspend fun subscribe(characteristic: UUID, indications: Boolean): Boolean

    fun close()
}
