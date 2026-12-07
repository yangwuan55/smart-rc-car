package dev.ymr.smartrc.protocol

/**
 * GATT profile of the RC model car.
 *
 * The firmware exposes one vendor service. Four characteristics carry
 * every command; the fifth is the standard Battery Level characteristic.
 *
 * | Char | UUID                                   | Direction | Payload                          |
 * |------|----------------------------------------|-----------|----------------------------------|
 * | 1    | 4fbbffe4-c59c-478d-bb99-d6e06367e344   | write     | framed commands, 1-2 bytes       |
 * | 2    | 4fbbffe5-c59c-478d-bb99-d6e06367e344   | notify    | car -> phone status frames       |
 * | 3    | 4fbbffe3-c59c-478d-bb99-d6e06367e344   | write     | 3-byte throttle/steering frame   |
 * | 4    | 4fbbffe6-c59c-478d-bb99-d6e06367e344   | write/read| head light on/off, 1 byte        |
 * | 5    | 00002a19-0000-1000-8000-00805f9b34fb   | notify/read| battery percent, 1 byte         |
 */
object RcGattProfile {
    const val SERVICE_VENDOR: String = "4fbbffe0-c59c-478d-bb99-d6e06367e344"

    const val CHAR_COMMAND: String = "4fbbffe4-c59c-478d-bb99-d6e06367e344"
    const val CHAR_STATUS: String = "4fbbffe5-c59c-478d-bb99-d6e06367e344"
    const val CHAR_DRIVE: String = "4fbbffe3-c59c-478d-bb99-d6e06367e344"
    const val CHAR_LIGHT: String = "4fbbffe6-c59c-478d-bb99-d6e06367e344"

    const val CHAR_BATTERY: String = "00002a19-0000-1000-8000-00805f9b34fb"
    const val CCCD: String = "00002902-0000-1000-8000-00805f9b34fb"

    /** Device Information Service, used to read the model number. */
    const val SERVICE_DEVICE_INFO: String = "0000180a-0000-1000-8000-00805f9b34fb"
    const val CHAR_MODEL_NUMBER: String = "00002a24-0000-1000-8000-00805f9b34fb"
    const val CHAR_FIRMWARE_REVISION: String = "00002a26-0000-1000-8000-00805f9b34fb"
    const val CHAR_SW_REVISION: String = "00002a27-0000-1000-8000-00805f9b34fb"
}
