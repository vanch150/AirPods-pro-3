package me.kavishdevar.librepods

import android.app.Application
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room3.Room
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.kavishdevar.librepods.database.LibrePodsDatabase
import me.kavishdevar.librepods.presentation.overlays.IslandWindow
import me.kavishdevar.librepods.presentation.overlays.ProximityCardWindow
import me.kavishdevar.librepods.repository.AppDataRepository
import me.kavishdevar.librepods.repository.AppleRepository
import me.kavishdevar.librepods.repository.HeartRateRepository
import me.kavishdevar.librepods.repository.RecordingRepository
import me.kavishdevar.librepods.repository.WidgetConfigRepository
import me.kavishdevar.librepods.services.LibrePodsAccessibilityService
import me.kavishdevar.librepods.utils.XposedServiceHolder
import me.kavishdevar.librepods.utils.XposedState

class LibrePodsApplication: Application(), XposedServiceHelper.OnServiceListener, DefaultLifecycleObserver {
    val database: LibrePodsDatabase by lazy {
        Room.databaseBuilder(
            applicationContext,
            LibrePodsDatabase::class.java,
            "librepods.db"
        ).build()
    }

    val appleRepository by lazy { AppleRepository(database.appleDao()) }
    val appDataRepository by lazy { AppDataRepository(applicationContext, database.appSettingsDao(), database.appStateDao()) }
    val widgetConfigRepository by lazy { WidgetConfigRepository(database.widgetConfigDao()) }

    val recordingRepository by lazy { RecordingRepository(applicationContext) }
    val heartRateRepository by lazy { HeartRateRepository(database.heartRateDao()) }

    val healthConnectClient: HealthConnectClient? by lazy {
        val status = HealthConnectClient.getSdkStatus(this)
        if (status == HealthConnectClient.SDK_AVAILABLE) {
            HealthConnectClient.getOrCreate(this)
        } else {
            null
        }
    }

    private val islandWindowDelegate = lazy {
        IslandWindow(
            LibrePodsAccessibilityService.instance.value ?: applicationContext,
            appDataRepository.settings.value
        )
    }
    val islandWindow: IslandWindow by islandWindowDelegate

    private val proximityCardWindowDelegate = lazy {
        ProximityCardWindow(
            LibrePodsAccessibilityService.instance.value ?: applicationContext,
            appDataRepository.settings.value
        )
    }
    val proximityCardWindow: ProximityCardWindow by proximityCardWindowDelegate

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super<Application>.onCreate()

        System.loadLibrary("hiddenapi")

        XposedServiceHelper.registerListener(this)

        // One-time sync migration when bootstrap cache doesn't exist yet (upgrade/fresh install);
        // every subsequent launch reads SharedPreferences synchronously in <1ms without blocking Room.
        val repo = appDataRepository
        if (!repo.hasBootstrapCache) {
            runBlocking(Dispatchers.IO) {
                repo.awaitInitialized()
            }
        }

        scope.launch {
            LibrePodsAccessibilityService.instance.collect {
                Log.d("LibrePodsApplication", "LibrePodsAccessibilityService instance: $it")
                if (islandWindowDelegate.isInitialized()) {
                    islandWindow.updateContext(it ?: applicationContext)
                }
                if (proximityCardWindowDelegate.isInitialized()) {
                    proximityCardWindow.updateContext(it ?: applicationContext)
                }
            }
        }

        scope.launch {
            repo.settings.collect {
                if (islandWindowDelegate.isInitialized()) {
                    islandWindow.updateSettings(it)
                }
                if (proximityCardWindowDelegate.isInitialized()) {
                    proximityCardWindow.updateSettings(it)
                }
            }
        }

        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
    }

    override fun onResume(owner: LifecycleOwner) {
        XposedState.isAvailable = XposedServiceHolder.service != null
        XposedState.bluetoothScopeEnabled = XposedServiceHolder.service?.scope?.contains("com.google.android.bluetooth") == true || XposedServiceHolder.service?.scope?.contains("com.android.bluetooth") == true
    }

    override fun onServiceBind(service: XposedService) {
        XposedServiceHolder.service = service
        XposedState.isAvailable = true
        XposedState.bluetoothScopeEnabled = XposedServiceHolder.service?.scope?.contains("com.google.android.bluetooth") == true || XposedServiceHolder.service?.scope?.contains("com.android.bluetooth") == true
    }

    override fun onServiceDied(p0: XposedService) {
        XposedServiceHolder.service = null
        XposedState.isAvailable = false
    }
}
