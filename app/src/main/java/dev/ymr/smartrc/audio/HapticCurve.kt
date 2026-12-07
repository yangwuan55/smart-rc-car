package dev.ymr.smartrc.audio

import kotlin.math.abs

/**
 * Maps throttle to a continuous haptic "rumble" strength.
 *
 * ## Why the previous design did not work
 *
 * The earlier version fired on **throttle change rate** (a kick only when the stick
 * moved faster than 0.55 per tick). Normal stick input is progressive, so that
 * threshold was almost never crossed and the phone simply never vibrated. A
 * derivative is also the wrong signal for a toy controller: it reacts to *how fast you
 * move the stick*, not to *how hard the car is working*.
 *
 * ## What this does instead
 *
 * Strength follows the throttle magnitude directly: more throttle, stronger buzz. It
 * is deliberately **continuous** rather than a set of discrete pulses, because that is
 * what reads as "the car is working" rather than "the phone is clicking".
 *
 * The mapping is shaped so that:
 * - below [DEAD_ZONE] nothing happens at all (a resting stick must not hum)
 * - a gentle cruise is a faint tingle, not a rattle
 * - full throttle reaches [MAX_AMPLITUDE] but never the platform maximum, so the
 *   phone stays in the hand
 *
 * Pure Kotlin so the curve is unit-testable.
 */
object HapticCurve {

    /** Throttle below this produces no vibration. */
    const val DEAD_ZONE = 0.06f

    /** Amplitude (1..255) at full throttle. */
    const val MAX_AMPLITUDE = 180

    /** Amplitude at the moment the dead zone is crossed. */
    const val MIN_AMPLITUDE = 24

    /** Period of one re-trigger while the car is at full throttle. */
    const val PULSE_PERIOD_MS = 55L

    /**
     * Vibration amplitude for a normalised throttle, or 0 for "do not vibrate".
     *
     * The curve is `sqrt`-ish: a small squeeze already gives a noticeable tingle, and
     * the last third of the stick adds modestly. A linear map felt like it did nothing
     * until the very end of the travel.
     */
    fun amplitudeFor(throttle: Float): Int {
        val t = abs(throttle).coerceIn(0f, 1f)
        if (t <= DEAD_ZONE) return 0
        val normalised = (t - DEAD_ZONE) / (1f - DEAD_ZONE)
        val shaped = kotlin.math.sqrt(normalised)
        val span = MAX_AMPLITUDE - MIN_AMPLITUDE
        return (MIN_AMPLITUDE + shaped * span).toInt().coerceIn(0, MAX_AMPLITUDE)
    }

    /** Duration of one pulse. Long enough to be felt through a case. */
    fun durationFor(amplitude: Int): Long = when {
        amplitude <= 0 -> 0L
        // Stronger throttle -> slightly longer pulse, but never a long continuous buzz.
        amplitude < 60 -> 14L
        amplitude < 120 -> 18L
        else -> 22L
    }

    /** Convenience for callers that only care whether anything should happen. */
    fun isActive(throttle: Float): Boolean = amplitudeFor(throttle) > 0
}
