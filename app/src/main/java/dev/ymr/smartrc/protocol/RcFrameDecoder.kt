package dev.ymr.smartrc.protocol

/**
 * Decoder for the notification frames the car pushes on characteristic 2.
 *
 * The frame is read as a hex string, the leading status byte is stripped and the
 * rest is decoded by that status byte:
 *
 * - `0x20 xx..` status reply, immediately followed by parameter reads
 * - `0x21 xx..` drag-brake state, second byte is `0` (off) or `1` (on)
 * - `0x90 0x05 xx..` serial number as ASCII hex
 * - `0x90 0x04 a b c de` firmware version `v{a}.{b}.{c}.{de}`
 *
 * Everything else (`0xFF`-prefixed frames) is padding and is ignored.
 */
object RcFrameDecoder {

    /** A decoded status notification. */
    sealed interface Status {
        /** `0x20`: the car acknowledged the handshake. */
        data object HandshakeAccepted : Status

        /** `0xA1 0x01 xx`: drag brake state reported by the firmware. */
        data class DragBrake(val enabled: Boolean) : Status

        /** `0xA0`: the car acknowledged a command and is ready for parameter reads. */
        data object CommandAccepted : Status

        /** `0x90 0x05`: device serial number, ASCII. */
        data class SerialNumber(val serial: String) : Status

        /** `0x90 0x04`: firmware version as four dotted components. */
        data class FirmwareVersion(val major: Int, val minor: Int, val patch: Int, val build: Int) : Status {
            override fun toString(): String = "v$major.$minor.$patch.$build"
        }

        /** A frame this build does not understand; kept for logging and diagnostics. */
        data class Unknown(val raw: String) : Status
    }

    /** Decodes one characteristic-2 notification payload. */
    fun decode(payload: ByteArray): Status? {
        if (payload.size < 2) return Status.Unknown(payload.toHex())
        val status = payload[0].toInt() and 0xFF
        val body = payload.copyOfRange(1, payload.size)

        return when (status) {
            0x20 -> Status.HandshakeAccepted

            0xA0 -> Status.CommandAccepted

            0x21 -> Status.DragBrake(enabled = body.firstOrNull()?.toInt() != 0)

            0xA1 -> {
                // `a1 01 <state>`: selector 1 carries the drag-brake flag.
                if (body.firstOrNull()?.toInt() == 0x01) {
                    Status.DragBrake(enabled = body.getOrNull(1)?.toInt() == 1)
                } else {
                    Status.Unknown(payload.toHex())
                }
            }

            0x90 -> when (body.firstOrNull()?.toInt()?.and(0xFF) ?: 0xFF) {
                0x05 -> {
                    val serial = body.copyOfRange(1, body.size)
                        .takeWhile { it != 0.toByte() }
                        .toByteArray()
                        .decodeToString()
                    Status.SerialNumber(serial)
                }

                0x04 -> {
                    // 1-byte supplier, 3 version bytes, 1-byte build.
                    val v = body.copyOfRange(1, body.size)
                    if (v.size < 4) {
                        Status.Unknown(payload.toHex())
                    } else {
                        Status.FirmwareVersion(
                            major = v[0].toInt() and 0xFF,
                            minor = v[1].toInt() and 0xFF,
                            patch = v[2].toInt() and 0xFF,
                            build = ((v[3].toInt() and 0xFF) shl 8) or (v.getOrElse(4) { 0 }.toInt() and 0xFF),
                        )
                    }
                }

                else -> Status.Unknown(payload.toHex())
            }

            0xFF -> null

            else -> Status.Unknown(payload.toHex())
        }
    }

    private fun ByteArray.toHex(): String =
        joinToString(separator = "") { "%02x".format(it.toInt() and 0xFF) }
}
