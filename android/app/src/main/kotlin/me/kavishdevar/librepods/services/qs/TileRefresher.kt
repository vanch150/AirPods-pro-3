package me.kavishdevar.librepods.services.qs

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.edit
import me.kavishdevar.librepods.BuildConfig
import me.kavishdevar.librepods.services.AirPodsQSService
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the tiles in the shade up to date without holding their services.
 *
 * SystemUI binds only three third-party tiles at a time and gives each at least five seconds. Asking for
 * all of ours on every change filled those places, and a tap then waited for seconds. A [TileService] that
 * was bound once can keep updating its tile afterwards, so a service is only asked for when there is none yet.
 */
object TileRefresher {
    private const val TAG = "TileRefresher"
    private const val PREFS = "qs_tiles"
    private const val KEY_ADDED = "added"
    private const val KEY_PROBED = "probed_version"
    private const val DEBOUNCE_MS = 80L

    // How often a waiting tap is let through while the shade is open
    private const val NUDGE_MS = 120L
    private const val SLOW_NUDGE_MS = 400L
    private const val FAST_NUDGE_FOR_MS = 12_000L
    private const val NUDGE_FOR_MS = 60_000L

    /** Tiles that SystemUI does not listen to by itself. */
    private val tiles: List<Class<out ReactiveAirPodsTileService>> = listOf(
        AirPodsQSService::class.java,
        AirPodsCycleModeTileService::class.java,
        AirPodsTakeoverTileService::class.java,
        AirPodsBatteryTileService::class.java,
        AirPodsConversationTileService::class.java,
        AirPodsHearingProtectionTileService::class.java,
        AirPodsSwapModeTileService::class.java,
        AirPodsPresetTileService::class.java,
        AirPodsEarDetectionTileService::class.java,
        AirPodsHeartRateTileService::class.java,
    )

    private val main = Handler(Looper.getMainLooper())
    private val pending = AtomicBoolean(false)

    // Main thread only
    private val known = LinkedHashMap<Class<*>, ReactiveAirPodsTileService>()
    private var shadeOpenedAt = 0L

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun added(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_ADDED, null).orEmpty()

    internal fun onAlive(tile: ReactiveAirPodsTileService) {
        known[tile.javaClass] = tile
        val names = added(tile)
        if (tile.javaClass.name !in names) {
            prefs(tile).edit { putStringSet(KEY_ADDED, names + tile.javaClass.name) }
        }
    }

    internal fun onRemoved(tile: ReactiveAirPodsTileService) {
        known.remove(tile.javaClass)
        prefs(tile).edit { putStringSet(KEY_ADDED, added(tile) - tile.javaClass.name) }
    }

    /** Something the tiles may show has changed. Cheap to call often. */
    fun request(context: Context, immediate: Boolean = false) {
        val app = context.applicationContext
        if (immediate) {
            main.post { refresh(app) }
        } else if (pending.compareAndSet(false, true)) {
            main.postDelayed({
                pending.set(false)
                refresh(app)
            }, DEBOUNCE_MS)
        }
    }

    private fun refresh(app: Context) {
        val prefs = prefs(app)
        // Tiles added before this version are not known yet: ask for all of them once
        val probe = prefs.getInt(KEY_PROBED, 0) != BuildConfig.VERSION_CODE
        if (probe) prefs.edit { putInt(KEY_PROBED, BuildConfig.VERSION_CODE) }
        val added = added(app)

        tiles.forEach { cls ->
            val tile = known[cls]
            val changed = tile?.refresh() ?: true
            // With the shade closed nobody waits for a place, and a restarted SystemUI gets its tiles back
            if (tile == null || (changed && shadeOpenedAt == 0L)) {
                if (probe || cls.name in added) ask(app, cls)
            }
        }
    }

    private fun ask(app: Context, cls: Class<*>) {
        try {
            TileService.requestListeningState(app, ComponentName(app, cls))
        } catch (e: Exception) {
            Log.w(TAG, "Failed requesting listening state for ${cls.simpleName}: ${e.message}")
        }
    }

    /**
     * A tap on a tile without a service waits until SystemUI goes over its tiles again, which can take
     * seconds. Any tile update makes it do so, and a tile with a waiting tap comes first.
     */
    fun onShadeOpened() {
        main.post {
            val alreadyOpen = shadeOpenedAt != 0L
            shadeOpenedAt = SystemClock.elapsedRealtime()
            if (!alreadyOpen) main.post(nudge)
        }
    }

    fun onShadeClosed() {
        main.post {
            shadeOpenedAt = 0L
            main.removeCallbacks(nudge)
        }
    }

    private val nudge = object : Runnable {
        override fun run() {
            val openFor = SystemClock.elapsedRealtime() - shadeOpenedAt
            if (shadeOpenedAt == 0L || openFor > NUDGE_FOR_MS) {
                shadeOpenedAt = 0L
                return
            }
            main.postDelayed(this, if (openFor < FAST_NUDGE_FOR_MS) NUDGE_MS else SLOW_NUDGE_MS)
        }
    }
}
