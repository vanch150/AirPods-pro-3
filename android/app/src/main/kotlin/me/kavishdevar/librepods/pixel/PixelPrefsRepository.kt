package me.kavishdevar.librepods.pixel

import android.content.Context
import android.content.SharedPreferences
import android.location.Location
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

/** A place where nobody has to be reminded of the AirPods, at home for example. */
@Serializable
data class QuietPlace(val latitude: Double, val longitude: Double) {
    fun isNear(otherLatitude: Double, otherLongitude: Double): Boolean {
        val meters = FloatArray(1)
        Location.distanceBetween(latitude, longitude, otherLatitude, otherLongitude, meters)
        return meters[0] < RADIUS_M
    }

    private companion object {
        const val RADIUS_M = 200f
    }
}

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
    val qsShowBatteryInSubtitle: Boolean = true,
    // Nullable because older versions stored null here
    val panelTileAction: PanelTileAction? = null,
    val panelPresets: Boolean = false,
    val panelToggles: Boolean = false,
    // The controls are in the tiles, a panel among the notifications is only for those who want it
    val notificationPanel: Boolean = false,
    val lowBatteryAlertEnabled: Boolean = true,
    val lowBatteryThreshold: Int = 15,

    // Local Find AirPods
    val saveLocationOnDisconnect: Boolean = false,
    val radarHapticsEnabled: Boolean = true,
    val lastLocations: Map<String, SavedAirPodsLocation> = emptyMap(),
    val leftBehindAlert: Boolean = false,
    /** Once: it switches itself off when they have been found. */
    val foundAlert: Boolean = false,
    val quietPlaces: List<QuietPlace> = emptyList(),
    val mapEnabled: Boolean = true,
    val loudFindSound: Boolean = true,
    /** The volume to go back to after the loud finder sound, null when it is not playing. */
    val volumeBeforeFindSound: Int? = null,

    /** The package the stem opens when held, null for the assistant that is set in Android. */
    val assistant: String? = null,

    /** The process behind the page in the Bluetooth menu is started without a computer, see HelperLauncher. */
    val helperAutoStart: Boolean = false,
    /** The user has allowed this app to debug the phone, see OwnAdb. */
    val ownAdb: Boolean = false,

    // Smart Presets & App Automations
    val activePresetId: String? = null,
    /** What the user had before a preset changed it, null when none did. */
    val conversationBeforePreset: Boolean? = null,
    val strengthBeforePreset: Int? = null,
    val appAutomationsEnabled: Boolean = false,
    val restoreModeOnAppExit: Boolean = true,
    val autoModeOnEarInsert: Int? = null, // null = disabled, 2=ANC, 3=Transparency, 4=Adaptive
    val appRules: List<AppListeningRule> = defaultAppRules(),

    // Persistent last-known case battery per device MAC
    val lastCaseBatteries: Map<String, CachedCaseBattery> = emptyMap()
) {
    val effectivePanelTileAction: PanelTileAction
        get() = panelTileAction ?: PanelTileAction.CYCLE
}

/** What a tap on the main tile does while the AirPods are connected. */
@Serializable
enum class PanelTileAction { PANEL, CYCLE, SWAP }

enum class ListeningPreset(
    val id: String,
    val titleRes: Int,
    val subtitleRes: Int,
    val shortTitleRes: Int,
    val summaryRes: Int,
    val iconRes: Int,
    val listeningMode: Int,
    val adaptiveStrength: Int? = null,
    val conversationAwareness: Boolean? = null
) {
    TRANSIT(
        id = "transit",
        titleRes = R.string.preset_transit_title,
        subtitleRes = R.string.preset_transit_desc,
        shortTitleRes = R.string.preset_transit_short,
        summaryRes = R.string.preset_transit_summary,
        iconRes = R.drawable.ic_preset_transit,
        listeningMode = 2
    ),
    STREET(
        id = "street",
        titleRes = R.string.preset_street_title,
        subtitleRes = R.string.preset_street_desc,
        shortTitleRes = R.string.preset_street_short,
        summaryRes = R.string.preset_street_summary,
        iconRes = R.drawable.ic_preset_street,
        listeningMode = 4,
        adaptiveStrength = 30,
        conversationAwareness = true
    ),
    HOME(
        id = "home",
        titleRes = R.string.preset_home_title,
        subtitleRes = R.string.preset_home_desc,
        shortTitleRes = R.string.preset_home_short,
        summaryRes = R.string.preset_home_summary,
        iconRes = R.drawable.ic_preset_home,
        listeningMode = 3
    ),
    FOCUS(
        id = "focus",
        titleRes = R.string.preset_focus_title,
        subtitleRes = R.string.preset_focus_desc,
        shortTitleRes = R.string.preset_focus_short,
        summaryRes = R.string.preset_focus_summary,
        iconRes = R.drawable.ic_preset_focus,
        listeningMode = 2
    ),
    TALK(
        id = "talk",
        titleRes = R.string.preset_talk_title,
        subtitleRes = R.string.preset_talk_desc,
        shortTitleRes = R.string.preset_talk_short,
        summaryRes = R.string.preset_talk_summary,
        iconRes = R.drawable.ic_qs_conversation,
        listeningMode = 3,
        conversationAwareness = true
    );

    fun matches(mode: Int, strength: Int, conversation: Boolean): Boolean =
        listeningMode == mode &&
            (adaptiveStrength == null || adaptiveStrength == strength) &&
            (conversationAwareness == null || conversationAwareness == conversation)

    companion object {
        /**
         * The preset the AirPods are in right now, null after a manual change.
         * [lastId] only decides between presets with the same values.
         */
        fun active(mode: Int, strength: Int, conversation: Boolean, lastId: String?): ListeningPreset? {
            val matching = entries.filter { it.matches(mode, strength, conversation) }
            return matching.find { it.id == lastId } ?: matching.firstOrNull()
        }

        /**
         * What a preset does with a setting it may need: the new value or null to leave it, and what to remember.
         * A preset that needs the setting changes it, and the next one that does not care gives the user's own choice
         * back, unless the user has changed it since: then it is none of the values [ofPresets] any more.
         */
        fun <T : Any> borrow(wanted: T?, current: T, before: T?, ofPresets: Set<T>): Pair<T?, T?> = when {
            wanted == current -> null to before
            wanted != null -> wanted to (before?.takeIf { current in ofPresets } ?: current)
            before != null && before != current && current in ofPresets -> before to null
            else -> null to null
        }

        val conversations: Set<Boolean> by lazy { entries.mapNotNull { it.conversationAwareness }.toSet() }
        val strengths: Set<Int> by lazy { entries.mapNotNull { it.adaptiveStrength }.toSet() }
    }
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
        internal const val PREFS_NAME = "librepods_pixel_prefs"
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
