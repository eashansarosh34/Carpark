package com.carpark.app.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.IntentCompat
import com.carpark.app.Brain
import com.carpark.app.data.Store
import com.carpark.core.Signal
import java.time.Instant

data class PairedDevice(val name: String, val address: String, val looksLikeCar: Boolean)

/**
 * The phone connecting to / disconnecting from the car stereo is the best signal we have.
 * ACL_CONNECTED / ACL_DISCONNECTED are exempt from Android's implicit-broadcast limits,
 * so this receiver fires even when the app is closed.
 */
class BluetoothCarReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            ?: return
        val carAddress = Store.get(context).vehicle.value?.bluetoothAddress ?: return
        if (!device.address.equals(carAddress, ignoreCase = true)) return
        val now = Instant.now()
        val brain = Brain.get(context)
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> runAsync {
                brain.onSignal(Signal.BluetoothConnected(device.address, now))
                brain.onCarConnected()
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> runAsync {
                brain.onSignal(Signal.BluetoothDisconnected(device.address, now))
                brain.onCarDisconnected(now)
            }
        }
    }

    companion object {
        /** Paired devices, cars first. Needs BLUETOOTH_CONNECT on Android 12+. */
        @SuppressLint("MissingPermission")
        fun pairedDevices(context: Context): List<PairedDevice> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !context.has(Manifest.permission.BLUETOOTH_CONNECT)) {
                return emptyList()
            }
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
            return runCatching {
                adapter.bondedDevices.map { d ->
                    val cls = d.bluetoothClass?.deviceClass
                    val car = cls == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
                        cls == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE
                    PairedDevice(d.name ?: d.address, d.address, car)
                }.sortedWith(compareByDescending<PairedDevice> { it.looksLikeCar }.thenBy { it.name })
            }.getOrDefault(emptyList())
        }
    }
}
