package me.kavishdevar.librepods.presentation.widgets

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import me.kavishdevar.librepods.LibrePodsApplication
import me.kavishdevar.librepods.core.bluetooth.MacAddress
import me.kavishdevar.librepods.core.data.heartrate.HeartRateSample
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.ListeningPreset
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.pixel.SavedAirPodsLocation
import java.util.Date
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/** A point of the pulse line: [at] runs from 0 (start of the hour) to 1 (the last reading). */
data class HeartPoint(val at: Float, val bpm: Float)

data class HeartSummary(
    val last: Int,
    val lastTime: String,
    val min: Int,
    val average: Int,
    val max: Int,
    /** Separate stretches of continuous measuring; nothing is drawn over the pauses between them. */
    val lines: List<List<HeartPoint>>
) {
    companion object {
        private const val WINDOW_MS = 3_600_000L
        private const val BUCKETS = 90
        private const val PAUSE_MS = 180_000L

        /** [samples] are ordered by time and end with the last known reading. */
        fun of(samples: List<HeartRateSample>, formatTime: (Long) -> String): HeartSummary? {
            val valid = samples.filter { it.bpm in 25..250 }
            val last = valid.lastOrNull() ?: return null
            val end = last.timestamp.toEpochMilliseconds()
            val start = end - WINDOW_MS
            val window = valid.filter { it.timestamp.toEpochMilliseconds() >= start }

            val lines = mutableListOf<MutableList<HeartPoint>>()
            var previousMs = Long.MIN_VALUE
            window.groupBy { ((it.timestamp.toEpochMilliseconds() - start) * (BUCKETS - 1) / WINDOW_MS).toInt() }
                .toSortedMap()
                .forEach { (_, bucket) ->
                    val firstMs = bucket.first().timestamp.toEpochMilliseconds()
                    val middle = bucket.map { it.timestamp.toEpochMilliseconds() - start }.average()
                    val point = HeartPoint((middle / WINDOW_MS).toFloat(), bucket.map { it.bpm }.average().toFloat())
                    if (lines.isEmpty() || firstMs - previousMs > PAUSE_MS) lines += mutableListOf<HeartPoint>()
                    lines.last() += point
                    previousMs = bucket.last().timestamp.toEpochMilliseconds()
                }

            return HeartSummary(
                last = last.bpm,
                lastTime = formatTime(end),
                min = window.minOf { it.bpm },
                average = window.map { it.bpm }.average().roundToInt(),
                max = window.maxOf { it.bpm },
                lines = lines
            )
        }
    }
}

/** Everything one widget draws. Equal data means there is nothing to redraw. */
data class WidgetData(
    val snapshot: WidgetSnapshot?,
    val preset: ListeningPreset? = null,
    val soundPlaying: Boolean = false,
    val place: SavedAirPodsLocation? = null,
    val placeTime: String = "",
    val heart: HeartSummary? = null
)

internal suspend fun loadWidgetData(context: Context, kind: WidgetKind, mac: MacAddress?): WidgetData {
    val snapshot = WidgetSnapshots.current(context, mac)
    val config = PixelPrefsRepository.getInstance(context).config.value
    val place = if (kind == WidgetKind.FIND) {
        snapshot?.mac?.let { config.lastLocations[it] } ?: config.lastLocations.values.maxByOrNull { it.timestampMs }
    } else null
    return WidgetData(
        snapshot = snapshot,
        preset = snapshot?.takeIf { kind == WidgetKind.PRESETS }?.let {
            ListeningPreset.active(it.mode, it.adaptiveStrength, it.conversation, config.activePresetId)
        },
        soundPlaying = kind == WidgetKind.FIND && AirPodsRuntimeHub.isChimePlaying.value,
        place = place,
        placeTime = place?.let { shortTime(context, it.timestampMs) }.orEmpty(),
        heart = if (kind == WidgetKind.HEART_RATE) heartSummary(context) else null
    )
}

private suspend fun heartSummary(context: Context): HeartSummary? {
    val repository = (context.applicationContext as? LibrePodsApplication)?.heartRateRepository ?: return null
    val last = repository.latest() ?: return null
    val samples = repository.get(last.timestamp - 1.hours, last.timestamp + 1.milliseconds)
    return HeartSummary.of(samples) { shortTime(context, it) }
}

/** The clock time today, the date before that. Never "5 min ago": a widget is not redrawn every minute. */
internal fun shortTime(context: Context, timeMs: Long): String =
    if (DateUtils.isToday(timeMs)) {
        DateFormat.getTimeFormat(context).format(Date(timeMs))
    } else {
        DateUtils.formatDateTime(context, timeMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    }
