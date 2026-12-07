package dev.ymr.smartrc.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Turns throttle into a believable engine speed.
 *
 * The car's protocol is write-only: it reports battery, firmware and serial number,
 * but never how fast it is actually going. Everything here is therefore an estimate,
 * built so that the *sound* behaves like a real drivetrain:
 *
 * - throttle sets a target speed
 * - speed approaches the target with first-order inertia (no instant jumps)
 * - releasing the throttle coasts down slowly instead of dropping to idle at once
 * - a drag brake makes it decay much faster, matching how the car actually behaves
 *
 * Pure Kotlin, no Android types, so it can be unit tested and reused by the
 * virtual car.
 */
class ThrottleModel(
    private val acceleration: Float = 0.16f,
    private val coastDecay: Float = 0.035f,
    private val brakeDecay: Float = 0.22f,
) {
    /** Normalised engine speed, 0..1. */
    var speed: Float = 0f
        private set

    /**
     * Advances the model by one control tick.
     *
     * @param throttleNormalised 0..1 where 0 is neutral and 1 is full throttle.
     *   Negative values (reverse) are treated as magnitude, because the sound only
     *   needs to convey effort, not direction.
     * @param dragBrake when true the model decays much faster.
     */
    fun update(throttleNormalised: Float, dragBrake: Boolean = false) {
        val target = throttleNormalised.coerceIn(-1f, 1f).let { if (it < 0f) -it else it }
        val factor = when {
            target >= speed -> acceleration
            dragBrake -> brakeDecay
            else -> coastDecay
        }
        speed += (target - speed) * factor
        speed = speed.coerceIn(0f, 1f)
        // Snap tiny residuals to zero so an idle car does not hum forever.
        if (speed < IDLE_EPSILON) speed = 0f
    }

    fun reset() {
        speed = 0f
    }

    private companion object {
        const val IDLE_EPSILON = 0.004f
    }
}

/**
 * Synthesiser for a small petrol off-roader (Jeep Wrangler 2.0T class).
 *
 * ## Why a harmonic stack sounded wrong
 *
 * A stack of sine harmonics is a *steady* tone. Real reciprocating engines are not
 * steady: they are a train of discrete combustion events, and the ear keys on that
 * granularity far more than on harmonic content. That is why the earlier version
 * read as "a small motor buzzing" instead of "an engine".
 *
 * ## What this model does
 *
 * Each firing is rendered as a short **pulse** with three parts:
 *
 * 1. a low **thump** — the pressure lump in the exhaust (62 Hz sine burst)
 * 2. a **noise crack** — filtered noise over the first few milliseconds
 * 3. a **resonant ring** — a decaying sine at the exhaust's body resonance, which is
 *    what gives a Jeep its hollow, slightly boomy character
 *
 * Pulses fire at the engine's **firing frequency**. For a four-cylinder four-stroke
 * that is `rpm / 60 * 2` (two power strokes per revolution). Idle sits near 780 rpm
 * (~26 Hz) and the top end near 3200 rpm (~107 Hz) — both below the "buzz" region,
 * which is why a Jeep reads as a slow rumble rather than a whine.
 *
 * A sub-octave drone is mixed underneath to represent intake and drivetrain noise, and
 * the sum is soft-clipped through `tanh` so hard driving thickens the tone instead of
 * clipping.
 */
object EngineSynth {

    const val SAMPLE_RATE = 44_100

    /**
     * Firing frequency at idle.
     *
     * ≈570 rpm for a 4-cyl 4-stroke (rpm/60*2). Deliberately lowered from the earlier
     * 26 Hz (≈780 rpm): at 26 Hz the ear starts hearing the pulse train as a *pitch*
     * rather than as separate events, which reads as a small high-revving motor.
     * Below ~20 Hz individual firings stay separable, which is what makes a big lazy
     * off-roader sound heavy.
     */
    const val IDLE_FIRING_HZ = 19f

    /** Firing frequency at full throttle (≈2600 rpm). */
    const val MAX_FIRING_HZ = 87f

    /**
     * Kept for callers that want the equivalent "tone" range; pulses are actually
     * built from firing frequency, not this value.
     */
    const val MIN_HZ = IDLE_FIRING_HZ
    const val MAX_HZ = MAX_FIRING_HZ

    /**
     * Exhaust body resonance, in Hz.
     *
     * A large-capacity off-roader has a long, fat pipe: its resonance sits well below a
     * compact car's. Lowering this from 78 Hz is most of why the note gains weight.
     */
    private const val RESONANCE_HZ = 52f

