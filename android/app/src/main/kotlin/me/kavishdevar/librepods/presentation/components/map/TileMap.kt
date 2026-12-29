package me.kavishdevar.librepods.presentation.components.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Something on the map: [content] stands in the middle of the place, [accuracy] is a circle around it in parts of the map. */
class MapPin(val point: MapPoint, val accuracy: Double, val color: Color, val content: @Composable () -> Unit)

/** Larger than the pictures are: their letters are made for a computer and would be too small on a phone. */
val MAP_TILE = 176.dp

/** A map that can be moved and zoomed with the fingers. [onOffline] tells when there are no pictures to show. */
@Composable
fun TileMap(
    camera: MapCamera,
    pins: List<MapPin>,
    modifier: Modifier = Modifier,
    onMoved: () -> Unit = {},
    onOffline: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val source = remember { MapTiles.getInstance(context) }
    val tilePx = with(LocalDensity.current) { MAP_TILE.toPx() }
    val scope = rememberCoroutineScope()
    val pictures = remember { mutableStateMapOf<Tile, ImageBitmap>() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val moved by rememberUpdatedState(onMoved)
    val offline by rememberUpdatedState(onOffline)

    LaunchedEffect(source, tilePx) {
        snapshotFlow { visibleTiles(camera, size, tilePx) }.collectLatest { visible ->
            pictures.keys.filter { it !in visible && pictures.size > MAX_PICTURES }.forEach { pictures.remove(it) }
            source.wanted = visible.toSet()
            visible.filter { it !in pictures }.forEach { tile -> source.stored(tile)?.let { pictures[tile] = it } }
            val missing = visible.filter { it !in pictures }
            if (missing.isEmpty()) {
                offline(false)
                return@collectLatest
            }
            // Until the finger or the animation stops: what only flies by is not worth asking for
            delay(SETTLE_MS)
            coroutineScope {
                missing.forEach { tile ->
                    launch {
                        var picture = source.load(tile)
                        while (picture == null) {
                            offline(pictures.isEmpty())
                            delay(RETRY_MS)
                            picture = source.load(tile)
                        }
                        pictures[tile] = picture
                        offline(false)
                    }
                }
            }
        }
    }

    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val filter = remember(dark) { if (dark) ColorFilter.colorMatrix(NIGHT) else null }

    Box(
        modifier = modifier
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .onSizeChanged { size = it }
            .pointerInput(camera, tilePx) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    camera.transform(centroid.x - size.width / 2f, centroid.y - size.height / 2f, pan.x, pan.y, zoom, tilePx)
                    moved()
                }
            }
            .pointerInput(camera, tilePx) {
                detectTapGestures(onDoubleTap = { at ->
                    moved()
                    val world = camera.worldPx(tilePx)
                    // Half of the way towards the finger, so that the place under it stays where it is
                    val target = MapPoint(camera.x + (at.x - size.width / 2f) / world / 2, camera.y + (at.y - size.height / 2f) / world / 2)
                    scope.launch { camera.moveTo(target, (camera.zoom + 1).coerceAtMost(MapCamera.MAX_ZOOM)) }
                })
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val world = camera.worldPx(tilePx)
            visibleTiles(camera, IntSize(this.size.width.toInt(), this.size.height.toInt()), tilePx).forEach { tile ->
                drawTile(tile, camera, world, pictures, filter)
            }
            pins.forEach { pin ->
                val radius = (pin.accuracy * world).toFloat()
                if (radius < 12.dp.toPx()) return@forEach
                val at = Offset(((pin.point.x - camera.x) * world).toFloat(), ((pin.point.y - camera.y) * world).toFloat()) + center
                drawCircle(pin.color.copy(alpha = 0.16f), radius, at)
                drawCircle(pin.color.copy(alpha = 0.45f), radius, at, style = Stroke(1.dp.toPx()))
            }
        }
        pins.forEach { pin ->
            Box(
                Modifier.layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val world = camera.worldPx(tilePx)
                        val left = (pin.point.x - camera.x) * world + constraints.maxWidth / 2.0 - placeable.width / 2.0
                        val top = (pin.point.y - camera.y) * world + constraints.maxHeight / 2.0 - placeable.height / 2.0
                        // Far away it is not on the screen, and its position might not fit into the numbers
                        if (left in -OUTSIDE..OUTSIDE && top in -OUTSIDE..OUTSIDE) placeable.place(left.roundToInt(), top.roundToInt())
                    }
                }
            ) { pin.content() }
        }
    }
}

private const val MAX_PICTURES = 160
private const val RETRY_MS = 5_000L
private const val SETTLE_MS = 120L
private const val OUTSIDE = 100_000.0

internal fun visibleTiles(camera: MapCamera, size: IntSize, tilePx: Float): List<Tile> {
    if (size.width <= 0 || size.height <= 0) return emptyList()
    val zoom = camera.zoom.roundToInt().coerceIn(MapCamera.MIN_ZOOM.toInt(), MapCamera.MAX_ZOOM.toInt())
    val count = 1 shl zoom
    val world = camera.worldPx(tilePx)
    val halfX = size.width / 2.0 / world
    val halfY = size.height / 2.0 / world
    val rows = floor((camera.y - halfY) * count).toInt().coerceAtLeast(0)..floor((camera.y + halfY) * count).toInt().coerceAtMost(count - 1)
    val columns = floor((camera.x - halfX) * count).toInt()..floor((camera.x + halfX) * count).toInt()
    // From the middle outwards: that is the order they are asked for
    return rows.flatMap { y -> columns.map { x -> Tile(zoom, x, y) } }.sortedBy { tile ->
        val dx = (tile.x + 0.5) / count - camera.x
        val dy = (tile.y + 0.5) / count - camera.y
        dx * dx + dy * dy
    }.map { Tile(it.zoom, Math.floorMod(it.x, count), it.y) }.distinct()
}

private fun DrawScope.drawTile(tile: Tile, camera: MapCamera, world: Double, pictures: Map<Tile, ImageBitmap>, filter: ColorFilter?) {
    val step = world / (1 shl tile.zoom)
    var left = tile.x * step - camera.x * world + size.width / 2.0
    // The other side of the 180th meridian
    if (left > size.width) left -= world else if (left + step < 0) left += world
    val top = tile.y * step - camera.y * world + size.height / 2.0
    val from = IntOffset(floor(left).toInt(), floor(top).toInt())
    val to = IntOffset(floor(left + step).toInt(), floor(top + step).toInt())
    val target = IntSize(to.x - from.x, to.y - from.y)

    // Until its picture is there, a part of a coarser one is shown
    for (up in 0..5) {
        if (tile.zoom - up < 0) return
        val picture = pictures[Tile(tile.zoom - up, tile.x shr up, tile.y shr up)] ?: continue
        val part = picture.width shr up
        val offset = IntOffset((tile.x and ((1 shl up) - 1)) * part, (tile.y and ((1 shl up) - 1)) * part)
        drawImage(picture, offset, IntSize(part, part), from, target, colorFilter = filter, filterQuality = FilterQuality.Medium)
        return
    }
}

/** The colours turned upside down but not mixed up: water stays blue and parks stay green, only everything is dark. */
private val NIGHT = ColorMatrix(
    floatArrayOf(
        0.13f, -0.77f, -0.08f, 0f, 217f,
        -0.23f, -0.41f, -0.08f, 0f, 219f,
        -0.23f, -0.77f, 0.28f, 0f, 227f,
        0f, 0f, 0f, 1f, 0f
    )
)
