package me.kavishdevar.librepods.services.qs

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Icon
import java.util.concurrent.ConcurrentHashMap

/**
 * Generates and caches crisp monochrome template Icons for Android 16/17 resizable 1x1 & 2x1 QS tiles.
 * SystemUI automatically tints white pixels using the active Monet QS palette.
 */
object QsDynamicIconRenderer {
    private const val SIZE_PX = 96
    private const val STROKE_WIDTH = 8.5f
    private const val INSET = STROKE_WIDTH / 2f + 4f

    private val arcBounds = RectF(INSET, INSET, SIZE_PX - INSET, SIZE_PX - INSET)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(95, 255, 255, 255)
        strokeWidth = STROKE_WIDTH
        strokeCap = Paint.Cap.ROUND
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = STROKE_WIDTH
        strokeCap = Paint.Cap.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private val iconCache = ConcurrentHashMap<Int, Icon>()

    fun createBatteryGaugeIcon(level: Int?, isCharging: Boolean): Icon {
        val clamped = level?.coerceIn(0, 100)
        val cacheKey = ((clamped ?: -1) shl 1) or (if (isCharging) 1 else 0)
        iconCache[cacheKey]?.let { return it }

        val bitmap = Bitmap.createBitmap(SIZE_PX, SIZE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        canvas.drawArc(arcBounds, 0f, 360f, false, trackPaint)

        if (clamped != null) {
            val sweep = 360f * (clamped / 100f)
            canvas.drawArc(arcBounds, -90f, sweep, false, progressPaint)
        }

        val label = when {
            clamped == null -> "--"
            clamped >= 100 -> "100"
            else -> clamped.toString()
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = if (label.length >= 3) 28f else 36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        val fm = textPaint.fontMetrics
        val baselineY = (SIZE_PX / 2f) - (fm.ascent + fm.descent) / 2f + if (isCharging) 3f else 0f
        canvas.drawText(label, SIZE_PX / 2f, baselineY, textPaint)

        if (isCharging) {
            canvas.drawCircle(SIZE_PX / 2f, INSET + 11f, 3.8f, dotPaint)
        }

        return Icon.createWithBitmap(bitmap).also { iconCache[cacheKey] = it }
    }
}
