package me.kavishdevar.librepods.core.devices

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.bluetooth.aacp.AACPManager
import me.kavishdevar.librepods.core.bluetooth.aacp.packet.AACPPacket
import me.kavishdevar.librepods.core.bluetooth.aacp.rtbuddy.proto.SensorServiceType
import me.kavishdevar.librepods.core.bluetooth.aacp.types.AppleEvent
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.bluetooth.att.ATTHandle
import me.kavishdevar.librepods.core.bluetooth.att.ATTManager
import me.kavishdevar.librepods.core.data.StemAction
import me.kavishdevar.librepods.core.data.apple.BuddyState
import me.kavishdevar.librepods.core.data.audio.MicrophoneFrame
import me.kavishdevar.librepods.core.data.audio.MicrophoneState
import me.kavishdevar.librepods.core.data.recording.Recording
import me.kavishdevar.librepods.core.data.recording.RecordingState
import me.kavishdevar.librepods.core.utils.GestureDetector
import me.kavishdevar.librepods.core.utils.GestureFeedback
import me.kavishdevar.librepods.core.utils.HeadTracking
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val TAG = "AppleDevice"

@SuppressLint("MissingPermission")
class AppleDevice(
    override val context: Context,
    override val bluetoothAdapter: BluetoothAdapter,
    override val bluetoothDevice: BluetoothDevice,
    currentState: ConnectionState
) : Device<AppleState, AppleSettings, AppleMetadata> {
    companion object {
        fun resolveListeningModeConfigs(raw: Int, supportsAdaptive: Boolean): Int {
            return if (raw != 0) raw else if (supportsAdaptive) 0x0E else 0x06
        }

        // Off (0x01) only counts towards the two-mode minimum when the AirPods actually allow it
        fun computeToggledListeningMode(currentByte: Int, modeBit: Int, allowOff: Boolean = true): Int {
            return if ((currentByte and modeBit) != 0) {
                val next = currentByte and modeBit.inv()
                val usableMask = if (allowOff) 0x0F else 0x0E
                if (Integer.bitCount(next and usableMask) >= 2) next else currentByte
            } else {
                currentByte or modeBit
            }
        }

        /** Next mode in the user's cycle (1=Off, 3=Transparency, 4=Adaptive, 2=ANC). */
        fun nextListeningMode(
            currentMode: Int,
            configByte: Int,
            allowOff: Boolean,
            supportsAdaptive: Boolean
        ): Int {
            fun modesFor(mask: Int) = buildList {
                if (allowOff && (mask and 0x01) != 0) add(1)
                if ((mask and 0x04) != 0) add(3)
                if (supportsAdaptive && (mask and 0x08) != 0) add(4)
                if ((mask and 0x02) != 0) add(2)
            }
            val modes = modesFor(configByte).takeIf { it.size >= 2 } ?: modesFor(0x0F)
            return modes[(modes.indexOf(currentMode) + 1) % modes.size]
        }
    }

    override val macAddress = MacAddress(bluetoothDevice.address)
    private val _state = MutableStateFlow(AppleState())
    override val state = _state.asStateFlow()

    private val _settings = MutableStateFlow(AppleSettings())
    override val settings = _settings.asStateFlow()

    private val _metadata = MutableStateFlow(AppleMetadata())
    override val metadata = _metadata.asStateFlow()

    private val _connectionState = MutableStateFlow(currentState)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _events = MutableSharedFlow<AppleEvent>()
    val events = _events.asSharedFlow()

    private val _microphoneFrames = MutableSharedFlow<MicrophoneFrame>(
        extraBufferCapacity = 64
    )
    val microphoneFrames = _microphoneFrames.asSharedFlow()

    private val _connectionNumber = MutableStateFlow(0)
    override val connectionNumber = _connectionNumber.asStateFlow()

    private val _aacpPackets = MutableStateFlow<List<AACPPacket>>(emptyList())
    val aacpPackets: StateFlow<List<AACPPacket>> = _aacpPackets.asStateFlow()

    internal fun recordAacpPacket(packet: AACPPacket) {
        _aacpPackets.update { current ->
            if (current.size >= 200) current.drop(current.size - 199) + packet else current + packet
        }
    }

    internal fun clearAacpPackets() {
        _aacpPackets.value = emptyList()
    }

    fun loadInitialState(state: AppleState, settings: AppleSettings, metadata: AppleMetadata) {
        _state.update { current ->
            current.copy(
                capabilities = current.capabilities.ifEmpty { state.capabilities },
                magicKeys = state.magicKeys + current.magicKeys,
                controlStates = state.controlStates + current.controlStates
            )
        }
        _settings.value = settings
        val fallbackName = bluetoothDevice.alias ?: bluetoothDevice.name ?: "AirPods"
        _metadata.update { current ->
            current.copy(
                name = current.name.ifBlank { metadata.name.ifBlank { fallbackName } },
                model = if (current.model != AirPodsModel.UNKNOWN) current.model else metadata.model,
                modelName = current.modelName.ifBlank { metadata.modelName },
                modelNumber = current.modelNumber.ifBlank { metadata.modelNumber },
                manufacturer = current.manufacturer.ifBlank { metadata.manufacturer },
                serialNumber = current.serialNumber.ifBlank { metadata.serialNumber },
                leftSerialNumber = current.leftSerialNumber.ifBlank { metadata.leftSerialNumber },
                rightSerialNumber = current.rightSerialNumber.ifBlank { metadata.rightSerialNumber },
                version1 = current.version1.ifBlank { metadata.version1 },
                version2 = current.version2.ifBlank { metadata.version2 },
                version3 = current.version3.ifBlank { metadata.version3 },
                hardwareRevision = current.hardwareRevision.ifBlank { metadata.hardwareRevision },
                updaterIdentifier = current.updaterIdentifier.ifBlank { metadata.updaterIdentifier },
                color = if (current.color != me.kavishdevar.librepods.core.data.apple.DeviceColor.Unknown) current.color else metadata.color
            )
        }
    }

    // exists because audio processing is done by Service and other parts use Device as source of truth for microphone state and I didn't want to make whole updateState public
    fun updateMicrophoneState(
        transform: (MicrophoneState) -> MicrophoneState
    ) {
        _state.update {
            it.copy(
                microphoneState = transform(it.microphoneState)
            )
        }
    }

    // should use applestate.state which gives the actual state from proximity instead of creating our own ConnectionSTate.AVAILABLE... well
    // BLE only moves between DISCONNECTED and AVAILABLE and must never override a running connect()
    internal fun compareAndSetConnectionState(
        expected: ConnectionState,
        new: ConnectionState
    ): Boolean = _connectionState.compareAndSet(expected, new)

    internal inline fun updateState(
        transform: (AppleState) -> AppleState
    ) {
        _state.update(transform)
    }

    internal inline fun updateMetadata(
        transform: (AppleMetadata) -> AppleMetadata
    ) {
        _metadata.update(transform)
    }

    fun updateSettings(
        transform: (AppleSettings) -> AppleSettings
    ) {
        _settings.update(transform)
    }

    internal suspend fun emitEvent(event: AppleEvent) {
        _events.emit(event)
    }

    internal fun emitMicrophoneFrame(frame: MicrophoneFrame) {
        if (!_microphoneFrames.tryEmit(frame)) Log.w("AppleDevice", "mic frame buffer full, dropped ts=${frame.timestamp}")
    }

    val aacp = AACPManager(this)
    val att = ATTManager(this)

    // What the app asked for. The observed BuddyState alone is not enough: late packets can arrive after a stop.
    @Volatile
    internal var headTrackingRequested = false
    @Volatile
    internal var hrRequested = false

    /** Set while an incoming call listens for nods, so leaving the head tracking screen does not stop it. */
    @Volatile
    var callGesturesActive = false

    /** True after an explicit [disconnect]; the service must not reconnect the session on its own then. */
    @Volatile
    var disconnectRequested = false
        private set

    private val isConnecting = java.util.concurrent.atomic.AtomicBoolean(false)


    // ik, probably wrong place. TODO
    private val gestureDetector by lazy {
        GestureDetector()
    }

    init {
        updateMetadata {
            it.copy(
                name = bluetoothDevice.alias ?: bluetoothDevice.name ?: "AirPods"
            )
        }
    }

    internal fun onAacpSocketClosed() {
        _state.update { it.copy(caseLidOpen = false, lastDisconnected = System.currentTimeMillis()) }
        _connectionState.update {
            if (aacp.isConnected()) it else ConnectionState.DISCONNECTED
        }
    }

    override fun connect(): Boolean {
        disconnectRequested = false
        if (aacp.isConnected()) {
            if (_connectionState.value != ConnectionState.CONNECTED) {
                _connectionState.update { ConnectionState.CONNECTED }
            }
            return true
        }
        if (!isConnecting.compareAndSet(false, true)) {
            Log.d(TAG, "Connect already in progress for ${macAddress.toRedactedString()}")
            return false
        }

        try {
            _connectionState.update {
                ConnectionState.CONNECTING
            }

            val success = aacp.connect() // && att.connect()

            if (success) {
                CoroutineScope(Dispatchers.IO).launch {
                    _state.update {
                        it.copy(
                            loudSoundReductionEnabled = readATTCharacteristic(ATTHandle.LOUD_SOUND_REDUCTION)?.getOrNull(0)?.toInt() == 1,
                            transparencyData = readATTCharacteristic(ATTHandle.TRANSPARENCY) ?: byteArrayOf(),
                            hearingAidData = readATTCharacteristic(ATTHandle.HEARING_AID) ?: byteArrayOf()
                        )
                    }
                }
            }

            // Re-evaluated on every CAS retry, so a socket closed meanwhile never ends up as CONNECTED
            _connectionState.update {
                if (aacp.isConnected()) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED
            }
            val connected = _connectionState.value == ConnectionState.CONNECTED
            if (connected) {
                _connectionNumber.update { it + 1 }
            }

            return connected
        } finally {
            isConnecting.set(false)
        }
    }

    override fun disconnect() {
        disconnectRequested = true
        _state.update {
            it.copy(
                lastDisconnected = System.currentTimeMillis()
            )
        }
        _connectionState.update {
            ConnectionState.DISCONNECTING
        }

        aacp.disconnect()
//        att.disconnect()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            try {
                bluetoothDevice.disconnect()
            } catch (e: SecurityException) {
                Log.d(TAG, "bluetoothDevice.disconnect() requires privileged permission on API 37+: ${e.message}")
            } catch (e: Exception) {
                Log.e(TAG, "couldn't disconnect bluetooth device", e)
            }
        }

        _connectionState.update {
            ConnectionState.DISCONNECTED
        }
    }

    fun setControlCommand(identifier: ControlCommandIdentifier, value: ByteArray): Boolean = aacp.sendControlCommand(identifier.value, value)
    fun setControlCommand(identifier: ControlCommandIdentifier, value: Byte): Boolean = aacp.sendControlCommand(identifier.value, value)
    fun setControlCommand(identifier: ControlCommandIdentifier, value: Int): Boolean = aacp.sendControlCommand(identifier.value, value)
    fun setControlCommand(identifier: ControlCommandIdentifier, value: Boolean): Boolean = aacp.sendControlCommand(identifier.value, value)

    suspend fun writeATTCharacteristic(handle: ATTHandle, value: ByteArray): Boolean {
        val success = att.writeCharacteristic(handle, value)
        if (success) {
            when (handle) {
                ATTHandle.LOUD_SOUND_REDUCTION -> _state.update { it.copy(loudSoundReductionEnabled = value.getOrNull(0)?.toInt() == 1) }
                ATTHandle.TRANSPARENCY -> _state.update { it.copy(transparencyData = value) }
                ATTHandle.HEARING_AID -> _state.update { it.copy(hearingAidData = value) }
            }
        }
        return success
    }

    // can't use att notifications; keeping ATT connected causes airpods to disconnect every few seconds for some reason
    // we will poll the characteristic every 1 seconds instead.
    fun observeATTCharacteristic(handle: ATTHandle): Job = CoroutineScope(Dispatchers.IO).launch {
        while (true) {
            val value = readATTCharacteristic(handle)
            if (value != null) {
                when (handle) {
                    ATTHandle.LOUD_SOUND_REDUCTION -> _state.update { it.copy(loudSoundReductionEnabled = value.getOrNull(0)?.toInt() == 1) }
                    ATTHandle.TRANSPARENCY -> _state.update { it.copy(transparencyData = value) }
                    ATTHandle.HEARING_AID -> _state.update { it.copy(hearingAidData = value) }
                }
            }
            delay(1000.milliseconds)
        }
    }

    suspend fun readATTCharacteristic(handle: ATTHandle): ByteArray? = att.readCharacteristic(handle)

    fun requestMicrophoneStream() = aacp.requestMicrophoneStream()
    fun endMicrophoneStream() {
        aacp.endMicrophoneStream()
        reconnectA2dp()
    }

    fun startRecording(recording: Recording) {
        requestMicrophoneStream()
        updateState {
            it.copy(
                recordingState = RecordingState(
                    isRecording = true,
                    recording = recording
                )
            )
        }
    }
    fun stopRecording() {
        endMicrophoneStream()
        updateState {
            it.copy(
                recordingState = RecordingState(
                    isRecording = false,
                    recording = null
                ),
                microphoneState = MicrophoneState(),
            )
        }
    }

    fun effectiveListeningModeConfigs(): Int {
        val raw = state.value.controlStates[ControlCommandIdentifier.LISTENING_MODE_CONFIGS]?.getOrNull(0)?.toInt() ?: 0
        val supportsAdaptive = AirPodsSpecs.getSpec(metadata.value.model).baseCapabilities
            .contains(BaseCapability.ADAPTIVE_AUDIO)
        return resolveListeningModeConfigs(raw, supportsAdaptive)
    }

    private val cycleLock = Any()

    /** Shared by the Quick Settings tile and the stem so both follow the configured modes. */
    fun cycleListeningMode(): Boolean = synchronized(cycleLock) {
        val controls = state.value.controlStates
        val next = nextListeningMode(
            currentMode = controls[ControlCommandIdentifier.LISTENING_MODE]?.getOrNull(0)?.toInt() ?: 3,
            configByte = effectiveListeningModeConfigs(),
            allowOff = controls[ControlCommandIdentifier.ALLOW_OFF_OPTION]?.getOrNull(0)?.toInt() == 1,
            supportsAdaptive = AirPodsSpecs.getSpec(metadata.value.model).baseCapabilities
                .contains(BaseCapability.ADAPTIVE_AUDIO)
        )
        setControlCommand(ControlCommandIdentifier.LISTENING_MODE, next)
    }

    fun toggleListeningMode(modeBit: Int) {
        val currentByte = effectiveListeningModeConfigs()
        val allowOff = state.value.controlStates[ControlCommandIdentifier.ALLOW_OFF_OPTION]
            ?.getOrNull(0)?.toInt() == 1
        val newValue = computeToggledListeningMode(currentByte, modeBit, allowOff)
        setControlCommand(ControlCommandIdentifier.LISTENING_MODE_CONFIGS, newValue)
    }

    fun seedCachedCaseBattery(battery: Battery) {
        if (battery.component != BatteryComponent.CASE || battery.level !in 1..100) return
        _state.update { current ->
            val existing = current.battery.find { it.component == BatteryComponent.CASE }
            if (existing != null && existing.level in 1..100) {
                current
            } else {
                current.copy(
                    battery = (current.battery.filterNot { it.component == BatteryComponent.CASE } + battery).toSet()
                )
            }
        }
    }

    fun setLongPressAction(side: String, action: StemAction) {
        _settings.update {
            if (side.lowercase() == "left") it.copy(leftLongPressAction = action) else it.copy(rightLongPressAction = action)
        }
        // Remember the change until it has really been sent, e.g. when edited while disconnected
        _settings.update { it.copy(longPressSyncPending = true) }
        syncLongPressConfig()
    }

    fun syncLongPressConfig() {
        if (!aacp.isConnected()) return
        val cfg = _settings.value
        val leftCustomized = cfg.leftLongPressAction != StemAction.CYCLE_listening_mode_MODES
        val rightCustomized = cfg.rightLongPressAction != StemAction.CYCLE_listening_mode_MODES
        val longPressCustomized = leftCustomized || rightCustomized

        // First update native CLICK_HOLD_MODE (byte 0 = right, byte 1 = left: 0x01 = Listening Mode, 0x05 = Assistant)
        val rightCode: Byte = if (cfg.rightLongPressAction == StemAction.DIGITAL_ASSISTANT) 0x05 else 0x01
        val leftCode: Byte = if (cfg.leftLongPressAction == StemAction.DIGITAL_ASSISTANT) 0x05 else 0x01
        val holdModeSent = setControlCommand(ControlCommandIdentifier.CLICK_HOLD_MODE, byteArrayOf(rightCode, leftCode))

        // Enable raw long-press stem events when either bud is set to Assistant so Android handles it reliably without Apple host
        val gesturesSent = aacp.sendRawGesturesConfig(longPressCustomized = longPressCustomized)

        if (holdModeSent && gesturesSent) {
            _settings.update {
                val unchanged = it.leftLongPressAction == cfg.leftLongPressAction &&
                    it.rightLongPressAction == cfg.rightLongPressAction
                if (unchanged) it.copy(longPressSyncPending = false) else it
            }
        }
    }

    /** Returns false when the AirPods did not get the new name; nothing is changed locally then. */
    fun renameDevice(newName: String): Boolean {
        val cleaned = newName.trim()
        if (cleaned.isEmpty() || !aacp.sendRename(cleaned)) return false
        try {
            bluetoothDevice.setAlias(metadata.value.name)
        } catch (e: Exception) {
            Log.d(TAG, "Could not update Bluetooth alias: ${e.message}")
        }
        return true
    }

    private fun firmwareMajor(): Int = metadata.value.firmwareMajor ?: 8

    fun startHeadTracking() {
        val sensorServiceType = when (metadata.value.model) {
            AirPodsModel.AIRPODS_5,
            AirPodsModel.AIRPODS_5_WCC -> {
                SensorServiceType.CMA_COMMAND
            }
            else -> {
                if (firmwareMajor() >= 8) SensorServiceType.DEVMOTION6 else SensorServiceType.ACTIVITY
            }
        }
        headTrackingRequested = true
        val sent = aacp.setSensorServiceReportInterval(
            sensorServiceType = sensorServiceType,
            interval = _settings.value.headTrackingInterval
        )
        if (!sent) headTrackingRequested = false
        _state.update {
            it.copy(
                headTrackingState = when {
                    !sent -> BuddyState.INACTIVE
                    it.headTrackingState == BuddyState.ACTIVE -> BuddyState.ACTIVE
                    else -> BuddyState.WAITING
                }
            )
        }
    }

    fun stopHeadTracking() {
        val sensorServiceType = when (metadata.value.model) {
            AirPodsModel.AIRPODS_5,
            AirPodsModel.AIRPODS_5_WCC -> {
                SensorServiceType.CMA_COMMAND
            }
            else -> {
                if (firmwareMajor() >= 8) SensorServiceType.DEVMOTION6 else SensorServiceType.ACTIVITY
            }
        }
        headTrackingRequested = false
        aacp.setSensorServiceReportInterval(
            sensorServiceType = sensorServiceType,
            interval = Duration.ZERO
        )
        _state.update {
            it.copy(
                headTrackingState = BuddyState.INACTIVE,
            )
        }
        gestureDetector.stopDetection()
    }

    // TODO: multiple callbacks
    fun detectHeadGestures(callback: (Boolean) -> Unit) {
        GestureFeedback.ensureInitialized(context)
        if (!headTrackingRequested || state.value.headTrackingState != BuddyState.ACTIVE) startHeadTracking()
        val started = gestureDetector.startDetection(HeadTracking.motionReport, callback)
        if (!started) {
            Log.w(TAG, "Failed to start gesture detection, probably because already running.")
        }
    }

    fun stopHeadGestureDetection() {
        gestureDetector.stopDetection()
    }

    fun setHeadGesturesEnabled(enabled: Boolean) {
        _settings.update {
            it.copy(headGesturesEnabled = enabled)
        }
    }

    fun setHeadTrackingInterval(interval: Duration) {
        _settings.update {
            it.copy(headTrackingInterval = interval)
        }
        startHeadTracking()
    }

    fun setPostureAlertEnabled(enabled: Boolean) {
        _settings.update {
            it.copy(postureAlertEnabled = enabled)
        }
    }

    fun setPostureAlertThreshold(threshold: Int) {
        _settings.update {
            it.copy(postureAlertThreshold = threshold)
        }
    }

    fun setCustomEqEnabled(enabled: Boolean) {
        aacp.setCustomEq(_state.value.customEq.copy(state = if(enabled) 2 else 1))
    }

    fun setCustomEq(low: Int, mid: Int, high: Int) {
        require(low in 0..100)
        require(mid in 0..100)
        require(high in 0..100)
        aacp.setCustomEq(_state.value.customEq.copy(low = low, mid = mid, high = high))
    }

    // AACPManager sets hrmActive true when a valid reading is received
    fun startHr(): Boolean {
        hrRequested = true
        val success = aacp.setSensorServiceReportInterval(
            sensorServiceType = if (firmwareMajor() >= 9) SensorServiceType.HEARTRATE_COMMAND else SensorServiceType.HEARTRATE,
            interval = 1.seconds
        )
        if (success) {
            _state.update {
                it.copy(
                    hrmState = if (it.hrmState == BuddyState.ACTIVE) BuddyState.ACTIVE else BuddyState.WAITING
                )
            }
        } else {
            hrRequested = false
        }
        return success
    }
    fun stopHr(): Boolean {
        hrRequested = false
        val success = aacp.setSensorServiceReportInterval(
            sensorServiceType = if (firmwareMajor() >= 9) SensorServiceType.HEARTRATE_COMMAND else SensorServiceType.HEARTRATE,
            interval = Duration.ZERO
        )
        _state.update {
            it.copy(
                hrmState = BuddyState.INACTIVE,
                currentHeartRate = null
            )
        }
        return success
    }

    fun sendRawPacket(data: ByteArray): Boolean = aacp.sendRawPacket(data)

////    private val _cameraAction = MutableStateFlow(
////        sharedPreferences.getString("camera_action", null)
////            ?.let { value -> StemPressType.entries.find { it.name == value } })
////
////    val cameraAction: StateFlow<StemPressType?> = _cameraAction
////
////    fun setCameraAction(action: StemPressType?) {
////        sharedPreferences.edit {
////            if (action == null) remove("camera_action")
////            else putString("camera_action", action.name)
////        }
////        _cameraAction.value = action
////    }

}

private fun countEnabledModes(byteValue: Int): Int {
    var count = 0
    if ((byteValue and 0x01) != 0) count++
    if ((byteValue and 0x02) != 0) count++
    if ((byteValue and 0x04) != 0) count++
    if ((byteValue and 0x08) != 0) count++
    return count
}
