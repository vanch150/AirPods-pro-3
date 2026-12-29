package me.kavishdevar.librepods.services.bluetooth

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.core.devices.DeviceComponent
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.utils.HeadOrientation
import me.kavishdevar.librepods.core.utils.HeadPose
import me.kavishdevar.librepods.core.utils.HeadTracking
import me.kavishdevar.librepods.core.utils.SensorMount
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub

/**
 * The app's end of the head tracker, [HeadTrackerDevice] is the other one. It says which AirPods are connected and
 * sends the movements of the head, but only while Android wants them: the sensor costs charge.
 */
object HeadTrackerLink {
    const val METHOD = "head_tracker"
    const val TRACKER = "tracker"
    const val APP = "app"

    // To the tracker
    const val ATTACH = 1
    const val DETACH = 2
    const val POSE = 3
    const val ASSISTANT = 4
    const val TURN_OFF = 5

    // To the app
    const val WANTED = 1

    const val SHELL_UID = 2000
    private const val TAG = "HeadTrackerLink"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var session: Job? = null

    private val helper = MutableStateFlow<IBinder?>(null)

    /** The process started by adb is there. */
    val isReady: Flow<Boolean> = helper.map { it != null }.distinctUntilChanged()

    /** Presses the assistant key of a headset, which an app may not do itself. False without the process of adb. */
    fun pressAssistantKey(): Boolean {
        val target = helper.value?.takeIf { it.isBinderAlive } ?: return false
        send(target, ASSISTANT) {}
        return true
    }

    /** The process gives the page back to the system and ends. */
    fun turnOff() {
        helper.value?.let { send(it, TURN_OFF) {} }
    }

    /** One for all sessions: Android has to learn that the reference changed between two of them. */
    private val orientation = HeadOrientation()

    @Synchronized
    fun connect(tracker: IBinder): IBinder {
        session?.cancel()
        val wanted = MutableStateFlow(false)
        val job = scope.launch { serve(tracker, wanted) }
        session = job
        helper.value = tracker
        fun ended() {
            job.cancel()
            helper.compareAndSet(tracker, null)
        }
        try {
            tracker.linkToDeath(::ended, 0)
        } catch (_: RemoteException) {
            ended()
        }
        return object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != WANTED || getCallingUid() != SHELL_UID) return super.onTransact(code, data, reply, flags)
                wanted.value = data.readInt() != 0
                return true
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun serve(tracker: IBinder, wanted: StateFlow<Boolean>) {
        AirPodsRuntimeHub.devices
            .map { devices -> devices.values.filterIsInstance<AppleDevice>() }
            .distinctUntilChanged()
            .flatMapLatest { devices ->
                if (devices.isEmpty()) flowOf(null)
                else combine(devices.map { device -> combine(device.connectionState, device.metadata) { state, metadata ->
                    device.takeIf { state == ConnectionState.CONNECTED && SensorMount.rightAxis(metadata.model, DeviceComponent.RIGHT) != null }
                } }) { ready -> ready.firstNotNullOfOrNull { it } }
            }
            .distinctUntilChanged()
            .collectLatest { device ->
                if (device == null) return@collectLatest
                send(tracker, ATTACH) { writeString(device.macAddress.value) }
                try {
                    wanted.collectLatest { if (it) follow(tracker, device) }
                } finally {
                    send(tracker, DETACH) {}
                }
            }
    }

    private suspend fun follow(tracker: IBinder, device: AppleDevice) {
        Log.i(TAG, "Android follows the head")
        device.setSpatialTracking(true)
        try {
            HeadTracking.motionReport.filterNotNull().collect { report ->
                val right = SensorMount.rightAxis(device.metadata.value.model, device.state.value.primaryComponent)
                val pose = right?.let { orientation.update(report, it) }
                if (pose != null) send(tracker, POSE) { writePose(pose) }
            }
            awaitCancellation()
        } finally {
            device.setSpatialTracking(false)
            Log.i(TAG, "Android no longer follows the head")
        }
    }

    private fun Parcel.writePose(pose: HeadPose) {
        pose.rotation.forEach { writeFloat(it) }
        pose.velocity.forEach { writeFloat(it) }
        writeInt(pose.reference)
    }

    internal inline fun send(target: IBinder, code: Int, write: Parcel.() -> Unit) {
        val data = Parcel.obtain()
        try {
            data.write()
            target.transact(code, data, null, IBinder.FLAG_ONEWAY)
        } catch (_: RemoteException) {
            // The other end is gone, its death ends the session
        } finally {
            data.recycle()
        }
    }
}
