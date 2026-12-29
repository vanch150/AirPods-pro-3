/*
    LibrePods - AirPods liberated from Apple’s ecosystem
    Copyright (C) 2025 LibrePods contributors

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/

package me.kavishdevar.librepods.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.bluetooth.att.ATTHandle
import me.kavishdevar.librepods.core.data.StemAction
import me.kavishdevar.librepods.core.data.heartrate.HeartRateSample
import me.kavishdevar.librepods.core.data.recording.Recording
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.AppleMetadata
import me.kavishdevar.librepods.core.devices.AppleSettings
import me.kavishdevar.librepods.core.devices.AppleState
import me.kavishdevar.librepods.data.xposed.XposedRemotePrefProvider
import me.kavishdevar.librepods.database.app.AppSettingsEntity
import me.kavishdevar.librepods.database.app.AppStateEntity
import me.kavishdevar.librepods.repository.AppDataRepository
import me.kavishdevar.librepods.repository.HeartRateRepository
import me.kavishdevar.librepods.repository.RecordingRepository
import kotlin.time.Duration
import kotlin.time.Instant

data class AppleUiState(
    val state: AppleState = AppleState(),
    val settings: AppleSettings = AppleSettings(),
    val metadata: AppleMetadata = AppleMetadata(),

    val appState: AppStateEntity = AppStateEntity(),
    val appSettings: AppSettingsEntity = AppSettingsEntity(),

    val isPremium: Boolean = true,
    val vendorIdHook: Boolean = false,
    val recordings: List<Recording> = emptyList(),

    val heartRateSamples: List<HeartRateSample> = emptyList(),

    val heartRateRange: ClosedRange<Long>? = null,
)

class AppleViewModel(
    private val device: AppleDevice,
    private val appDataRepository: AppDataRepository,
    private val recordingRepository: RecordingRepository,
    private val heartRateRepository: HeartRateRepository
) : ViewModel(), DeviceViewModel {
    val events = device.events
    val aacpPackets = device.aacpPackets

    private val cachedVendorIdHook: Boolean by lazy {
        XposedRemotePrefProvider.create().getBoolean("vendor_id_hook", false)
    }

    private var attObserveJob: Job? = null

    private val _heartRateRange = MutableStateFlow<ClosedRange<Long>?>(null)

    private val heartRateSamples: Flow<List<HeartRateSample>> = _heartRateRange
        .flatMapLatest { range ->
            if (range == null) {
                flowOf(emptyList())
            } else {
                val startInstant = Instant.fromEpochMilliseconds(range.start)
                val endInstant = Instant.fromEpochMilliseconds(range.endInclusive)
                heartRateRepository.observe(startInstant, endInstant)
            }
        }

    private val deviceDetails = combine(
        device.state,
        device.settings,
        device.metadata
    ) { state, settings, metadata ->
        Triple(state, settings, metadata)
    }

    private val appData = combine(
        appDataRepository.state,
        appDataRepository.settings
    ) { appState, appSettings ->
        Pair(appState, appSettings)
    }

    val uiState = combine(
        deviceDetails,
        appData,
        _heartRateRange,
        heartRateSamples
    ) { (state, settings, metadata), (appState, appSettings), heartRateRange, heartRateSamples ->
        AppleUiState(
            state = state,
            settings = settings,
            metadata = metadata,
            isPremium = true,
            vendorIdHook = cachedVendorIdHook,
            heartRateRange = heartRateRange,
            heartRateSamples = heartRateSamples,
            appState = appState,
            appSettings = appSettings
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        AppleUiState(
            state = device.state.value,
            settings = device.settings.value,
            metadata = device.metadata.value,
            isPremium = true,
            vendorIdHook = cachedVendorIdHook
        )
    )

    fun disconnect() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { device.disconnectByUser() }
    }
    fun recordings(): List<Recording> = recordingRepository.recordings()

    fun setControlCommand(identifier: ControlCommandIdentifier, value: ByteArray) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.setControlCommand(identifier, value)
        }
    }

    fun setControlCommand(identifier: ControlCommandIdentifier, value: Byte) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.setControlCommand(identifier, value)
        }
    }

    fun setControlCommand(identifier: ControlCommandIdentifier, value: Int) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.setControlCommand(identifier, value)
        }
    }

    fun setControlCommand(identifier: ControlCommandIdentifier, value: Boolean) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.setControlCommand(identifier, value)
        }
    }

    fun writeATTCharacteristic(handle: ATTHandle, value: ByteArray) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.writeATTCharacteristic(handle, value)
        }
    }

    fun observeATTCharacteristic(handle: ATTHandle) {
        attObserveJob?.cancel()
        attObserveJob = device.observeATTCharacteristic(handle)
    }
    fun stopObservingATTCharacteristic() {
        attObserveJob?.cancel()
        attObserveJob = null
    }

    override fun onCleared() {
        stopObservingATTCharacteristic()
        super.onCleared()
    }

    fun startRecording() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.startRecording(recordingRepository.createRecording())
        }
    }
    fun stopRecording() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.stopRecording()
        }
    }

    fun toggleListeningMode(modeBit: Int) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.toggleListeningMode(modeBit)
        }
    }

    fun setLongPressAction(side: String, action: StemAction) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.setLongPressAction(side, action)
        }
    }

    fun renameDevice(newName: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            onResult(
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    device.renameDevice(newName)
                }
            )
        }
    }

    fun startHeadTracking() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.startHeadTracking()
        }
    }
    fun stopHeadTracking() {
        if (device.callGesturesActive) return // an incoming call still needs the sensor
        // Not viewModelScope: it is cancelled when the screen closes, exactly when the stop must be sent
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            device.stopHeadTracking()
        }
    }

    fun setHeadGesturesEnabled(enabled: Boolean) = device.setHeadGesturesEnabled(enabled)

    fun setCustomEqEnabled(enabled: Boolean) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.setCustomEqEnabled(enabled)
        }
    }
    fun setCustomEq(low: Int, mid: Int, high: Int) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.setCustomEq(low, mid, high)
        }
    }

    fun detectHeadGestures(callback: (Boolean) -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.detectHeadGestures(callback)
        }
    }
    fun stopHeadGestureDetection() {
        device.stopHeadGestureDetection()
    }
    fun setHeadTrackingInterval(interval: Duration) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.setHeadTrackingInterval(interval)
        }
    }

    fun setPostureAlertEnabled(enabled: Boolean) = device.setPostureAlertEnabled(enabled)
    fun setPostureAlertThreshold(threshold: Int) = device.setPostureAlertThreshold(threshold)

    fun startHr() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.startHr()
        }
    }
    fun stopHr() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            device.stopHr()
        }
    }
    fun setHrRange(range: ClosedRange<Long>) {
        _heartRateRange.value = range
    }

    fun updateSettings( transform : (AppleSettings) -> AppleSettings) {
        device.updateSettings(transform)
    }

    fun sendRawPacket(data: ByteArray): Boolean = device.sendRawPacket(data)
}
