package me.kavishdevar.librepods.presentation.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.BuildConfig
import me.kavishdevar.librepods.LibrePodsApplication
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import java.util.concurrent.ConcurrentHashMap

object WidgetUpdater {
    private const val TAG = "WidgetUpdater"
    private const val PAUSE_MS = 250L

    /** Longer than any transition in WidgetViews. */
    private const val TRANSITION_MS = 450L
    private const val KEY_PREVIEWS = "widget_previews_version"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // The AirPods report several changes at once: draw the first right away and the rest together
    private val requests = Channel<Context>(Channel.CONFLATED)
    private val drawn = ConcurrentHashMap<Int, WidgetData>()
    private val moving = ConcurrentHashMap<Int, WidgetKind>()

    init {
        scope.launch {
            for (context in requests) {
                var moved = false
                try {
                    WidgetKind.entries.forEach { kind -> if (update(context, kind, idsOf(context, kind))) moved = true }
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to update widgets", e)
                }
                // Another update would cut the transition short
                delay(if (moved) TRANSITION_MS else PAUSE_MS)
                if (moved) settle(context)
            }
        }
    }

    /** Something the widgets may show has changed. Cheap to call often. */
    fun request(context: Context) {
        requests.trySend(context.applicationContext)
    }

    private fun idsOf(context: Context, kind: WidgetKind): List<Int> =
        AppWidgetManager.getInstance(context)
            ?.getAppWidgetIds(ComponentName(context, kind.provider))?.toList().orEmpty()

    /** True when a change was drawn with a transition: [settle] has to follow. */
    internal suspend fun update(context: Context, kind: WidgetKind, ids: List<Int>, force: Boolean = false): Boolean {
        if (ids.isEmpty()) return false
        val manager = AppWidgetManager.getInstance(context) ?: return false
        val configs = (context.applicationContext as? LibrePodsApplication)?.widgetConfigRepository
        var moved = false
        ids.groupBy { configs?.macFor(it) }.forEach { (mac, group) ->
            val data = loadWidgetData(context, kind, mac)
            group.filter { force || drawn[it] != data }.groupBy { if (force) null else drawn[it] }.forEach { (before, outdated) ->
                manager.updateAppWidget(outdated.toIntArray(), WidgetRenderer(context, before).render(kind, data))
                outdated.forEach { drawn[it] = data }
                if (before != null) {
                    moved = true
                    outdated.forEach { moving[it] = kind }
                }
            }
        }
        return moved
    }

    /** The same picture without the transition, or a launcher would play it again whenever it builds the widget. */
    private fun settle(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val renderer = WidgetRenderer(context)
        moving.keys.toList().forEach { id ->
            val kind = moving.remove(id) ?: return@forEach
            val data = drawn[id] ?: return@forEach
            manager.updateAppWidget(id, renderer.render(kind, data))
        }
    }

    internal fun forget(ids: List<Int>) = ids.forEach { drawn.remove(it) }

    /** Real pictures with sample data in the system widget picker, set once per app version. */
    fun publishPreviews(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val app = context.applicationContext
        scope.launch {
            val prefs = app.getSharedPreferences(PixelPrefsRepository.PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.getInt(KEY_PREVIEWS, 0) == BuildConfig.VERSION_CODE) return@launch
            if (setPreviews(app)) prefs.edit { putInt(KEY_PREVIEWS, BuildConfig.VERSION_CODE) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun setPreviews(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        val renderer = WidgetRenderer(context)
        return WidgetKind.entries.map { kind ->
            try {
                // False means the system asks to come back later
                manager.setWidgetPreview(
                    ComponentName(context, kind.provider),
                    AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN,
                    renderer.render(kind, WidgetSamples.of(context, kind), WidgetSamples.sizeOf(kind))
                )
            } catch (e: Exception) {
                Log.w(TAG, "No preview for $kind: ${e.message}")
                false
            }
        }.all { it }
    }
}
