package me.kavishdevar.librepods.presentation.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.annotation.DrawableRes
import me.kavishdevar.librepods.R

/**
 * The layers of a battery circle: a ring that shows the level around the picture of what it belongs to.
 * They hold only transparency, the widget tints them with the theme colours. All layers share one size,
 * so they stay aligned at any size on the home screen.
 */
internal object WidgetRing {
    private const val SIZE = 200
    private const val MARGIN = 0.05f * SIZE
    private const val STROKE = 0.09f * SIZE
    private const val BOLT = 0.21f * SIZE

    private val cache = LruCache<String, Bitmap>(64)

    private inline fun layer(key: String, draw: Canvas.() -> Unit): Bitmap =
        cache[key] ?: Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ALPHA_8).also {
            Canvas(it).draw()
            cache.put(key, it)
        }

    private fun ring(cap: Paint.Cap = Paint.Cap.ROUND) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = STROKE
        strokeCap = cap
    }

    private fun Canvas.arc(sweep: Float) {
        val inset = MARGIN + STROKE / 2f
        drawArc(inset, inset, SIZE - inset, SIZE - inset, -90f, sweep, false, ring())
    }

    /** Leaves room for the charging sign at the top. */
    private fun Canvas.gap() = drawCircle(
        SIZE / 2f, MARGIN + STROKE / 2f, BOLT * 0.62f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    )

    fun track(charging: Boolean): Bitmap = layer("track$charging") {
        arc(360f)
        if (charging) gap()
    }

    fun level(level: Int, charging: Boolean): Bitmap = layer("level$level$charging") {
        if (level > 0) arc(level.coerceAtMost(100) * 3.6f)
        if (charging) gap()
    }

    /** The background of a round button that stands next to the rings. */
    fun disc(): Bitmap = layer("disc") {
        drawCircle(SIZE / 2f, SIZE / 2f, SIZE / 2f - MARGIN, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    }

    /** [share] is how much of the circle the picture takes. */
    fun picture(context: Context, @DrawableRes icon: Int, share: Float, charging: Boolean = false): Bitmap =
        layer("picture$icon$share$charging") {
            context.getDrawable(icon)?.let { drawCentered(it, SIZE / 2f, SIZE / 2f, SIZE * share) }
            if (charging) {
                context.getDrawable(R.drawable.ic_w_bolt)?.let { drawCentered(it, SIZE / 2f, MARGIN + STROKE / 2f, BOLT) }
            }
        }

    private fun Canvas.drawCentered(drawable: Drawable, x: Float, y: Float, box: Float) {
        val width = drawable.intrinsicWidth.coerceAtLeast(1).toFloat()
        val height = drawable.intrinsicHeight.coerceAtLeast(1).toFloat()
        val scale = box / maxOf(width, height)
        val halfWidth = width * scale / 2f
        val halfHeight = height * scale / 2f
        drawable.mutate().setBounds(
            (x - halfWidth).toInt(), (y - halfHeight).toInt(), (x + halfWidth).toInt(), (y + halfHeight).toInt()
        )
        drawable.draw(this)
    }
}
