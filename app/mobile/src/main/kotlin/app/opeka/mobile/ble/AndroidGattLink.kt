package app.opeka.mobile.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * [GattLink] over Android Bluetooth. Callbacks arrive on the main thread, and every function must be
 * called from it.
 *
 * The caller checks the Bluetooth permissions first. If one is taken away later, Android stops the app.
 */
@SuppressLint("MissingPermission")
class AndroidGattLink(private val context: Context, private val device: BluetoothDevice) : GattLink {
    override val notifications = Channel<Notification>(Channel.UNLIMITED)

    private val opened = CompletableDeferred<Boolean>()
    private var gatt: BluetoothGatt? = null
    private var operation: CompletableDeferred<ByteArray?>? = null
    private var watchingBluetooth = false
    private var closed = false

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (closed) return
            val connected = status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED
            if (!connected || !gatt.discoverServices()) close()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            opened.complete(status == BluetoothGatt.GATT_SUCCESS && gatt.getService(Ftms.SERVICE) != null)
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) = finish(value, status)

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) = finish(DONE, status)

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) =
            finish(DONE, status)

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            notifications.trySend(Notification(characteristic.uuid, value))
        }
    }

    // Android does not always report a disconnect when Bluetooth is turned off.
    private val bluetoothOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) close()
        }
    }

    override suspend fun open(): Boolean {
        context.registerReceiver(
            bluetoothOff,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            Context.RECEIVER_NOT_EXPORTED,
        )
        watchingBluetooth = true
        // The replacement needs a newer Android than the app's minimum version.
        @Suppress("DEPRECATION")
        val connecting: BluetoothGatt? = device.connectGatt(
            context,
            false,
            callback,
            BluetoothDevice.TRANSPORT_LE,
            BluetoothDevice.PHY_LE_1M_MASK,
            Handler(Looper.getMainLooper()),
        )
        gatt = connecting ?: return false
        return opened.await()
    }

    override suspend fun read(characteristic: UUID): ByteArray? {
        val target = find(characteristic) ?: return null
        return run { it.readCharacteristic(target) }
    }

    override suspend fun write(characteristic: UUID, value: ByteArray): Boolean {
        val target = find(characteristic) ?: return false
        return run {
            it.writeCharacteristic(target, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                BluetoothStatusCodes.SUCCESS
        } != null
    }

    override suspend fun subscribe(characteristic: UUID, indications: Boolean): Boolean {
        val target = find(characteristic) ?: return false
        val config = target.getDescriptor(Ftms.CLIENT_CONFIG) ?: return false
        val value = if (indications) {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        }
        return run {
            it.setCharacteristicNotification(target, true) &&
                it.writeDescriptor(config, value) == BluetoothStatusCodes.SUCCESS
        } != null
    }

    override fun close() {
        if (closed) return
        closed = true
        if (watchingBluetooth) context.unregisterReceiver(bluetoothOff)
        gatt?.disconnect()
        gatt?.close()
        opened.complete(false)
        operation?.complete(null)
        notifications.close()
    }

    private fun find(characteristic: UUID) = gatt?.getService(Ftms.SERVICE)?.getCharacteristic(characteristic)

    /** Starts one operation and waits for its callback. Null means it failed. */
    private suspend fun run(start: (BluetoothGatt) -> Boolean): ByteArray? {
        val current = gatt
        if (closed || current == null) return null
        // Android would refuse a second operation, and its callback could be mistaken for this one's.
        if (operation?.isCompleted == false) return null
        val result = CompletableDeferred<ByteArray?>()
        operation = result
        if (!start(current)) {
            result.complete(null)
            return null
        }
        return withTimeoutOrNull(OPERATION_TIMEOUT_MS) { result.await() }
    }

    private fun finish(value: ByteArray, status: Int) {
        operation?.complete(value.takeIf { status == BluetoothGatt.GATT_SUCCESS })
    }

    companion object {
        const val OPERATION_TIMEOUT_MS = 3_000L

        private val DONE = ByteArray(0)
    }
}
