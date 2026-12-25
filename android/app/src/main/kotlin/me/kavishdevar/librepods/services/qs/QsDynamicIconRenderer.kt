package me.kavishdevar.librepods.services.qs

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Icon

/**
 * Generates crisp monochrome template Icons for Android 16/17 resizable 1x1 & 2x1 QS tiles.
 * SystemUI automatically tints white pixels using the active Monet QS palette.
 */
object QsDynamicIconRenderer {
    private const val SIZE_PX = 96

    fun createBatteryGaugeIcon(level: Int?, isCharging: Boolean): Icon {
        val bitmap = Bitmap.createBitmap(SIZE_PX, SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val strokeWidth = 8.5f
        val inset = strokeWidth / 2f + 4f
        val arcBounds = RectF(inset, inset, SIZE_PX - inset, SIZE_PX - inset)

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(95, 255, 255, 255)
            this.strokeWidth = strokeWidth
            strokeCap = Paint.Cap.ROUND
        }

        val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            this.strokeWidth = strokeWidth
            strokeCap = Paint.Cap.ROUND
        }

        canvas.drawArc(arcBounds, 0f, 360f, false, trackPaint)

        if (level != null) {
            val clamped = level.coerceIn(0, 100)
            val sweep = 360f * (clamped / 100f)
            canvas.drawArc(arcBounds, -90f, sweep, false, progressPaint)
        }

        val label = when {
            level == null -> "--"
            level >= 100 -> "100"
            else -> level.toString()
        }

        val textSizePx = when {
            label.length >= 3 -> 28f
            else -> 36f
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = textSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        val fm = textPaint.fontMetrics
        val baselineY = (SIZE_PX / 2f) - (fm.ascent + fm.descent) / 2f + if (isCharging) 3f else 0f
        canvas.drawText(label, SIZE_PX / 2f, baselineY, textPaint)

        if (isCharging) {
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawCircle(SIZE_PX / 2f, inset + 11f, 3.8f, dotPaint)
        }

        return Icon.createWithBitmap(bitmap)
    }
}
