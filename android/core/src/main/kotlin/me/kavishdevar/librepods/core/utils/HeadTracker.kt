/*
    LibrePods - AirPods liberated from Apple’s ecosystem
    Copyright (C) 2025 LibrePods contributors

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/

package me.kavishdevar.librepods.core.utils

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.kavishdevar.librepods.core.data.apple.AppleMotionReport
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.sqrt

data class HeadMotionRates(
    val pitchRate: Float = 0f,
    val yawRate: Float = 0f,
    val timestampMs: Long = 0L,
    val sampleId: Long = 0L,
    /** Movement up and down in g, without gravity. */
    val verticalAcceleration: Float = 0f
)

/**
 * Orientation-invariant 3D IMU yaw/pitch estimator.
 * Decomposes sensor-frame angular velocity relative to the live gravity axis (filteredAcceleration,
 * with quaternion fallback) so both "Yes" (nod) and "No" (head shake) work accurately regardless
 * of AirPods generation (Pro 2 / Pro 3), left vs right primary earbud, or ear fit angle.
 */
class HeadRateEstimator {
    private companion object {
        const val SPREAD_SECONDS = 0.8f
        const val AXIS_INERTIA = 1e-3f
        const val MAX_GAP_MS = 1000L
    }

    private var gHat: FloatArray? = null
    private var pHat: FloatArray? = null

    /** How much the head turned around each horizontal direction lately, the strongest one is the axis of a nod. */
    private val spread = FloatArray(9)
    private var lastMs = 0L
    private var sampleCounter: Long = 0L

    @Synchronized
    fun reset() {
        gHat = null
        pHat = null
        spread.fill(0f)
        lastMs = 0L
    }

    @Synchronized
    fun update(report: AppleMotionReport): HeadMotionRates {
        val nextSampleId = ++sampleCounter
        val (rx, ry, rz) = report.rotationRate
        val nowMs = (report.sensorTimestampUs / 1000UL).toLong()
        val omegaNorm = sqrt(rx * rx + ry * ry + rz * rz)

        // The AirPods start with one old sample of the previous time, when the head may have been in another position
        val elapsedMs = nowMs - lastMs
        lastMs = nowMs
        if (elapsedMs !in 0L..MAX_GAP_MS) {
            gHat = null
            spread.fill(0f)
        }

        val gNew = extractGravityUnit(report)
        if (gNew != null) {
            val prev = gHat
            if (prev == null) {
                gHat = gNew
            } else {
                val alignment = prev[0] * gNew[0] + prev[1] * gNew[1] + prev[2] * gNew[2]
                if (alignment < 0.70f) {
                    // Sudden flip (e.g., Left <-> Right primary bud swap) -> snap immediately
                    gHat = gNew
                    pHat = null
                    spread.fill(0f)
                } else {
                    val alpha = if (omegaNorm < 0.6f) 0.10f else 0.02f
                    val nx = prev[0] + alpha * (gNew[0] - prev[0])
                    val ny = prev[1] + alpha * (gNew[1] - prev[1])
                    val nz = prev[2] + alpha * (gNew[2] - prev[2])
                    val nLen = sqrt(nx * nx + ny * ny + nz * nz)
                    if (nLen > 1e-4f) {
                        prev[0] = nx / nLen
                        prev[1] = ny / nLen
                        prev[2] = nz / nLen
                    }
                }
            }
        }

        val g = gHat ?: return HeadMotionRates(
            pitchRate = rz,
            yawRate = (rx * 0.78f) + (ry * 0.62f),
            timestampMs = nowMs,
            sampleId = nextSampleId
        )

        // Yaw ("No"): angular velocity component parallel to the vertical gravity axis
        val yawRate = rx * g[0] + ry * g[1] + rz * g[2]

        // Perpendicular component in the horizontal plane (where Pitch "Yes" lives)
        val px = rx - yawRate * g[0]
        val py = ry - yawRate * g[1]
        val pz = rz - yawRate * g[2]
        val perp = floatArrayOf(px, py, pz)

        val elapsed = elapsedMs.coerceIn(0L, MAX_GAP_MS) / 1000f
        val fade = exp(-elapsed / SPREAD_SECONDS)
        val weight = elapsed.coerceAtMost(0.2f)
        for (i in 0..2) for (j in 0..2) spread[i * 3 + j] = spread[i * 3 + j] * fade + perp[i] * perp[j] * weight

        val axis = pHat ?: floatArrayOf(0.1f, -0.5f, 0.86f)
        val widest = (0..2).maxBy { spread[it * 4] }
        val column = FloatArray(3) { spread[it * 3 + widest] }
        val strongest = FloatArray(3) { i -> (0..2).sumOf { (spread[i * 3 + it] * column[it]).toDouble() }.toFloat() }
        // The old axis stays while there is little movement, and the sign never flips
        val sign = if (strongest[0] * axis[0] + strongest[1] * axis[1] + strongest[2] * axis[2] < 0f) -1f else 1f
        val turned = FloatArray(3) { sign * strongest[it] + AXIS_INERTIA * axis[it] }
        val refP = orthogonalizeRefAxis(turned, g)
        pHat = refP

        val pitchRate = px * refP[0] + py * refP[1] + pz * refP[2]
        return HeadMotionRates(
            pitchRate = pitchRate,
            yawRate = yawRate,
            timestampMs = nowMs,
            sampleId = nextSampleId,
            verticalAcceleration = report.userAcceleration.let { it[0] * g[0] + it[1] * g[1] + it[2] * g[2] }
        )
    }

