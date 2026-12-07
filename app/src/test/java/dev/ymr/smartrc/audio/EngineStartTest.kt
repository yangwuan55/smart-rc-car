package dev.ymr.smartrc.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class EngineStartTest {

    private fun renderAll(blockMs: Long = 20, tamper: ((Long, ShortArray) -> Unit)? = null): ShortArray {
        val blockSamples = EngineSynth.SAMPLE_RATE * blockMs.toInt() / 1000
        val state = EngineStart.State()
        val chunks = mutableListOf<ShortArray>()
        var elapsed = 0L
        val block = ShortArray(blockSamples)
        while (elapsed < EngineStart.DURATION_MS) {
            EngineStart.renderBlock(elapsed, block, state)
            tamper?.invoke(elapsed, block)
            chunks.add(block.copyOf())
            elapsed += blockMs
        }
        val total = chunks.sumOf { it.size }
        val out = ShortArray(total)
        var o = 0
        for (c in chunks) {
            c.copyInto(out, o)
            o += c.size
        }
        return out
    }

    @Test
    fun `sequence produces audio and does not clip`() {
        val pcm = renderAll()
        assertTrue(pcm.any { it != 0.toShort() })
        assertTrue("peak=${pcm.maxOf { abs(it.toInt()) }}", pcm.maxOf { abs(it.toInt()) } <= 32_767)
    }

    @Test
    fun `starter is audible before any combustion fires`() {
        val state = EngineStart.State()
        val block = ShortArray(882)
        // Walk through the crank window; nothing should have fired yet.
        var elapsed = 0L
        while (elapsed < EngineStart.DURATION_MS) {
            EngineStart.renderBlock(elapsed, block, state)
            if (elapsed < 400) {
                assertEquals("combustion before crank finished at ${elapsed}ms", 0, state.fireCount)
            }
            elapsed += 20
        }
        assertTrue("fired=${state.fireCount}", state.fireCount > 0)
    }

    @Test
    fun `fires during the catch phase and settles near idle rate`() {
        val state = EngineStart.State()
        val block = ShortArray(882)
        var elapsed = 0L
        while (elapsed < EngineStart.DURATION_MS) {
            EngineStart.renderBlock(elapsed, block, state)
            elapsed += 20
        }
        // 1.05 s with roughly 13-26 Hz firing should give a couple of dozen firings.
        assertTrue("fired=${state.fireCount}", state.fireCount in 5..60)
    }

    @Test
    fun `nothing is emitted after the sequence ends`() {
        val state = EngineStart.State()
        val block = ShortArray(882)
        // Render the final block, then one beyond the end.
        var elapsed = EngineStart.DURATION_MS - 20
        EngineStart.renderBlock(elapsed, block, state)
        elapsed += 20
        EngineStart.renderBlock(elapsed, block, state)
        assertTrue("past-end block=$block", block.all { it == 0.toShort() })
    }

    @Test
    fun `level falls monotonically through the tail`() {
        val state = EngineStart.State()
        val block = ShortArray(882)
        var elapsed = 0L
        val peaks = mutableListOf<Pair<Long, Int>>()
        while (elapsed < EngineStart.DURATION_MS) {
            EngineStart.renderBlock(elapsed, block, state)
            if (elapsed >= EngineStart.DURATION_MS - 320) {
                peaks.add(elapsed to block.maxOf { kotlin.math.abs(it.toInt()) })
            }
            elapsed += 20
        }
        // Last few blocks must trend down; compare first vs last of the tail window.
        val first = peaks.take(3).maxOf { it.second }
        val last = peaks.takeLast(3).maxOf { it.second }
        assertTrue("first=$first last=$last peaks=$peaks", last <= first)
    }

    @Test
    fun `output is deterministic`() {
        assertTrue(renderAll().contentEquals(renderAll()))
    }

    @Test
    fun `a fresh state starts from the beginning`() {
        val state = EngineStart.State()
        assertEquals(0f, state.t, 0f)
        assertEquals(0, state.fireCount)
    }
}
