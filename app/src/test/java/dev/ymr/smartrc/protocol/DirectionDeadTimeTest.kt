package dev.ymr.smartrc.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectionDeadTimeTest {

    @Test
    fun `forward motion passes through unchanged`() {
        val dt = DirectionDeadTime()
        assertEquals(1600, dt.apply(1600))
        assertEquals(2000, dt.apply(2000))
        assertFalse(dt.reversing)
    }

    @Test
    fun `reverse motion passes through unchanged when started from rest`() {
        val dt = DirectionDeadTime()
        assertEquals(0, dt.apply(0))
        assertEquals(400, dt.apply(400))
        assertFalse(dt.reversing)
    }

    @Test
    fun `forward to reverse inserts a neutral dwell`() {
        val dt = DirectionDeadTime(deadTimeTicks = 3)
        assertEquals(1800, dt.apply(1800))
        // 1200 is still forward (outside the neutral band), so it passes through.
        assertEquals(1200, dt.apply(1200))
        // Crossing into reverse: hold neutral for 3 ticks.
        assertEquals(1000, dt.apply(800))
        assertTrue(dt.reversing)
        assertEquals(1000, dt.apply(600))
        assertEquals(1000, dt.apply(400))
        // Dwell finished: the command passes through again.
        assertEquals(200, dt.apply(200))
        assertFalse(dt.reversing)
    }

    @Test
    fun `reverse to forward inserts a neutral dwell too`() {
        val dt = DirectionDeadTime(deadTimeTicks = 2)
        assertEquals(200, dt.apply(200))
        assertEquals(1000, dt.apply(1000 + 200))
        assertEquals(1000, dt.apply(1400))
        assertEquals(1400, dt.apply(1400))
    }

    @Test
    fun `dwell does not restart while the command stays inside the band`() {
        val dt = DirectionDeadTime(deadTimeTicks = 2)
        dt.apply(1800)
        assertEquals(1000, dt.apply(900)) // forward -> reverse: dwell starts
        assertEquals(1000, dt.apply(980)) // still inside the neutral band
        assertEquals(980, dt.apply(980))
        assertFalse(dt.reversing)
    }

    @Test
    fun `passing through neutral slowly is not a direction change`() {
        val dt = DirectionDeadTime(deadTimeTicks = 3)
        assertEquals(1800, dt.apply(1800))
        assertEquals(1100, dt.apply(1100))
        assertEquals(1000, dt.apply(1000))
        assertEquals(1000, dt.apply(1000))
        // Back to forward: neutral is where we already are, so no dwell.
        assertEquals(1200, dt.apply(1200))
        assertFalse(dt.reversing)
    }

    @Test
    fun `reset clears any pending dwell`() {
        val dt = DirectionDeadTime(deadTimeTicks = 5)
        dt.apply(1800)
        dt.apply(200)
        assertTrue(dt.reversing)
        dt.reset()
        assertFalse(dt.reversing)
        assertEquals(400, dt.apply(400))
    }
}
