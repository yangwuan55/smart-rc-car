package dev.ymr.smartrc.ble

import dev.ymr.smartrc.protocol.RcFrameDecoder
import dev.ymr.smartrc.protocol.RcFrameEncoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A virtual car that speaks the real frame format without any radio.
 *
 * Purpose: the emulator has no BLE peripheral, so the only way to exercise the full
 * encode -> transmit -> decode loop (and to demonstrate the app) is a loopback
 * transport. Every frame that reaches this class has already been shaped by
 * [dev.ymr.smartrc.protocol.AxisShaper] and packed by [RcFrameEncoder], so a bug in
 * either shows up here as wrong physics.
 *
 * The simulation is deliberately simple but physically meaningful:
 * - steering is read back out of the packed frame (12-bit decode), not from the UI
 * - throttle drives forward speed with drag, steering turns the heading
 * - battery drains with throttle/time and reports 0x90 status frames periodically
 */
class VirtualRcCar(
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<BleConnectionState>(BleConnectionState.Idle)
    val state: StateFlow<BleConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<RcEvent>(
        replay = 0,
        extraBufferCapacity = 32,
    )
    val events: SharedFlow<RcEvent> = _events.asSharedFlow()

    /** Last decoded drive command, exposed for the demo HUD. */
    private val _telemetry = MutableStateFlow(DemoTelemetry())
    val telemetry: StateFlow<DemoTelemetry> = _telemetry.asStateFlow()

    private var battery = 87
    private var batteryDrain = 0.0
    private var frames = 0L
    private var heading = 0.0
    private var speed = 0.0
    private var dragBrake = false
    private var lightOn = false

    /**
     * When true the physics ticker is skipped. Instrumented tests pause it so the
     * radar does not recompose while Compose is waiting for idleness; frames are
     * still accepted and decoded.
     */
    var simulationPaused = false

    fun connect() {
        if (_state.value is BleConnectionState.Connected) return
        _state.value = BleConnectionState.Connecting(ADDRESS)
        battery = 87
        frames = 0
        heading = 0.0
        speed = 0.0
        scope.launch {
            delay(650)
            _state.value = BleConnectionState.Connected(ADDRESS, NAME)
            _events.emit(RcEvent.Ready)
            delay(120)
            _events.emit(RcEvent.Battery(battery))
            delay(200)
            _events.emit(RcEvent.Status(RcFrameDecoder.Status.FirmwareVersion(0x0F, 1, 2, 0x0304)))
            delay(150)
            _events.emit(RcEvent.Status(RcFrameDecoder.Status.SerialNumber("RC-DEMO-0001")))
            startSimulation()
        }
    }

    fun disconnect() {
        _state.value = BleConnectionState.Idle
    }

    fun sendHandshake() = Unit

    fun sendParameterRead(parameter: Int) = Unit

    fun readBattery() {
        scope.launch { _events.emit(RcEvent.Battery(battery.coerceAtLeast(0))) }
    }

    fun sendLight(on: Boolean) {
        lightOn = on
    }

    fun sendDragBrake(enabled: Boolean) {
        dragBrake = enabled
    }

    /** Accepts a real 3-byte drive frame and unpacks it the way the firmware would. */
    fun sendDrive(frame: ByteArray) {
        if (frame.size < 3) return
        frames++
        val steering = ((frame[0].toInt() and 0xFF) shl 4) or
            ((frame[1].toInt() and 0xF0) ushr 4)
        val throttle = ((frame[1].toInt() and 0x0F) shl 8) or (frame[2].toInt() and 0xFF)

        val steerNorm = (steering - RcFrameEncoder.AXIS_NEUTRAL) / 1000.0
        val throttleNorm = (throttle - RcFrameEncoder.AXIS_NEUTRAL) / 1000.0
        _telemetry.value = DemoTelemetry(
            steering = steering,
            throttle = throttle,
            steerNormalised = steerNorm,
            throttleNormalised = throttleNorm,
            heading = heading,
            speedKmh = speed,
            battery = battery,
            frames = frames,
            lightOn = lightOn,
            dragBrake = dragBrake,
        )
    }

    private var simulationJob: kotlinx.coroutines.Job? = null

    private fun startSimulation() {
        if (simulationJob?.isActive == true) return
        simulationJob = scope.launch {
            while (_state.value is BleConnectionState.Connected) {
                delay(SIM_TICK_MS)
                if (simulationPaused) continue
                val t = _telemetry.value
                // Throttle: accelerate toward the command, bleed speed with drag.
                val target = t.throttleNormalised * MAX_SPEED_KMH
                speed += (target - speed) * 0.12
                if (dragBrake) speed *= 0.86
                if (abs(speed) < 0.02) speed = 0.0

                // Steering only bites while moving; a stopped car cannot turn.
                val turnRate = t.steerNormalised * 2.4 * (speed / MAX_SPEED_KMH)
                heading += turnRate * (SIM_TICK_MS / 1000.0)
                if (heading > PI) heading -= 2 * PI
                if (heading < -PI) heading += 2 * PI

                // Battery drains with throttle, a little just being on.
                batteryDrain += (abs(speed) / MAX_SPEED_KMH * 0.04 + 0.002) * (SIM_TICK_MS / 100.0)
                if (batteryDrain >= 1.0) {
                    val whole = batteryDrain.toInt()
                    battery = (battery - whole).coerceAtLeast(0)
                    batteryDrain -= whole
                }

                _telemetry.value = t.copy(
                    heading = heading,
                    speedKmh = speed,
                    battery = battery,
                )
            }
        }
    }

    /** Sin/cos of the current heading, for the demo map. */
    fun headingVector(): Pair<Double, Double> =
        cos(heading - PI / 2) to sin(heading - PI / 2)

    companion object {
        const val ADDRESS = "DEMO:00:00:00:00:01"
        const val NAME = "虚拟遥控车"
        private const val SIM_TICK_MS = 50L
        private const val MAX_SPEED_KMH = 22.0
    }
}

/** Snapshot of what the virtual car currently believes. */
data class DemoTelemetry(
    val steering: Int = RcFrameEncoder.AXIS_NEUTRAL,
    val throttle: Int = RcFrameEncoder.AXIS_NEUTRAL,
    val steerNormalised: Double = 0.0,
    val throttleNormalised: Double = 0.0,
    val heading: Double = 0.0,
    val speedKmh: Double = 0.0,
    val battery: Int = 87,
    val frames: Long = 0,
    val lightOn: Boolean = false,
    val dragBrake: Boolean = false,
)
