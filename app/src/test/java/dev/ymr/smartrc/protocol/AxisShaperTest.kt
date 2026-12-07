package dev.ymr.smartrc.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class AxisShaperTest {

    @Test
    fun `default settings reproduce the raw neutral value`() {
        val shaper = AxisShaper()
        assertEquals(1000, shaper.shapeSteering(1000))
        assertEquals(1000, shaper.shapeThrottle(1000))
        // 50 + 20 = 70 % steering endpoint, 50 + 40 = 90 % throttle endpoint.
        assertEquals(70, shaper.steerEndpointPercent)
        assertEquals(90, shaper.throttleEndpointPercent)
    }

    @Test
    fun `trim offset is ten logical units per step from centre`() {
        assertEquals(1050, AxisShaper(trim = 50).shapeSteering(1000))
        assertEquals(950, AxisShaper(trim = 40).shapeSteering(1000))
    }

    @Test
    fun `trim cannot push the value outside the frame range`() {
        // Full right at the 70 % endpoint lands on 1700; a 58-step positive trim adds
        // 580, so the result must clamp to the frame maximum rather than overflow.
        assertEquals(2000, AxisShaper(trim = 90).shapeSteering(2000))
        // 0 % endpoint gives 300 at full left, and the -450 trim pushes it below zero.
        assertEquals(0, AxisShaper(trim = 0).shapeSteering(0))
    }

    @Test
    fun `steering dr scales travel around neutral`() {
        val fullSteer = AxisShaper(steerDr = 80) // endpoint 100 %
        assertEquals(2000, fullSteer.shapeSteering(2000))
        val reduced = AxisShaper(steerDr = 30) // endpoint 50 %
        assertEquals(1500, reduced.shapeSteering(2000))
        assertEquals(500, reduced.shapeSteering(0))
    }

    @Test
    fun `stored zero dual rates map to the documented endpoints`() {
        // Regression lock: turn_dr 0 -> 20 %, accelerator_dr 0 -> 40 %.
        val stock = AxisShaper(steerDr = 0, throttleDr = 0)
        assertEquals(20, stock.steerEndpointPercent)
        assertEquals(40, stock.throttleEndpointPercent)
        assertEquals(1200, stock.shapeSteering(2000))
        assertEquals(1400, stock.shapeThrottle(2000))
    }

    @Test
    fun `low speed mode caps the throttle endpoint`() {
        val shaper = AxisShaper(throttleDr = 100, lowSpeed = true)
        assertEquals(AxisShaper.LOW_SPEED_THROTTLE_PERCENT, shaper.throttleEndpointPercent)
        assertEquals(1700, shaper.shapeThrottle(2000))
    }

    @Test
    fun `tilt maps degrees to steering and clamps at thirty`() {
        val shaper = AxisShaper()
        assertEquals(1000 - (15 * 33), shaper.tiltToRawSteering(15f))
        assertEquals(1000 - (30 * 33), shaper.tiltToRawSteering(90f))
        assertEquals(1000 + (30 * 33), shaper.tiltToRawSteering(-90f))
    }

    @Test
    fun `drive frame is stable for neutral input`() {
        val frame = AxisShaper().driveFrame(1000, 1000)
        assertEquals(0x3E, frame[0].toInt() and 0xFF)
        assertEquals(0x83, frame[1].toInt() and 0xFF)
        assertEquals(0xE8, frame[2].toInt() and 0xFF)
    }
}
