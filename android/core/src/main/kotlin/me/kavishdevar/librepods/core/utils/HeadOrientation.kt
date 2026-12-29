package me.kavishdevar.librepods.core.utils

import me.kavishdevar.librepods.core.data.apple.AppleMotionReport
import me.kavishdevar.librepods.core.devices.AirPodsModel
import me.kavishdevar.librepods.core.devices.DeviceComponent
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * The head in the axes of an Android head tracker: X to the right ear, Y to the nose, Z up.
 * [rotation] turns the starting position into the current one (axis times angle in radians), [velocity] is in radians
 * per second, and [reference] changes when the starting position does.
 */
class HeadPose(val rotation: FloatArray, val velocity: FloatArray, val reference: Int)

/** How the motion sensor sits in the ear: where right, front and up of the head point in the axes of the sensor. */
class SensorMount(right: FloatArray, up: FloatArray) {
    val up = up.unit()
    val right = FloatArray(3) { right[it] - this.up[it] * dot(right, this.up) }.unit()
    val front = floatArrayOf(
        this.up[1] * this.right[2] - this.up[2] * this.right[1],
        this.up[2] * this.right[0] - this.up[0] * this.right[2],
        this.up[0] * this.right[1] - this.up[1] * this.right[0]
    )

    /** The same as a quaternion (x, y, z, w) that turns head axes into sensor axes. */
    val quaternion: FloatArray = run {
        val (a, b, c) = Triple(this.right, front, this.up)
        val candidates = listOf(
            floatArrayOf(b[2] - c[1], c[0] - a[2], a[1] - b[0], 1f + a[0] + b[1] + c[2]),
            floatArrayOf(1f + a[0] - b[1] - c[2], a[1] + b[0], c[0] + a[2], b[2] - c[1]),
            floatArrayOf(a[1] + b[0], 1f - a[0] + b[1] - c[2], b[2] + c[1], c[0] - a[2]),
            floatArrayOf(c[0] + a[2], b[2] + c[1], 1f - a[0] - b[1] + c[2], a[1] - b[0])
        )
        // Each of them is exact, the longest one is the most precise
        candidates.maxBy { q -> q.sumOf { (it * it).toDouble() } }.unit()
    }

    companion object {
        /**
         * Where the right ear is for the sensor, which hardly depends on how the AirPod sits: it turns around this very
         * axis. The sensors of the two AirPods mirror each other, each looks towards its own ear.
         * Null where it has not been measured: a guess would move the sound the wrong way.
         */
        fun rightAxis(model: AirPodsModel, side: DeviceComponent): FloatArray? = when (model) {
            AirPodsModel.AIRPODS_PRO_3 -> when (side) {
                DeviceComponent.RIGHT -> AIRPODS_PRO_3_RIGHT
                DeviceComponent.LEFT -> AIRPODS_PRO_3_LEFT
                else -> null
            }
            else -> null
        }

        private val AIRPODS_PRO_3_RIGHT = floatArrayOf(0.01f, -0.52f, 0.85f)
        private val AIRPODS_PRO_3_LEFT = floatArrayOf(-0.03f, 0.50f, -0.87f)
    }
}

/**
 * Turns the reports of the sensor into the position of the head. Where up is follows from gravity, averaged over the
 * last half a minute or so, so it does not matter how the AirPod was put in and whether the listener sits, leans back or looks down.
 */
class HeadOrientation {
    private companion object {
        const val MAX_GAP_S = 0.5f
        const val MAX_JUMP = 0.2f

        /**
         * A sensor that has just been switched on reports no rotation at first and then slides or jumps to its real
         * position. That is over when its position changes only as much as the gyroscope says, for this long.
         */
        const val CALM_S = 0.3f
        const val CALM = 0.01f
        const val MAX_START_S = 2.5f

        /** Slow enough that looking up for a moment is not taken for the new posture. */
        const val POSTURE_S = 40f
        const val FIRST_S = 0.5f

        /** Lying on the side: gravity points to an ear and says nothing about where the nose is. */
        const val MAX_SIDEWAYS = 0.8f
    }

