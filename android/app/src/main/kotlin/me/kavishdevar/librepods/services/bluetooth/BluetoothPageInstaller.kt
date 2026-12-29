package me.kavishdevar.librepods.services.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import me.kavishdevar.librepods.BuildConfig
import kotlin.system.exitProcess

/**
 * Gives the AirPods a picture in the system and tells it that this app fills their page in the Bluetooth settings.
 * Only the system and adb may write that, so it is run from a computer with [command]: "on", "off" or "show".
 *
 * Google Play services put their own page back every time the AirPods connect. So "on" leaves a small process behind
 * that waits for this and answers with the page of this app. The same process is the head tracker of the AirPods, see
 * [HeadTrackerDevice]. It lives until the phone restarts.
 * "off" stops it and returns the values that were there before.
 */
@SuppressLint("PrivateApi", "SoonBlockedPrivateApi", "MissingPermission", "BlockedPrivateApi")
object BluetoothPageInstaller {
    private val AACP_UUID = ParcelUuid.fromString("74ec2172-0bad-4d01-8f77-997b2be0722a")

    private lateinit var shell: Context
    private var adapter: BluetoothAdapter? = null

    const val WATCHER = "pixelpods_page"
    private val BACKUP = File("/data/local/tmp/pixelpods_bluetooth_page.txt")

    // The keys of BluetoothDevice.setMetadata
    private const val MAIN_ICON = 5
    private const val CUSTOM_FIELDS = 25

    /** Writes a script the adb shell can read and returns the line to run it. */
    fun command(context: Context): String {
        val file = File(context.getExternalFilesDir(null), "bluetooth.sh")
        file.writeText(script(context))
        return "adb shell sh ${file.path.replace("/storage/emulated/0", "/sdcard")}"
    }

    fun script(context: Context): String =
        """
        export CLASSPATH=$(pm path ${context.packageName} | head -n 1 | cut -d: -f2)
        page() { app_process / "$@"; }
        main=${BluetoothPageInstaller::class.java.name}
        case "${'$'}{1:-on}" in
          show) page ${'$'}main show ;;
          off) pkill -f "^$WATCHER"; page ${'$'}main off ;;
          *) pkill -f "^$WATCHER"; page ${'$'}main on &&
             (nohup setsid app_process / --nice-name=$WATCHER ${'$'}main watch </dev/null >/dev/null 2>&1 &) ;;
        esac
        """.trimIndent() + "\n"

    @JvmStatic
    fun main(args: Array<String>) {
        val command = args.firstOrNull() ?: "show"
        val device = findAirPods()
        if (device == null) {
            println("No paired AirPods")
            exitProcess(1)
        }
        val app = BuildConfig.APPLICATION_ID
        val service = BluetoothPageService::class.java.name
        val values = linkedMapOf(
            // Not IS_UNTETHERED_HEADSET as well: the system would then hide the picture until it knows the charge of
            // every bud, and only the system may write that. The page has a row with the charge instead.
            MAIN_ICON to BluetoothPageImages.uri(app, device.address).toString(),
            CUSTOM_FIELDS to field("PACKAGE_NAME", app) + field("CLASS", service) +
                field("ACTION", BluetoothPageService.ACTION_CONFIG)
        )
        when (command) {
            "on" -> {
                save(values.keys.associateWith { read(device, it).orEmpty() }, app)
                values.forEach { (key, value) -> change(device, key, value) }
            }
            "off" -> restore(device)
            "watch" -> watch(device, values.getValue(CUSTOM_FIELDS), app)
        }
        values.keys.forEach { println("$it = ${read(device, it)}") }
        exitProcess(0)
    }

