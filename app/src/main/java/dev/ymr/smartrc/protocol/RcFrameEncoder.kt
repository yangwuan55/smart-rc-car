package dev.ymr.smartrc.protocol

/**
 * Bit-exact encoder for the frames the car firmware understands.
 *
 * The arithmetic is load-bearing: the firmware does not validate the frame beyond
 * the nibble layout, so every bit must match.
 *
 * ### Drive frame (characteristic 3, 3 bytes, written every 20 ms)
 *
 * The UI thinks in a `0..2000` range where `1000` is neutral. The car wants two
 * packed nibbles/bytes:
 *
 * ```
 * byte0 = (throttle >> 4) and 0xFF          // upper 8 bits of the 0..2000 range
 * byte1 = ((steering << 4) and 0xF0) or ((throttle >> 8) and 0x0F)
 * byte2 = throttle and 0xFF
 * ```
 *
 * which is the same as: `byte0:byte1_low` hold `steering` (12 bits), and
 * `byte1_high:byte2` hold `throttle` (12 bits).
 */
object RcFrameEncoder {

    /** Neutral value of the logical axis range used by the UI. */
    const val AXIS_NEUTRAL: Int = 1000

    /** Smallest and largest accepted logical axis value. */
    const val AXIS_MIN: Int = 0
    const val AXIS_MAX: Int = 2000

    /**
     * Packs a logical steering/throttle pair into the 3-byte drive frame.
     *
     * @param steering logical steering value, [AXIS_MIN]..[AXIS_MAX]; lower = left.
     * @param throttle logical throttle value, [AXIS_MIN]..[AXIS_MAX]; higher = faster.
     */
    fun driveFrame(steering: Int, throttle: Int): ByteArray {
        val steer = steering.coerceIn(AXIS_MIN, AXIS_MAX)
        val thr = throttle.coerceIn(AXIS_MIN, AXIS_MAX)

        // Upper 8 bits of steering.
        val b0 = (steer ushr 4) and 0xFF
        // Lower 4 bits of steering, then the upper 4 bits of throttle.
        val b1 = ((steer shl 4) and 0xF0) or ((thr ushr 8) and 0x0F)
        // Lower 8 bits of throttle.
        val b2 = thr and 0xFF

        return byteArrayOf(b0.toByte(), b1.toByte(), b2.toByte())
    }

    /**
     * Head light frame (characteristic 4). A single byte, `1` = on, `0` = off.
     */
    fun lightFrame(on: Boolean): ByteArray = byteArrayOf(if (on) 1 else 0)

    /**
     * `0x20 0x01` — written once after service discovery. The car answers with a
     * status frame on characteristic 2.
     */
    fun handshakeFrame(): ByteArray = byteArrayOf(0x20, 0x01)

    /**
     * `0x21 0x01 <enabled>` — toggles the auxiliary drag brake.
     *
     * The car expects this frame twice, 300 ms apart, so the caller repeats it.
     */
    fun dragBrakeFrame(enabled: Boolean): ByteArray =
        byteArrayOf(0x21, 0x01, if (enabled) 1 else 0)

    /**
     * `0x10 0x04` and `0x10 0x05` — parameter read requests. The firmware replies on
     * characteristic 2 with a frame whose first payload byte is `4` (firmware
     * version) or `5` (serial number).
     */
    fun parameterReadFrame(parameter: Int): ByteArray = byteArrayOf(0x10, parameter.toByte())

    /** Parameter id for the firmware version, answered with a 5-byte version triplet. */
    const val PARAM_FIRMWARE_VERSION: Int = 4

    /** Parameter id for the device serial number, answered as ASCII hex. */
    const val PARAM_SERIAL_NUMBER: Int = 5
}
