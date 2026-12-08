package dev.ymr.smartrc.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class AxisSlewLimiterTest {

    @Test
    fun `starts at neutral`() {
        val limiter = AxisSlewLimiter()
        assertEquals(RcFrameEncoder.AXIS_NEUTRAL, limiter.steering)
        assertEquals(RcFrameEncoder.AXIS_NEUTRAL, limiter.throttleValue)
    }

    @Test
    fun `a step larger than the limit is split across ticks`() {
        val limiter = AxisSlewLimiter(maxStepPerTick = 100)
        assertEquals(1100 to 1000, limiter.step(2000, 1000))
        assertEquals(1200 to 1000, limiter.step(2000, 1000))
        // Small deltas land exactly.
        assertEquals(1250 to 1000, limiter.step(1250, 1000))
    }

    @Test
    fun `reversal crosses neutral at the same rate`() {
        val limiter = AxisSlewLimiter(maxStepPerTick = 100)
        limiter.step(0, 0)
        repeat(10) { limiter.step(0, 0) }
        assertEquals(0 to 0, limiter.steering to limiter.throttleValue)
        // From full left to full right is 20 steps of 100.
        var pair = 0 to 0
        repeat(20) { pair = limiter.step(2000, 2000) }
        assertEquals(2000 to 2000, pair)
    }

    @Test
    fun `targets outside the frame range are clamped`() {
        val limiter = AxisSlewLimiter(maxStepPerTick = 2000)
        assertEquals(2000 to 0, limiter.step(5000, -5000))
    }

    @Test
    fun `reset returns to neutral`() {
        val limiter = AxisSlewLimiter(maxStepPerTick = 2000)
        limiter.step(2000, 0)
        limiter.reset()
        assertEquals(RcFrameEncoder.AXIS_NEUTRAL to RcFrameEncoder.AXIS_NEUTRAL, limiter.steering to limiter.throttleValue)
    }

    @Test
    fun `default step reaches full throw in under 20 ticks`() {
        val limiter = AxisSlewLimiter()
        var pair = 1000 to 1000
        repeat(20) { pair = limiter.step(2000, 0) }
        assertEquals(2000 to 0, pair)
    }
}
