package me.kavishdevar.librepods.presentation.widgets

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/** The pulse line of the last hour. Drawn in white: the widget tints it with the theme colour. */
internal object HeartChart {
    /** The size should be close to the place the chart gets, otherwise the line is stretched. */
    fun draw(heart: HeartSummary, widthDp: Int, heightDp: Int, density: Float): Bitmap {
        val width = (widthDp * density).toInt().coerceAtLeast(1)
        val height = (heightDp * density).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val inset = 5f * density

        val points = heart.lines.flatten()
        if (points.isEmpty()) return bitmap
        // At least 20 bpm tall, so a calm pulse does not look like a storm
        val low = points.minOf { it.bpm }
        val high = points.maxOf { it.bpm }
        val padding = ((20f - (high - low)) / 2f).coerceAtLeast(0f)
        val bottom = low - padding
        val range = (high + padding) - bottom

        // The line starts where the measuring did, not at an empty hour before it
        val start = points.first().at
        val span = (1f - start).coerceAtLeast(0.05f)
        fun x(point: HeartPoint) = inset + (point.at - start) / span * (width - 2 * inset)
        fun y(point: HeartPoint) = height - inset - (point.bpm - bottom) / range * (height - 2 * inset)

        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }

        heart.lines.forEach { part ->
            if (part.size == 1) {
                canvas.drawCircle(x(part[0]), y(part[0]), 1.5f * density, dot)
                return@forEach
            }
            val path = Path().apply {
                moveTo(x(part[0]), y(part[0]))
                part.drop(1).forEach { lineTo(x(it), y(it)) }
            }
            canvas.drawPath(Path(path).apply {
                lineTo(x(part.last()), height.toFloat())
                lineTo(x(part.first()), height.toFloat())
                close()
            }, fill)
            canvas.drawPath(path, line)
        }
        canvas.drawCircle(x(points.last()), y(points.last()), 4f * density, dot)
        return bitmap
    }
}
