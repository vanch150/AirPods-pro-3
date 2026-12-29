package me.kavishdevar.librepods.core.devices

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Context.RECEIVER_EXPORTED
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.bluetooth.createBluetoothSocket
import kotlin.time.Duration.Companion.milliseconds

sealed interface Device<S: DeviceState, T: DeviceSettings, M: DeviceMetadata> {
    private val TAG: String
        get() = "LibrePodsDevice<${macAddress.toRedactedString()}>"

    // todo: somehow remove context from here. maybe get Profile from service?
    val context: Context

    val macAddress: MacAddress

    val bluetoothAdapter: BluetoothAdapter
    val bluetoothDevice: BluetoothDevice

    val connectionState: StateFlow<ConnectionState>

    val state: StateFlow<S>
    val settings: StateFlow<T>
    val metadata: StateFlow<M>

    val connectionNumber: StateFlow<Int>

    fun connect(): Boolean

    fun disconnect()

    fun createSocket(uuid: ParcelUuid, psm: Int) = createBluetoothSocket(
        adapter = bluetoothAdapter,
        device = bluetoothDevice,
        uuid = uuid,
        psm = psm
    )

    /** Android hides these functions from apps, so they may be refused: then nothing changes. */
    private fun withAudioProfile(profile: Int, block: suspend (BluetoothProfile) -> Unit) {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        block(proxy)
                    } catch (e: Exception) {
                        Log.w(TAG, "Bluetooth profile $profile refused: ${e.cause ?: e}")
                    } finally {
                        adapter.closeProfileProxy(profile, proxy)
                    }
                }
            }

            override fun onServiceDisconnected(profile: Int) {}
        }, profile)
    }

    private fun BluetoothProfile.call(method: String) {
        javaClass.getMethod(method, BluetoothDevice::class.java).invoke(this, bluetoothDevice)
    }

    private fun setAudioPolicy(policy: Int) {
        listOf(
            BluetoothProfile.A2DP to "android.permission.BLUETOOTH_PRIVILEGED",
            BluetoothProfile.HEADSET to "android.permission.MODIFY_PHONE_STATE"
        ).forEach { (profile, permission) ->
            if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return@forEach
            withAudioProfile(profile) {
                it.javaClass.getMethod("setConnectionPolicy", BluetoothDevice::class.java, Int::class.java)
                    .invoke(it, bluetoothDevice, policy)
            }
        }
    }

    fun disableAudio() = setAudioPolicy(0)

    fun enableAudio() = setAudioPolicy(100)

    /** Android lets any app disconnect the calls, but connect them again only with this permission of system apps. */
    private val canConnectCalls: Boolean
        get() = context.checkSelfPermission("android.permission.MODIFY_PHONE_STATE") == PackageManager.PERMISSION_GRANTED

    fun connectAudio() {
        withAudioProfile(BluetoothProfile.A2DP) { it.call("connect") }
        if (canConnectCalls) withAudioProfile(BluetoothProfile.HEADSET) { it.call("connect") }
    }

    /** Calls stay with the AirPods when they could not be brought back. */
    fun disconnectAudio() {
        withAudioProfile(BluetoothProfile.A2DP) { it.call("disconnect") }
        if (canConnectCalls) withAudioProfile(BluetoothProfile.HEADSET) { it.call("disconnect") }
    }

    fun reconnectA2dp() = withAudioProfile(BluetoothProfile.A2DP) {
        it.call("disconnect")
        delay(500.milliseconds)
        it.call("connect")
    }

    fun waitForA2dpConnection(
        context: Context,
        onConnected: () -> Unit
    ): BroadcastReceiver {
        val appContext = context.applicationContext
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val timeoutHandler = android.os.Handler(android.os.Looper.getMainLooper())
        lateinit var receiver: BroadcastReceiver

        // Nothing is announced any more when they are connected already
        fun finish() {
            if (finished.compareAndSet(false, true)) {
                try {
                    appContext.unregisterReceiver(receiver)
                } catch (_: Exception) {}
                onConnected()
            }
        }

        val cleanupRunnable = Runnable {
            if (finished.compareAndSet(false, true)) {
                try {
                    appContext.unregisterReceiver(receiver)
                } catch (_: Exception) {}
            }
        }

        receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val state = intent.getIntExtra(
                    BluetoothProfile.EXTRA_STATE,
                    BluetoothProfile.STATE_DISCONNECTED
                )
                val previousState = intent.getIntExtra(
                    BluetoothProfile.EXTRA_PREVIOUS_STATE,
                    BluetoothProfile.STATE_DISCONNECTED
                )
                val device = intent.getParcelableExtra(
                    BluetoothDevice.EXTRA_DEVICE,
                    BluetoothDevice::class.java
                )

                if (
                    state == BluetoothProfile.STATE_CONNECTED &&
                    previousState != BluetoothProfile.STATE_CONNECTED &&
                    device?.address == macAddress.value
                ) {
                    timeoutHandler.removeCallbacks(cleanupRunnable)
                    finish()
                }
            }
        }

        appContext.registerReceiver(
            receiver,
            IntentFilter(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED),
            RECEIVER_EXPORTED
        )
        timeoutHandler.postDelayed(cleanupRunnable, 8_000L)
        withAudioProfile(BluetoothProfile.A2DP) {
            if (it.getConnectionState(bluetoothDevice) == BluetoothProfile.STATE_CONNECTED) finish()
        }

        return receiver
    }
}

interface DeviceState
interface DeviceSettings
interface DeviceMetadata {
    val name: String
    val iconName: String
}
