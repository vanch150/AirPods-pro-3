package me.kavishdevar.librepods.services.qs

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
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
import me.kavishdevar.librepods.core.devices.BatteryStatus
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
    private var lastRenderKey: String? = null

    protected open val observeBleSightings: Boolean = false

    protected abstract fun updateTile()

    protected fun commitTileIfChanged(renderKey: String, apply: (Tile) -> Unit) {
        val tile = qsTile ?: return
        if (lastRenderKey == renderKey) return
        apply(tile)
        try {
            tile.updateTile()
            lastRenderKey = renderKey
        } catch (_: Exception) {}
    }

    internal fun refreshFromHub() {
        lastRenderKey = null
        updateTile()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        lastRenderKey = null
        updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        AirPodsRuntimeHub.registerListeningTile(this)
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
            AirPodsRuntimeHub.ensureServiceStartedThrottled(this)
        }
        lastRenderKey = null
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

        if (observeBleSightings) {
            scope.launch {
                AirPodsRuntimeHub.bleSightings.collect {
                    updateTile()
                }
            }
        }

        scope.launch {
            PixelPrefsRepository.getInstance(this@ReactiveAirPodsTileService).config.collect {
                updateTile()
            }
        }
    }

    override fun onStopListening() {
        AirPodsRuntimeHub.unregisterListeningTile(this)
        listeningScope?.cancel()
        listeningScope = null
        lastRenderKey = null
        super.onStopListening()
    }

    override fun onDestroy() {
        AirPodsRuntimeHub.unregisterListeningTile(this)
        listeningScope?.cancel()
        listeningScope = null
        lastRenderKey = null
        super.onDestroy()
    }
}

// The Intent overload is only used below Android 14, where the PendingIntent one does not exist
@SuppressLint("StartActivityAndCollapseDeprecated")
internal fun TileService.launchActivityUnlocking(requestCode: Int, intent: Intent) {
    val options = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA -> {
            ActivityOptions.makeBasic()
                .setPendingIntentCreatorBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                )
                .toBundle()
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            @Suppress("DEPRECATION")
            ActivityOptions.makeBasic()
                .setPendingIntentCreatorBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
                .toBundle()
        }
        else -> null
    }
    val pi = PendingIntent.getActivity(
        this,
        requestCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        options
    )
    val launcher = Runnable {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
    if (isLocked) {
        unlockAndRun(launcher)
    } else {
        launcher.run()
    }
}

private fun TileService.launchSheet(requestCode: Int) {
    val intent = Intent(this, QuickSettingsDialogActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
    launchActivityUnlocking(requestCode, intent)
}

private fun TileService.launchMainRoute(route: String, requestCode: Int) {
    val intent = Intent(this, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(LibrePodsIntents.Extras.OPEN_ROUTE, route)
    }
    launchActivityUnlocking(requestCode, intent)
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
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        if (device?.connectionState?.value == ConnectionState.CONNECTED) {
            val mode = AirPodsRuntimeHub.currentListeningMode(device)
            val modeName = if (mode == 1) {
                getString(R.string.qs_mode_off_tile_label)
            } else {
                AirPodsRuntimeHub.modeShortLabel(this, mode)
            }
            val stateVal = if (mode == 1) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            val subtitle = getString(R.string.qs_tile_cycle_subtitle)
            val iconRes = AirPodsRuntimeHub.modeIconRes(mode)
            commitTileIfChanged("c:$stateVal:$modeName:$subtitle:$iconRes") { tile ->
                tile.state = stateVal
                tile.label = modeName
                tile.subtitle = subtitle
                tile.icon = Icon.createWithResource(this, iconRes)
                tile.stateDescription = modeName
            }
        } else {
            val label = getString(R.string.qs_tile_cycle_label)
            val subtitle = getString(R.string.qs_status_disconnected)
            commitTileIfChanged("d:$label:$subtitle") { tile ->
                tile.state = Tile.STATE_INACTIVE
                tile.label = label
                tile.subtitle = subtitle
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_anc)
                tile.stateDescription = subtitle
            }
        }
    }
}

