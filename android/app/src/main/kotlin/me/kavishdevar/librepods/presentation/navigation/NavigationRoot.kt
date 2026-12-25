package me.kavishdevar.librepods.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSerializable
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.NavBackStack
import kotlinx.serialization.serializer
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.core.devices.Device
import me.kavishdevar.librepods.data.app.LibrePodsIntents

@Composable
fun rememberScreenNavBackStack(vararg elements: Screen): NavBackStack<Screen> {
    return rememberSerializable(serializer = serializer()) {
        NavBackStack(*elements)
    }
}

@Composable
fun NavigationRoot(
    showReleaseNotes: Boolean = false,
    updatesShown: () -> Unit = {},
    showOnboarding: Boolean = false,
    onboardingComplete: () -> Unit = {},
    devicesState: State<Map<MacAddress, Device<*, *, *>>>,
    pendingRoute: String? = null,
    onRouteConsumed: () -> Unit = {}
) {
    val devices by devicesState

    val backStack = rememberScreenNavBackStack(
        if (showOnboarding) Screen.Onboarding else Screen.DeviceList
    )

    LaunchedEffect(showOnboarding) {
        if (!showOnboarding && backStack.size == 1 && backStack.firstOrNull() == Screen.Onboarding) {
            backStack.clear()
            backStack.add(Screen.DeviceList)
        }
    }

    val connectedDevice = devices.values.firstOrNull {
        it.connectionState.collectAsState().value == ConnectionState.CONNECTED
    }

    var autoNavigatedForMac by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(connectedDevice?.macAddress?.value) {
        if (connectedDevice == null) {
            autoNavigatedForMac = null
        }
    }

    LaunchedEffect(pendingRoute, showOnboarding) {
        if (!showOnboarding && pendingRoute != null) {
            val target = when (pendingRoute) {
                LibrePodsIntents.Routes.FIND_AIRPODS -> Screen.FindAirPods
                LibrePodsIntents.Routes.AUTOMATIONS -> Screen.Automations
                LibrePodsIntents.Routes.QS_SETTINGS -> Screen.QuickSettingsConfig
                else -> null
            }
            if (target != null) {
                autoNavigatedForMac = connectedDevice?.macAddress?.value
                while (backStack.size > 1 && backStack.lastOrNull() != target) {
                    backStack.removeAt(backStack.lastIndex)
                }
                if (backStack.lastOrNull() != target) {
                    backStack.add(target)
                }
            }
            onRouteConsumed()
        }
    }

    LaunchedEffect(connectedDevice, pendingRoute, showOnboarding, showReleaseNotes) {
        val mac = connectedDevice?.macAddress?.value
        if (
            connectedDevice != null &&
            mac != null &&
            mac != autoNavigatedForMac &&
            !showReleaseNotes &&
            pendingRoute == null &&
            !showOnboarding &&
            backStack.lastOrNull() == Screen.DeviceList
        ) {
            val targetScreen = when (connectedDevice) {
                is AppleDevice -> Screen.AppleScreen(connectedDevice.macAddress)
            }

            autoNavigatedForMac = mac
            if (targetScreen !in backStack) {
                backStack.add(targetScreen)
            }
        }
    }

    AppNavGraph(
        backStack = backStack,
        devicesState = devicesState,
        showReleaseNotes = showReleaseNotes,
        updatesShown = updatesShown,
        onboardingComplete = onboardingComplete,
    )
}
