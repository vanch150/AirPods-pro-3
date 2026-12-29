package me.kavishdevar.librepods.services.bluetooth

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import me.kavishdevar.librepods.core.devices.AirPodsModel
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub

/** The picture of the AirPods for the system: content://<app id>.bluetooth/<address without colons>. */
class BluetoothPageImages : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri): String = "image/png"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val context = requireNotNull(context)
        val address = uri.lastPathSegment ?: throw FileNotFoundException()
        val model = modelOf(context, address) ?: AirPodsModel.AIRPODS_PRO_3
        val image = file(context, "${model.name}_square.png", AirPodsSpecs.getSpec(model).primaryImageRes)
        return ParcelFileDescriptor.open(image, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    @Synchronized
    private fun file(context: Context, name: String, @DrawableRes image: Int): File {
        val directory = File(context.cacheDir, "bluetooth_page").apply { mkdirs() }
        val file = File(directory, name)
        if (file.length() > 0) return file
        val drawable = requireNotNull(ContextCompat.getDrawable(context, image))
        val scale = SIZE_PX.toFloat() / maxOf(drawable.intrinsicWidth, drawable.intrinsicHeight).coerceAtLeast(1)
        val width = (drawable.intrinsicWidth * scale).toInt().coerceAtLeast(1)
        val height = (drawable.intrinsicHeight * scale).toInt().coerceAtLeast(1)
        // The system stretches the picture to a square, so it has to be one
        val square = createBitmap(SIZE_PX, SIZE_PX)
        Canvas(square).drawBitmap(
            drawable.toBitmap(width, height), (SIZE_PX - width) / 2f, (SIZE_PX - height) / 2f, null
        )
        // A half written file must never be served
        val draft = File(directory, "$name.tmp")
        draft.outputStream().use { square.compress(Bitmap.CompressFormat.PNG, 100, it) }
        draft.renameTo(file)
        return file
    }

    /** The process started by adb introduces itself, see [HeadTrackerDevice]. */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != HeadTrackerLink.METHOD || Binder.getCallingUid() != HeadTrackerLink.SHELL_UID) return null
        val tracker = extras?.getBinder(HeadTrackerLink.TRACKER) ?: return null
        AirPodsRuntimeHub.ensureServiceStartedThrottled(requireNotNull(context))
        return Bundle().apply { putBinder(HeadTrackerLink.APP, HeadTrackerLink.connect(tracker)) }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        private const val SIZE_PX = 384
        private const val PREFS = "bluetooth_page"
        private const val TAG = "BluetoothPage"
        private val granted: MutableSet<String> = ConcurrentHashMap.newKeySet()

        private fun keyOf(mac: String) = mac.replace(":", "").uppercase()

        fun uri(app: String, mac: String): Uri = "content://$app.bluetooth/${keyOf(mac)}".toUri()

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** The system asks for the picture at any time, also before the service of this app runs. */
        fun rememberModels(context: Context) {
            val saved = prefs(context)
            AirPodsRuntimeHub.devices.value.values.filterIsInstance<AppleDevice>().forEach {
                val model = it.metadata.value.model.name
                val key = keyOf(it.macAddress.value)
                if (model != AirPodsModel.UNKNOWN.name && saved.getString(key, null) != model) {
                    saved.edit { putString(key, model) }
                }
                if (granted.add(key)) grant(context, key)
            }
        }

        /** The system takes a picture only with a lasting grant, although it may read this provider anyway. */
        private fun grant(context: Context, mac: String) {
            val uri = uri(context.packageName, mac)
            listOf("com.android.settings", "com.android.systemui").forEach {
                try {
                    context.grantUriPermission(
                        it, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    )
                } catch (e: RuntimeException) {
                    Log.w(TAG, "No access to the picture for $it", e)
                }
            }
        }

        private fun modelOf(context: Context, mac: String): AirPodsModel? {
            rememberModels(context)
            val name = prefs(context).getString(keyOf(mac), null) ?: return null
            return AirPodsModel.entries.find { it.name == name }
        }
    }
}
