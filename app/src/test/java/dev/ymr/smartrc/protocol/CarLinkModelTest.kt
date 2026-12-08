package dev.ymr.smartrc.protocol

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Executable summary of what the real car tolerates on the wire.
 *
 * The constants come from the 2026-12-07 on-car experiments (see
 * docs/DISCONNECT-INVESTIGATION.md): the car dropped the BLE link within seconds
 * when consecutive drive frames jumped between opposite extremes (~1400 logical
 * units per 20 ms tick), while it survived minutes at a constant extreme, at
 * small alternation, and at the 120 units/tick the slew limiter allows.
 *
 * The model is intentionally one-sided: it only says "the car has been observed
 * to die at this step size", not that a smaller step is guaranteed safe. It is
 * here to lock in the invariant that the shipped drive path never produces the
 * observed fatal pattern, and that removing the limiter brings the pattern back.
 */
class CarLinkModelTest {

    /** Largest per-tick axis step observed to survive on the real car. */
    private val maxSafeStep = AxisSlewLimiter.DEFAULT_STEP

    /** Per-tick step observed to kill the link within seconds. */
    private val fatalStep = 1400

    /** Largest change of either axis value between two frames. */
    private fun maxStep(a: Pair<Int, Int>, b: Pair<Int, Int>): Int =
        maxOf(kotlin.math.abs(a.first - b.first), kotlin.math.abs(a.second - b.second))

    private fun simulate(
        ticks: Int,
        target: (Int) -> Pair<Int, Int>,
        limiter: AxisSlewLimiter?,
        initial: Pair<Int, Int> = RcFrameEncoder.AXIS_NEUTRAL to RcFrameEncoder.AXIS_NEUTRAL,
    ): Int {
        var worst = 0
        var previous = initial
        repeat(ticks) { tick ->
            val (rawSteer, rawThrottle) = target(tick)
            val current = limiter?.step(rawSteer, rawThrottle) ?: (rawSteer to rawThrottle)
            worst = maxOf(worst, maxStep(previous, current))
            previous = current
        }
        return worst
    }

    /** What the old unsmoothed code did: alternate between opposite extremes. */
    private fun rawAlternation(tick: Int): Pair<Int, Int> =
        if ((tick / 3) % 2 == 0) 2000 to 2000 else 0 to 0

    @Test
    fun `unsmoothed extreme alternation produces the fatal step`() {
        val worst = simulate(ticks = 60, target = ::rawAlternation, limiter = null)
        assertTrue("expected a step >= $fatalStep, got $worst", worst >= fatalStep)
    }

    @Test
    fun `slew limiter keeps the worst step at or below the observed safe bound`() {
        val worst = simulate(ticks = 600, target = ::rawAlternation, limiter = AxisSlewLimiter())
        assertTrue("worst step $worst exceeds the observed safe bound $maxSafeStep", worst <= maxSafeStep)
    }

    @Test
    fun `reverse to forward transition stays bounded with the limiter`() {
        // Full forward, then full reverse, and back: the largest direction change
        // the driver can ask for, and the case the car died on 10:23.
        val worst = simulate(
            ticks = 200,
            target = { tick -> if ((tick / 25) % 2 == 0) 1000 to 2000 else 1000 to 0 },
            limiter = AxisSlewLimiter(),
        )
        assertTrue("worst step $worst exceeds the observed safe bound $maxSafeStep", worst <= maxSafeStep)
    }

    @Test
    fun `constant extreme never changes and is safe`() {
        val worst = simulate(ticks = 100, target = { 2000 to 2000 }, limiter = null, initial = 2000 to 2000)
        assertFalse("constant frames should not move at all, got $worst", worst > 0)
    }
}
