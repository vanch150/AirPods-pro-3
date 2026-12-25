package me.kavishdevar.librepods.pixel

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import me.kavishdevar.librepods.R

@Serializable
data class SavedAirPodsLocation(
    val macAddress: String,
    val deviceName: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float = 0f,
    val timestampMs: Long = 0L,
    val batterySummary: String = ""
)

@Serializable
data class AppListeningRule(
    val packageName: String,
    val appLabel: String,
    val listeningMode: Int, // 1=Off, 2=ANC, 3=Transparency, 4=Adaptive
    val adaptiveStrength: Int? = null,
    val enabled: Boolean = true
)

@Serializable
data class CachedCaseBattery(
    val level: Int,
    val charging: Boolean = false,
    val timestampMs: Long = 0L
)

@Serializable
data class PixelConfig(
    // Quick Settings & Shade Notification
    val qsPanelTileOpensSheet: Boolean = true,
    val qsShowBatteryInSubtitle: Boolean = true,
    val shadeNotificationEnabled: Boolean = true,
    val lowBatteryAlertEnabled: Boolean = true,
    val lowBatteryThreshold: Int = 15,

    // Local Find AirPods
    val saveLocationOnDisconnect: Boolean = false,
    val radarHapticsEnabled: Boolean = true,
    val lastLocations: Map<String, SavedAirPodsLocation> = emptyMap(),

    // Smart Presets & App Automations
    val activePresetId: String? = null,
    val appAutomationsEnabled: Boolean = false,
    val restoreModeOnAppExit: Boolean = true,
    val autoModeOnEarInsert: Int? = null, // null = disabled, 2=ANC, 3=Transparency, 4=Adaptive
    val appRules: List<AppListeningRule> = defaultAppRules(),

    // Persistent last-known case battery per device MAC
    val lastCaseBatteries: Map<String, CachedCaseBattery> = emptyMap()
)

enum class ListeningPreset(
    val id: String,
    val titleRes: Int,
    val subtitleRes: Int,
    val listeningMode: Int,
    val adaptiveStrength: Int? = null,
    val conversationAwareness: Boolean? = null
) {
    TRANSIT(
        id = "transit",
        titleRes = R.string.preset_transit_title,
        subtitleRes = R.string.preset_transit_desc,
        listeningMode = 2,
        conversationAwareness = false
    ),
    STREET(
        id = "street",
        titleRes = R.string.preset_street_title,
        subtitleRes = R.string.preset_street_desc,
        listeningMode = 4,
        adaptiveStrength = 30,
        conversationAwareness = true
    ),
    HOME(
        id = "home",
        titleRes = R.string.preset_home_title,
        subtitleRes = R.string.preset_home_desc,
        listeningMode = 3,
        conversationAwareness = false
    ),
    FOCUS(
        id = "focus",
        titleRes = R.string.preset_focus_title,
        subtitleRes = R.string.preset_focus_desc,
        listeningMode = 2,
        conversationAwareness = false
    ),
    TALK(
        id = "talk",
        titleRes = R.string.preset_talk_title,
        subtitleRes = R.string.preset_talk_desc,
        listeningMode = 3,
        conversationAwareness = true
    )
}

fun defaultAppRules(): List<AppListeningRule> = listOf(
    AppListeningRule(
        packageName = "com.google.android.youtube",
        appLabel = "YouTube",
        listeningMode = 2,
        enabled = true
    ),
    AppListeningRule(
        packageName = "com.google.android.apps.youtube.music",
        appLabel = "YouTube Music",
        listeningMode = 2,
        enabled = true
    ),
    AppListeningRule(
        packageName = "com.spotify.music",
        appLabel = "Spotify",
        listeningMode = 2,
        enabled = true
    ),
    AppListeningRule(
        packageName = "ru.yandex.music",
        appLabel = "Yandex Music",
        listeningMode = 2,
        enabled = true
    ),
    AppListeningRule(
        packageName = "com.google.android.apps.maps",
        appLabel = "Google Maps",
        listeningMode = 3,
        enabled = true
    ),
    AppListeningRule(
        packageName = "ru.yandex.yandexmaps",
        appLabel = "Yandex Maps",
        listeningMode = 3,
        enabled = true
    ),
    AppListeningRule(
        packageName = "org.telegram.messenger",
        appLabel = "Telegram",
        listeningMode = 4,
        enabled = false
    )
)

class PixelPrefsRepository private constructor(context: Context) {
    companion object {
        private const val PREFS_NAME = "librepods_pixel_prefs"
        private const val KEY_CONFIG_JSON = "pixel_config_v1"

        @Volatile
        private var instance: PixelPrefsRepository? = null

        fun getInstance(context: Context): PixelPrefsRepository {
            return instance ?: synchronized(this) {
                instance ?: PixelPrefsRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    private val cbor = Cbor {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()
    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<PixelConfig> = _config.asStateFlow()

    private fun loadConfig(): PixelConfig {
        val raw = prefs.getString(KEY_CONFIG_JSON, null) ?: return PixelConfig()
        return try {
            val bytes = Base64.decode(raw, Base64.NO_WRAP)
            cbor.decodeFromByteArray<PixelConfig>(bytes)
        } catch (_: Exception) {
            PixelConfig()
        }
    }

    fun update(transform: (PixelConfig) -> PixelConfig) {
        synchronized(lock) {
            val updated = transform(_config.value)
            _config.value = updated
            persist(updated)
        }
    }

    fun saveLocation(location: SavedAirPodsLocation) {
        update { cfg ->
            cfg.copy(lastLocations = cfg.lastLocations + (location.macAddress to location))
        }
    }

    fun clearLocation(macAddress: String) {
        update { cfg ->
            cfg.copy(lastLocations = cfg.lastLocations - macAddress)
        }
    }

    fun saveCaseBattery(macAddress: String, level: Int, charging: Boolean, timestampMs: Long = System.currentTimeMillis()) {
        if (level !in 1..100) return
        val existing = _config.value.lastCaseBatteries[macAddress]
        if (existing != null && existing.level == level && existing.charging == charging &&
            (timestampMs - existing.timestampMs) < 60_000L
        ) {
            return
        }
        update { cfg ->
            cfg.copy(
                lastCaseBatteries = cfg.lastCaseBatteries + (
                    macAddress to CachedCaseBattery(level = level, charging = charging, timestampMs = timestampMs)
                )
            )
        }
    }

    fun reset() {
        synchronized(lock) {
            val defaults = PixelConfig()
            _config.value = defaults
            persist(defaults)
        }
    }

    private fun persist(config: PixelConfig) {
        val encoded = Base64.encodeToString(cbor.encodeToByteArray(config), Base64.NO_WRAP)
        prefs.edit().putString(KEY_CONFIG_JSON, encoded).apply()
    }
}