    private fun extractGravityUnit(report: AppleMotionReport): FloatArray? {
        if (report.filteredAcceleration.size >= 3) {
            val gx = report.filteredAcceleration[0]
            val gy = report.filteredAcceleration[1]
            val gz = report.filteredAcceleration[2]
            val norm = sqrt(gx * gx + gy * gy + gz * gz)
            if (norm in 0.45f..1.85f) {
                return floatArrayOf(gx / norm, gy / norm, gz / norm)
            }
        }
        if (report.quaternion.size >= 4) {
            val qx = report.quaternion[0]
            val qy = report.quaternion[1]
            val qz = report.quaternion[2]
            val qw = report.quaternion[3]
            val isIdentity = qx == 0f && qy == 0f && qz == 0f && qw == 1f
            if (!isIdentity) {
                val gx = 2f * (qx * qz - qw * qy)
                val gy = 2f * (qy * qz + qw * qx)
                val gz = 1f - 2f * (qx * qx + qy * qy)
                val norm = sqrt(gx * gx + gy * gy + gz * gz)
                if (norm > 0.5f) {
                    return floatArrayOf(gx / norm, gy / norm, gz / norm)
                }
            }
        }
        return null
    }

    private fun orthogonalizeRefAxis(current: FloatArray, g: FloatArray): FloatArray {
        val length = sqrt(current[0] * current[0] + current[1] * current[1] + current[2] * current[2]).coerceAtLeast(1e-9f)
        val candidate = FloatArray(3) { current[it] / length }
        val dot = candidate[0] * g[0] + candidate[1] * g[1] + candidate[2] * g[2]
        var ox = candidate[0] - dot * g[0]
        var oy = candidate[1] - dot * g[1]
        var oz = candidate[2] - dot * g[2]
        var len = sqrt(ox * ox + oy * oy + oz * oz)
        if (len < 0.1f) {
            // Fallback axis guaranteed not parallel to g
            val ax = if (abs(g[0]) < 0.9f) 1f else 0f
            val ay = if (abs(g[0]) < 0.9f) 0f else 1f
            val az = 0f
            val d2 = ax * g[0] + ay * g[1] + az * g[2]
            ox = ax - d2 * g[0]
            oy = ay - d2 * g[1]
            oz = az - d2 * g[2]
            len = sqrt(ox * ox + oy * oy + oz * oz).coerceAtLeast(1e-4f)
        }
        return floatArrayOf(ox / len, oy / len, oz / len)
    }
}

object HeadTracking {
    private const val TAG = "AppleMotionReport"
    private const val SERVICE_HEADER_SIZE = 9
    private const val LEGACY_VERSION = 3
    private const val LEGACY_REPORT_SIZE = 49
    private const val COMPACT_REPORT_SIZE = 47
    private const val DROP_FLAG = 0x0080
    private const val GYRO_BIAS_FLAG = 0x0200

    private val _motionReport = MutableStateFlow<AppleMotionReport?>(null)
    val motionReport = _motionReport.asStateFlow()

    private val _referenceQuaternion = MutableStateFlow<FloatArray?>(null)

    private val _headQuaternion = MutableStateFlow(floatArrayOf(0f, 0f, 0f, 1f))
    val headQuaternion = _headQuaternion.asStateFlow()

    private val rateEstimator = HeadRateEstimator()
    private val _headRates = MutableStateFlow(HeadMotionRates())
    val headRates = _headRates.asStateFlow()

    /** When the last movement arrived, in [SystemClock.elapsedRealtime]. */
    @Volatile
    var lastReportMs = 0L
        private set

    fun recenter() {
        _motionReport.value?.quaternion?.let { rawQ ->
            if (!(rawQ[0] == 0f && rawQ[1] == 0f && rawQ[2] == 0f && rawQ[3] == 1f)) {
                _referenceQuaternion.value = rawQ.toFloatArray()
            }
        }
    }