/**
 * Tile 3: One-tap AirPods takeover/connect back from Windows PC or other devices.
 * Always keeps its clear Takeover identity and forces audio routing to Pixel on tap.
 */
class AirPodsTakeoverTileService : ReactiveAirPodsTileService() {
    override fun onClick() {
        super.onClick()
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        AirPodsRuntimeHub.connectOrTakeover(this, device?.macAddress)
    }

    override fun updateTile() {
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        val state = device?.connectionState?.value
        val label = getString(R.string.qs_tile_takeover_short_label)
        when (state) {
            ConnectionState.CONNECTED -> {
                val subtitle = getString(R.string.qs_tile_takeover_connected)
                commitTileIfChanged("conn:$label:$subtitle") { tile ->
                    tile.state = Tile.STATE_ACTIVE
                    tile.label = label
                    tile.subtitle = subtitle
                    tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_takeover)
                    tile.stateDescription = subtitle
                }
            }

            ConnectionState.CONNECTING -> {
                val subtitle = getString(R.string.connecting)
                commitTileIfChanged("ing:$label:$subtitle") { tile ->
                    tile.state = Tile.STATE_ACTIVE
                    tile.label = label
                    tile.subtitle = subtitle
                    tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_takeover)
                    tile.stateDescription = subtitle
                }
            }

            ConnectionState.AVAILABLE -> {
                val subtitle = getString(R.string.qs_tile_takeover_nearby)
                commitTileIfChanged("avail:$label:$subtitle") { tile ->
                    tile.state = Tile.STATE_INACTIVE
                    tile.label = label
                    tile.subtitle = subtitle
                    tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_takeover)
                    tile.stateDescription = subtitle
                }
            }

            else -> {
                val subtitle = getString(R.string.qs_tile_takeover_subtitle)
                commitTileIfChanged("disc:$label:$subtitle") { tile ->
                    tile.state = Tile.STATE_INACTIVE
                    tile.label = label
                    tile.subtitle = subtitle
                    tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_takeover)
                    tile.stateDescription = subtitle
                }
            }
        }
    }
}

/**
 * Tile 4: Live Battery Gauge tile!
 * 1x1 renders a cached dynamic circular gauge with exact percentage; 2x1 shows L/R and Case charge.
 * Always remains tappable (STATE_INACTIVE when no data) to open Quick Control Sheet.
 */
class AirPodsBatteryTileService : ReactiveAirPodsTileService() {
    override fun onClick() {
        super.onClick()
        launchSheet(1004)
    }

