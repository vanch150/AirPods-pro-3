package me.kavishdevar.librepods.presentation.components.map

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

/** A place in parts of the flat map of the world: x from 0 in the west to 1 in the east, y from 0 in the north. */
data class MapPoint(val x: Double, val y: Double) {
    companion object {
        /** The flat map ends here, nearer to the poles it would be endless. */
        private const val MAX_LATITUDE = 85.05

        fun of(latitude: Double, longitude: Double): MapPoint {
            val angle = latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE) * PI / 180
            return MapPoint((longitude + 180) / 360, (1 - ln(tan(angle) + 1 / cos(angle)) / PI) / 2)
        }

        /** How large a distance on the ground is on the map: it grows towards the poles. */
        fun parts(meters: Float, latitude: Double): Double =
            meters / (EQUATOR_M * cos(latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE) * PI / 180))

        private const val EQUATOR_M = 40_075_016.686
    }
}

/** Which part of the map is shown: its middle, and how close it is. One step of [zoom] doubles the size. */
@Stable
class MapCamera(center: MapPoint, zoom: Double) {
    var x by mutableDoubleStateOf(center.x)
        private set
    var y by mutableDoubleStateOf(center.y)
        private set
    var zoom by mutableDoubleStateOf(zoom)
        private set

    /** [tilePx] is the size of the whole world at zoom 0. */
    fun worldPx(tilePx: Float): Double = tilePx * 2.0.pow(zoom)

    /** The place under the fingers ([fromMiddleX], [fromMiddleY]) stays under them. */
    fun transform(fromMiddleX: Float, fromMiddleY: Float, panX: Float, panY: Float, factor: Float, tilePx: Float) {
        val before = worldPx(tilePx)
        val heldX = x + fromMiddleX / before
        val heldY = y + fromMiddleY / before
        zoom = (zoom + log2(factor.toDouble())).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val after = worldPx(tilePx)
        x = (heldX - (fromMiddleX + panX) / after).let { it - floor(it) }
        y = (heldY - (fromMiddleY + panY) / after).coerceIn(0.0, 1.0)
    }

    fun jumpTo(target: MapPoint, targetZoom: Double) {
        x = target.x
        y = target.y
        zoom = targetZoom
    }

    suspend fun moveTo(target: MapPoint, targetZoom: Double = zoom) {
        val (fromX, fromY, fromZoom) = Triple(x, y, zoom)
        animate(0f, 1f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { part, _ ->
            x = fromX + (target.x - fromX) * part
            y = fromY + (target.y - fromY) * part
            zoom = fromZoom + (targetZoom - fromZoom) * part
        }
    }

    companion object {
        const val MIN_ZOOM = 2.0
        const val MAX_ZOOM = 19.0
        const val STREET_ZOOM = 17.0

        /** The zoom at which both places are inside a map of [widthPx] by [heightPx], with some room around them. */
        fun zoomFor(a: MapPoint, b: MapPoint, widthPx: Float, heightPx: Float, tilePx: Float): Double {
            val dx = max(abs(a.x - b.x), 1e-9)
            val dy = max(abs(a.y - b.y), 1e-9)
            return min(log2(widthPx * 0.6 / (dx * tilePx)), log2(heightPx * 0.5 / (dy * tilePx))).coerceIn(MIN_ZOOM, STREET_ZOOM)
        }
    }
}
