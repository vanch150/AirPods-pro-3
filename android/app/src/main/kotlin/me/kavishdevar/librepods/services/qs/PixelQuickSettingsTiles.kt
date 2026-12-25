package me.kavishdevar.librepods.services.qs

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.data.app.LibrePodsIntents
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.presentation.activities.MainActivity
import me.kavishdevar.librepods.presentation.activities.QuickSettingsDialogActivity
import kotlin.math.roundToInt

/**
 * Base reactive TileService that actively observes AirPods device state, battery,
 * BLE sightings, and PixelPrefs while the Quick Settings shade is open.
 */
abstract class ReactiveAirPodsTileService : TileService() {
    private var listeningScope: CoroutineScope? = null

    protected abstract fun updateTile()

    override fun onTileAdded() {
        super.onTileAdded()
        updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()

        listeningScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        listeningScope = scope

        scope.launch {
            AirPodsRuntimeHub.devices.collectLatest {
                updateTile()
                val device = AirPodsRuntimeHub.primaryAppleDevice() ?: return@collectLatest
                combine(
                    device.connectionState,
                    device.state,
                    device.metadata
                ) { _, _, _ -> Unit }.collect {
                    updateTile()
                }
            }
        }

        scope.launch {
            AirPodsRuntimeHub.bleSightings.collect {
                updateTile()
            }
        }

        scope.launch {
            PixelPrefsRepository.getInstance(this@ReactiveAirPodsTileService).config.collect {
                updateTile()
            }
        }
    }

    override fun onStopListening() {
        listeningScope?.cancel()
        listeningScope = null
        super.onStopListening()
    }

    override fun onDestroy() {
        listeningScope?.cancel()
        listeningScope = null
        super.onDestroy()
    }
}

private fun TileService.launchSheet(requestCode: Int) {
    val intent = Intent(this, QuickSettingsDialogActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
    val pi = PendingIntent.getActivity(
        this,
        requestCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startActivityAndCollapse(pi)
    } else {
        @Suppress("DEPRECATION")
        startActivityAndCollapse(intent)
    }
}

private fun TileService.launchMainRoute(route: String, requestCode: Int) {
    val intent = Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(LibrePodsIntents.Extras.OPEN_ROUTE, route)
    }
    val pi = PendingIntent.getActivity(
        this,
        requestCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startActivityAndCollapse(pi)
    } else {
        @Suppress("DEPRECATION")
        startActivityAndCollapse(intent)
    }
}

/**
 * Tile 2: One-tap instant listening mode cycler (Transparency -> Adaptive -> ANC [-> Off]).
 * Uses STATE_INACTIVE when disconnected so tapping seamlessly connects/takes over.
 */
class AirPodsCycleModeTileService : ReactiveAirPodsTileService() {
    override fun onClick() {
        super.onClick()
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        if (device?.connectionState?.value == ConnectionState.CONNECTED) {
            AirPodsRuntimeHub.cycleListeningMode(this, device.macAddress)
        } else {
            AirPodsRuntimeHub.connectOrTakeover(this)
        }
    }

    override fun updateTile() {
        val tile = qsTile ?: return
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        if (device?.connectionState?.value == ConnectionState.CONNECTED) {
            val mode = AirPodsRuntimeHub.currentListeningMode(device)
            val modeName = AirPodsRuntimeHub.modeShortLabel(this, mode)
            tile.state = if (mode == 1) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            tile.label = modeName
            tile.subtitle = getString(R.string.qs_tile_cycle_subtitle)
            tile.icon = Icon.createWithResource(this, AirPodsRuntimeHub.modeIconRes(mode))
            tile.stateDescription = modeName
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.label = getString(R.string.qs_tile_cycle_label)
            tile.subtitle = getString(R.string.qs_status_disconnected)
            tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_anc)
            tile.stateDescription = getString(R.string.qs_status_disconnected)
        }
        try { tile.updateTile() } catch (_: Exception) {}
    }
}

