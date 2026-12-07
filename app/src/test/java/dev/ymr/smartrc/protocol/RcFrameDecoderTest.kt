package dev.ymr.smartrc.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RcFrameDecoderTest {

    @Test
    fun `handshake ack decodes`() {
        val status = RcFrameDecoder.decode(byteArrayOf(0x20, 0x01))
        assertEquals(RcFrameDecoder.Status.HandshakeAccepted, status)
    }

    @Test
    fun `command acceptance decodes`() {
        val status = RcFrameDecoder.decode(byteArrayOf(0xA0.toByte(), 0x01))
        assertEquals(RcFrameDecoder.Status.CommandAccepted, status)
    }

    @Test
    fun `drag brake state decodes both ways`() {
        assertEquals(
            RcFrameDecoder.Status.DragBrake(true),
            RcFrameDecoder.decode(byteArrayOf(0xA1.toByte(), 0x01, 0x01)),
        )
        assertEquals(
            RcFrameDecoder.Status.DragBrake(false),
            RcFrameDecoder.decode(byteArrayOf(0xA1.toByte(), 0x01, 0x00)),
        )
    }

    @Test
    fun `serial number decodes as ascii`() {
        val serial = "RCFA12345678"
        val payload = byteArrayOf(0x90.toByte(), 0x05) + serial.encodeToByteArray()
        val status = RcFrameDecoder.decode(payload)
        assertEquals(RcFrameDecoder.Status.SerialNumber(serial), status)
    }

    @Test
    fun `firmware version decodes into four components`() {
        // 90 04 | 0f 01 02 03 04 -> supplier 0x0f, then 1.2.3, build 0x0304
        val payload = byteArrayOf(0x90.toByte(), 0x04, 0x0F, 0x01, 0x02, 0x03, 0x04)
        val status = RcFrameDecoder.decode(payload)
        assertEquals(RcFrameDecoder.Status.FirmwareVersion(15, 1, 2, 0x0304), status)
        assertEquals("v15.1.2.772", status.toString())
    }

    @Test
    fun `ff padded frames are ignored`() {
        assertNull(RcFrameDecoder.decode(byteArrayOf(0xFF.toByte(), 0x00)))
    }

    @Test
    fun `truncated drag brake frame still decodes as disabled`() {
        val status = RcFrameDecoder.decode(byteArrayOf(0xA1.toByte(), 0x01))
        assertEquals(RcFrameDecoder.Status.DragBrake(false), status)
    }

    @Test
    fun `a1 frame with an unknown selector is surfaced`() {
        val status = RcFrameDecoder.decode(byteArrayOf(0xA1.toByte(), 0x09, 0x01))
        assertTrue(status is RcFrameDecoder.Status.Unknown)
    }

    @Test
    fun `unknown frames are surfaced with hex payload`() {
        val status = RcFrameDecoder.decode(byteArrayOf(0x77, 0x01, 0x02))
        assertEquals(RcFrameDecoder.Status.Unknown("770102"), status)
    }
}
