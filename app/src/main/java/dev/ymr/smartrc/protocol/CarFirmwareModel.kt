package dev.ymr.smartrc.protocol

/**
 * Executable model of the car firmware's fatal drive-frame pattern.
 *
 * Recovered from on-car experiments on 2026-12-07 (see
 * docs/DISCONNECT-INVESTIGATION.md):
 *
 * | Stimulus (20 ms frames)                | Outcome                        |
 * |----------------------------------------|--------------------------------|
 * | no drive frames                        | stable (minutes)               |
 * | constant extreme (steer 1696/thr 1900) | stable (60 s, 2842 frames)     |
 * | fast small alternation (±50)           | stable (75 s)                  |
 * | fast large alternation (±1000)         | link dead in 8 s               |
 * | fast large alternation + slew limit    | stable (90 s+)                 |
 * | same session, slew limit removed       | link dead in 19 s              |
 *
 * The observed failure signature is always the same: the car stops answering at
 * the link layer (so the phone sees `BTA_GATTC_CONGEST_EVT`, then a 4 s
 * supervision timeout), and the car powers down. The trigger is a large
 * instantaneous reversal, not the extreme value itself, not the data rate, and
 * not small movements.
 *
 * This model is deliberately conservative: it flags a *step* of
 * [FATAL_STEP_PER_TICK] or more repeated for [FATAL_CONSECUTIVE] frames. It does
 * not claim smaller steps are safe for every firmware revision; it only encodes
 * what has been measured, so a regression that reintroduces the fatal pattern
 * fails a test instead of a car.
 */
class CarFirmwareModel(
    private val fatalStepPerTick: Int = FATAL_STEP_PER_TICK,
    private val fatalStepsInWindow: Int = FATAL_STEPS_IN_WINDOW,
) {

    /** True once the modelled firmware has stopped answering. */
    var wedged: Boolean = false
        private set

    /** Largest per-tick step seen so far, for assertions and diagnostics. */
    var worstStep: Int = 0
        private set

    /** Number of drive frames the model has accepted. */
    var frames: Int = 0
        private set

    private var previous: Pair<Int, Int>? = null

    /** Frame indices where a fatal-sized step happened, oldest first. */
    private val fatalStepAt = ArrayDeque<Int>()

    /** Feeds one encoded 3-byte drive frame. Returns true if the link is still alive. */
    fun feed(frame: ByteArray): Boolean {
        val axis = decode(frame) ?: return !wedged
        frames++
        val last = previous
        previous = axis
        if (last == null) return !wedged

        val step = maxOf(
            kotlin.math.abs(axis.first - last.first),
            kotlin.math.abs(axis.second - last.second),
        )
        worstStep = maxOf(worstStep, step)
        trimWindow()
        if (step >= fatalStepPerTick) {
            fatalStepAt.addLast(frames)
            if (fatalStepAt.size >= fatalStepsInWindow) wedged = true
        }
        return !wedged
    }

    private fun trimWindow() {
        while (fatalStepAt.isNotEmpty() && frames - fatalStepAt.first() > WINDOW_FRAMES) {
            fatalStepAt.removeFirst()
        }
    }

    fun reset() {
        wedged = false
        worstStep = 0
        frames = 0
        previous = null
        fatalStepAt.clear()
    }

    private fun decode(frame: ByteArray): Pair<Int, Int>? {
        if (frame.size != 3) return null
        val steer = ((frame[0].toInt() and 0xFF) shl 4) or ((frame[1].toInt() shr 4) and 0x0F)
        val throttle = ((frame[1].toInt() and 0x0F) shl 8) or (frame[2].toInt() and 0xFF)
        return steer to throttle
    }

    companion object {
        /**
         * Per-tick axis jump observed to kill the link within seconds.
         *
         * Measured frames (`12c064` -> `12c76c` -> `6a4064` -> `6a476c`) move both
         * axes by ~1400 logical units per 20 ms tick.
         */
        const val FATAL_STEP_PER_TICK: Int = 1300

        /** Sliding window length in frames: one second at the 20 ms tick. */
        const val WINDOW_FRAMES: Int = 50

        /**
         * Fatal-sized steps inside one window that killed the real link in 8 s.
         *
         * The killer gesture held each extreme for 3 frames, i.e. one fatal step
         * every 60 ms -- about 16 per second. A single accidental step is not
         * treated as fatal.
         */
        const val FATAL_STEPS_IN_WINDOW: Int = 4
    }
}