    fun updateFromPayload(payload: ByteArray): Boolean {
        if (payload.size < SERVICE_HEADER_SIZE) {
            Log.w(TAG, "Motion payload too short for service header: ${payload.size} bytes")
            return false
        }

        val report = payload.copyOfRange(SERVICE_HEADER_SIZE, payload.size)
        if (report.isEmpty()) return false
        val version = report[0].toInt() and 0xFF
        val validSize = (version == LEGACY_VERSION && report.size == LEGACY_REPORT_SIZE) ||
            (version >= 4 && report.size == COMPACT_REPORT_SIZE)
        if (!validSize) {
            Log.w(TAG, "Unknown motion report layout: version=$version, size=${report.size}, payload=${payload.toHexString()}")
            return false
        }

        fun u8(offset: Int) = report[offset].toInt() and 0xFF
        fun u16(offset: Int): Int = u8(offset) or (u8(offset + 1) shl 8)
        fun s16(offset: Int): Int = u16(offset).let { if (it and 0x8000 != 0) it - 0x10000 else it }
        fun u32(offset: Int): UInt = u16(offset).toUInt() or (u16(offset + 2).toUInt() shl 16)
        fun s8(offset: Int): Int = report[offset].toInt()
        fun vector16(offset: Int, scale: Float): List<Float> =
            (0..2).map { s16(offset + it * 2) * scale }

        val flags = u16(1)
        val timestamp = u32(3).toULong() or (u32(7).toULong() shl 32)
        val sequence = u16(45)
        val dropped = flags and DROP_FLAG != 0

        val qx = s16(11) / 32767f
        val qy = s16(13) / 32767f
        val qz = s16(15) / 32767f
        val qw = sqrt((1f - qx * qx - qy * qy - qz * qz).coerceAtLeast(0f))
        val norm = sqrt(qx * qx + qy * qy + qz * qz + qw * qw)
        val q = if (norm == 0f) listOf(0f, 0f, 0f, 1f)
        else listOf(qx / norm, qy / norm, qz / norm, qw / norm)
        val (x, y, z, w) = q

        val pitch = Math.toDegrees(atan2(2.0 * (w * x + y * z), 1.0 - 2.0 * (x * x + y * y))).toFloat()
        val yaw = Math.toDegrees(atan2(2.0 * (w * z + x * y), 1.0 - 2.0 * (y * y + z * z))).toFloat()

        val covariance = if (version < 5) {
            (0..2).map { u16(23 + it * 2) * (1f / 8388608f) }
        } else {
            val value = u16(23) * (1f / 8388608f)
            listOf(value, value, value)
        }
        val hasAuxiliaryStatus = version > 5
        val auxiliaryStatus = if (hasAuxiliaryStatus) u8(25) else null
        val rawGyroBias = listOf(s8(26), s8(27), s8(28))
        val hasGyroBias = version >= 5 && rawGyroBias.any { it != 0 } && flags and GYRO_BIAS_FLAG != 0
        val gyroBias = if (version >= 5) rawGyroBias.map { it / 127f } else null
        val noise = Float.fromBits(u32(41).toInt())
        val quiescentMode = when {
            flags and 0x4000 != 0 -> 1
            flags and 0x8000 != 0 -> 2
            else -> 0
        }

        val parsed = AppleMotionReport(
            version = version,
            flags = flags,
            sensorTimestampUs = timestamp,
            quaternion = q,
            rotationRate = vector16(17, 1f / 512f),
            biasCovariance = covariance,
            auxiliaryStatus = auxiliaryStatus,
            gyroBias = if (hasGyroBias) gyroBias else null,
            userAcceleration = vector16(29, 1f / 1024f),
            filteredAcceleration = vector16(35, 1f / 1024f),
            quiescentNoise = noise,
            quiescentMode = quiescentMode,
            sequence = sequence,
            pitchDegrees = pitch,
            yawDegrees = yaw,
            dropped = dropped
        )

        val serviceHeader = payload.copyOfRange(0, SERVICE_HEADER_SIZE)
        Log.d(TAG, "serviceHeader=${serviceHeader.toHexString()} ${parsed.toDebugString()}")
        if (dropped) return false
        val rawQ = parsed.quaternion
        val isIdentity = rawQ.size == 4 && rawQ[0] == 0f && rawQ[1] == 0f && rawQ[2] == 0f && rawQ[3] == 1f

        if (!isIdentity) {
            if (_referenceQuaternion.value == null) {
                _referenceQuaternion.value = rawQ.toFloatArray()
            }
            val r = _referenceQuaternion.value!!
            val rel = multiplyQuaternions(
                listOf(-r[0], -r[1], -r[2], r[3]),
                rawQ
            )
            val sx = rel[0]
            val sy = rel[1]
            val sz = rel[2]
            val sw = rel[3]

            val hx = -sz
            val hy = -(sx * 0.78f + sy * 0.62f)
            val hz = (-sx * 0.62f + sy * 0.78f)

            _headQuaternion.value = floatArrayOf(hx, hy, hz, sw)
            _headRates.value = rateEstimator.update(parsed)
        }

        lastReportMs = SystemClock.elapsedRealtime()
        _motionReport.value = parsed
        PostureTracker.evaluatePosture(parsed)

        return true
    }

    fun reset() {
        _motionReport.value = null
        rateEstimator.reset()
        _headRates.value = HeadMotionRates()
    }
}


private fun multiplyQuaternions(q1: List<Float>, q2: List<Float>): List<Float> {
    val (x1, y1, z1, w1) = q1
    val (x2, y2, z2, w2) = q2
    return listOf(
        w1 * x2 + x1 * w2 + y1 * z2 - z1 * y2,
        w1 * y2 - x1 * z2 + y1 * w2 + z1 * x2,
        w1 * z2 + x1 * y2 - y1 * x2 + z1 * w2,
        w1 * w2 - x1 * x2 - y1 * y2 - z1 * z2
    )
}
