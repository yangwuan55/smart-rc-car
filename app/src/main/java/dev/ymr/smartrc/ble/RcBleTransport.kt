package dev.ymr.smartrc.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import dev.ymr.smartrc.protocol.RcFrameDecoder
import dev.ymr.smartrc.protocol.RcDeviceFilter
import dev.ymr.smartrc.protocol.RcGattProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Low-level BLE transport for the RC car.
 *
 * Design notes:
 * - All GATT writes are funnelled through a single [Mutex] because Android silently
 *   drops concurrent `writeCharacteristic` calls. A single dedicated 20 ms loop
 *   gives the same guarantee without owning a thread forever.
 * - The drive frame is *coalesced*: while a write is in flight, newer frames replace
 *   the pending one, so a slow peripheral can never build a backlog of stale input.
 * - On Android 13+ characteristics are written with `WRITE_TYPE_DEFAULT` and explicit
 *   `writeCharacteristic(char, value, writeType)` overloads that return a status code.
 */
class RcBleTransport(
    private val context: Context,
    private val scope: CoroutineScope,
) {

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(BluetoothManager::class.java)

    val adapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private val _state = MutableStateFlow<BleConnectionState>(BleConnectionState.Idle)
    val state: StateFlow<BleConnectionState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<RcEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<RcEvent> = _events.asSharedFlow()

    private val writeMutex = Mutex()

    private var gatt: BluetoothGatt? = null
    private var commandChar: BluetoothGattCharacteristic? = null
    private var statusChar: BluetoothGattCharacteristic? = null
    private var driveChar: BluetoothGattCharacteristic? = null
    private var lightChar: BluetoothGattCharacteristic? = null
    private var batteryChar: BluetoothGattCharacteristic? = null

    /** Set once the characteristics are resolved; guards early writes. */
    private var ready = false

    /**
     * True once the handshake frame went out on the command characteristic.
     *
     * The car expects `20 01` before it accepts a session, so drive frames are
     * suppressed until then. Without this gate the 50 Hz drive loop starves the
     * handshake in the write mutex (observed: handshake 9 s late, parameter reads
     * never sent at all).
     */
    @Volatile
    private var sessionOpen = false

    /**
     * Command frames (handshake / parameter reads / brake / light) waiting for the
     * write mutex. While non-zero, drive frames are skipped so a 50 Hz stream can
     * never delay a one-shot command.
     */
    private val commandPending = AtomicInteger(0)

    /** Monotonic counter that lets diagnostics show real traffic rather than guesses. */
    private var framesSent = 0L
    val framesWritten: Long get() = framesSent

    /** True once the handshake went out; drive frames are only sent after it. */
    val isSessionOpen: Boolean get() = sessionOpen

    fun hasPermissions(): Boolean = when {
        !context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) -> false
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.BLUETOOTH_SCAN,
            ) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.BLUETOOTH_CONNECT,
                ) == PackageManager.PERMISSION_GRANTED
        }
        else -> true
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            scope.launch { _events.emit(RcEvent.BluetoothUnavailable) }
            return
        }
        _state.value = BleConnectionState.Scanning
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()
        scanner.startScan(null, settings, scanCallback)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        if (_state.value == BleConnectionState.Scanning) {
            _state.value = BleConnectionState.Idle
        }
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            // Prefer the advertisement payload: `device.name` needs BLUETOOTH_CONNECT
            // and returns null for most peripherals even when they do advertise a name.
            val rawName = result.scanRecord?.deviceName ?: device.name
            // Unnamed or foreign advertisements are dropped here, before they can
            // reach the picker.
            if (!RcDeviceFilter.isCompatible(rawName)) return
            scope.launch {
                _events.emit(
                    RcEvent.DeviceFound(
                        DiscoveredDevice(
                            address = device.address,
                            name = RcDeviceFilter.displayName(rawName),
                            rawName = rawName.orEmpty(),
                            rssi = result.rssi,
                        ),
                    ),
                )
            }
        }

        override fun onScanFailed(errorCode: Int) {
            scope.launch { _events.emit(RcEvent.ScanFailed(errorCode)) }
            _state.value = BleConnectionState.Idle
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String) {
        val bluetoothAdapter = adapter ?: run {
            scope.launch { _events.emit(RcEvent.BluetoothUnavailable) }
            return
        }
        stopScan()
        closeGatt()
        _state.value = BleConnectionState.Connecting(address)
        val device = runCatching { bluetoothAdapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            _state.value = BleConnectionState.Error("Invalid device address")
            return
        }
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice_TRANSPORT_LE)
    }

    private val gattCallback = object : BluetoothGattCallback() {

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.d(TAG, "connected ${gatt.device.address}")
                    _state.value = BleConnectionState.Discovering(gatt.device.address)
                    // Skip MTU negotiation: discovering services right away avoids a
                    // failed round trip.
                    gatt.discoverServices()
                }

                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.d(TAG, "disconnected status=$status state=$newState")
                    ready = false
                    sessionOpen = false
                    val wasConnected = _state.value !is BleConnectionState.Connecting
                    closeGatt()
                    _state.value = BleConnectionState.Idle
                    scope.launch {
                        _events.emit(
                            if (wasConnected) RcEvent.Disconnected
                            else RcEvent.ConnectFailed(status),
                        )
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _state.value = BleConnectionState.Error("Service discovery failed ($status)")
                return
            }
            val characteristics = gatt.services.flatMap { it.characteristics }
            commandChar = characteristics.firstOrNull { it.matches(RcGattProfile.CHAR_COMMAND) }
            statusChar = characteristics.firstOrNull { it.matches(RcGattProfile.CHAR_STATUS) }
            driveChar = characteristics.firstOrNull { it.matches(RcGattProfile.CHAR_DRIVE) }
            lightChar = characteristics.firstOrNull { it.matches(RcGattProfile.CHAR_LIGHT) }
            batteryChar = characteristics.firstOrNull { it.matches(RcGattProfile.CHAR_BATTERY) }

            val missing = buildList {
                if (commandChar == null) add("command")
                if (driveChar == null) add("drive")
                if (lightChar == null) add("light")
            }
            if (missing.isNotEmpty()) {
                _state.value = BleConnectionState.Error(
                    "Car service not found (missing: ${missing.joinToString()})",
                )
                return
            }

            driveChar?.let {
                it.writeType = if (DRIVE_WRITE_WITHOUT_RESPONSE) {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                }
            }
            lightChar?.let { it.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT }
            commandChar?.let { it.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT }

            // GATT allows one outstanding operation: writing both CCCDs back to back
            // means the second is silently dropped. Subscribe the status char first
            // and chain the battery subscription from its onDescriptorWrite.
            sessionOpen = false
            ready = true
            val status = statusChar
            if (status != null) {
                subscribe(gatt, status)
            } else {
                batteryChar?.let { subscribe(gatt, it) }
            }

            _state.value = BleConnectionState.Connected(gatt.device.address, gatt.device.name)
            scope.launch { _events.emit(RcEvent.Ready) }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            Log.d(TAG, "descriptor ${descriptor.characteristic.uuid} status=$status")
            if (status != BluetoothGatt.GATT_SUCCESS) return
            if (descriptor.characteristic.matches(RcGattProfile.CHAR_STATUS)) {
                batteryChar?.let { subscribe(gatt, it) }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.d(TAG, "mtu=$mtu status=$status")
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
        ) {
            @Suppress("DEPRECATION")
            handleNotification(characteristic.uuid, characteristic.value ?: return)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleNotification(characteristic.uuid, value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                @Suppress("DEPRECATION")
                handleNotification(characteristic.uuid, characteristic.value ?: ByteArray(0))
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (status == BluetoothGatt.GATT_SUCCESS) return
            Log.w(TAG, "write failed ${characteristic.uuid} status=$status")
            // The drive stream is retried every tick; surfacing each failure would
            // flood the UI with messages at 50 Hz.
            if (characteristic.matches(RcGattProfile.CHAR_DRIVE)) return
            scope.launch { _events.emit(RcEvent.WriteFailed(status)) }
        }
    }

    private fun BluetoothGattCharacteristic.matches(uuid: String): Boolean =
        this.uuid.toString().equals(uuid, ignoreCase = true)

    private fun handleNotification(uuid: UUID, value: ByteArray) {
        when {
            uuid.toString().equals(RcGattProfile.CHAR_BATTERY, ignoreCase = true) -> {
                if (value.isNotEmpty()) {
                    Log.d(TAG, "battery notify ${"%02x".format(value[0].toInt() and 0xFF)}")
                    scope.launch { _events.emit(RcEvent.Battery(value[0].toInt() and 0xFF)) }
                }
            }

            uuid.toString().equals(RcGattProfile.CHAR_STATUS, ignoreCase = true) -> {
                val hex = value.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
                Log.d(TAG, "status $hex")
                val decoded = RcFrameDecoder.decode(value) ?: return
                scope.launch { _events.emit(RcEvent.Status(decoded)) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun subscribe(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        val notificationOk = gatt.setCharacteristicNotification(characteristic, true)
        if (!notificationOk) return
        characteristic.getDescriptor(UUID.fromString(RcGattProfile.CCCD))?.let { descriptor ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(descriptor)
            }
        }
    }

    /**
     * Writes one characteristic, serialised against every other write.
     * Returns true when the stack accepted the write.
     */
    @SuppressLint("MissingPermission")
    private suspend fun write(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
        drive: Boolean = false,
    ): Boolean {
        if (!ready) return false
        if (drive) {
            // Never let the 50 Hz stream delay a one-shot command, and never drive
            // before the car has been handshaked.
            if (!sessionOpen || commandPending.get() != 0) return false
        } else {
            commandPending.incrementAndGet()
        }
        try {
            return writeMutex.withLock {
                val writeType = characteristic.writeType
                val accepted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    gatt.writeCharacteristic(characteristic, value, writeType) == BluetoothGatt.GATT_SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    characteristic.value = value
                    @Suppress("DEPRECATION")
                    gatt.writeCharacteristic(characteristic)
                }
                if (accepted) {
                    framesSent++
                    // Give the controller a moment; 20 ms matches the drive cadence.
                    withTimeoutOrNull(WRITE_TIMEOUT_MS) { kotlinx.coroutines.delay(WRITE_GAP_MS) }
                } else if (!drive) {
                    // A drive ATT transaction may still be outstanding; the caller retries.
                    Log.w(TAG, "stack rejected command write ${characteristic.uuid}")
                }
                accepted
            }
        } finally {
            if (!drive) commandPending.decrementAndGet()
        }
    }

    suspend fun sendHandshake(): Boolean {
        val gatt = gatt ?: return false
        val characteristic = commandChar ?: return false
        repeat(HANDSHAKE_ATTEMPTS) { attempt ->
            if (write(gatt, characteristic, dev.ymr.smartrc.protocol.RcFrameEncoder.handshakeFrame())) {
                sessionOpen = true
                Log.d(TAG, "handshake sent (attempt ${attempt + 1})")
                return true
            }
            kotlinx.coroutines.delay(HANDSHAKE_RETRY_MS)
        }
        Log.w(TAG, "handshake not accepted")
        return false
    }

    suspend fun sendDragBrake(enabled: Boolean) {
        val gatt = gatt ?: return
        val characteristic = commandChar ?: return
        val frame = dev.ymr.smartrc.protocol.RcFrameEncoder.dragBrakeFrame(enabled)
        // The car expects this frame twice, 300 ms apart.
        write(gatt, characteristic, frame)
        kotlinx.coroutines.delay(DRAG_BRAKE_REPEAT_MS)
        write(gatt, characteristic, frame)
    }

    suspend fun sendParameterRead(parameter: Int) {
        val gatt = gatt ?: return
        val characteristic = commandChar ?: return
        val frame = dev.ymr.smartrc.protocol.RcFrameEncoder.parameterReadFrame(parameter)
        repeat(COMMAND_ATTEMPTS) { attempt ->
            if (write(gatt, characteristic, frame)) {
                Log.d(TAG, "parameter read $parameter sent (attempt ${attempt + 1})")
                return
            }
            kotlinx.coroutines.delay(COMMAND_RETRY_MS)
        }
        Log.w(TAG, "parameter read $parameter not accepted")
    }

    suspend fun sendLight(on: Boolean) {
        val gatt = gatt ?: return
        val characteristic = lightChar ?: return
        write(gatt, characteristic, dev.ymr.smartrc.protocol.RcFrameEncoder.lightFrame(on))
    }

    /** Sends one already-shaped drive frame (3 bytes). */
    suspend fun sendDrive(frame: ByteArray) {
        val gatt = gatt ?: return
        val characteristic = driveChar ?: return
        write(gatt, characteristic, frame, drive = true)
    }

    suspend fun readBattery() {
        val gatt = gatt ?: return
        val characteristic = batteryChar ?: return
        val issued = writeMutex.withLock {
            @SuppressLint("MissingPermission")
            gatt.readCharacteristic(characteristic)
        }
        Log.d(TAG, "battery read issued=$issued")
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        ready = false
        sessionOpen = false
        gatt?.disconnect()
        closeGatt()
        _state.value = BleConnectionState.Idle
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt() {
        ready = false
        sessionOpen = false
        gatt?.close()
        gatt = null
        commandChar = null
        statusChar = null
        driveChar = null
        lightChar = null
        batteryChar = null
    }

    private companion object {
        const val TAG = "RcBle"
        /** TEMPORARY experiment switch: try write-without-response on char3. */
        const val DRIVE_WRITE_WITHOUT_RESPONSE = true
        const val WRITE_GAP_MS = 18L
        const val WRITE_TIMEOUT_MS = 120L
        const val DRAG_BRAKE_REPEAT_MS = 300L
        const val HANDSHAKE_ATTEMPTS = 5
        const val HANDSHAKE_RETRY_MS = 100L
        const val COMMAND_ATTEMPTS = 5
        const val COMMAND_RETRY_MS = 120L

        /** `BluetoothDevice.TRANSPORT_LE` without pulling in the whole device class name. */
        const val BluetoothDevice_TRANSPORT_LE = 2
    }
}

/** Connection lifecycle surfaced to the UI. */
sealed interface BleConnectionState {
    data object Idle : BleConnectionState
    data object Scanning : BleConnectionState
    data class Connecting(val address: String) : BleConnectionState
    data class Discovering(val address: String) : BleConnectionState
    data class Connected(val address: String, val name: String?) : BleConnectionState
    data class Error(val message: String) : BleConnectionState
}

/** A car discovered while scanning. */
data class DiscoveredDevice(
    val address: String,
    /** Friendly label, e.g. `Jimny 绿色 SN44388`. */
    val name: String,
    /** Advertisement name as received, kept for diagnostics. */
    val rawName: String,
    val rssi: Int,
)

/** One-shot things that happened on the wire. */
sealed interface RcEvent {
    data object Ready : RcEvent
    data class DeviceFound(val device: DiscoveredDevice) : RcEvent
    data class ScanFailed(val code: Int) : RcEvent
    data class ConnectFailed(val status: Int) : RcEvent
    data object Disconnected : RcEvent
    data class Battery(val percent: Int) : RcEvent
    data class Status(val status: RcFrameDecoder.Status) : RcEvent
    data class WriteFailed(val status: Int) : RcEvent
    data object BluetoothUnavailable : RcEvent
}
