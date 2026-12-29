package me.kavishdevar.librepods.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.AppleSettings
import me.kavishdevar.librepods.data.xposed.XposedRemotePrefProvider
import me.kavishdevar.librepods.database.app.AppSettingsEntity
import me.kavishdevar.librepods.database.app.AppStateEntity
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.MaterialCapsule
import me.kavishdevar.librepods.repository.AppDataRepository
import me.kavishdevar.librepods.services.LibrePodsAccessibilityService

data class AppUiState(
    val state: AppStateEntity = AppStateEntity(),
    val settings: AppSettingsEntity = AppSettingsEntity(),

    val accessibilityServiceAvailable: Boolean = false,
    val vendorIdHook: Boolean = false,
    val isPremium: Boolean = true,

    val showResetDialog: Boolean = false,
)

class AppSettingsViewModel(
    private val appDataRepository: AppDataRepository,
) : ViewModel() {

    private val xposedRemotePref = XposedRemotePrefProvider.create()

    private val vendorIdHook = MutableStateFlow(
        xposedRemotePref.getBoolean("vendor_id_hook", false)
    )

    private var _showResetDialog = MutableStateFlow(false)

    private val appData = combine(
        appDataRepository.state,
        appDataRepository.settings
    ) { appState, appSettings ->
        Pair(appState, appSettings)
    }

    private val extras = combine(
        vendorIdHook,
        LibrePodsAccessibilityService.instance,
    ) { hook, accessibilityService ->
        Pair(hook, accessibilityService != null)
    }

    val uiState = combine(
        appData,
        extras,
        _showResetDialog
    ) { (state, settings), (hookEnabled, accessibilityAvailable), showReset ->
        AppUiState(
            state = state,
            settings = settings,
            isPremium = true,
            vendorIdHook = hookEnabled,
            accessibilityServiceAvailable = accessibilityAvailable,
            showResetDialog = showReset
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppUiState(
            state = appDataRepository.state.value,
            settings = appDataRepository.settings.value,
            isPremium = true,
            vendorIdHook = vendorIdHook.value,
            accessibilityServiceAvailable = LibrePodsAccessibilityService.instance.value != null,
            showResetDialog = _showResetDialog.value
        )
    )

    private fun appleDevices(): List<AppleDevice> =
        AirPodsRuntimeHub.devices.value.values.filterIsInstance<AppleDevice>()

    /** The popup switches are stored per device; app settings apply them to every known AirPods. */
    val deviceSettings: StateFlow<List<AppleSettings>> = AirPodsRuntimeHub.devices
        .flatMapLatest { devices ->
            val settings = devices.values.filterIsInstance<AppleDevice>().map { it.settings }
            if (settings.isEmpty()) flowOf(emptyList()) else combine(settings) { it.toList() }
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            appleDevices().map { it.settings.value }
        )

    fun updateDeviceSettings(transform: (AppleSettings) -> AppleSettings) =
        appleDevices().forEach { it.updateSettings(transform) }

    fun currentBudsBattery(): Int? =
        appleDevices().firstNotNullOfOrNull { MaterialCapsule.budsBattery(it.state.value.battery) }

    fun updateSettings(
        transform: (AppSettingsEntity) -> AppSettingsEntity
    ) = appDataRepository.updateSettings(transform)

    fun updateState(
        transform: (AppStateEntity) -> AppStateEntity
    ) = appDataRepository.updateState(transform)

    fun setVendorIdHook(enabled: Boolean) {
        xposedRemotePref.putBoolean("vendor_id_hook", enabled)
        vendorIdHook.value = enabled
    }

    fun showResetDialog() {
        _showResetDialog.value = true
    }

    fun resetDialogDismissed() {
        _showResetDialog.value = false
    }

    fun resetAppSettings(onComplete: () -> Unit = {}) {
        _showResetDialog.value = false
        viewModelScope.launch {
            // onComplete restarts the app, so the defaults must be on disk first
            appDataRepository.resetAppSettings()
            onComplete()
        }
    }
}
