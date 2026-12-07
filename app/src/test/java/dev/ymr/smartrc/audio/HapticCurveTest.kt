package dev.ymr.smartrc.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticCurveTest {

    @Test
    fun `a resting stick produces no vibration`() {
        assertEquals(0, HapticCurve.amplitudeFor(0f))
        assertFalse(HapticCurve.isActive(0f))
    }

    @Test
    fun `the dead zone absorbs small noise`() {
        // Trim and sensor noise must not make the phone hum while parked.
        assertEquals(0, HapticCurve.amplitudeFor(0.02f))
        assertEquals(0, HapticCurve.amplitudeFor(-0.05f))
        assertTrue(HapticCurve.isActive(HapticCurve.DEAD_ZONE + 0.02f))
    }

    @Test
    fun `strength rises monotonically with throttle`() {
        var previous = 0
        for (step in 0..20) {
            val amplitude = HapticCurve.amplitudeFor(step / 20f)
            assertTrue("step=$step amplitude=$amplitude previous=$previous", amplitude >= previous)
            previous = amplitude
        }
    }

    @Test
    fun `full throttle reaches the designed maximum but not the platform limit`() {
        val full = HapticCurve.amplitudeFor(1f)
        assertEquals(HapticCurve.MAX_AMPLITUDE, full)
        assertTrue("amplitude must stay safe to hold", full < 255)
    }

    @Test
    fun `half throttle is clearly weaker than full`() {
        val half = HapticCurve.amplitudeFor(0.5f)
        val full = HapticCurve.amplitudeFor(1f)
        assertTrue("half=$half full=$full", half < full)
        assertTrue("half should still be felt", half > 100)
    }

    @Test
    fun `reverse throttle vibrates like forward`() {
        assertEquals(
            HapticCurve.amplitudeFor(0.8f),
            HapticCurve.amplitudeFor(-0.8f),
        )
    }

    @Test
    fun `out of range input is clamped`() {
        assertEquals(HapticCurve.MAX_AMPLITUDE, HapticCurve.amplitudeFor(5f))
        // Magnitude is used, so a large negative value also means full throttle.
        assertEquals(HapticCurve.MAX_AMPLITUDE, HapticCurve.amplitudeFor(-5f))
    }

    @Test
    fun `pulse duration grows with amplitude`() {
        assertEquals(0L, HapticCurve.durationFor(0))
        val weak = HapticCurve.durationFor(HapticCurve.MIN_AMPLITUDE)
        val strong = HapticCurve.durationFor(HapticCurve.MAX_AMPLITUDE)
        assertTrue("weak=$weak strong=$strong", strong >= weak)
        assertTrue("pulses must stay short", strong <= 30)
    }
}
