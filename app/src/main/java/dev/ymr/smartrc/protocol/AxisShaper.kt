package dev.ymr.smartrc.protocol

/**
 * Throttle/steering shaping pipeline.
 *
 * Three persisted tuning values are applied to the raw stick position in a fixed
 * order every 20 ms. This class isolates that maths so it can be unit-tested
 * without any Bluetooth or Compose dependency.
 *
 * Order of operations:
 * 1. raw stick position `0..2000`, neutral `1000`
 * 2. optional invert (left/right hand, throttle reverse)
 * 3. optional motion tilt replaces steering: `1000 - accelX * 33`, clamped to ±30°
 * 4. "DR" scaling around neutral: `1000 + (value - 1000) * dr / 100`, clamped
 * 5. steering trim: `+ (trim - 45) * 10`, i.e. up to ±450 logical units
 * 6. final clamp to `0..2000`
 *
 * Step 4 uses `dr` as a percentage: the endpoints are
 * `turn_dr + 20` (range 20..120) for steering and `accelerator_dr + 40`
 * (range 40..140) for throttle, with a hard override of `70` in low-speed mode.
 * Those offsets are applied here so the UI can expose plain 0..100 sliders.
 */
class AxisShaper(
    private val steerDr: Int = DEFAULT_STEER_DR,
    private val throttleDr: Int = DEFAULT_THROTTLE_DR,
    private val trim: Int = TRIM_CENTRE,
    private val lowSpeed: Boolean = false,
) {

    /** Effective steering endpoint percentage, matching `hor_turn_dr_value + 20`. */
    val steerEndpointPercent: Int get() = (steerDr + 20).coerceIn(0, 200)

    /** Effective throttle endpoint percentage, matching `hor_accelerator_dr_value + 40`. */
    val throttleEndpointPercent: Int
        get() = if (lowSpeed) LOW_SPEED_THROTTLE_PERCENT else (throttleDr + 40).coerceIn(0, 200)

    /**
     * Applies the DR curve to a raw axis value.
     *
     * @param raw stick position in `0..2000`
     * @param endpointPercent scale around the 1000 neutral point
     */
    fun applyCurve(raw: Int, endpointPercent: Int): Int {
        val centred = raw.coerceIn(RcFrameEncoder.AXIS_MIN, RcFrameEncoder.AXIS_MAX) - RcFrameEncoder.AXIS_NEUTRAL
        val scaled = RcFrameEncoder.AXIS_NEUTRAL + (centred * endpointPercent) / 100
        return scaled.coerceIn(RcFrameEncoder.AXIS_MIN, RcFrameEncoder.AXIS_MAX)
    }

    /** Final steering value including DR curve and trim offset. */
    fun shapeSteering(raw: Int): Int {
        val curved = applyCurve(raw, steerEndpointPercent)
        val trimmed = curved + (trim - TRIM_CENTRE) * TRIM_STEP
        return trimmed.coerceIn(RcFrameEncoder.AXIS_MIN, RcFrameEncoder.AXIS_MAX)
    }

    /** Final throttle value including DR curve. */
    fun shapeThrottle(raw: Int): Int = applyCurve(raw, throttleEndpointPercent)

    /**
     * Converts a tilt-readout pitch in degrees to a raw steering value using the
     * `1000 - gx * 33` mapping with a ±30° clamp.
     */
    fun tiltToRawSteering(pitchDegrees: Float): Int {
        val clamped = pitchDegrees.coerceIn(-TILT_MAX_DEGREES, TILT_MAX_DEGREES)
        return (RcFrameEncoder.AXIS_NEUTRAL - clamped * TILT_UNITS_PER_DEGREE).toInt()
            .coerceIn(RcFrameEncoder.AXIS_MIN, RcFrameEncoder.AXIS_MAX)
    }

    /**
     * Encodes a raw stick pair through the shaping pipeline and returns the 3-byte
     * frame ready for characteristic 3.
     */
    fun driveFrame(rawSteering: Int, rawThrottle: Int): ByteArray =
        RcFrameEncoder.driveFrame(shapeSteering(rawSteering), shapeThrottle(rawThrottle))

    companion object {
        /** Throttle endpoint used when low-speed mode is enabled (`hor_accelerator_dr_value = 70`). */
        const val LOW_SPEED_THROTTLE_PERCENT: Int = 70

        /** Neutral position of the 0..90 trim slider. */
        const val TRIM_CENTRE: Int = 45

        /**
         * Default steering dual-rate.
         *
         * A stored `turn_dr = 0` means a 20 % endpoint, which makes the car barely
         * steerable, so this app starts at 50 (70 % endpoint) instead.
         */
        const val DEFAULT_STEER_DR: Int = 50

        /**
         * Default throttle dual-rate (`accelerator_dr + 40` -> 90 % endpoint).
         * A stored 0 caps the car at 40 % throttle, so this app starts at 50.
         */
        const val DEFAULT_THROTTLE_DR: Int = 50

        /** Logical units added per trim step (`hor_turn_middle_value * 10`). */
        const val TRIM_STEP: Int = 10

        /** Largest tilt input honoured by the steering mapping. */
        const val TILT_MAX_DEGREES: Float = 30f

        /** Logical units of steering per degree of tilt (`gx * 33`). */
        const val TILT_UNITS_PER_DEGREE: Float = 33f
    }
}
