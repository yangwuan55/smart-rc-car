package dev.ymr.smartrc.audio

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Drives the phone's vibration motor from the throttle.
 *
 * Two things make this reliable across devices:
 *
 * 1. **Amplitude control is optional in hardware.** Many motors (and every emulator)
 *    report no amplitude support, in which case `createOneShot(duration, amplitude)`
 *    silently does nothing. We therefore fall back to a fixed-amplitude timed pulse,
 *    varying only *how often* it fires, so a binary motor still gets a usable
 *    "faster throttle = more buzz" feel.
 *
 * 2. **A single long vibration cannot be retuned.** Android has no API to change the
 *    amplitude of a running vibration, so the rumble is implemented as a rapid series
 *    of short pulses whose amplitude and spacing follow the throttle.
 */
class HapticFeedback(private val context: Context) {

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }.getOrNull()

    /** True when the device has a motor at all. Emulators usually do not. */
    val isAvailable: Boolean = vibrator?.hasVibrator() == true

    /** True when the motor understands amplitude, so strength can actually vary. */
    val hasAmplitudeControl: Boolean = runCatching {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            vibrator?.hasAmplitudeControl() == true
    }.getOrDefault(false)

    private var rumbleJob: Job? = null

    /**
     * Starts a continuous rumble whose strength is re-read from [throttle] on every
     * pulse. Calling it repeatedly is safe; the loop keeps running.
     */
    fun startRumble(scope: kotlinx.coroutines.CoroutineScope, throttle: () -> Float) {
        if (!isAvailable) return
        if (rumbleJob?.isActive == true) return
        rumbleJob = scope.launch {
            while (isActive) {
                val strength = throttle()
                val amplitude = HapticCurve.amplitudeFor(strength)
                if (amplitude > 0) {
                    pulse(amplitude, HapticCurve.durationFor(amplitude))
                    // Stronger throttle -> tighter spacing, so it feels more urgent.
                    val period = when {
                        strength < 0.35f -> HapticCurve.PULSE_PERIOD_MS + 45
                        strength < 0.7f -> HapticCurve.PULSE_PERIOD_MS + 15
                        else -> HapticCurve.PULSE_PERIOD_MS
                    }
                    delay(period)
                } else {
                    // Idle: poll rather than spin, and stop the motor entirely.
                    cancelMotor()
                    delay(60)
                }
            }
        }
    }

    /** Stops the rumble loop and cancels any vibration in flight. */
    fun stopRumble() {
        rumbleJob?.cancel()
        rumbleJob = null
        cancelMotor()
    }

    /** Legacy single pulse, kept for the connect/disconnect style notifications. */
    fun play(kind: HapticTrigger.Kind) {
        if (kind == HapticTrigger.Kind.None) return
        pulse(HapticPattern.amplitude(kind), HapticPattern.durationMs(kind))
    }

    private fun pulse(amplitude: Int, durationMs: Long) {
        if (durationMs <= 0) return
        val motor = vibrator ?: return
        if (!motor.hasVibrator()) return

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (hasAmplitudeControl) {
                    VibrationEffect.createOneShot(
                        durationMs,
                        amplitude.coerceIn(1, 255),
                    )
                } else {
                    // No amplitude support: encode strength as pulse duty cycle only.
                    VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                }
                motor.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                motor.vibrate(durationMs)
            }
        }
    }

    private fun cancelMotor() {
        runCatching { vibrator?.cancel() }
    }

    fun cancel() = stopRumble()
}
