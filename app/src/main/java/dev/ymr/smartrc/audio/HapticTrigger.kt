package dev.ymr.smartrc.audio

/**
 * Decides when the phone should buzz, without touching Android.
 *
 * Why this exists: the car protocol is write-only. There is no collision, slip or
 * impact event to react to, so haptics can only be derived from what *we* command.
 * The one signal with real physical meaning is **throttle change rate**: a sudden
 * stab of throttle or an abrupt lift is exactly when a real drivetrain would shove
 * you. That is what this detector watches.
 *
 * Kept pure so the thresholds are unit-testable instead of being buried in a
 * callback.
 */
class HapticTrigger(
    private val kickThreshold: Float = 0.55f,
    private val minIntervalMs: Long = 260L,
) {
    enum class Kind { None, Accelerate, Brake }

    private var previous: Float = 0f
    private var lastFiredMs: Long = -1L
    private var primed = false

    /**
     * Feeds one throttle sample.
     *
     * @param throttle 0..1 shaped throttle magnitude.
     * @param nowMs monotonic clock in milliseconds.
     * @return the pulse to play, if any.
     */
    fun onThrottle(throttle: Float, nowMs: Long, dragBrake: Boolean): Kind {
        val current = throttle.coerceIn(0f, 1f)
        if (!primed) {
            // The first sample must not fire: joining a car that is already moving
            // would otherwise produce a phantom kick.
            previous = current
            primed = true
            return Kind.None
        }

        val delta = current - previous
        previous = current

        if (nowMs - lastFiredMs < minIntervalMs) return Kind.None

        val kind = when {
            delta >= kickThreshold -> Kind.Accelerate
            // A lift only reads as braking when the drag brake is actually on,
            // otherwise coasting down is normal and should stay silent.
            delta <= -kickThreshold && dragBrake -> Kind.Brake
            else -> Kind.None
        }
        if (kind != Kind.None) lastFiredMs = nowMs
        return kind
    }

    fun reset() {
        previous = 0f
        lastFiredMs = -1L
        primed = false
    }
}

/**
 * Maps a [HapticTrigger.Kind] to a duration and amplitude.
 *
 * Short and firm for acceleration (a shove), slightly longer and softer for braking
 * (a drag). Values are deliberately conservative: this is a phone in someone's hands
 * while they drive a toy, and a strong motor can make the grip jump.
 */
object HapticPattern {
    const val ACCEL_MS = 18L
    const val ACCEL_AMPLITUDE = 90
    const val BRAKE_MS = 30L
    const val BRAKE_AMPLITUDE = 70

    fun durationMs(kind: HapticTrigger.Kind): Long = when (kind) {
        HapticTrigger.Kind.Accelerate -> ACCEL_MS
        HapticTrigger.Kind.Brake -> BRAKE_MS
        HapticTrigger.Kind.None -> 0L
    }

    fun amplitude(kind: HapticTrigger.Kind): Int = when (kind) {
        HapticTrigger.Kind.Accelerate -> ACCEL_AMPLITUDE
        HapticTrigger.Kind.Brake -> BRAKE_AMPLITUDE
        HapticTrigger.Kind.None -> 0
    }

    /** Convenience for tests and callers that only need "is there anything to do". */
    fun isPulse(kind: HapticTrigger.Kind): Boolean = kind != HapticTrigger.Kind.None
}
