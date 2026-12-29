package me.kavishdevar.librepods.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.navigation3.runtime.NavBackStack
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.core.devices.Device
import kotlinx.serialization.builtins.ListSerializer
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.database.Converters

/** A stack that an older version of the app has stored can hold a screen that is gone: then the app starts anew. */
@Composable
fun rememberScreenNavBackStack(vararg elements: Screen): NavBackStack<Screen> = rememberSaveable(
    saver = Saver(
        save = { Converters.cbor.encodeToByteArray(ListSerializer(Screen.serializer()), it.toList()) },
        restore = { bytes ->
            runCatching { Converters.cbor.decodeFromByteArray(ListSerializer(Screen.serializer()), bytes) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let { NavBackStack(*it.toTypedArray()) }
        }
    )
) { NavBackStack(*elements) }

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

    // Opens right on the wanted screen when it is already known, without passing the list first
    val firstScreen = remember {
        when {
            showOnboarding -> null
            pendingRoute != null -> screenOf(pendingRoute, devices)
            showReleaseNotes -> null
            else -> devices.values.connectedApple()?.let { Screen.AppleScreen(it.macAddress) }
        }
    }
    val backStack = rememberScreenNavBackStack(
        *listOfNotNull(if (showOnboarding) Screen.Onboarding else Screen.DeviceList, firstScreen).toTypedArray()
    )
    // A new value shows the current screen without a transition
    var jump by remember { mutableIntStateOf(0) }

    LaunchedEffect(showOnboarding) {
        if (!showOnboarding && backStack.size == 1 && backStack.firstOrNull() == Screen.Onboarding) {
            backStack.clear()
            backStack.add(Screen.DeviceList)
        }
    }

    val connectedDevice = devices.values.firstOrNull {
        it.connectionState.collectAsState().value == ConnectionState.CONNECTED
    }

    var autoNavigatedForMac by rememberSaveable {
        mutableStateOf(firstScreen?.let { devices.values.connectedApple()?.macAddress?.value })
    }

    LaunchedEffect(connectedDevice?.macAddress?.value) {
        if (connectedDevice == null) {
            autoNavigatedForMac = null
        }
    }

    LaunchedEffect(pendingRoute, showOnboarding) {
        if (!showOnboarding && pendingRoute != null) {
            // Right after a start the service has not listed the devices yet
            val target = screenOf(pendingRoute, devices) ?: withTimeoutOrNull(5_000L) {
                snapshotFlow { screenOf(pendingRoute, devicesState.value) }.filterNotNull().first()
            }
            if (target != null) {
                autoNavigatedForMac = connectedDevice?.macAddress?.value
                while (backStack.size > 1 && backStack.lastOrNull() != target) {
                    backStack.removeAt(backStack.lastIndex)
                }
                if (backStack.lastOrNull() != target) {
                    backStack.add(target)
                    jump++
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

    key(jump) {
        AppNavGraph(
            backStack = backStack,
            devicesState = devicesState,
            showReleaseNotes = showReleaseNotes,
            updatesShown = updatesShown,
            onboardingComplete = onboardingComplete,
        )
    }
}

private fun Collection<Device<*, *, *>>.connectedApple(): AppleDevice? =
    filterIsInstance<AppleDevice>().firstOrNull { it.connectionState.value == ConnectionState.CONNECTED }

/** Null for an unknown route, and for a screen of the AirPods while none are known. */
private fun screenOf(route: String, devices: Map<MacAddress, Device<*, *, *>>): Screen? {
    val apple by lazy { devices.values.connectedApple() ?: devices.values.firstNotNullOfOrNull { it as? AppleDevice } }
    return when (route) {
        LibrePodsIntents.Routes.AIRPODS -> apple?.let { Screen.AppleScreen(it.macAddress) }
        LibrePodsIntents.Routes.HEART_RATE -> apple?.let { Screen.HeartRate(it.macAddress) }
        LibrePodsIntents.Routes.FIND_AIRPODS -> Screen.FindAirPods
        LibrePodsIntents.Routes.AUTOMATIONS -> Screen.Automations
        LibrePodsIntents.Routes.QS_SETTINGS -> Screen.QuickSettingsConfig
        LibrePodsIntents.Routes.WIDGETS -> Screen.Widgets
        else -> null
    }
}
