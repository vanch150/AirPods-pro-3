package me.kavishdevar.librepods.presentation.components.map

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import me.kavishdevar.librepods.BuildConfig

data class Tile(val zoom: Int, val x: Int, val y: Int)

/**
 * Pictures of the map from OpenStreetMap. They are asked for only while a map is on the screen, and kept on the phone
 * for a month, as the rules of the server want it: https://operations.osmfoundation.org/policies/tiles/
 */
class MapTiles private constructor(private val folder: File) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(4))
    private val loading = ConcurrentHashMap<Tile, Deferred<ImageBitmap?>>()

    /** What is on the screen now. Whatever else still waits in the queue is not asked for any more. */
    @Volatile
    var wanted: Set<Tile> = emptySet()

    private fun file(tile: Tile) = File(folder, "${tile.zoom}-${tile.x}-${tile.y}.png")

    /** Only what is on the phone and not too old. */
    suspend fun stored(tile: Tile): ImageBitmap? = withContext(Dispatchers.IO) {
        file(tile).takeIf { System.currentTimeMillis() - it.lastModified() < KEEP_MS }?.let { decode(it) }
    }

    /** Null without a connection, an old picture is better than none. */
    suspend fun load(tile: Tile): ImageBitmap? =
        loading.computeIfAbsent(tile) {
            scope.async {
                try {
                    if (tile in wanted) read(tile) else null
                } finally {
                    loading.remove(tile)
                }
            }
        }.await()

    private fun read(tile: Tile): ImageBitmap? {
        val file = file(tile)
        try {
            download(tile, file)
        } catch (e: IOException) {
            Log.i(TAG, "No picture of the map: ${e.javaClass.simpleName}")
        }
        return decode(file)
    }

    private fun decode(file: File): ImageBitmap? {
        if (!file.exists()) return null
        val bitmap = BitmapFactory.decodeFile(file.path)
        if (bitmap == null) file.delete()
        return bitmap?.asImageBitmap()
    }

    private fun download(tile: Tile, file: File) {
        val connection = URL("https://tile.openstreetmap.org/${tile.zoom}/${tile.x}/${tile.y}.png").openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.setRequestProperty("User-Agent", "PixelPods/${BuildConfig.VERSION_NAME} (Android)")
        if (connection.responseCode != HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            throw IOException("HTTP ${connection.responseCode}")
        }
        folder.mkdirs()
        // Written aside first, so that a broken connection leaves no half of a picture
        val part = File.createTempFile("tile", null, folder)
        try {
            // Read to the end and closed, but not disconnected: the next picture comes through the same connection
            connection.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
            if (!part.renameTo(file)) throw IOException("Could not store the picture")
        } finally {
            part.delete()
        }
        trim()
    }

    private fun trim() {
        val files = folder.listFiles() ?: return
        if (files.size <= MAX_FILES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES * 3 / 4).forEach { it.delete() }
    }

    companion object {
        private const val TAG = "MapTiles"
        private const val TIMEOUT_MS = 10_000
        private const val KEEP_MS = 30L * 24 * 60 * 60 * 1000
        private const val MAX_FILES = 800

        @Volatile
        private var instance: MapTiles? = null

        fun getInstance(context: Context): MapTiles = instance ?: synchronized(this) {
            instance ?: MapTiles(File(context.applicationContext.cacheDir, "map")).also { instance = it }
        }
    }
}
