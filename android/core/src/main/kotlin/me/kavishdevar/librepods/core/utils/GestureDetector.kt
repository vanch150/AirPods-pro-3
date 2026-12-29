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

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kavishdevar.librepods.core.data.apple.AppleMotionReport
import kotlin.math.abs
import kotlin.math.exp

/**
 * Recognises "yes" (nodding) and "no" (shaking the head) by the angle the head really turns: three swings in a row
 * back and forth, about as wide as each other. The angle works for a wide shake as well as for a small quick one,
 * while the speed of the two differs several times.
 */
class GestureDetector {
    companion object {
        private const val TAG = "GestureDetector"
        private const val FEEDBACK_VELOCITY_THRESHOLD = 0.5f
        private const val FEEDBACK_DOMINANCE = 1.25f

        /** How much wider the swings must be than the movement along the other axis. */
        private const val DOMINANCE_RATIO = 1.4f
        private const val MAX_SAMPLE_GAP_MS = 200L

        private const val WALKING_BOUNCE = 0.08f
        private const val MAX_STEP = 0.5f
        private const val BOUNCE_MS = 1000f

        /** The head sways by 10 to 40 degrees on the move, but unevenly and mostly slower than in a gesture. */
        private val WALKING = Rules(4, 10f, 0.5f, 500L)
    }

    /** What a row of swings must look like to be a gesture. */
    private class Rules(
        val swings: Int,
        val minDegrees: Float,
        /** The narrowest swing compared to the widest one. */
        val minBalance: Float,
        val maxSwingMs: Long
    )

    /** Turns the speed around one axis into swings between the points where the head changes direction. */
    private class SwingAxis(private val atRest: Rules, private val walking: Rules, private val slow: Rules? = null) {
        companion object {
            private const val LAST_SWING_SHARE = 0.6f
            private const val MIN_SWING_MS = 100L
            private const val MAX_AGE_MS = 800L
            private const val HISTORY_MS = 6000L
            private const val MAX_SWINGS = 6
            private const val TURN_DEGREES = 1.5f
            private const val TURN_SHARE = 0.2f
        }

        /** @property sinceMs when its first swing ended: before that the head may have been moving in any way. */
        class Gesture(val degrees: Float, val sinceMs: Long)

        private class Swing(val degrees: Float, val durationMs: Long, val endMs: Long)

        private val swings = ArrayDeque<Swing>()
        private val history = ArrayDeque<Pair<Long, Float>>()
        private var angle = 0f
        private var direction = 0
        private var startAngle = 0f
        private var startMs = 0L
        private var farAngle = 0f
        private var farMs = 0L

        fun reset(now: Long) {
            swings.clear()
            history.clear()
            angle = 0f
            direction = 0
            startAngle = 0f
            startMs = now
            farAngle = 0f
            farMs = now
        }

        fun add(rate: Float, elapsedMs: Long, now: Long) {
            angle += Math.toDegrees(rate * elapsedMs / 1000.0).toFloat()
            history.addLast(now to angle)
            while (now - history.first().first > HISTORY_MS) history.removeFirst()
            if (direction == 0) {
                if (abs(angle - startAngle) > TURN_DEGREES) {
                    direction = if (angle > startAngle) 1 else -1
                    farAngle = angle
                    farMs = now
                }
                return
            }
            if ((angle - farAngle) * direction >= 0f) {
                farAngle = angle
                farMs = now
            }
            val width = abs(farAngle - startAngle)
            if ((farAngle - angle) * direction > maxOf(TURN_DEGREES, TURN_SHARE * width)) {
                swings.addLast(Swing(width, farMs - startMs, farMs))
                if (swings.size > MAX_SWINGS) swings.removeFirst()
                startAngle = farAngle
                startMs = farMs
                farAngle = angle
                farMs = now
                direction = -direction
            }
        }

        fun gesture(now: Long, isWalking: Boolean): Gesture? =
            if (isWalking) quickGesture(walking, now) else quickGesture(atRest, now) ?: slow?.let { slowGesture(it, now) }

        /** The last swing need not be over yet, which makes the answer faster. */
        private fun quickGesture(rules: Rules, now: Long): Gesture? {
            if (swings.size < rules.swings - 1) return null
            val done = swings.takeLast(rules.swings - 1)
            val current = Swing(abs(farAngle - startAngle), now - startMs, now)
            val narrowest = done.minOf { it.degrees }
            val widest = maxOf(done.maxOf { it.degrees }, current.degrees)
            val mean = done.map { it.degrees }.average().toFloat()
            val matches = narrowest >= rules.minDegrees && narrowest >= rules.minBalance * widest &&
                current.degrees >= maxOf(rules.minDegrees, LAST_SWING_SHARE * mean) &&
                // The first swing starts from rest, so its beginning is not known
                (done.drop(1) + current).all { it.durationMs in MIN_SWING_MS..rules.maxSwingMs }
            return if (matches) Gesture((mean * done.size + current.degrees) / rules.swings, done.first().endMs) else null
        }

        /** All swings are over, and only the first one, which starts from the middle, may be much narrower. */
        private fun slowGesture(rules: Rules, now: Long): Gesture? {
            // Swings made long ago, for example while walking, say nothing about this moment
            if (swings.size < rules.swings || now - swings.last().endMs > MAX_AGE_MS) return null
            val done = swings.takeLast(rules.swings)
            val full = done.drop(1)
            val widest = full.maxOf { it.degrees }
            val matches = done.all { it.degrees >= rules.minDegrees } &&
                done.first().degrees >= rules.minBalance / 2 * widest &&
                full.minOf { it.degrees } >= rules.minBalance * widest &&
                full.all { it.durationMs <= rules.maxSwingMs }
            return if (matches) Gesture(done.map { it.degrees }.average().toFloat(), done.first().endMs) else null
        }

