package dev.ymr.smartrc.protocol

/**
 * Limits how far a logical axis value may move between two drive ticks.
 *
 * The original app never needs this: its factory dual rates (20 % steering,
 * 40 % throttle) make a full stick sweep a swing of only ±200/±400 logical
 * units. This rewrite defaults to much larger throws (±700/±900), and the real
 * car drops the BLE link within seconds when it is commanded between opposite
 * extremes at 50 Hz -- the car stops acknowledging packets (GATT congestion,
 * then supervision timeout).
 *
 * Slew limiting keeps the same endpoints but spreads a reversal over several
 * ticks, so the motor never sees an instantaneous direction flip. One tick is
 * 20 ms, matching [RcFrameEncoder]'s frame period.
 */
class AxisSlewLimiter(private val maxStepPerTick: Int = DEFAULT_STEP) {

    private var steer = RcFrameEncoder.AXIS_NEUTRAL
    private var throttle = RcFrameEncoder.AXIS_NEUTRAL

    /** Last steer value handed out, in the 0..2000 logical range. */
    val steering: Int get() = steer

    /** Last throttle value handed out, in the 0..2000 logical range. */
    val throttleValue: Int get() = throttle

    /** Drops the state back to neutral, e.g. on release or reconnect. */
    fun reset() {
        steer = RcFrameEncoder.AXIS_NEUTRAL
        throttle = RcFrameEncoder.AXIS_NEUTRAL
    }

    /**
     * Advances one tick towards [targetSteer]/[targetThrottle] and returns
     * `(steer, throttle)` after the step.
     */
    fun step(targetSteer: Int, targetThrottle: Int): Pair<Int, Int> {
        steer = approach(steer, targetSteer, maxStepPerTick)
        throttle = approach(throttle, targetThrottle, maxStepPerTick)
        return steer to throttle
    }

    private fun approach(current: Int, target: Int, step: Int): Int {
        val clamped = target.coerceIn(RcFrameEncoder.AXIS_MIN, RcFrameEncoder.AXIS_MAX)
        val delta = clamped - current
        return when {
            delta > step -> current + step
            delta < -step -> current - step
            else -> clamped
        }
    }

    companion object {
        /**
         * Logical units per 20 ms tick: 120 is a 6 units/ms ramp, so a full
         * -700..+700 reversal takes ~12 ticks (240 ms) -- fast enough to feel
         * direct, slow enough that the motor current never spikes like a step.
         */
        const val DEFAULT_STEP: Int = 120
    }
}
