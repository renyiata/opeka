package app.opeka.mobile.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Enough to connect to the same trainer again without scanning. */
data class SavedTrainer(val address: String, val addressType: Int, val name: String?)

@SuppressLint("MissingPermission")
class TrainerScanner(private val context: Context) {
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    val isBluetoothOn: Boolean get() = adapter?.isEnabled == true

    fun hasPermissions(): Boolean = PERMISSIONS.all {
        context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    /** Emits each advertisement from a trainer. Completes immediately if scanning can't start. */
    fun scan(): Flow<SavedTrainer> = callbackFlow {
        val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name
                trySend(SavedTrainer(result.device.address, result.device.addressType, name))
            }

            override fun onScanFailed(errorCode: Int) {
                channel.close()
            }
        }
        if (scanner == null) {
            channel.close()
        } else {
            scanner.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(Ftms.SERVICE)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                callback,
            )
        }
        awaitClose { if (isBluetoothOn) scanner?.stopScan(callback) }
    }

    /** Null if this device has no Bluetooth. */
    fun find(trainer: SavedTrainer): BluetoothDevice? = when (trainer.addressType) {
        // The type matters: Android may assume "public" for a trainer it has not just scanned.
        BluetoothDevice.ADDRESS_TYPE_PUBLIC, BluetoothDevice.ADDRESS_TYPE_RANDOM ->
            adapter?.getRemoteLeDevice(trainer.address, trainer.addressType)
        else -> adapter?.getRemoteDevice(trainer.address)
    }

    companion object {
        val PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    }
}