    override fun updateTile() {
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        val batteries = device?.state?.value?.battery.orEmpty()
        val (lowestLevel, charging) = AirPodsRuntimeHub.lowestBudBattery(batteries)

        if (lowestLevel != null) {
            val left = batteries.find { it.component == BatteryComponent.LEFT }?.takeIf { it.level in 1..100 && it.status != BatteryStatus.DISCONNECTED }
            val right = batteries.find { it.component == BatteryComponent.RIGHT }?.takeIf { it.level in 1..100 && it.status != BatteryStatus.DISCONNECTED }
            val caseBat = batteries.find { it.component == BatteryComponent.CASE }?.takeIf { it.level in 1..100 }

            val lPref = getString(R.string.battery_prefix_left)
            val rPref = getString(R.string.battery_prefix_right)
            val cPref = getString(R.string.battery_prefix_case)

            val budsText = listOfNotNull(
                left?.let { "$lPref ${it.level}%" },
                right?.let { "$rPref ${it.level}%" }
            ).joinToString(" · ")

            val stateVal = if (device?.connectionState?.value == ConnectionState.CONNECTED) {
                Tile.STATE_ACTIVE
            } else {
                Tile.STATE_INACTIVE
            }
            val label = budsText.ifBlank { getString(R.string.qs_tile_battery_label) }
            val subtitle = caseBat?.let { "$cPref ${it.level}%" } ?: (device?.metadata?.value?.name?.ifBlank { "AirPods" } ?: "")
            commitTileIfChanged("b:$stateVal:$lowestLevel:$charging:$label:$subtitle") { tile ->
                tile.icon = QsDynamicIconRenderer.createBatteryGaugeIcon(lowestLevel, charging)
                tile.state = stateVal
                tile.label = label
                tile.subtitle = subtitle
                tile.stateDescription = "$lowestLevel%"
            }
        } else {
            val label = getString(R.string.qs_tile_battery_label)
            val subtitle = getString(R.string.qs_status_no_data)
            commitTileIfChanged("b:none:$label:$subtitle") { tile ->
                tile.icon = QsDynamicIconRenderer.createBatteryGaugeIcon(null, false)
                tile.state = Tile.STATE_INACTIVE
                tile.label = label
                tile.subtitle = subtitle
                tile.stateDescription = subtitle
            }
        }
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
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        val label = getString(R.string.qs_tile_conversation_label)
        if (device?.connectionState?.value == ConnectionState.CONNECTED) {
            val enabled = AirPodsRuntimeHub.isConversationAwarenessEnabled(device)
            val stateVal = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            val subtitle = if (enabled) getString(R.string.on) else getString(R.string.off)
            commitTileIfChanged("ca:$stateVal:$subtitle") { tile ->
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_conversation)
                tile.label = label
                tile.state = stateVal
                tile.subtitle = subtitle
                tile.stateDescription = subtitle
            }
        } else {
            val subtitle = getString(R.string.qs_status_disconnected)
            commitTileIfChanged("ca:off:$subtitle") { tile ->
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_conversation)
                tile.label = label
                tile.state = Tile.STATE_UNAVAILABLE
                tile.subtitle = subtitle
                tile.stateDescription = subtitle
            }
        }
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
        val device = AirPodsRuntimeHub.primaryAppleDevice()
        val label = getString(R.string.qs_tile_hearing_protection_label)
        if (device?.connectionState?.value == ConnectionState.CONNECTED) {
            val enabled = AirPodsRuntimeHub.isHearingProtectionEnabled(device)
            val stateVal = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            val subtitle = if (enabled) getString(R.string.qs_tile_protection_on) else getString(R.string.off)
            commitTileIfChanged("hp:$stateVal:$subtitle") { tile ->
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_hearing_protection)
                tile.label = label
                tile.state = stateVal
                tile.subtitle = subtitle
                tile.stateDescription = subtitle
            }
        } else {
            val subtitle = getString(R.string.qs_status_disconnected)
            commitTileIfChanged("hp:off:$subtitle") { tile ->
                tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_hearing_protection)
                tile.label = label
                tile.state = Tile.STATE_UNAVAILABLE
                tile.subtitle = subtitle
                tile.stateDescription = subtitle
            }
        }
    }
}

/**
 * Tile 7: Direct shortcut to Local Find AirPods (BLE RSSI radar + last GPS pin).
 */
class AirPodsFindTileService : ReactiveAirPodsTileService() {
    override val observeBleSightings: Boolean = true

    override fun onClick() {
        super.onClick()
        launchMainRoute(LibrePodsIntents.Routes.FIND_AIRPODS, 1007)
    }

    override fun updateTile() {
        val sighting = AirPodsRuntimeHub.bleSightings.value.values.maxByOrNull { it.smoothedRssi }
        val lastSaved = PixelPrefsRepository.getInstance(this).config.value.lastLocations.values
            .maxByOrNull { it.timestampMs }

        val label = getString(R.string.qs_tile_find_label)
        val (stateVal, subtitle) = when {
            sighting != null -> Tile.STATE_ACTIVE to getString(R.string.qs_tile_find_rssi, sighting.smoothedRssi.roundToInt())
            lastSaved != null -> Tile.STATE_INACTIVE to getString(R.string.qs_tile_find_saved_pin)
            else -> Tile.STATE_INACTIVE to getString(R.string.qs_tile_find_radar)
        }
        commitTileIfChanged("f:$stateVal:$subtitle") { tile ->
            tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_find_radar)
            tile.label = label
            tile.state = stateVal
            tile.subtitle = subtitle
            tile.stateDescription = subtitle
        }
    }
}
