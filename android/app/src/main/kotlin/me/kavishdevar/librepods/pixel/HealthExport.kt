package me.kavishdevar.librepods.pixel

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ext.SdkExtensions
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.time.ZoneId
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaInstant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.kavishdevar.librepods.core.data.heartrate.HeartRateSample

/**
 * Passes the pulse on to Health Connect, where Google Fit and other apps take it from. One record holds a minute:
 * Android limits how often an app in the background may write, and there is a reading every second.
 */
class HealthExport(private val context: Context, private val client: () -> HealthConnectClient?) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val waiting = ArrayDeque<HeartRateSample>()
    private var rest: Job? = null

    fun add(sample: HeartRateSample) {
        if (!allowed()) return
        scope.launch {
            lock.withLock {
                waiting += sample
                if (waiting.size > MAX_WAITING) waiting.removeFirst()
                rest?.cancel()
                // The measuring has ended when nothing more comes
                rest = scope.launch {
                    delay(QUIET)
                    lock.withLock { write() }
                }
                if (sample.timestamp - waiting.first().timestamp >= RECORD) write()
            }
        }
    }

    private suspend fun write() {
        if (waiting.isEmpty()) return
        val client = client() ?: return
        val samples = waiting.toList()
        try {
            client.insertRecords(listOf(recordOf(samples)))
            waiting.clear()
            Log.i(TAG, "Health Connect took ${samples.size} readings")
        } catch (e: Exception) {
            // They stay and go with the next ones
            Log.w(TAG, "Health Connect did not take the pulse: $e")
        }
    }

    private fun allowed(): Boolean =
        SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 7 &&
            context.checkSelfPermission(HealthPermission.getWritePermission(HeartRateRecord::class)) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val TAG = "HealthExport"
        private const val MAX_WAITING = 3_600
        private val RECORD = 1.minutes
        private val QUIET = 10.seconds

        internal fun recordOf(samples: List<HeartRateSample>, zone: ZoneId = ZoneId.systemDefault()): HeartRateRecord {
            val sorted = samples.sortedBy { it.timestamp }
            // A record may not begin and end at the same moment
            val start = (sorted.first().timestamp - 1.seconds).toJavaInstant()
            val end = sorted.last().timestamp.toJavaInstant()
            return HeartRateRecord(
                startTime = start,
                startZoneOffset = zone.rules.getOffset(start),
                endTime = end,
                endZoneOffset = zone.rules.getOffset(end),
                samples = sorted.map { HeartRateRecord.Sample(it.timestamp.toJavaInstant(), it.bpm.toLong()) },
                metadata = Metadata.autoRecorded(device = Device(type = Device.TYPE_HEARABLE))
            )
        }
    }
}
