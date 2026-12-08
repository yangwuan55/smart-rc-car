package dev.ymr.smartrc.ui

import android.app.Application
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.ymr.smartrc.audio.EngineAudio
import dev.ymr.smartrc.audio.HapticFeedback
import dev.ymr.smartrc.audio.HapticTrigger
import dev.ymr.smartrc.audio.ThrottleModel
import kotlin.math.abs
import dev.ymr.smartrc.ble.BleConnectionState
import dev.ymr.smartrc.ble.DiscoveredDevice
import dev.ymr.smartrc.ble.RcBleTransport
import dev.ymr.smartrc.ble.RcEvent
import dev.ymr.smartrc.ble.DemoTelemetry
import dev.ymr.smartrc.ble.VirtualRcCar
import dev.ymr.smartrc.data.AppOrientation
import dev.ymr.smartrc.data.RcSettings
import dev.ymr.smartrc.data.RcSettingsStore
import dev.ymr.smartrc.protocol.AxisShaper
import dev.ymr.smartrc.protocol.AxisSlewLimiter
import dev.ymr.smartrc.protocol.DirectionDeadTime
import dev.ymr.smartrc.protocol.RcFrameDecoder
import dev.ymr.smartrc.protocol.RcFrameEncoder
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Immutable UI state for the whole app. */
data class RcUiState(
    val connection: BleConnectionState = BleConnectionState.Idle,
    val settings: RcSettings = RcSettings(),
    val devices: List<DiscoveredDevice> = emptyList(),
    val batteryPercent: Int? = null,
    val firmwareVersion: String? = null,
    val serialNumber: String? = null,
    val dragBrake: Boolean = false,
    val lightOn: Boolean = false,
    val lastStatus: String? = null,
    val framesSent: Long = 0,
    val isDemoMode: Boolean = false,
    /** True when the app cannot scan because a runtime permission is missing. */
    val needsBluetoothPermission: Boolean = false,
    /** True when the radio is off, so scanning would silently find nothing. */
    val bluetoothDisabled: Boolean = false,
) {
    val isConnected: Boolean get() = connection is BleConnectionState.Connected
    val isBusy: Boolean
        get() = connection is BleConnectionState.Scanning ||
            connection is BleConnectionState.Connecting ||
            connection is BleConnectionState.Discovering
}

/**
 * Owns the control loop and translates UI intent into protocol frames.
 *
 * A coroutine ticker drives the 20 ms control loop, and typed events replace an
 * integer message switch.
 */
class RcViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsStore = RcSettingsStore(application)
    private val transport = RcBleTransport(application, viewModelScope)
    private val virtualCar = VirtualRcCar(viewModelScope)
    private val engineAudio = EngineAudio(application, viewModelScope)
    private val haptics = HapticFeedback(application)
    private val throttleModel = ThrottleModel()
    private val driveSlew = AxisSlewLimiter()
    private val directionDeadTime = DirectionDeadTime()
    private val hapticTrigger = HapticTrigger()
    private var demoMode = false
    private val sensorManager = application.getSystemService(SensorManager::class.java)

    private val _ui = MutableStateFlow(RcUiState())
    val ui: StateFlow<RcUiState> = _ui.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    /** Raw stick positions in the 0..2000 logical range. */
    private val rawSteering = MutableStateFlow(RcFrameEncoder.AXIS_NEUTRAL)
    private val rawThrottle = MutableStateFlow(RcFrameEncoder.AXIS_NEUTRAL)

    /** Latest tilt readout in degrees; only used when tilt steering is enabled. */
    private val tiltDegrees = MutableStateFlow(0f)

    /**
     * Frame counter published to the UI at 4 Hz.
     *
     * The drive loop runs at 50 Hz; writing the counter into [RcUiState] on every
     * tick would invalidate the whole screen 50 times a second and keep Compose
     * permanently busy. Publishing out of band keeps the control loop independent
     * of composition.
     */
    private val _framesSent = MutableStateFlow(0L)
    val framesSent: StateFlow<Long> = _framesSent.asStateFlow()

    private var driveLoop: Job? = null
    private var telemetryLoop: Job? = null

    /**
     * One flow carrying whichever backend is active. A plain `if` at subscription
     * time would pin the collector to the backend chosen at construction, so the
     * selection is re-evaluated on every emission instead.
     */
    private val connectionState: Flow<BleConnectionState> =
        _ui.map { it.isDemoMode }.distinctUntilChanged().flatMapLatest { demo ->
            if (demo) virtualCar.state else transport.state
        }

    /** Live physics snapshot from the virtual car, null when driving a real one. */
    val demoTelemetry: StateFlow<DemoTelemetry?> =
        combine(virtualCar.telemetry, _ui) { t, ui -> if (ui.isDemoMode) t else null }
            .sample(DEMO_TELEMETRY_MS)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    init {
        watchStressConfig(application)
        viewModelScope.launch {
            settingsStore.settings.collect { settings ->
                _ui.update {
                    it.copy(
                        settings = settings,
                        dragBrake = settings.dragBrake,
                    )
                }
                if (settings.tiltSteering) startTiltSensor() else stopTiltSensor()
                syncAudio(settings)
            }
        }
        viewModelScope.launch {
            connectionState.collect { state ->
                _ui.update { it.copy(connection = state, isDemoMode = demoMode) }
                when (state) {
                    is BleConnectionState.Connected -> {
                        startDriveLoop()
                        startTelemetryLoop()
                        throttleModel.reset()
                        hapticTrigger.reset()
                        syncAudio(_ui.value.settings)
                        if (demoMode) {
                            viewModelScope.launch {
                                virtualCar.sendParameterRead(RcFrameEncoder.PARAM_FIRMWARE_VERSION)
                            }
                        } else {
                            startSessionSetup()
                        }
                        if (!demoMode) {
                            settingsStore.rememberDevice(state.address, state.name)
                        }
                    }

                    BleConnectionState.Idle -> {
                        stopLoops()
                        commandAccepted?.cancel()
                        commandAccepted = null
                        _ui.update { it.copy(devices = emptyList()) }
                    }

                    else -> Unit
                }
            }
        }
        viewModelScope.launch {
            transport.events.collect { event -> handleEvent(event) }
        }
        viewModelScope.launch {
            virtualCar.events.collect { event -> handleEvent(event) }
        }
    }

    private suspend fun handleEvent(event: RcEvent) {
        when (event) {
            is RcEvent.DeviceFound -> _ui.update { state ->
                val existing = state.devices.indexOfFirst { it.address == event.device.address }
                val devices = if (existing >= 0) {
                    state.devices.toMutableList().also { it[existing] = event.device }
                } else {
                    state.devices + event.device
                }
                state.copy(devices = devices.sortedByDescending { it.rssi })
            }

            is RcEvent.Battery -> _ui.update { it.copy(batteryPercent = event.percent) }

            is RcEvent.Status -> when (val status = event.status) {
                is RcFrameDecoder.Status.DragBrake -> _ui.update {
                    it.copy(dragBrake = status.enabled, lastStatus = "辅助刹车: ${if (status.enabled) "开" else "关"}")
                }

                is RcFrameDecoder.Status.FirmwareVersion -> _ui.update {
                    it.copy(firmwareVersion = status.toString(), lastStatus = "固件 $status")
                }

                is RcFrameDecoder.Status.SerialNumber -> _ui.update {
                    it.copy(serialNumber = status.serial, lastStatus = "序列号 ${status.serial}")
                }

                RcFrameDecoder.Status.HandshakeAccepted -> _ui.update {
                    it.copy(lastStatus = "车辆已握手")
                }

                RcFrameDecoder.Status.CommandAccepted -> {
                    commandAccepted?.complete(Unit)
                    _ui.update { it.copy(lastStatus = "指令已确认") }
                }

                is RcFrameDecoder.Status.Unknown -> _ui.update {
                    it.copy(lastStatus = "未知帧 ${status.raw}")
                }
            }

            RcEvent.Disconnected -> {
                stopLoops()
                commandAccepted?.cancel()
                commandAccepted = null
                android.util.Log.d(
                    "RcDrive",
                    "link lost; last ${recentFrames.size} frames: " +
                        recentFrames.joinToString(" ") { it } +
                        " sent=${transport.framesWritten}",
                )
                recentFrames.clear()
                throttleModel.reset()
                throttleRumbleLevel.value = 0f
                haptics.stopRumble()
                viewModelScope.launch { engineAudio.idleThenStop() }
                _messages.send("车辆已断开")
            }

            is RcEvent.ConnectFailed -> _messages.send("连接失败 (${event.status})")
            is RcEvent.ScanFailed -> _messages.send("扫描失败 (${event.code})")
            is RcEvent.WriteFailed -> _messages.send("写入失败 (${event.status})")
            RcEvent.BluetoothUnavailable -> _messages.send("设备不支持蓝牙 LE")
            RcEvent.Ready -> Unit
        }
    }

    // ------------------------------------------------------------ sound & haptics

    /**
     * Reconciles the audio engine with the current settings and connection.
     *
     * The engine only runs while a car is actually being driven (real or virtual), and
     * only when both the master switch and the engine toggle are on. Everything else
     * stops the track so no audio path is held open.
     */
    /**
     * Starts the throttle-driven rumble if it should be active.
     *
     * Strength is read lazily from [throttleRumbleLevel] on every pulse, so the motor
     * follows the stick without any per-frame allocation.
     */
    private fun startHapticsIfNeeded(settings: RcSettings) {
        val shouldRumble = settings.soundEnabled &&
            settings.haptics &&
            (_ui.value.isConnected || _ui.value.isDemoMode)
        if (shouldRumble) {
            haptics.startRumble(viewModelScope) { throttleRumbleLevel.value }
        } else {
            haptics.stopRumble()
        }
    }

    private fun syncAudio(settings: RcSettings) {
        startHapticsIfNeeded(settings)
        val audible = settings.soundEnabled &&
            settings.engineSound &&
            (_ui.value.isConnected || _ui.value.isDemoMode)
        if (audible) {
            engineAudio.setGain(1f)
            // Only crank when the engine was not already running; syncAudio is called
            // on every settings change, and replaying the starter each time would be
            // absurd.
            if (!engineAudio.isRunning) {
                engineAudio.requestStartSequence()
            } else {
                engineAudio.start()
            }
        } else {
            viewModelScope.launch { engineAudio.idleThenStop() }
        }
    }

    /** Called from the Activity when the screen goes to the background. */
    fun onAppBackgrounded() {
        viewModelScope.launch { engineAudio.idleThenStop(fadeMs = 120L) }
        haptics.stopRumble()
    }

    /** Called when the screen comes back; restarts audio if it should be audible. */
    fun onAppForegrounded() {
        syncAudio(_ui.value.settings)
    }

    fun setSoundEnabled(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setSoundEnabled(enabled)
        syncAudio(_ui.value.settings.copy(soundEnabled = enabled))
    }

    fun setEngineSound(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setEngineSound(enabled)
        syncAudio(_ui.value.settings.copy(engineSound = enabled))
    }

    fun setHaptics(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setHaptics(enabled)
        startHapticsIfNeeded(_ui.value.settings.copy(haptics = enabled))
        if (!enabled) haptics.stopRumble()
    }

    // ---------------------------------------------------------------- connection

    fun startScan() {
        refreshBluetoothReadiness()
        if (!transport.hasPermissions()) {
            _ui.update { it.copy(needsBluetoothPermission = true) }
            return
        }
        if (transport.adapter?.isEnabled != true) {
            _ui.update { it.copy(bluetoothDisabled = true) }
            return
        }
        _ui.update { it.copy(needsBluetoothPermission = false, bluetoothDisabled = false) }
        _ui.update { it.copy(devices = emptyList()) }
        transport.startScan()
    }

    fun stopScan() = transport.stopScan()

    /** Recomputes permission / radio state; called on start and after a grant. */
    fun refreshBluetoothReadiness() {
        _ui.update {
            it.copy(
                needsBluetoothPermission = !transport.hasPermissions(),
                bluetoothDisabled = transport.adapter?.isEnabled != true,
            )
        }
    }

    /**
     * Called after the user accepted the system "turn on Bluetooth" prompt.
     *
     * The radio takes a moment to actually report `isEnabled == true`, so re-check a
     * few times instead of once; otherwise the banner lingers and scanning is
     * refused because the adapter still says it is off.
     */
    /**
     * Tries to switch the radio on without leaving the app.
     *
     * `BluetoothAdapter.enable()` is deprecated and, since Android 13, restricted to
     * system apps -- but on many OEM builds (and with the `BLUETOOTH_CONNECT` grant)
     * it still succeeds. We therefore attempt it first and only fall back to the
     * system prompt when the adapter does not come up on its own.
     *
     * @return true when the radio actually turned on.
     */
    @Suppress("DEPRECATION")
    suspend fun tryEnableBluetoothSilently(): Boolean {
        val adapter = transport.adapter ?: return false
        if (adapter.isEnabled) return true
        val invoked = runCatching { adapter.enable() }.getOrDefault(false)
        if (!invoked) return false
        // enable() is asynchronous; give the controller a moment before deciding.
        repeat(BLUETOOTH_SILENT_POLLS) {
            if (adapter.isEnabled) return true
            delay(BLUETOOTH_SILENT_POLL_MS)
        }
        return adapter.isEnabled
    }

    fun onBluetoothEnabled() {
        viewModelScope.launch {
            repeat(BLUETOOTH_ENABLE_POLLS) { attempt ->
                refreshBluetoothReadiness()
                if (transport.adapter?.isEnabled == true) {
                    _ui.update { it.copy(bluetoothDisabled = false) }
                    startScan()
                    return@launch
                }
                delay(BLUETOOTH_ENABLE_POLL_MS * (attempt + 1))
            }
            _ui.update { it.copy(bluetoothDisabled = true) }
            _messages.send("蓝牙仍未开启，请在系统设置中打开")
        }
    }

    /** Clears the permission banner after the user granted access. */
    fun onBluetoothPermissionResult(granted: Boolean) {
        refreshBluetoothReadiness()
        viewModelScope.launch {
            if (granted) {
                startScan()
            } else {
                _messages.send("未授予蓝牙权限，只能使用演示模式")
            }
        }
    }

    /**
     * No-op on Android 12+: `BLUETOOTH_CONNECT` lets us use the radio but cannot
     * turn it on. The UI sends the user to system settings instead, which needs no
     * deprecated intent.
     */
    fun canToggleBluetooth(): Boolean = false

    fun connect(address: String) {
        demoMode = false
        transport.connect(address)
        _ui.update { it.copy(isDemoMode = false) }
    }

    fun connectLastDevice() {
        val saved = _ui.value.settings.lastDeviceAddress ?: return
        connect(saved)
    }

    /**
     * Starts the offline virtual car. Used on emulators with no BLE hardware and as a
     * safe way to demonstrate the whole encode -> decode path.
     */
    /**
     * Freezes the virtual car's physics ticker. Only used by instrumented tests so a
     * continuously animating radar cannot starve the Compose idling resource.
     */
    fun setDemoSimulationPaused(paused: Boolean) {
        virtualCar.simulationPaused = paused
    }

    fun startDemo() {
        stopLoops()
        transport.disconnect()
        demoMode = true
        _ui.update {
            it.copy(
                isDemoMode = true,
                devices = emptyList(),
                batteryPercent = null,
                firmwareVersion = null,
                serialNumber = null,
            )
        }
        virtualCar.connect()
    }

    fun disconnect() {
        if (demoMode) {
            virtualCar.disconnect()
            demoMode = false
        } else {
            val brakeOn = _ui.value.dragBrake
            viewModelScope.launch {
                // Park the car while the link is still up. The recovered protocol
                // has no power-off opcode (the original app only ever writes
                // 20 01 / 10 04 / 10 05 / 21 01 xx / light / drive frames), so the
                // strongest "stop" available is neutral sticks plus the brake if
                // the user had it engaged.
                transport.sendDrive(
                    RcFrameEncoder.driveFrame(
                        RcFrameEncoder.AXIS_NEUTRAL,
                        RcFrameEncoder.AXIS_NEUTRAL,
                    ),
                )
                if (brakeOn) transport.sendDragBrake(true)
                transport.disconnect()
            }
        }
        stopLoops()
        // Silence the engine explicitly. The Disconnected event is not guaranteed to
        // arrive for a user-initiated disconnect (the transport may already be gone),
        // which used to leave the engine note playing after tapping 断开.
        throttleModel.reset()
        throttleRumbleLevel.value = 0f
        haptics.stopRumble()
        viewModelScope.launch { engineAudio.idleThenStop() }
        _ui.update { it.copy(connection = BleConnectionState.Idle, isDemoMode = false) }
    }

    // ---------------------------------------------------------------- driving

    /** Updates the raw steering stick, range 0..2000, 1000 = centre. */
    fun setSteering(raw: Int) {
        rawSteering.value = raw.coerceIn(RcFrameEncoder.AXIS_MIN, RcFrameEncoder.AXIS_MAX)
    }

    /** Updates the raw throttle stick, range 0..2000, 1000 = neutral. */
    fun setThrottle(raw: Int) {
        rawThrottle.value = raw.coerceIn(RcFrameEncoder.AXIS_MIN, RcFrameEncoder.AXIS_MAX)
    }

    /** Releasing the stick returns it to the middle so the car coasts to a stop. */
    fun releaseSticks() {
        rawSteering.value = RcFrameEncoder.AXIS_NEUTRAL
        rawThrottle.value = RcFrameEncoder.AXIS_NEUTRAL
        driveSlew.reset()
        directionDeadTime.reset()
    }

    fun toggleLight() {
        val next = !_ui.value.lightOn
        _ui.update { it.copy(lightOn = next) }
        viewModelScope.launch { if (demoMode) virtualCar.sendLight(next) else transport.sendLight(next) }
    }

    fun toggleDragBrake() {
        val next = !_ui.value.dragBrake
        _ui.update { it.copy(dragBrake = next) }
        viewModelScope.launch {
            if (demoMode) virtualCar.sendDragBrake(next) else transport.sendDragBrake(next)
            settingsStore.setDragBrake(next)
        }
    }

    /** Re-reads firmware, serial number and battery level. */
    fun refreshTelemetry() {
        viewModelScope.launch {
            if (demoMode) {
                virtualCar.readBattery()
            } else {
                transport.sendParameterRead(RcFrameEncoder.PARAM_FIRMWARE_VERSION)
                delay(120)
                transport.sendParameterRead(RcFrameEncoder.PARAM_SERIAL_NUMBER)
                delay(120)
                transport.readBattery()
            }
        }
    }

    /**
     * Starts the 20 ms control loop as a coroutine ticker, so the loop dies with
     * the ViewModel.
     */
    private fun startDriveLoop() {
        if (driveLoop?.isActive == true) return
        driveLoop = viewModelScope.launch {
            var tickNow = 0L
            while (isActive) {
                tickNow += DRIVE_TICK_MS
                val settings = _ui.value.settings
                val shaper = AxisShaper(
                    steerDr = settings.steeringDualRate,
                    throttleDr = settings.throttleDualRate,
                    trim = settings.steeringTrim,
                    lowSpeed = settings.lowSpeed,
                )
                val steering = if (settings.tiltSteering) {
                    shaper.tiltToRawSteering(tiltDegrees.value)
                } else {
                    rawSteering.value
                }
                val shaped = shaper.driveFrame(steering, rawThrottle.value)
                // Smooth the commanded values so a fast reversal is spread over
                // several ticks instead of slamming the motor from one extreme to
                // the other (the car drops the link on instant reversals).
                val (slewSteer, slewThrottle) = driveSlew.step(
                    shaper.shapeSteering(steering),
                    shaper.shapeThrottle(rawThrottle.value),
                )
                val safeThrottle = directionDeadTime.apply(slewThrottle)
                val smoothFrame = RcFrameEncoder.driveFrame(slewSteer, safeThrottle)

                // TEMPORARY stress generator, configurable at runtime through
                // files/stress.txt so a bisect needs no reinstall.
                val cfg = stress
                val stressFrame = when (cfg.mode) {
                    "alternate" -> {
                        stressTick++
                        val phase = (stressTick / cfg.holdTicks) % 4
                        val s = if (phase == 0L || phase == 3L) 1000 + cfg.steerAmp else 1000 - cfg.steerAmp
                        val t = if (phase == 0L || phase == 2L) 1000 + cfg.throttleAmp else 1000 - cfg.throttleAmp
                        val (ts, tt) = if (cfg.slew) driveSlew.step(s, t) else s to t
                        shaper.driveFrame(ts.coerceIn(0, 2000), tt.coerceIn(0, 2000))
                    }

                    "const" -> shaper.driveFrame(
                        (1000 + cfg.steerAmp).coerceAtMost(2000),
                        (1000 + cfg.throttleAmp).coerceAtMost(2000),
                    )

                    else -> null
                }

                // Audio and haptics ride on the same shaped throttle that goes to the
                // car, so what you hear matches what you actually commanded.
                val throttleMagnitude = throttleMagnitudeFrom(shaper, settings)
                throttleModel.update(throttleMagnitude, settings.dragBrake)
                engineAudio.setEngineSpeed(throttleModel.speed)
                // Absolute stick effort drives the rumble; the engine model's speed is
                // smoothed, which would make the buzz lag the thumb.
                throttleRumbleLevel.value = throttleMagnitude

                if (demoMode) {
                    virtualCar.sendDrive(shaped)
                    publishFrameCount(demoTelemetry.value?.frames ?: 0L)
                } else {
                    val frame = stressFrame ?: smoothFrame
                    recentFrames.addLast(frameHex(frame))
                    if (recentFrames.size > RECENT_FRAME_LIMIT) recentFrames.removeFirst()
                    transport.sendDrive(frame)
                    driveLogCount++
                    if (driveLogCount % DRIVE_LOG_EVERY == 0L) {
                        android.util.Log.d(
                            "RcDrive",
                            "frame ${frameHex(frame)} sent=${transport.framesWritten} open=${transport.isSessionOpen}",
                        )
                    }
                    publishFrameCount(transport.framesWritten)
                }
                delay(DRIVE_TICK_MS)
            }
        }
    }

    /**
     * Normalised 0..1 throttle magnitude taken from the *shaped* value, so the sound
     * reflects the DR curve and the low-speed limit rather than the raw stick.
     */
    private fun throttleMagnitudeFrom(shaper: AxisShaper, settings: RcSettings): Float {
        val shaped = shaper.shapeThrottle(rawThrottle.value)
        val normalised = (shaped - RcFrameEncoder.AXIS_NEUTRAL) / 1000f
        return abs(normalised).coerceIn(0f, 1f)
    }

    /**
     * Current throttle magnitude handed to the haptic motor.
     *
     * Published from the drive loop rather than read through the UI state so the
     * rumble keeps tracking the stick even when no recomposition is happening.
     */
    private val throttleRumbleLevel = kotlinx.coroutines.flow.MutableStateFlow(0f)

    private var lastFramePublish = 0L

    private var stressTick = 0L
    private var driveLogCount = 0L

    /** Ring buffer of the most recent drive frames, dumped when the link drops. */
    private val recentFrames = ArrayDeque<String>()

    private fun frameHex(frame: ByteArray): String =
        frame.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /**
     * TEMPORARY experiment knobs, re-read from `files/stress.txt` every second:
     * `mode=off|alternate|const`, `samp`, `tamp` (amplitude around neutral),
     * `hold` (ticks per extreme). Lets one build bisect amplitude and rate.
     */
    private class StressConfig {
        @Volatile var mode = "off"
        @Volatile var steerAmp = 1000
        @Volatile var throttleAmp = 1000
        @Volatile var holdTicks = 3L
        @Volatile var slew = false
    }

    private val stress = StressConfig()

    private fun watchStressConfig(application: Application) {
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(application.getExternalFilesDir(null), "stress.txt")
            while (isActive) {
                runCatching {
                    if (file.exists()) {
                        for (line in file.readLines()) {
                            val parts = line.split('=', limit = 2).map { it.trim() }
                            if (parts.size != 2) continue
                            val value = parts[1]
                            when (parts[0]) {
                                "mode" -> stress.mode = value
                                "samp" -> value.toIntOrNull()?.let { stress.steerAmp = it }
                                "tamp" -> value.toIntOrNull()?.let { stress.throttleAmp = it }
                                "hold" -> value.toLongOrNull()?.let { stress.holdTicks = it.coerceAtLeast(1) }
                                "slew" -> stress.slew = value == "1"
                            }
                        }
                    }
                }
                delay(1000)
            }
        }
    }

    /** Rate-limits frame-counter UI updates so composition stays quiet. */
    private fun publishFrameCount(count: Long) {
        val now = System.currentTimeMillis()
        if (now - lastFramePublish < FRAME_PUBLISH_MS && count != 0L) return
        lastFramePublish = now
        _framesSent.value = count
    }

    private fun startTelemetryLoop() {
        if (telemetryLoop?.isActive == true) return
        telemetryLoop = viewModelScope.launch {
            while (isActive) {
                delay(TELEMETRY_TICK_MS)
                if (demoMode) virtualCar.readBattery() else transport.readBattery()
            }
        }
    }

    private fun stopLoops() {
        driveLoop?.cancel()
        telemetryLoop?.cancel()
        driveLoop = null
        telemetryLoop = null
    }

    /** Completed when the car acknowledges the handshake with a command-accepted frame. */
    private var commandAccepted: CompletableDeferred<Unit>? = null

    /**
     * Runs the post-connect sequence.
     *
     * The handshake goes out one second after the link is up; then we wait for the
     * car's `0xA0` command-accepted frame before reading the battery and requesting
     * the firmware version and serial number 200 ms apart. Without this pacing the
     * 50 Hz drive stream starves every command frame and the car drops the link.
     */
    private fun startSessionSetup() {
        val ack = CompletableDeferred<Unit>()
        commandAccepted = ack
        viewModelScope.launch {
            delay(HANDSHAKE_DELAY_MS)
            if (!transport.sendHandshake()) return@launch
            // Don't block forever if the ack frame is lost; the reads are harmless.
            withTimeoutOrNull(COMMAND_ACK_TIMEOUT_MS) { ack.await() }
            transport.readBattery()
            delay(PARAM_READ_GAP_MS)
            transport.sendParameterRead(RcFrameEncoder.PARAM_FIRMWARE_VERSION)
            delay(PARAM_READ_GAP_MS)
            transport.sendParameterRead(RcFrameEncoder.PARAM_SERIAL_NUMBER)
        }
    }

    // ---------------------------------------------------------------- settings

    fun setTrim(value: Int) = viewModelScope.launch { settingsStore.setTrim(value) }

    fun setSteeringDualRate(value: Int) = viewModelScope.launch { settingsStore.setSteeringDualRate(value) }

    fun setThrottleDualRate(value: Int) = viewModelScope.launch { settingsStore.setThrottleDualRate(value) }

    fun setLowSpeed(enabled: Boolean) = viewModelScope.launch { settingsStore.setLowSpeed(enabled) }

    fun setRightHandLayout(enabled: Boolean) = viewModelScope.launch { settingsStore.setRightHandLayout(enabled) }

    fun setOrientation(orientation: AppOrientation) =
        viewModelScope.launch { settingsStore.setOrientation(orientation) }

    fun setTiltSteering(enabled: Boolean) = viewModelScope.launch {
        settingsStore.setTiltSteering(enabled)
        // Whatever the phone's posture is when tilt steering is switched on becomes
        // the neutral point, so a user lying on the couch is not fighting a constant
        // offset.
        tiltListener.recenter()
        if (!enabled) tiltDegrees.value = 0f
    }

    // ---------------------------------------------------------------- tilt sensor

    private val tiltListener = object : SensorEventListener {
        private val gravity = FloatArray(3)
        private val rotationMatrix = FloatArray(9)
        private var centerDegrees: Float? = null

        /** Captures the next reading as the neutral position. */
        fun recenter() {
            centerDegrees = null
        }

        override fun onSensorChanged(event: SensorEvent) {
            val rollDegrees = when (event.sensor.type) {
                // Fused gyro + accelerometer: smooth and low latency, no low-pass lag.
                Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    // Gravity in the device frame, in the accelerometer's own
                    // convention (it reads +g on the axis pointing up when the
                    // phone lies flat). Anchored on that convention so the fused
                    // path and the raw-accelerometer fallback agree in sign.
                    val gx = rotationMatrix[2] * SensorManager.GRAVITY_EARTH
                    val gy = rotationMatrix[5] * SensorManager.GRAVITY_EARTH
                    Math.toDegrees(
                        kotlin.math.atan2(gx.toDouble(), gy.toDouble()),
                    ).toFloat()
                }

                // Fallback for devices without the fused sensor.
                else -> {
                    for (i in 0..2) {
                        gravity[i] = ALPHA * gravity[i] + (1 - ALPHA) * event.values[i]
                    }
                    Math.toDegrees(
                        kotlin.math.atan2(gravity[0].toDouble(), gravity[1].toDouble()),
                    ).toFloat()
                }
            }
            val center = centerDegrees ?: rollDegrees.also { centerDegrees = it }
            val relative = rollDegrees - center
            tiltDegrees.value = if (kotlin.math.abs(relative) < TILT_DEAD_ZONE_DEGREES) {
                0f
            } else {
                -relative
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private var tiltRegistered = false

    private fun startTiltSensor() {
        if (tiltRegistered) return
        // Prefer the fused sensor; it is what makes tilt steering feel direct.
        val sensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return
        sensorManager?.registerListener(tiltListener, sensor, SensorManager.SENSOR_DELAY_GAME)
        tiltRegistered = true
    }

    private fun stopTiltSensor() {
        if (!tiltRegistered) return
        sensorManager?.unregisterListener(tiltListener)
        tiltRegistered = false
    }

    override fun onCleared() {
        super.onCleared()
        stopLoops()
        engineAudio.setGain(0f)
        haptics.cancel()
        stopTiltSensor()
        transport.disconnect()
    }

    private companion object {
        /** Drive frame period. */
        const val DRIVE_TICK_MS = 20L

        /** Log one drive frame every N frames. */
        const val DRIVE_LOG_EVERY = 50L

        /** How many recent drive frames to keep for the post-mortem dump. */
        const val RECENT_FRAME_LIMIT = 50

        /** Delay between the GATT link coming up and the handshake. */
        const val HANDSHAKE_DELAY_MS = 1000L

        /** How long to wait for the car's command-accepted frame before reading params anyway. */
        const val COMMAND_ACK_TIMEOUT_MS = 2000L

        /** Gap between the battery read and the two parameter reads. */
        const val PARAM_READ_GAP_MS = 200L

        /** Battery polling cadence. */
        const val TELEMETRY_TICK_MS = 15_000L

        /** Frame-counter refresh period for the UI. */
        const val FRAME_PUBLISH_MS = 250L

        /** Poll budget for the silent enable attempt (about 2 s total). */
        const val BLUETOOTH_SILENT_POLLS = 10

        /** Interval between silent-enable polls, in ms. */
        const val BLUETOOTH_SILENT_POLL_MS = 200L

        /** How many times to re-check the adapter after the enable prompt. */
        const val BLUETOOTH_ENABLE_POLLS = 6

        /** Base backoff for the enable poll, in ms. */
        const val BLUETOOTH_ENABLE_POLL_MS = 150L

        /**
         * Demo HUD refresh period. The virtual car simulates at 20 Hz but the radar
         * only needs to look smooth, and recomposing a Canvas 20 times a second also
         * keeps the Compose idling resource permanently busy (which breaks
         * instrumented tests and wastes battery).
         */
        const val DEMO_TELEMETRY_MS = 100L

        /** Low-pass coefficient for the gravity estimate (about 5 Hz cutoff at 50 Hz). */
        const val ALPHA = 0.92f

        /** Degrees around the captured neutral that are treated as zero (hand jitter). */
        const val TILT_DEAD_ZONE_DEGREES = 2.5f
    }
}