        /** How far the head turned around this axis since [time]. */
        fun rangeSince(time: Long): Float {
            val recent = history.filter { it.first >= time }
            return if (recent.isEmpty()) 0f else recent.maxOf { it.second } - recent.minOf { it.second }
        }
    }

    // Up and down the head moves by itself all day: while settling, when bending down and looking up again.
    // So a nod has to be wider than a shake, and quick
    private val nod = SwingAxis(atRest = Rules(3, 6f, 0.3f, 950L), walking = WALKING)
    private val shake = SwingAxis(
        atRest = Rules(3, 4f, 0.3f, 950L),
        walking = WALKING,
        // An unhurried "no" turns the head as slowly as looking around does, so it has to be wide and even
        slow = Rules(3, 12f, 0.6f, 1700L)
    )

    /** The mean square of the movement up and down: every step shakes the head, a gesture hardly does. */
    private var bounce = 0f
    private val rateEstimator = HeadRateEstimator()
    private var lastSampleMs = 0L
    private var lastFeedbackTimeMs = 0L

    @Volatile
    internal var isRunning = false
        private set
    private var processingJob: Job? = null

    private var wasVertAboveThreshold = false
    private var wasHorizAboveThreshold = false

    fun startDetection(
        motionReports: StateFlow<AppleMotionReport?>,
        callback: (Boolean) -> Unit
    ): Boolean {
        if (isRunning) return false

        Log.d(TAG, "Starting gesture detection...")
        isRunning = true
        resetState()

        processingJob = CoroutineScope(Dispatchers.Default).launch {
            motionReports.filterNotNull().collect { report ->
                val result = processReport(report)
                if (result != null) {
                    withContext(Dispatchers.Main) {
                        GestureFeedback.playConfirmation(result)
                        callback(result)
                        stopDetection()
                    }
                }
            }
        }
        return true
    }

    fun stopDetection() {
        if (!isRunning) return
        Log.d(TAG, "Stopping gesture detection")
        isRunning = false
        processingJob?.cancel()
        processingJob = null
    }

    private fun processReport(report: AppleMotionReport): Boolean? {
        if (!isRunning || report.dropped) return null

        val q = report.quaternion
        if (q[0] == 0f && q[1] == 0f && q[2] == 0f && q[3] == 1f) return null

        val now = report.sensorTimestampUs.toLong() / 1000L
        val rates = rateEstimator.update(report)

        val vertVel = rates.pitchRate
        val horizVel = rates.yawRate

        val elapsed = now - lastSampleMs
        lastSampleMs = now
        // The first sample, or a gap: the angle in between is not known
        if (elapsed !in 1L..MAX_SAMPLE_GAP_MS) {
            nod.reset(now)
            shake.reset(now)
            return null
        }

        triggerImmediateFeedback(vertVel, horizVel, now)
        val fresh = 1f - exp(-elapsed / BOUNCE_MS)
        // The first samples after the sensor starts still contain gravity, far more than any step gives
        val vertical = rates.verticalAcceleration.coerceIn(-MAX_STEP, MAX_STEP)
        bounce += fresh * (vertical * vertical - bounce)
        val isWalking = bounce > WALKING_BOUNCE * WALKING_BOUNCE

        nod.add(vertVel, elapsed, now)
        shake.add(horizVel, elapsed, now)

        return when {
            nod.isGestureOver(shake, now, isWalking) -> true
            shake.isGestureOver(nod, now, isWalking) -> false
            else -> null
        }?.also { Log.d(TAG, if (it) "\"Yes\" gesture detected" else "\"No\" gesture detected") }
    }

    private fun SwingAxis.isGestureOver(other: SwingAxis, now: Long, isWalking: Boolean): Boolean {
        val gesture = gesture(now, isWalking) ?: return false
        return gesture.degrees > DOMINANCE_RATIO * other.rangeSince(gesture.sinceMs)
    }

    private fun triggerImmediateFeedback(vertVel: Float, horizVel: Float, now: Long) {
        val vertAboveThreshold =
            abs(vertVel) > FEEDBACK_VELOCITY_THRESHOLD &&
                abs(vertVel) > abs(horizVel) * FEEDBACK_DOMINANCE

        val horizAboveThreshold =
            abs(horizVel) > FEEDBACK_VELOCITY_THRESHOLD &&
                abs(horizVel) > abs(vertVel) * FEEDBACK_DOMINANCE

        if (now - lastFeedbackTimeMs >= 200L) {
            if (vertAboveThreshold && !wasVertAboveThreshold) {
                lastFeedbackTimeMs = now
                CoroutineScope(Dispatchers.Main).launch {
                    GestureFeedback.playDirectional(
                        isVertical = true,
                        value = vertVel * 512.0
                    )
                }
            } else if (horizAboveThreshold && !wasHorizAboveThreshold) {
                lastFeedbackTimeMs = now
                CoroutineScope(Dispatchers.Main).launch {
                    GestureFeedback.playDirectional(
                        isVertical = false,
                        value = horizVel * 512.0
                    )
                }
            }
        }

        wasVertAboveThreshold = vertAboveThreshold
        wasHorizAboveThreshold = horizAboveThreshold
    }

    private fun resetState() {
        rateEstimator.reset()
        lastSampleMs = 0L
        bounce = 0f
        lastFeedbackTimeMs = 0L
        wasVertAboveThreshold = false
        wasHorizAboveThreshold = false
    }
}
