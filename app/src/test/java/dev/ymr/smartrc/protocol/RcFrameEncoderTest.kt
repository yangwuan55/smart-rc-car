package dev.ymr.smartrc.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class RcFrameEncoderTest {

    @Test
    fun `neutral stick produces the documented neutral frame`() {
        val frame = RcFrameEncoder.driveFrame(1000, 1000)
        // steering 1000 -> b0 = 1000 ushr 4 = 0x3e, b1 low nibble = 8
        // throttle 1000 -> b1 high nibble = 3, b2 = 1000 and 0xff = 0xe8
        assertEquals(0x3E, frame[0].toInt() and 0xFF)
        assertEquals(0x83, frame[1].toInt() and 0xFF)
        assertEquals(0xE8, frame[2].toInt() and 0xFF)
        assertEquals(3, frame.size)
    }

    @Test
    fun `steering occupies the upper 12 bits`() {
        val left = RcFrameEncoder.driveFrame(RcFrameEncoder.AXIS_MIN, 1000)
        val right = RcFrameEncoder.driveFrame(RcFrameEncoder.AXIS_MAX, 1000)
        // full left: steering 0
        assertEquals(0x00, left[0].toInt() and 0xFF)
        assertEquals(0x03, left[1].toInt() and 0xFF)
        // full right: steering 2000 = 0x7d0 -> b0 0x7d, b1 low nibble 0
        assertEquals(0x7D, right[0].toInt() and 0xFF)
        assertEquals(0x03, right[1].toInt() and 0xFF)
    }

    @Test
    fun `throttle occupies the lower 12 bits`() {
        val neutral = RcFrameEncoder.driveFrame(1000, 1000)
        val full = RcFrameEncoder.driveFrame(1000, 2000)
        assertEquals(0x03, neutral[1].toInt() and 0x0F)
        assertEquals(0x07, full[1].toInt() and 0x0F)
        assertEquals(0xD0, full[2].toInt() and 0xFF)
    }

    @Test
    fun `reverse throttle uses the same packing`() {
        // Original HexUtil: b1 = ((s << 4) & 0xF0) | ((t >> 8) & 0x0F), b2 = t & 0xFF.
        val fullReverse = RcFrameEncoder.driveFrame(1000, 0)
        assertEquals(0x3E, fullReverse[0].toInt() and 0xFF)
        assertEquals(0x80, fullReverse[1].toInt() and 0xFF)
        assertEquals(0x00, fullReverse[2].toInt() and 0xFF)

        val halfReverse = RcFrameEncoder.driveFrame(1000, 500)
        assertEquals(0x81, halfReverse[1].toInt() and 0xFF)
        assertEquals(0xF4, halfReverse[2].toInt() and 0xFF)

        // Reverse combined with full steering keeps both fields intact.
        val reverseRight = RcFrameEncoder.driveFrame(2000, 0)
        assertEquals(0x7D, reverseRight[0].toInt() and 0xFF)
        assertEquals(0x00, reverseRight[1].toInt() and 0xFF)
        assertEquals(0x00, reverseRight[2].toInt() and 0xFF)
    }

    @Test
    fun `out of range input is clamped instead of wrapping`() {
        assertEquals(
            RcFrameEncoder.driveFrame(0, 0).toList(),
            RcFrameEncoder.driveFrame(-500, -500).toList(),
        )
        assertEquals(
            RcFrameEncoder.driveFrame(2000, 2000).toList(),
            RcFrameEncoder.driveFrame(9999, 9999).toList(),
        )
    }

    @Test
    fun `light frame is a single state byte`() {
        assertEquals(listOf<Byte>(1), RcFrameEncoder.lightFrame(true).toList())
        assertEquals(listOf<Byte>(0), RcFrameEncoder.lightFrame(false).toList())
    }

    @Test
    fun `command frames match the documented opcodes`() {
        assertEquals(listOf<Byte>(0x20, 0x01), RcFrameEncoder.handshakeFrame().toList())
        assertEquals(
            listOf<Byte>(0x21, 0x01, 0x01),
            RcFrameEncoder.dragBrakeFrame(true).toList(),
        )
        assertEquals(
            listOf<Byte>(0x21, 0x01, 0x00),
            RcFrameEncoder.dragBrakeFrame(false).toList(),
        )
        assertEquals(
            listOf<Byte>(0x10, 0x04),
            RcFrameEncoder.parameterReadFrame(RcFrameEncoder.PARAM_FIRMWARE_VERSION).toList(),
        )
        assertEquals(
            listOf<Byte>(0x10, 0x05),
            RcFrameEncoder.parameterReadFrame(RcFrameEncoder.PARAM_SERIAL_NUMBER).toList(),
        )
    }
}