/**
 * Tile 3: One-tap AirPods takeover/connect back from Windows PC or other devices.
 */
class AirPodsTakeoverTileService : ReactiveAirPodsTileService() {
    override fun onClick() {
        super.onClick()
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        if (device?.connectionState?.value == ConnectionState.CONNECTED) {
            launchSheet(1003)
        } else {
            AirPodsRuntimeHub.connectOrTakeover(this, device?.macAddress)
        }
    }

    override fun updateTile() {
        val tile = qsTile ?: return
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        val state = device?.connectionState?.value
        when (state) {
            ConnectionState.CONNECTED -> {
                val battery = AirPodsRuntimeHub.formatCompactBattery(this, device.state.value.battery)
                tile.state = Tile.STATE_ACTIVE
                tile.label = device.metadata.value.name.ifBlank { "AirPods" }
                tile.subtitle = battery.ifBlank { getString(R.string.island_connected_text) }
                tile.icon = Icon.createWithResource(this, R.drawable.ic_airpods)
                tile.stateDescription = getString(R.string.island_connected_text)
            }

            ConnectionState.CONNECTING -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = getString(R.string.connecting)
                tile.subtitle = device.metadata.value.name
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_takeover)
                tile.stateDescription = getString(R.string.connecting)
            }

            ConnectionState.AVAILABLE -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = getString(R.string.qs_tile_takeover_label)
                tile.subtitle = getString(R.string.qs_tile_takeover_nearby)
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_takeover)
                tile.stateDescription = getString(R.string.qs_tile_takeover_nearby)
            }

            else -> {
                val bonded = AirPodsRuntimeHub.findAnyBondedAppleDevice(this)
                tile.state = Tile.STATE_INACTIVE
                tile.label = getString(R.string.qs_tile_takeover_label)
                tile.subtitle = bonded?.name ?: getString(R.string.qs_tile_takeover_subtitle)
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_takeover)
                tile.stateDescription = getString(R.string.qs_status_disconnected)
            }
        }
        try { tile.updateTile() } catch (_: Exception) {}
    }
}

/**
 * Tile 4: Live Battery Gauge tile!
 * 1x1 renders a dynamic circular gauge with exact percentage; 2x1 shows L/R and Case charge.
 * Always remains tappable (STATE_INACTIVE when no data) to open Quick Control Sheet.
 */
class AirPodsBatteryTileService : ReactiveAirPodsTileService() {
    override fun onClick() {
        super.onClick()
        launchSheet(1004)
    }

    override fun updateTile() {
        val tile = qsTile ?: return
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        val batteries = device?.state?.value?.battery.orEmpty()
        val (lowestLevel, charging) = AirPodsRuntimeHub.lowestBudBattery(batteries)

        tile.icon = QsDynamicIconRenderer.createBatteryGaugeIcon(lowestLevel, charging)

        if (lowestLevel != null) {
            val left = batteries.find { it.component == BatteryComponent.LEFT }?.takeIf { it.level in 1..100 }
            val right = batteries.find { it.component == BatteryComponent.RIGHT }?.takeIf { it.level in 1..100 }
            val caseBat = batteries.find { it.component == BatteryComponent.CASE }?.takeIf { it.level in 1..100 }

            val lPref = getString(R.string.battery_prefix_left)
            val rPref = getString(R.string.battery_prefix_right)
            val cPref = getString(R.string.battery_prefix_case)

            val budsText = listOfNotNull(
                left?.let { "$lPref ${it.level}%" },
                right?.let { "$rPref ${it.level}%" }
            ).joinToString(" · ")

            tile.state = if (device?.connectionState?.value == ConnectionState.CONNECTED) {
                Tile.STATE_ACTIVE
            } else {
                Tile.STATE_INACTIVE
            }
            tile.label = budsText.ifBlank { getString(R.string.qs_tile_battery_label) }
            tile.subtitle = caseBat?.let { "$cPref ${it.level}%" } ?: (device?.metadata?.value?.name ?: "")
            tile.stateDescription = "$lowestLevel%"
        } else {
            tile.state = Tile.STATE_INACTIVE
            tile.label = getString(R.string.qs_tile_battery_label)
            tile.subtitle = getString(R.string.qs_status_no_data)
            tile.stateDescription = getString(R.string.qs_status_no_data)
        }

        try { tile.updateTile() } catch (_: Exception) {}
    }
}

