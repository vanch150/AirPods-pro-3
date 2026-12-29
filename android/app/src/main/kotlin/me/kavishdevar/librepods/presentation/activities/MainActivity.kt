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

package me.kavishdevar.librepods.presentation.activities

//import dagger.hilt.android.AndroidEntryPoint
import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.IBinder
import android.service.quicksettings.TileService
import android.util.Log
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.flow.MutableStateFlow
import me.kavishdevar.librepods.BuildConfig
import me.kavishdevar.librepods.LibrePodsApplication
import me.kavishdevar.librepods.data.app.Design
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.presentation.design.LibrePodsTheme
import me.kavishdevar.librepods.data.app.NightTheme
import me.kavishdevar.librepods.presentation.navigation.NavigationRoot
import me.kavishdevar.librepods.presentation.utils.LocalDebugMode
import me.kavishdevar.librepods.repository.AppDataRepository
import me.kavishdevar.librepods.services.LibrePodsService
import me.kavishdevar.librepods.services.qs.AirPodsFindTileService
import me.kavishdevar.librepods.services.qs.AirPodsHeartRateTileService
import me.kavishdevar.librepods.services.qs.AirPodsPresetTileService
import me.kavishdevar.librepods.utils.XposedState

class MainActivity: ComponentActivity() {
    companion object {
        init {
            if (XposedState.isAvailable && XposedState.bluetoothScopeEnabled) {
                System.loadLibrary("fluoride_hooks")
            }
        }
    }

    val appDataRepository by lazy { (application as LibrePodsApplication).appDataRepository }
    private val pendingRoute = MutableStateFlow<String?>(null)

    private fun extractRoute(intent: Intent?): String? {
        if (intent == null) return null
        if (intent.action == TileService.ACTION_QS_TILE_PREFERENCES) return routeOfTile(intent)
        return intent.getStringExtra(LibrePodsIntents.Extras.OPEN_ROUTE)
    }

    /** A long press opens what the tile is about, the way the Wi-Fi tile opens the Wi-Fi settings. */
    private fun routeOfTile(intent: Intent): String {
        val tile = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        return when (tile?.className) {
            AirPodsHeartRateTileService::class.java.name -> LibrePodsIntents.Routes.HEART_RATE
            AirPodsFindTileService::class.java.name -> LibrePodsIntents.Routes.FIND_AIRPODS
            AirPodsPresetTileService::class.java.name -> LibrePodsIntents.Routes.AUTOMATIONS
            else -> LibrePodsIntents.Routes.AIRPODS
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractRoute(intent)?.let { route ->
            pendingRoute.value = route
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // On recreation (rotation, theme change) the intent is the old one and was already handled
        if (savedInstanceState == null) {
            extractRoute(intent)?.let { route ->
                pendingRoute.value = route
            }
        }

        setContent {
            val settings by appDataRepository.settings.collectAsState()

            val systemDarkTheme = isSystemInDarkTheme()

            val darkTheme = when (settings.nightMode) {
                NightTheme.Dark -> true
                NightTheme.Light -> false
                NightTheme.System -> systemDarkTheme
            }

            val view = LocalView.current
            val window = (view.context as Activity).window

            LaunchedEffect(darkTheme) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !darkTheme
                controller.isAppearanceLightNavigationBars = !darkTheme
            }

            LaunchedEffect(settings.useHighestRefreshRate) {
                val display = getSystemService(DisplayManager::class.java)
                    ?.getDisplay(Display.DEFAULT_DISPLAY)
                val targetRate = if (settings.useHighestRefreshRate) {
                    display?.supportedModes?.maxByOrNull { it.refreshRate }?.refreshRate ?: 0f
                } else {
                    0f
                }
                window.attributes = window.attributes.apply {
                    preferredRefreshRate = targetRate
                }
            }

            CompositionLocalProvider(
                LocalDebugMode provides settings.debugMode
            ) {
                LibrePodsTheme(
                    design = Design(
                        system = settings.designSystem,
                        iconStyle = settings.iconStyle,
                        blurTopBarInMaterial = settings.blurTopBarInMaterial,
                        progressiveBlurEnabled = settings.progressiveBlurTopBar,
                        hazePerformanceMode = settings.hazePerformanceMode,
                        hazeBlurStyle = settings.hazeBlurStyle,
                        colorStyle = settings.colorStyle,
                        paletteStyle = settings.paletteStyle,
                        overrideMaterialColor = settings.overrideMaterialColor,
                        contrastLevel = settings.contrastLevel,
                        amoledMode = settings.amoledMode
                    ),
                    accessibilitySettings = settings.accessibilitySettings,
                    fontSettings = settings.fontSettings,
                    darkTheme = darkTheme
                ) {
//                For demo screenshots
//                val windowInsetsController = WindowCompat.getInsetsController(window, window.decorView)
//                windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
//                windowInsetsController.hide(WindowInsetsCompat.Type.statusBars())

                    val routeToOpen by pendingRoute.collectAsState()
                    Main(
                        pendingRoute = routeToOpen,
                        onRouteConsumed = { pendingRoute.value = null }
                    )
                }
            }
        }
    }
}

@Composable
fun Main(
    pendingRoute: String? = null,
    onRouteConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val librepodsService = remember { mutableStateOf<LibrePodsService?>(null) }

    val appDataRepository: AppDataRepository = (LocalContext.current.applicationContext as LibrePodsApplication).appDataRepository
    val appState by appDataRepository.state.collectAsState()

    val onboardingComplete = appState.hasCompletedOnboarding

    val currentVersion = BuildConfig.VERSION_NAME.removeSuffix("-debug")
    val lastVersionShown = appState.lastVersionShown

    val releaseNotesShown = lastVersionShown == currentVersion

    // The service usually runs already: showing its devices at once saves an empty first screen
    val devicesState = remember(librepodsService.value) {
        librepodsService.value?.devices ?: AirPodsRuntimeHub.devices
    }.collectAsState()

    DisposableEffect(onboardingComplete) {
        if (!onboardingComplete) {
            onDispose { }
        } else {
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    val binder = service as LibrePodsService.LocalBinder
                    librepodsService.value = binder.getService()
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    librepodsService.value = null
                }
            }

            context.bindService(
                Intent(context, LibrePodsService::class.java),
                connection,
                Context.BIND_AUTO_CREATE
            )

            onDispose {
                try {
                    context.unbindService(connection)
                } catch (e: Exception) {
                    Log.w("Main", "Error while unbinding service: $e")
                }
            }
        }
    }

    // On every resume: the service picks up permissions granted meanwhile and restarts if it could not start
    LifecycleResumeEffect(onboardingComplete) {
        // Without this permission the service cannot enter the foreground and Android would kill the app
        val canStart = context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        if (onboardingComplete && canStart) {
            try {
                context.startForegroundService(Intent(context, LibrePodsService::class.java))
            } catch (e: Exception) {
                Log.w("Main", "Unable to start foreground service: $e")
            }
        }
        onPauseOrDispose { }
    }

    NavigationRoot(
        showReleaseNotes = !releaseNotesShown,
        updatesShown = {
            appDataRepository.updateState {
                it.copy(lastVersionShown = currentVersion)
            }
        },
        showOnboarding = !onboardingComplete,
        onboardingComplete = {
            appDataRepository.updateState {
                it.copy(hasCompletedOnboarding = true)
            }
        },
        devicesState = devicesState,
        pendingRoute = pendingRoute,
        onRouteConsumed = onRouteConsumed
    )
}
