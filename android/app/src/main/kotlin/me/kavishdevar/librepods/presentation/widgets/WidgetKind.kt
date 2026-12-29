package me.kavishdevar.librepods.presentation.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import androidx.annotation.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.kavishdevar.librepods.LibrePodsApplication
import me.kavishdevar.librepods.R

/** All home screen widgets of the app. */
enum class WidgetKind(
    val provider: Class<out AirPodsWidgetProvider>,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int
) {
    PANEL(ControlPanelWidget::class.java, R.string.w_title_panel, R.string.w_desc_panel),
    BATTERY(BatteryWidget::class.java, R.string.w_title_battery, R.string.app_widget_description),
    MODES(NoiseControlWidget::class.java, R.string.w_title_modes, R.string.listening_mode_widget_description),
    TOGGLES(TogglesWidget::class.java, R.string.w_title_toggles, R.string.w_desc_toggles),
    PRESETS(PresetsWidget::class.java, R.string.w_title_presets, R.string.w_desc_presets),
    FIND(FindAirPodsWidget::class.java, R.string.w_title_find, R.string.w_desc_find),
    HEART_RATE(HeartRateWidget::class.java, R.string.w_title_heart, R.string.w_desc_heart)
}

abstract class AirPodsWidgetProvider(private val kind: WidgetKind) : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) =
        inBackground { WidgetUpdater.update(context, kind, appWidgetIds.toList(), force = true) }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        WidgetUpdater.forget(appWidgetIds.toList())
        (context.applicationContext as? LibrePodsApplication)?.widgetConfigRepository
            ?.deleteWidgetConfigs(appWidgetIds.toList())
    }

    private fun inBackground(block: suspend () -> Unit) {
        val pending: BroadcastReceiver.PendingResult? = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(8_000L) { block() }
            } finally {
                pending?.finish()
            }
        }
    }

    private companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}

class ControlPanelWidget : AirPodsWidgetProvider(WidgetKind.PANEL)

class TogglesWidget : AirPodsWidgetProvider(WidgetKind.TOGGLES)

class PresetsWidget : AirPodsWidgetProvider(WidgetKind.PRESETS)

class FindAirPodsWidget : AirPodsWidgetProvider(WidgetKind.FIND)

class HeartRateWidget : AirPodsWidgetProvider(WidgetKind.HEART_RATE)
