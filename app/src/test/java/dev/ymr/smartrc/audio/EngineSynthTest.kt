package dev.ymr.smartrc.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EngineSynthTest {

    private fun render(
        speed: Float,
        gain: Float = 1f,
        state: EngineSynth.State = EngineSynth.State(),
    ): ShortArray {
        val out = ShortArray(882)
        // Warm the envelope filter so gain reaches its target.
        repeat(30) { EngineSynth.renderBlock(speed, gain, out, state) }
        EngineSynth.renderBlock(speed, gain, out, state)
        return out
    }

    @Test
    fun `zero gain produces true silence`() {
        val samples = render(speed = 1f, gain = 0f)
        assertTrue(samples.all { it == 0.toShort() })
    }

    @Test
    fun `audible output never clips`() {
        val samples = render(speed = 1f, gain = 1f)
        assertTrue(samples.any { it != 0.toShort() })
        assertTrue("peak=${samples.maxOf { abs(it.toInt()) }}", samples.maxOf { abs(it.toInt()) } < 32_000)
    }

    @Test
    fun `firing rate rises with engine speed`() {
        val idle = EngineSynth.State()
        render(speed = 0f, gain = 1f, state = idle)
        val fast = EngineSynth.State()
        render(speed = 1f, gain = 1f, state = fast)

        assertTrue("idle=${idle.currentFiringHz}", idle.currentFiringHz < 40f)
        assertTrue("fast=${fast.currentFiringHz}", fast.currentFiringHz > idle.currentFiringHz * 2f)
    }

    @Test
    fun `firing rate is bounded by the configured range`() {
        val high = EngineSynth.State()
        render(speed = 5f, gain = 1f, state = high)
        assertTrue("hz=${high.currentFiringHz}", high.currentFiringHz <= EngineSynth.MAX_FIRING_HZ + 1f)

        val low = EngineSynth.State()
        render(speed = -5f, gain = 1f, state = low)
        assertTrue("hz=${low.currentFiringHz}", low.currentFiringHz >= EngineSynth.IDLE_FIRING_HZ - 1f)
    }

    @Test
    fun `an engine at idle keeps firing, it does not sit silent`() {
        val state = EngineSynth.State()
        val out = ShortArray(882)
        repeat(60) { EngineSynth.renderBlock(0f, 1f, out, state) }
        assertTrue("pulses=${state.pulsesFired}", state.pulsesFired > 0)
        assertTrue(out.any { it != 0.toShort() })
    }

    @Test
    fun `pulse count scales with firing rate`() {
        val slow = EngineSynth.State()
        val fast = EngineSynth.State()
        val out = ShortArray(4410) // 100 ms
        // Warm up the smoothing so both settle on their target rates.
        repeat(20) {
            EngineSynth.renderBlock(0f, 1f, out, slow)
            EngineSynth.renderBlock(1f, 1f, out, fast)
        }
        val slowBefore = slow.pulsesFired
        val fastBefore = fast.pulsesFired
        EngineSynth.renderBlock(0f, 1f, out, slow)
        EngineSynth.renderBlock(1f, 1f, out, fast)
        val slowFired = slow.pulsesFired - slowBefore
        val fastFired = fast.pulsesFired - fastBefore
        assertTrue("slow=$slowFired fast=$fastFired", fastFired > slowFired)
    }

    @Test
    fun `output is deterministic for the same inputs`() {
        val a = render(speed = 0.6f)
        val b = render(speed = 0.6f)
        assertTrue(a.contentEquals(b))
    }

    @Test
    fun `phases stay wrapped so long sessions do not drift`() {
        val state = EngineSynth.State()
        val out = ShortArray(2048)
        repeat(500) { EngineSynth.renderBlock(0.7f, 1f, out, state) }
        val twoPi = 2f * Math.PI.toFloat()
        assertTrue("cycle=${state.cyclePhase}", state.cyclePhase in 0f..1.01f)
        assertTrue("thump=${state.thumpPhase}", state.thumpPhase in -0.01f..twoPi + 1e-3f)
        assertTrue("ring=${state.ringPhase}", state.ringPhase in -0.01f..twoPi + 1e-3f)
        assertTrue("drone=${state.dronePhase}", state.dronePhase in -0.01f..twoPi + 1e-3f)
    }

    @Test
    fun `pulse envelope decays between firings`() {
        val state = EngineSynth.State()
        val out = ShortArray(882)
        repeat(30) { EngineSynth.renderBlock(0.8f, 1f, out, state) }
        // Envelopes must be strictly below their firing peak between firings.
        assertTrue("pulseLevel=${state.pulseLevel}", state.pulseLevel < 0.9f)
        assertTrue("crackLevel=${state.crackLevel}", state.crackLevel < 0.9f)
    }

    @Test
    fun `reset returns the synth to a clean idle state`() {
        val state = EngineSynth.State()
        val out = ShortArray(882)
        repeat(20) { EngineSynth.renderBlock(1f, 1f, out, state) }
        state.reset()
        assertEquals(0f, state.cyclePhase, 0f)
        assertEquals(0f, state.pulseLevel, 0f)
        assertEquals(0f, state.currentGain, 0f)
        assertEquals(EngineSynth.IDLE_FIRING_HZ, state.currentFiringHz, 0f)
        assertEquals(0L, state.pulsesFired)
    }
}