    /** Thump partial, in Hz — the pressure lump of one firing. */
    private const val THUMP_HZ = 38f

    /** Fundamental of the smooth idle bed, in Hz (below the firing rate, for body). */
    private const val BED_HZ = 28f

    /** Sub-octave reinforcement, in Hz — felt more than heard on a phone speaker. */
    private const val SUB_HZ = 19f

    /**
     * Pulse envelope decay rate.
     *
     * Slower than before: a long stroke and a big pipe mean each firing takes longer to
     * die away, which is exactly what makes the note sound powerful instead of clicky.
     */
    private const val PULSE_DECAY = 22f

    /** Noise crack decay. */
    private const val CRACK_DECAY = 140f

    /** Master level; leaves headroom before the soft clipper. */
    private const val MASTER = 0.78f

    /** Frequency smoothing per block. */
    private const val PITCH_SMOOTHING = 0.22f

    /** Amplitude smoothing per block. */
    private const val GAIN_SMOOTHING = 0.25f

    /** Mutable state carried between blocks. */
    class State {
        /** Position within the current firing cycle, 0..1. */
        var cyclePhase: Float = 0f

        /** Envelopes of the currently sounding pulse. */
        var pulseLevel: Float = 0f
        var crackLevel: Float = 0f

        /** Oscillator phases. */
        var thumpPhase: Float = 0f
        var ringPhase: Float = 0f
        var dronePhase: Float = 0f

        /** Phase of the smooth idle bed. */
        var bedPhase: Float = 0f

        /** Phase of the sub-octave reinforcement. */
        var subPhase: Float = 0f

        /** Smoothed control values. */
        var currentFiringHz: Float = IDLE_FIRING_HZ
        var currentGain: Float = 0f

        /** Cheap LCG for the noise components. */
        var noiseSeed: Int = 0x2F6E2B1

        /** Low-passed noise state, so the crack sounds like air, not white noise. */
        var noiseLp: Float = 0f

        /** Pulses fired since reset, useful for tests. */
        var pulsesFired: Long = 0L

        fun reset() {
            cyclePhase = 0f
            pulseLevel = 0f
            crackLevel = 0f
            thumpPhase = 0f
            ringPhase = 0f
            dronePhase = 0f
            bedPhase = 0f
            subPhase = 0f
            currentFiringHz = IDLE_FIRING_HZ
            currentGain = 0f
            noiseLp = 0f
            pulsesFired = 0L
        }
    }

