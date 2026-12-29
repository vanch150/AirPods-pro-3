package me.kavishdevar.librepods.presentation.components.map

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapTest {
    @Test
    fun `places are where the map server has them`() {
        val zero = MapPoint.of(0.0, 0.0)
        assertEquals(0.5, zero.x, 1e-9)
        assertEquals(0.5, zero.y, 1e-9)
        // The tile of Trafalgar Square at zoom 17, from the formula in the wiki of OpenStreetMap
        val london = MapPoint.of(51.5080, -0.1281)
        assertEquals(65489, (london.x * (1 shl 17)).toInt())
        assertEquals(43584, (london.y * (1 shl 17)).toInt())
    }

    @Test
    fun `poles do not leave the map`() {
        assertTrue(MapPoint.of(90.0, 0.0).y in 0.0..0.01)
        assertTrue(MapPoint.of(-90.0, 0.0).y in 0.99..1.0)
    }

    @Test
    fun `tiles cover the screen and begin in the middle`() {
        val camera = MapCamera(MapPoint(0.5000001, 0.5000001), 17.0)
        val tiles = visibleTiles(camera, IntSize(1000, 1000), 256f)
        assertEquals(Tile(17, 65536, 65536), tiles.first())
        assertTrue(tiles.size in 16..25)
        assertEquals(tiles.size, tiles.distinct().size)
    }

    @Test
    fun `beyond the date line the map goes on from the other side`() {
        val tiles = visibleTiles(MapCamera(MapPoint(0.0, 0.5), 5.0), IntSize(1000, 600), 256f)
        assertTrue(tiles.any { it.x == 0 } && tiles.any { it.x == 31 })
        assertTrue(tiles.all { it.x in 0..31 && it.y in 0..31 })
    }

    @Test
    fun `without a size nothing is asked for`() =
        assertTrue(visibleTiles(MapCamera(MapPoint(0.5, 0.5), 17.0), IntSize.Zero, 256f).isEmpty())

    @Test
    fun `both places fit on the map`() {
        val a = MapPoint.of(51.50, -0.12)
        val b = MapPoint.of(51.52, -0.10)
        val zoom = MapCamera.zoomFor(a, b, 1000f, 1000f, 256f)
        val world = 256.0 * Math.pow(2.0, zoom)
        assertTrue(Math.abs(a.x - b.x) * world < 1000 && Math.abs(a.y - b.y) * world < 1000)
    }
}
