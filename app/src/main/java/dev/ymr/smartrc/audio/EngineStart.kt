package dev.ymr.smartrc.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * One-shot engine start sequence: starter motor crank, then the first firings catch.
 *
 * ## Why a separate generator
 *
 * Starting an engine is not "the idle loop switched on". It has a shape the ear
 * recognises immediately:
 *
 * 1. **Crank** — the starter whirs at a constant, slightly strained pitch for ~600 ms
 *    while nothing is burning. Mechanical and buzzy, no combustion.
 * 2. **Catch** — the first firings appear slowly and unevenly as cylinders come in.
 * 3. **Settle** — firing rate evens out, and the tail fades into the continuous idle
 *    tone so the handover is inaudible.
 *
 * Deliberately separate from [EngineSynth]: the idle generator must not know about
 * start-up, otherwise a screen rotation or a reconnect would replay the crank.
 */
object EngineStart {

    /** Total length of crank + catch. */
    const val DURATION_MS = 1_050L

    /** How long the pure starter whir lasts before the first firing. */
    private const val CRANK_MS = 600L

    /** Tail fade into the idle tone. */
    private const val TAIL_MS = 300L

    /** Starter motor tone, in Hz. */
    private const val STARTER_HZ = 132f

    /** Rate of the first faltering firings, in Hz. */
    private const val FIRST_FIRE_HZ = 13f

    /** Output level of the sequence. */
    private const val GAIN = 0.34f

    /** Mutable state for one playback of the sequence. */
    class State {
        var t: Float = 0f
        var starterPhase: Float = 0f
        var thumpPhase: Float = 0f
        var ringPhase: Float = 0f
        var firePhase: Float = 0f
        var pulseLevel: Float = 0f
        var noiseSeed: Int = 0x51F3A7
        var noiseLp: Float = 0f
        var fireCount: Int = 0
    }

    /**
     * Renders one block of the start sequence.
     *
     * @param elapsedMs position within the sequence when this block starts.
     * @param out destination buffer.
     * @param state sequence state, created by [State] and carried across calls.
     * @return true when the sequence has finished; the caller should then use only
     *   [EngineSynth].
     */
    fun renderBlock(elapsedMs: Long, out: ShortArray, state: State): Boolean {
        val invRate = 1f / EngineSynth.SAMPLE_RATE.toFloat()
        val twoPi = 2f * PI.toFloat()
        val starterStep = twoPi * STARTER_HZ * invRate
        val thumpStep = twoPi * 62f * invRate
        val ringStep = twoPi * 78f * invRate
        val decay = exp(-30f * invRate)

        var t = elapsedMs / 1000f

        var starterPhase = state.starterPhase
        var thumpPhase = state.thumpPhase
        var ringPhase = state.ringPhase
        var firePhase = state.firePhase
        var pulseLevel = state.pulseLevel
        var seed = state.noiseSeed
        var noiseLp = state.noiseLp
        var fires = state.fireCount

        for (i in out.indices) {
            val ms = t * 1000f

            // ---- starter motor: strained buzzy whir with slow tremolo -----------
            starterPhase += starterStep
            if (starterPhase > twoPi) starterPhase -= twoPi
            val starterGain = if (ms < CRANK_MS) {
                0.5f
            } else {
                (1f - (ms - CRANK_MS) / 220f).coerceAtLeast(0f) * 0.5f
            }
            val starter = (
                sin(starterPhase) * 0.7f +
                    sin(starterPhase * 2f) * 0.3f +
                    sin(starterPhase * 0.5f) * 0.2f
                ) * starterGain * (0.85f + 0.15f * sin(starterPhase * 0.09f))

            // ---- combustion: late, uneven, then settling ------------------------
            val fireHz = when {
                ms < CRANK_MS -> 0f
                ms < CRANK_MS + 160f ->
                    FIRST_FIRE_HZ * ((ms - CRANK_MS) / 160f).coerceIn(0f, 1f) * 0.6f
                else ->
                    FIRST_FIRE_HZ + (EngineSynth.IDLE_FIRING_HZ - FIRST_FIRE_HZ) *
                        ((ms - CRANK_MS - 160f) / 270f).coerceIn(0f, 1f)
            }
            firePhase += fireHz * invRate
            if (firePhase >= 1f) {
                firePhase -= 1f
                pulseLevel = 0.8f
                fires++
                seed = seed * 1_103_515_245 + 12_345
                thumpPhase = ((seed ushr 16) and 0xFF) / 255f * 0.2f
            }

            thumpPhase += thumpStep
            if (thumpPhase > twoPi) thumpPhase -= twoPi
            ringPhase += ringStep
            if (ringPhase > twoPi) ringPhase -= twoPi

            seed = seed * 1_103_515_245 + 12_345
            val white = ((seed ushr 16) and 0x7FFF) / 16_384f - 1f
            noiseLp += (white - noiseLp) * 0.3f

            val combustion = (
                sin(thumpPhase) * 0.85f +
                    sin(ringPhase) * 0.4f +
                    noiseLp * 0.35f
                ) * pulseLevel

            // ---- fade out over the final TAIL_MS --------------------------------
            // Silence is enforced past the end so the handover block can never emit a
            // partial sample of the crank.
            val tail = if (ms >= DURATION_MS) {
                0f
            } else {
                ((DURATION_MS - ms) / TAIL_MS).coerceIn(0f, 1f)
            }

            val sample = ((starter + combustion) * tail * 1.1f).coerceIn(-1f, 1f)
            out[i] = (sample * GAIN * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()

            pulseLevel *= decay
            t += invRate
        }

        state.starterPhase = starterPhase
        state.thumpPhase = thumpPhase
        state.ringPhase = ringPhase
        state.firePhase = firePhase
        state.pulseLevel = pulseLevel
        state.noiseSeed = seed
        state.noiseLp = noiseLp
        state.fireCount = fires
        return elapsedMs >= DURATION_MS
    }
}
