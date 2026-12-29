package me.kavishdevar.librepods.pixel

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import me.kavishdevar.librepods.core.data.apple.AppleMotionReport
import me.kavishdevar.librepods.core.utils.HeadOrientation
import me.kavishdevar.librepods.core.utils.HeadPose
import me.kavishdevar.librepods.core.utils.SensorMount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadOrientationTest {
    // A sensor that lies on its side in the ear: its Z points to the right ear, and its Y up when [tilt] is 0
    private fun mount(tilt: Double) = SensorMount(
        right = floatArrayOf(0f, 0f, 1f), up = floatArrayOf(sin(tilt).toFloat(), cos(tilt).toFloat(), 0f)
    )

    private val right = floatArrayOf(0f, 0f, 1f)

    /** What that sensor reports when the head has turned by [angle] around [axis], given in the axes of the head. */
    private fun report(axis: FloatArray, angle: Double, rate: Float, ms: Long, tilt: Double = 0.0): AppleMotionReport {
        val mount = mount(tilt)
        val half = sin(angle / 2).toFloat()
        val head = floatArrayOf(axis[0] * half, axis[1] * half, axis[2] * half, cos(angle / 2).toFloat())
        val m = mount.quaternion
        val sensor = multiply(head, floatArrayOf(-m[0], -m[1], -m[2], m[3]))
        val velocity = FloatArray(3) { rate * (axis[0] * mount.right[it] + axis[1] * mount.front[it] + axis[2] * mount.up[it]) }
        // The direction down of the world in the axes of the sensor
        val down = multiply(multiply(floatArrayOf(-sensor[0], -sensor[1], -sensor[2], sensor[3]), floatArrayOf(0f, 0f, -1f, 0f)), sensor)
        return AppleMotionReport(
            version = 3, flags = 0, sensorTimestampUs = (ms * 1000).toULong(), quaternion = sensor.toList(), rotationRate = velocity.toList(),
            biasCovariance = listOf(0f, 0f, 0f), auxiliaryStatus = null, gyroBias = null, userAcceleration = listOf(0f, 0f, 0f),
            filteredAcceleration = down.take(3), quiescentNoise = 0f, quiescentMode = 0, sequence = 0,
            pitchDegrees = 0f, yawDegrees = 0f, dropped = false
        )
    }

    private fun multiply(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
        a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
        a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]
    )

    /** Ten seconds of rest, then a turn of 45 degrees within a second. */
    private fun turn(axis: FloatArray, tilt: Double = 0.0): HeadPose {
        val orientation = HeadOrientation()
        val rate = (PI / 4).toFloat()
        for (i in 0..<500) orientation.update(report(axis, 0.0, 0f, i * 20L, tilt), right)
        return (0..50).map { orientation.update(report(axis, rate * it * 0.02, rate, 10_000L + it * 20L, tilt), right) }.last()!!
    }

    @Test
    fun `turning left is a positive turn around the axis up, however the AirPod sits`() {
        for (tilt in listOf(0.0, 0.9, -0.6)) {
            val pose = turn(floatArrayOf(0f, 0f, 1f), tilt)
            assertEquals(0f, pose.rotation[0], 0.01f)
            assertEquals(0f, pose.rotation[1], 0.01f)
            assertEquals((PI / 4).toFloat(), pose.rotation[2], 0.01f)
            assertEquals((PI / 4).toFloat(), pose.velocity[2], 0.01f)
            assertEquals(1, pose.reference)
        }
    }

    @Test
    fun `looking up is a positive turn around the axis to the right ear`() {
        val pose = turn(floatArrayOf(1f, 0f, 0f))
        // A little less than the 45 degrees: the average of the posture has begun to follow
        assertEquals((PI / 4).toFloat(), pose.rotation[0], 0.06f)
        assertEquals(0f, pose.rotation[1], 0.01f)
        assertEquals(0f, pose.rotation[2], 0.01f)
        assertEquals((PI / 4).toFloat(), pose.velocity[0], 0.01f)
    }

    @Test
    fun `looking up for some seconds is not taken for the new posture`() {
        val orientation = HeadOrientation()
        val axis = floatArrayOf(1f, 0f, 0f)
        for (i in 0..<3000) orientation.update(report(axis, 0.0, 0f, i * 20L), right)
        for (i in 0..<50) orientation.update(report(axis, PI / 4 * i / 50, (PI / 4).toFloat(), 60_000L + i * 20L), right)
        val held = (0..<200).map { orientation.update(report(axis, PI / 4, 0f, 61_000L + it * 20L), right) }.last()!!
        assertEquals((PI / 4).toFloat(), held.rotation[0], 0.1f)
    }

    @Test
    fun `lying on the side keeps the last posture`() {
        val orientation = HeadOrientation()
        val front = floatArrayOf(0f, 1f, 0f)
        for (i in 0..<500) orientation.update(report(front, 0.0, 0f, i * 20L), right)
        // The head goes down to the right shoulder and stays there for a minute
        val side = (1..3000).map { orientation.update(report(front, (it * 0.02).coerceAtMost(PI / 2), 0f, 10_000L + it * 20L), right) }.last()!!
        assertEquals(0f, side.rotation[0], 0.05f)
        assertEquals(0f, side.rotation[2], 0.05f)
        assertEquals(1, side.reference)
    }

    @Test
    fun `a starting sensor is left out until its position is real`() {
        val up = floatArrayOf(0f, 0f, 1f)
        val orientation = HeadOrientation()
        // No rotation at first, then a jump and a slide to the real position that the gyroscope knows nothing about
        val poses = (0..<60).map { i ->
            val angle = if (i < 6) 0.0 else (1.0 + (i - 6) * 0.05).coerceAtMost(2.0)
            orientation.update(report(up, angle, 0f, i * 20L), right)
        }
        val sent = poses.filterNotNull()
        assertTrue(sent.isNotEmpty())
        assertEquals(2f, sent[0].rotation[2], 0.01f)
        // Android centres on the report before the new number, so that one has to have the real position already
        assertEquals(0, sent[0].reference)
        assertEquals(setOf(1), sent.drop(1).map { it.reference }.toSet())
    }

    @Test
    fun `a jump, a pause and the other AirPod start a new reference one report later`() {
        val up = floatArrayOf(0f, 0f, 1f)
        val orientation = HeadOrientation()
        fun rest(angle: Double, from: Long, axis: FloatArray = right) =
            (0..<50).mapNotNull { orientation.update(report(up, angle, 0f, from + it * 20L), axis)?.reference }

        assertEquals(1, rest(0.0, 0).last())
        val jumped = rest(1.5, 1000)
        assertEquals(1, jumped.first())
        assertEquals(setOf(2), jumped.drop(1).toSet())
        assertEquals(3, rest(1.5, 5000).last())
        assertEquals(4, rest(1.5, 6000, floatArrayOf(0f, 0f, -1f)).last())
    }
}