    /** Never returns: writes the page again each time somebody else has replaced it. */
    private fun watch(device: BluetoothDevice, page: String, app: String): Nothing {
        val events = LinkedBlockingQueue<Unit>()
        val listenerClass = Class.forName("android.bluetooth.BluetoothAdapter\$OnMetadataChangedListener")
        val listener = Proxy.newProxyInstance(listenerClass.classLoader, arrayOf(listenerClass)) { proxy, method, args ->
            when (method.name) {
                "onMetadataChanged" -> { events.offer(Unit); null }
                "equals" -> proxy === args[0]
                "hashCode" -> System.identityHashCode(proxy)
                else -> "PageWatcher"
            }
        }
        BluetoothAdapter::class.java
            .getMethod("addOnMetadataChangedListener", BluetoothDevice::class.java, Executor::class.java, listenerClass)
            .invoke(adapter, device, Executor { it.run() }, listener)

        Thread({ HeadTrackerDevice(shell, app, ::restart, turnOff = {
            restore(device)
            exitProcess(0)
        }).run() }, "head-tracker-link").start()

        // It may have been replaced before the listener was there
        events.offer(Unit)
        val answers = ArrayDeque<Long>()
        while (true) {
            events.take()
            // The other side writes several values in a row
            Thread.sleep(500)
            events.clear()
            val current = read(device, CUSTOM_FIELDS)
            if (current == null || current == page) continue
            if (!isInstalled(app)) exitProcess(0)
            val now = SystemClock.elapsedRealtime()
            answers.removeAll { now - it > 60_000L }
            // Somebody insists: give in for a while instead of writing against each other without end
            if (answers.size >= 5) Thread.sleep(60_000L)
            answers.addLast(now)
            write(device, CUSTOM_FIELDS, page)
        }
    }

    /** The app was updated: go on with the new version of this code. */
    private fun restart(apk: String) {
        ProcessBuilder(
            "setsid", "app_process", "/", "--nice-name=$WATCHER", BluetoothPageInstaller::class.java.name, "watch"
        ).apply {
            environment()["CLASSPATH"] = apk
            redirectInput(File("/dev/null"))
            redirectErrorStream(true)
            redirectOutput(File("/dev/null"))
        }.start()
        exitProcess(0)
    }

    private fun isInstalled(app: String): Boolean = try {
        shell.packageManager.getPackageInfo(app, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun field(name: String, value: String) =
        "<DEVICE_SETTINGS_CONFIG_$name>$value</DEVICE_SETTINGS_CONFIG_$name>"

    private fun change(device: BluetoothDevice, key: Int, value: String) {
        if (read(device, key).orEmpty() != value && !write(device, key, value)) println("Key $key was refused")
    }

    /** Run twice, "on" must not take the values of this app for the old ones. */
    private fun save(values: Map<Int, String>, app: String) {
        if (values.values.any { app in it }) return
        BACKUP.writeText(values.entries.joinToString("\n") { (key, value) -> "$key=$value" })
    }

    private fun restore(device: BluetoothDevice) {
        val old = saved()
        intArrayOf(MAIN_ICON, CUSTOM_FIELDS).forEach { change(device, it, old[it].orEmpty()) }
    }

    private fun saved(): Map<Int, String> =
        if (!BACKUP.exists()) emptyMap()
        else BACKUP.readLines().filter { '=' in it }.associate { it.substringBefore('=').toInt() to it.substringAfter('=') }

    private fun findAirPods(): BluetoothDevice? {
        if (Looper.getMainLooper() == null) @Suppress("DEPRECATION") Looper.prepareMainLooper()
        val activityThread = Class.forName("android.app.ActivityThread")
        // Bluetooth is a separate module since Android 13 and has to be registered first
        activityThread.getMethod("initializeMainlineModules").invoke(null)
        val thread = activityThread.getMethod("systemMain").invoke(null)
        val system = activityThread.getMethod("getSystemContext").invoke(thread) as Context
        shell = system.createPackageContext("com.android.shell", 0)
        adapter = shell.getSystemService(BluetoothManager::class.java)?.adapter
        return adapter?.bondedDevices.orEmpty().firstOrNull { it.uuids?.contains(AACP_UUID) == true }
    }

    private fun write(device: BluetoothDevice, key: Int, value: String): Boolean =
        BluetoothDevice::class.java.getMethod("setMetadata", Int::class.javaPrimitiveType, ByteArray::class.java)
            .invoke(device, key, value.toByteArray()) as Boolean

    private fun read(device: BluetoothDevice, key: Int): String? =
        (BluetoothDevice::class.java.getMethod("getMetadata", Int::class.javaPrimitiveType)
            .invoke(device, key) as ByteArray?)?.decodeToString()
}