/**
 * Tile 5: Dedicated toggle for Conversation Awareness.
 */
class AirPodsConversationTileService : ReactiveAirPodsTileService() {
    override fun onClick() {
        super.onClick()
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        if (device?.connectionState?.value == ConnectionState.CONNECTED) {
            AirPodsRuntimeHub.toggleConversationAwareness(this, device.macAddress)
        }
    }

    override fun updateTile() {
        val tile = qsTile ?: return
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_conversation)
        tile.label = getString(R.string.qs_tile_conversation_label)
        if (device?.connectionState?.value == ConnectionState.CONNECTED) {
            val enabled = AirPodsRuntimeHub.isConversationAwarenessEnabled(device)
            tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.subtitle = if (enabled) getString(R.string.on) else getString(R.string.off)
            tile.stateDescription = tile.subtitle
        } else {
            tile.state = Tile.STATE_UNAVAILABLE
            tile.subtitle = getString(R.string.qs_status_disconnected)
            tile.stateDescription = tile.subtitle
        }
        try { tile.updateTile() } catch (_: Exception) {}
    }
}

/**
 * Tile 6: Dedicated toggle for EN 352 Hearing Protection (82 dBA limiter).
 */
class AirPodsHearingProtectionTileService : ReactiveAirPodsTileService() {
    override fun onClick() {
        super.onClick()
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        if (device?.connectionState?.value == ConnectionState.CONNECTED) {
            AirPodsRuntimeHub.toggleHearingProtection(this, device.macAddress)
        }
    }

    override fun updateTile() {
        val tile = qsTile ?: return
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_hearing_protection)
        tile.label = getString(R.string.qs_tile_hearing_protection_label)
        if (device?.connectionState?.value == ConnectionState.CONNECTED) {
            val enabled = AirPodsRuntimeHub.isHearingProtectionEnabled(device)
            tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.subtitle = if (enabled) getString(R.string.qs_tile_protection_on) else getString(R.string.off)
            tile.stateDescription = tile.subtitle
        } else {
            tile.state = Tile.STATE_UNAVAILABLE
            tile.subtitle = getString(R.string.qs_status_disconnected)
            tile.stateDescription = tile.subtitle
        }
        try { tile.updateTile() } catch (_: Exception) {}
    }
}

/**
 * Tile 7: Direct shortcut to Local Find AirPods (BLE RSSI radar + last GPS pin).
 */
class AirPodsFindTileService : ReactiveAirPodsTileService() {
    override fun onClick() {
        super.onClick()
        launchMainRoute(LibrePodsIntents.Routes.FIND_AIRPODS, 1007)
    }

    override fun updateTile() {
        val tile = qsTile ?: return
        val sighting = AirPodsRuntimeHub.bleSightings.value.values.maxByOrNull { it.smoothedRssi }
        val lastSaved = PixelPrefsRepository.getInstance(this).config.value.lastLocations.values
            .maxByOrNull { it.timestampMs }

        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_find_radar)
        tile.label = getString(R.string.qs_tile_find_label)

        when {
            sighting != null -> {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = getString(R.string.qs_tile_find_rssi, sighting.smoothedRssi.roundToInt())
            }
            lastSaved != null -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = getString(R.string.qs_tile_find_saved_pin)
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = getString(R.string.qs_tile_find_radar)
            }
        }
        tile.stateDescription = tile.subtitle
        try { tile.updateTile() } catch (_: Exception) {}
    }
}
