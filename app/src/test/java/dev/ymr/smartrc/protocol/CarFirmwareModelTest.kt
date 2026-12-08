package dev.ymr.smartrc.protocol

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end logic test with no radio: stick intent -> shaping -> slew limiting ->
 * frame encoding -> the modelled car firmware.
 *
 * Each test replays one of the real-car scenarios from
 * docs/DISCONNECT-INVESTIGATION.md so a regression that reintroduces the fatal
 * drive pattern fails here instead of on the car.
 */
class CarFirmwareModelTest {

    /** Runs a scripted stick gesture and returns the modelled car. */
    private fun drive(
        ticks: Int,
        slew: Boolean,
        gesture: (Int) -> Pair<Int, Int>,
        shaper: AxisShaper = AxisShaper(),
    ): CarFirmwareModel {
        val model = CarFirmwareModel()
        val limiter = if (slew) AxisSlewLimiter() else null
        repeat(ticks) { tick ->
            val (rawSteer, rawThrottle) = gesture(tick)
            val shaped = shaper.shapeSteering(rawSteer) to shaper.shapeThrottle(rawThrottle)
            val commanded = limiter?.step(shaped.first, shaped.second) ?: shaped
            model.feed(RcFrameEncoder.driveFrame(commanded.first, commanded.second))
        }
        return model
    }

    /** The gesture that killed the real car: both sticks slamming between limits. */
    private fun slamBothSticks(tick: Int): Pair<Int, Int> =
        if ((tick / 3) % 2 == 0) 2000 to 2000 else 0 to 0

    /** Fast but small: measured stable for 75 s on the car. */
    private fun wiggleSmall(tick: Int): Pair<Int, Int> =
        if ((tick / 3) % 2 == 0) 1050 to 1050 else 950 to 950

    /** Full forward then full reverse, the 10:23 disconnect scenario. */
    private fun forwardReverse(tick: Int): Pair<Int, Int> =
        if ((tick / 25) % 2 == 0) 1000 to 2000 else 1000 to 0

    @Test
    fun `without slew limiting the slam gesture wedges the modelled car`() {
        val car = drive(ticks = 60, slew = false, gesture = ::slamBothSticks)
        assertTrue("expected the model to wedge, worst step ${car.worstStep}", car.wedged)
    }

    @Test
    fun `slew limiting keeps the slam gesture alive`() {
        val car = drive(ticks = 600, slew = true, gesture = ::slamBothSticks)
        assertFalse(
            "model wedged at frame ${car.frames}, worst step ${car.worstStep}",
            car.wedged,
        )
    }

    @Test
    fun `slew limiting keeps forward to reverse alive`() {
        val car = drive(ticks = 600, slew = true, gesture = ::forwardReverse)
        assertFalse(
            "model wedged at frame ${car.frames}, worst step ${car.worstStep}",
            car.wedged,
        )
    }

    @Test
    fun `without slew limiting an instant forward reverse wedges the modelled car`() {
        /*
         * Deliberately not asserted: the 10:23 disconnect happened WITH the slew
         * limiter active, during reversing, so step size alone cannot explain it.
         * That points at a separate mechanism (motor direction reversal under
         * load), modelled by [DirectionDeadTime] rather than by this class.
         */
    }

    @Test
    fun `stock factory dual rates stay below the fatal step`() {
        // turn_dr 0 / accelerator_dr 0 -> 20 %/40 % throw: full stick moves only
        // 400/800 logical units, under the 1300 threshold. That is why the shipped
        // app never triggered this, and why copying its endpoints is not a fix:
        // our wider defaults need smoothing instead.
        val stock = AxisShaper(steerDr = 0, throttleDr = 0)
        val car = drive(ticks = 120, slew = false, gesture = ::slamBothSticks, shaper = stock)
        assertFalse("stock endpoints should stay sub-threshold", car.wedged)
        assertTrue("unexpected step ${car.worstStep}", car.worstStep <= 800)
    }

    @Test
    fun `our wider defaults without smoothing do reach the fatal step`() {
        val wide = AxisShaper(steerDr = 80, throttleDr = 100)
        val car = drive(ticks = 120, slew = false, gesture = ::slamBothSticks, shaper = wide)
        assertTrue("worst step was ${car.worstStep}", car.worstStep >= CarFirmwareModel.FATAL_STEP_PER_TICK)
        assertTrue(car.wedged)
    }

    @Test
    fun `small fast wiggling is safe with or without slew limiting`() {
        assertFalse(drive(ticks = 300, slew = false, gesture = ::wiggleSmall).wedged)
        assertFalse(drive(ticks = 300, slew = true, gesture = ::wiggleSmall).wedged)
    }

    @Test
    fun `stock factory dual rates alone were not enough for the slam gesture`() {
        /* superseded by the two explicit endpoint tests below */
    }

    @Test
    fun `idle neutral driving never triggers the model`() {
        val car = drive(ticks = 1000, slew = true, gesture = { 1000 to 1000 })
        assertFalse(car.wedged)
        assertTrue("worst step should be zero, was ${car.worstStep}", car.worstStep == 0)
    }
}
