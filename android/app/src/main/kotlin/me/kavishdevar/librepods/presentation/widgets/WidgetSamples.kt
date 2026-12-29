package me.kavishdevar.librepods.presentation.widgets

import android.content.Context
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.pixel.ListeningPreset

/** Made-up data for the pictures in the widget picker. */
internal object WidgetSamples {
    fun sizeOf(kind: WidgetKind): WidgetSize = when (kind) {
        WidgetKind.PANEL, WidgetKind.PRESETS, WidgetKind.HEART_RATE -> WidgetSize.LARGE
        WidgetKind.BATTERY -> WidgetSize.MEDIUM
        WidgetKind.MODES, WidgetKind.TOGGLES, WidgetKind.FIND -> WidgetSize.WIDE
    }

    fun of(context: Context, kind: WidgetKind): WidgetData = WidgetData(
        snapshot = WidgetSnapshot(
            mac = "",
            name = "AirPods Pro",
            connection = WidgetConnection.CONNECTED,
            left = WidgetBattery(86),
            right = WidgetBattery(79),
            case = WidgetBattery(64, charging = true),
            mode = 2,
            conversation = false
        ),
        preset = ListeningPreset.FOCUS.takeIf { kind == WidgetKind.PRESETS },
        heart = if (kind == WidgetKind.HEART_RATE) heart(context) else null
    )

    private fun heart(context: Context): HeartSummary {
        val bpm = listOf(68, 70, 69, 73, 78, 84, 92, 97, 95, 101, 98, 90, 83, 79, 76, 74, 71, 73, 72)
        return HeartSummary(
            last = bpm.last(),
            lastTime = context.getString(R.string.w_heart_now),
            min = bpm.min(),
            average = bpm.average().toInt(),
            max = bpm.max(),
            lines = listOf(bpm.mapIndexed { i, value -> HeartPoint(i / (bpm.size - 1f), value.toFloat()) })
        )
    }
}