    private var previous: FloatArray? = null
    private var previousVelocity = FloatArray(3)
    private var previousUs = 0UL
    private var axis: FloatArray? = null
    private var up: FloatArray? = null
    private var postureS = 0f
    private var starting = true
    private var startingS = 0f
    private var calmS = 0f
    private var reference = 0
    private var moved = false

    /** [right] is [SensorMount.rightAxis]. Null while the sensor is starting. */
    fun update(report: AppleMotionReport, right: FloatArray): HeadPose? {
        val sensor = report.quaternion.toFloatArray().unit()
        val rate = report.rotationRate.toFloatArray()
        val seconds = (report.sensorTimestampUs.toLong() - previousUs.toLong()) / 1e6f
        val old = previous?.takeIf { seconds in 0f..MAX_GAP_S && right.contentEquals(axis) }
        if (old == null) {
            starting = true
            startingS = 0f
            calmS = 0f
            up = null
        }
        val mount = SensorMount(right, posture(report, right, seconds))
        val head = multiply(sensor, mount.quaternion).unit()
        val velocity = floatArrayOf(dot(rate, mount.right), dot(rate, mount.front), dot(rate, mount.up))

        if (old != null) {
            val turned = rotationVector(multiply(floatArrayOf(-old[0], -old[1], -old[2], old[3]), head))
            val unexplained = FloatArray(3) { turned[it] - (previousVelocity[it] + velocity[it]) / 2 * seconds }.length()
            // The sensor started again, or the other AirPod took over
            if (unexplained > MAX_JUMP) moved = true
            startingS += seconds
            calmS = if (unexplained > CALM || abs(sensor[3]) == 1f) 0f else calmS + seconds
            if (starting && (calmS >= CALM_S || startingS >= MAX_START_S)) {
                starting = false
                moved = true
            }
        }
        previous = head
        previousVelocity = velocity
        previousUs = report.sensorTimestampUs
        axis = right
        if (starting) return null

        val pose = HeadPose(rotationVector(head), velocity, reference)
        // With a new reference Android centres on the report before it, so the first one of the new position still has
        // the old number
        if (moved) {
            reference = (reference + 1) and 0xFF
            moved = false
        }
        return pose
    }

    private fun posture(report: AppleMotionReport, right: FloatArray, seconds: Float): FloatArray {
        // The AirPods report gravity as the direction down
        val now = FloatArray(3) { -report.filteredAcceleration[it] }.unit()
        val old = up
        if (abs(dot(now, right.unit())) > MAX_SIDEWAYS) return old ?: perpendicular(right)
        // The first moments count in full, later the average changes slowly
        postureS = if (starting) 0f else postureS + seconds
        val weight = (seconds / postureS.coerceIn(FIRST_S, POSTURE_S)).coerceAtMost(1f)
        return (if (starting || old == null) now else FloatArray(3) { old[it] + weight * (now[it] - old[it]) }.unit()).also { up = it }
    }

    private fun perpendicular(axis: FloatArray): FloatArray =
        if (abs(axis[0]) < 0.7f) floatArrayOf(1f, 0f, 0f) else floatArrayOf(0f, 1f, 0f)

    private fun rotationVector(q: FloatArray): FloatArray {
        val sign = if (q[3] < 0f) -1f else 1f
        val length = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2])
        if (length < 1e-6f) return FloatArray(3)
        val angle = 2 * atan2(length, abs(q[3]))
        return FloatArray(3) { sign * q[it] / length * angle }
    }

    private fun multiply(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
        a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
        a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]
    )
}

private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

private fun FloatArray.length() = sqrt(sumOf { (it * it).toDouble() }).toFloat()

private fun FloatArray.unit(): FloatArray {
    val length = length().coerceAtLeast(1e-9f)
    return FloatArray(size) { this[it] / length }
}