    /**
     * Renders one block of engine sound.
     *
     * @param engineSpeed normalised 0..1 from [ThrottleModel].
     * @param gain master gain 0..1 (0 = silent, e.g. disconnected).
     * @param out destination buffer, mono samples.
     * @param state carried synthesiser state; mutated in place.
     */
    fun renderBlock(
        engineSpeed: Float,
        gain: Float,
        out: ShortArray,
        state: State,
    ) {
        val speed = engineSpeed.coerceIn(0f, 1f)
        val targetGain = gain.coerceIn(0f, 1f)

        // Firing rate rises quickly off idle and then flattens: matches how an engine
        // picks up revs, and keeps the top end from turning into a buzz.
        val speedCurve = speed * (0.55f + 0.45f * speed)
        val targetFiringHz = IDLE_FIRING_HZ + (MAX_FIRING_HZ - IDLE_FIRING_HZ) * speedCurve
        state.currentFiringHz += (targetFiringHz - state.currentFiringHz) * PITCH_SMOOTHING
        state.currentGain += (targetGain - state.currentGain) * GAIN_SMOOTHING

        if (state.currentGain <= 0.0005f) {
            out.fill(0)
            state.currentGain = 0f
            state.pulseLevel = 0f
            state.crackLevel = 0f
            return
        }

        val gainNow = state.currentGain * MASTER
        val invRate = 1f / SAMPLE_RATE.toFloat()

        // Cycle advance per sample: the firing frequency IS the combustion rate.
        val cycleStep = state.currentFiringHz * invRate

        val thumpStep = 2f * PI.toFloat() * THUMP_HZ * invRate
        val ringStep = 2f * PI.toFloat() * RESONANCE_HZ * invRate
        val droneStep = 2f * PI.toFloat() * state.currentFiringHz * 0.5f * invRate

        var cyclePhase = state.cyclePhase
        var pulseLevel = state.pulseLevel
        var crackLevel = state.crackLevel
        var thumpPhase = state.thumpPhase
        var ringPhase = state.ringPhase
        var dronePhase = state.dronePhase
        var bedPhase = state.bedPhase
        var subPhase = state.subPhase
        var seed = state.noiseSeed
        var noiseLp = state.noiseLp
        var pulses = state.pulsesFired

        // Per-sample envelope decay, folded out of the inner loop.
        val pulseDecayPerSample = exp(-PULSE_DECAY * invRate)
        val crackDecayPerSample = exp(-CRACK_DECAY * invRate)

        // Load sharpens and loudens each firing.
        val load = 0.55f + 0.45f * speed

        // Idle bed: a smooth, continuous low tone.
        //
        // The pulse train alone is deliberately sparse at idle (only ~26 firings a
        // second), which reads as "putt-putt" rather than an engine sitting there
        // running. Real engines also radiate a continuous block/intake rumble, so a
        // steady bed of two low partials is layered underneath. It is strongest at
        // idle and backed off as revs rise, where the pulses dominate anyway.
        val bedStep = 2f * PI.toFloat() * BED_HZ * invRate
        val bedLevel = (1f - 0.55f * speed) * 0.30f

        // Sub-octave reinforcement: the "weight" of the sound. At 19 Hz it is felt more
        // than heard on a phone speaker, but it is what makes the note read as a big
        // engine rather than a thin buzz.
        val subStep = 2f * PI.toFloat() * SUB_HZ * invRate
        val subLevel = (1f - 0.45f * speed) * 0.22f

        for (i in out.indices) {
            // ---- fire a new pulse when the cycle wraps -------------------------
            cyclePhase += cycleStep
            if (cyclePhase >= 1f) {
                cyclePhase -= 1f
                pulseLevel = load
                crackLevel = load
                pulses++
                // Cylinder-to-cylinder variation stops it sounding like one stuck note.
                seed = seed * 1_103_515_245 + 12_345
                val jitter = ((seed ushr 16) and 0xFF) / 255f
                thumpPhase = jitter * 0.15f
                ringPhase = jitter * 0.15f
            }

            // ---- sub-octave reinforcement --------------------------------------
            subPhase += subStep
            if (subPhase > 2f * PI.toFloat()) subPhase -= 2f * PI.toFloat()
            // A touch of second harmonic keeps it audible on small speakers.
            val sub = (
                sin(subPhase) * 0.8f +
                    sin(subPhase * 2f) * 0.2f
                ) * subLevel

            // ---- idle bed: two smooth partials ---------------------------------
            bedPhase += bedStep
            if (bedPhase > 2f * PI.toFloat()) bedPhase -= 2f * PI.toFloat()
            val bed = (
                sin(bedPhase) * 0.72f +
                    sin(bedPhase * 2f) * 0.28f
                ) * bedLevel

            // ---- continuous intake / drivetrain drone --------------------------
            dronePhase += droneStep
            if (dronePhase > 2f * PI.toFloat()) dronePhase -= 2f * PI.toFloat()
            val drone = sin(dronePhase) * 0.16f * load

            // ---- pulse partials ------------------------------------------------
            thumpPhase += thumpStep
            if (thumpPhase > 2f * PI.toFloat()) thumpPhase -= 2f * PI.toFloat()

            ringPhase += ringStep
            if (ringPhase > 2f * PI.toFloat()) ringPhase -= 2f * PI.toFloat()

            val thump = sin(thumpPhase) * pulseLevel * 0.85f
            // Slightly off the thump so the two beat like a real pipe.
            val ring = sin(ringPhase) * pulseLevel * 0.42f

            // ---- noise crack ---------------------------------------------------
            seed = seed * 1_103_515_245 + 12_345
            val white = ((seed ushr 16) and 0x7FFF) / 16_384f - 1f
            // One-pole low pass ~3 kHz: airy rather than hissy.
            noiseLp += (white - noiseLp) * 0.35f
            val crack = noiseLp * crackLevel * 0.55f

            // ---- mix -----------------------------------------------------------
            var sample = thump + ring + crack + drone + bed + sub
            // Soft clip rounds peaks so hard throttle thickens instead of crackling.
            sample = tanh(sample * 1.25f) * 0.8f

            out[i] = (sample * gainNow * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()

            // ---- decay envelopes ----------------------------------------------
            pulseLevel *= pulseDecayPerSample
            crackLevel *= crackDecayPerSample
        }

        state.cyclePhase = cyclePhase
        state.pulseLevel = pulseLevel
        state.crackLevel = crackLevel
        state.thumpPhase = thumpPhase
        state.ringPhase = ringPhase
        state.dronePhase = dronePhase
        state.bedPhase = bedPhase
        state.subPhase = subPhase
        state.noiseSeed = seed
        state.noiseLp = noiseLp
        state.pulsesFired = pulses
    }
}
