package me.kavishdevar.librepods.presentation.widgets

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.data.apple.BuddyState
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.AppleState
import me.kavishdevar.librepods.core.devices.BaseCapability
import me.kavishdevar.librepods.core.devices.Battery
import me.kavishdevar.librepods.core.devices.BatteryComponent
import me.kavishdevar.librepods.core.devices.BatteryStatus
import me.kavishdevar.librepods.core.devices.ConnectionState
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.PixelPrefsRepository

@Serializable
data class WidgetBattery(
    val level: Int,
    val charging: Boolean = false,
    /** Remembered from the last session, shown dimmed. */
    val stale: Boolean = false
)

@Serializable
enum class WidgetConnection { CONNECTED, CONNECTING, NEARBY, DISCONNECTED }

/** Everything the widgets draw. Saved, so they still show the last known data when the service is not running. */
@Serializable
data class WidgetSnapshot(
    val mac: String,
    val name: String = "AirPods",
    val connection: WidgetConnection = WidgetConnection.DISCONNECTED,
    val left: WidgetBattery? = null,
    val right: WidgetBattery? = null,
    val case: WidgetBattery? = null,
    val headset: WidgetBattery? = null,
    /** 1 = Off, 2 = ANC, 3 = Transparency, 4 = Adaptive. */
    val mode: Int = 3,
    val offAllowed: Boolean = false,
    val adaptiveStrength: Int = 50,
    val conversation: Boolean = false,
    val protection: Boolean = false,
    val earDetection: Boolean = true,
    val adaptiveVolume: Boolean = false,
    val supportsModes: Boolean = true,
    val supportsAdaptive: Boolean = true,
    val supportsConversation: Boolean = true,
    val supportsProtection: Boolean = true,
    val supportsAdaptiveVolume: Boolean = true,
    val supportsHeartRate: Boolean = true,
    val measuringHeartRate: Boolean = false
) {
    val isConnected: Boolean get() = connection == WidgetConnection.CONNECTED

    val modes: List<Int>
        get() = buildList {
            if (offAllowed) add(1)
            add(3)
            if (supportsAdaptive) add(4)
            add(2)
        }

    /** The bud that runs out first, or the headphones. */
    val lowestBud: WidgetBattery?
        get() = listOfNotNull(left, right).minByOrNull { it.level } ?: headset

    companion object {
        fun from(device: AppleDevice): WidgetSnapshot {
            val capabilities = AirPodsSpecs.getSpec(device.metadata.value.model).baseCapabilities
            return from(
                mac = device.macAddress.value,
                name = device.metadata.value.name,
                connection = device.connectionState.value,
                state = device.state.value,
                earDetection = device.settings.value.earDetectionEnabled,
                capabilities = capabilities
            )
        }

        internal fun from(
            mac: String,
            name: String,
            connection: ConnectionState,
            state: AppleState,
            earDetection: Boolean,
            capabilities: Set<BaseCapability>
        ): WidgetSnapshot {
            fun control(id: ControlCommandIdentifier): Int? = state.controlStates[id]?.getOrNull(0)?.toInt()
            fun battery(component: BatteryComponent): WidgetBattery? =
                state.battery.find { it.component == component && it.level in 1..100 }?.toWidgetBattery()
            return WidgetSnapshot(
                mac = mac,
                name = name.ifBlank { "AirPods" },
                connection = when (connection) {
                    ConnectionState.CONNECTED -> WidgetConnection.CONNECTED
                    ConnectionState.CONNECTING -> WidgetConnection.CONNECTING
                    ConnectionState.AVAILABLE -> WidgetConnection.NEARBY
                    else -> WidgetConnection.DISCONNECTED
                },
                left = battery(BatteryComponent.LEFT),
                right = battery(BatteryComponent.RIGHT),
                case = battery(BatteryComponent.CASE),
                headset = battery(BatteryComponent.HEADSET),
                mode = control(ControlCommandIdentifier.LISTENING_MODE)?.takeIf { it in 1..4 } ?: 3,
                offAllowed = control(ControlCommandIdentifier.ALLOW_OFF_OPTION) == 1,
                adaptiveStrength = control(ControlCommandIdentifier.AUTO_ANC_STRENGTH)?.takeIf { it in 0..100 } ?: 50,
                conversation = control(ControlCommandIdentifier.CONVERSATION_DETECT_CONFIG) == 1,
                protection = control(ControlCommandIdentifier.PPE_TOGGLE_CONFIG) == 1,
                earDetection = earDetection,
                adaptiveVolume = control(ControlCommandIdentifier.ADAPTIVE_VOLUME_CONFIG) == 1,
                supportsModes = BaseCapability.LISTENING_MODE in capabilities,
                supportsAdaptive = BaseCapability.ADAPTIVE_AUDIO in capabilities,
                supportsConversation = BaseCapability.CONVERSATION_AWARENESS in capabilities,
                supportsProtection = BaseCapability.PPE in capabilities,
                supportsAdaptiveVolume = BaseCapability.ADAPTIVE_VOLUME in capabilities,
                supportsHeartRate = BaseCapability.HRM in capabilities,
                measuringHeartRate = state.hrmState != BuddyState.INACTIVE
            )
        }

        private fun Battery.toWidgetBattery() = WidgetBattery(
            level = level,
            charging = status == BatteryStatus.CHARGING || status == BatteryStatus.OPTIMIZED_CHARGING,
            stale = status == BatteryStatus.DISCONNECTED
        )
    }
}

