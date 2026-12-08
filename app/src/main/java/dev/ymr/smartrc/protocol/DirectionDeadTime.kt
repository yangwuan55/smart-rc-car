package dev.ymr.smartrc.protocol

/**
 * Direction-change dead time for the throttle axis.
 *
 * The 10:23 on-car disconnect happened with [AxisSlewLimiter] already active, while
 * reversing: every frame moved only 120 logical units, far below the
 * [CarFirmwareModel] fatal step, yet the car still stopped answering. The remaining
 * difference from the documented-good cases is *direction*: the car was asked to
 * run the motor backwards, then forwards again.
 *
 * Real ESCs (and the hardware this firmware drives) cannot reverse a brushed motor
 * instantly: doing so dumps the back-EMF straight through the bridge, which browns
 * out the supply. That is the most likely reason the radio dies together with the
 * motor. This limiter therefore inserts a short neutral dwell whenever the throttle
 * crosses from drive to reverse (or back), so the motor is stationary before the
 * polarity flips.
 *
 * Semantics:
 * - forward means throttle above [NEUTRAL], reverse below it;
 * - crossing the neutral band in the other direction starts a [deadTimeTicks]
 *   dwell during which the throttle is held at neutral;
 * - steering is unaffected (a servo has no polarity reversal problem).
 */
class DirectionDeadTime(private val deadTimeTicks: Int = DEFAULT_DEAD_TIME_TICKS) {

    /** True while the throttle is being held at neutral after a direction change. */
    var reversing: Boolean = false
        private set

    private var lastDirection = 0 // -1 reverse, 0 neutral, +1 forward

    private var dwellLeft = 0

    fun reset() {
        lastDirection = 0
        dwellLeft = 0
        reversing = false
    }

    /**
     * Returns the throttle value to actually send for this tick.
     *
     * @param throttle the slew-limited throttle, `0..2000`, neutral `1000`
     */
    fun apply(throttle: Int): Int {
        val direction = when {
            throttle > NEUTRAL + NEUTRAL_BAND -> 1
            throttle < NEUTRAL - NEUTRAL_BAND -> -1
            else -> 0
        }
        if (dwellLeft > 0) {
            dwellLeft--
            reversing = dwellLeft > 0
            if (dwellLeft == 0) {
                lastDirection = direction
                return throttle
            }
            return NEUTRAL
        }
        if (lastDirection != 0 && direction != 0 && direction != lastDirection) {
            // Asking for the opposite direction while still moving: stop first.
            lastDirection = 0
            dwellLeft = deadTimeTicks
            reversing = true
            return NEUTRAL
        }
        if (direction != 0) lastDirection = direction
        reversing = false
        return throttle
    }

    companion object {
        /** Logical neutral of the 0..2000 axis. */
        const val NEUTRAL: Int = 1000

        /** Values this close to neutral count as "stopped". */
        const val NEUTRAL_BAND: Int = 25

        /**
         * Neutral dwell after a direction change: 12 ticks = 240 ms, enough for a
         * brushed motor to coast to a stop at these speeds (the original app's
         * deepest throttle change was slower than this, so it never noticed).
         */
        const val DEFAULT_DEAD_TIME_TICKS: Int = 12
    }
}