/**
 * A disconnect clears everything the AirPods reported. Keep showing the last levels and modes instead,
 * marked as old.
 */
internal fun WidgetSnapshot.withRemembered(previous: WidgetSnapshot?, controlsReported: Boolean): WidgetSnapshot {
    if (previous == null || previous.mac != mac) return this
    fun WidgetBattery?.orOld(old: WidgetBattery?) = this ?: old?.copy(charging = false, stale = true)
    val levels = copy(
        left = left.orOld(previous.left),
        right = right.orOld(previous.right),
        case = case.orOld(previous.case),
        headset = headset.orOld(previous.headset)
    )
    if (controlsReported) return levels
    return levels.copy(
        mode = previous.mode,
        offAllowed = previous.offAllowed,
        adaptiveStrength = previous.adaptiveStrength,
        conversation = previous.conversation,
        protection = previous.protection,
        adaptiveVolume = previous.adaptiveVolume
    )
}

object WidgetSnapshots {
    private const val TAG = "WidgetSnapshots"
    private const val KEY_PREFIX = "widget_snapshot_"
    private const val KEY_LAST_MAC = "widget_last_mac"

    private val cbor = Cbor {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    // The same file as the rest of the Pixel settings: it is already excluded from backups
    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PixelPrefsRepository.PREFS_NAME, Context.MODE_PRIVATE)

    /** Live data when the service runs, the saved copy otherwise, null when no AirPods were ever seen. */
    fun current(context: Context, preferred: MacAddress? = null): WidgetSnapshot? {
        val device = AirPodsRuntimeHub.primaryAppleDevice(preferred)
        if (device == null) {
            val mac = preferred?.value ?: prefs(context).getString(KEY_LAST_MAC, null) ?: return null
            return load(context, mac)?.let {
                it.copy(
                    connection = WidgetConnection.DISCONNECTED,
                    left = it.left?.copy(charging = false, stale = true),
                    right = it.right?.copy(charging = false, stale = true),
                    case = it.case?.copy(charging = false, stale = true),
                    headset = it.headset?.copy(charging = false, stale = true),
                    measuringHeartRate = false
                )
            }
        }
        return of(context, device)
    }

    /** Synchronized: the service and the widgets read and save it from different threads. */
    @Synchronized
    fun of(context: Context, device: AppleDevice): WidgetSnapshot {
        val previous = load(context, device.macAddress.value)
        val snapshot = WidgetSnapshot.from(device)
            .withRemembered(previous, controlsReported = device.state.value.controlStates.isNotEmpty())
        if (snapshot != previous) save(context, snapshot)
        return snapshot
    }

    private fun load(context: Context, mac: String): WidgetSnapshot? {
        val raw = prefs(context).getString(KEY_PREFIX + mac, null) ?: return null
        return try {
            cbor.decodeFromByteArray<WidgetSnapshot>(Base64.decode(raw, Base64.NO_WRAP))
        } catch (e: Exception) {
            Log.w(TAG, "Saved widget data is unreadable: ${e.message}")
            null
        }
    }

    private fun save(context: Context, snapshot: WidgetSnapshot) {
        val encoded = Base64.encodeToString(cbor.encodeToByteArray(snapshot), Base64.NO_WRAP)
        prefs(context).edit {
            putString(KEY_PREFIX + snapshot.mac, encoded)
            putString(KEY_LAST_MAC, snapshot.mac)
        }
    }
}
