package dev.ymr.smartrc.protocol

/**
 * Which BLE advertisements belong to a compatible car, and how to label them.
 *
 * A device is accepted only when its advertised name is non-null and starts with
 * one of [ACCEPTED_PREFIXES]; everything else is dropped before it reaches the
 * list. That is why the picker never shows the "Unknown device" rows that a raw
 * scan produces: the advertisement has no name, so it never matches.
 */
object RcDeviceFilter {

    /**
     * Name prefixes the firmware advertises.
     *
     * `AJ` = Jimny body, `AR` = Rubicon body, `Dfu` = bootloader exposed for the
     * Nordic firmware update flow.
     */
    val ACCEPTED_PREFIXES: List<String> = listOf("AJ", "AR", "Dfu")

    /** Human-readable model names. */
    private data class Model(val brand: String, val colour: String?)

    /**
     * Returns true when [name] looks like one of our cars.
     *
     * A null or blank name is rejected: unnamed advertisements are exactly the
     * "Unknown device" rows we do not want to show.
     */
    fun isCompatible(name: String?): Boolean {
        val candidate = name?.trim().orEmpty()
        if (candidate.isEmpty()) return false
        return ACCEPTED_PREFIXES.any { candidate.startsWith(it) }
    }

    /**
     * Turns the raw advertisement name into a display label.
     *
     * Examples (the model prefix is split on the first `-`):
     * - `AJ1-SN44388` -> `Jimny 绿色 SN44388`
     * - `AJ2-SN44388` -> `Jimny 黑色 SN44388`
     * - `AJ-SN44388`  -> `Jimny SN44388`
     * - `AR1-SN44388` -> `Rubicon 黑色 SN44388`
     * - `Dfu...`      -> shown verbatim, it is the bootloader
     */
    fun displayName(rawName: String?): String {
        val name = rawName?.trim().orEmpty()
        if (name.isEmpty()) return UNKNOWN

        val model = when {
            name.startsWith("AJ1") -> Model("Jimny", "绿色")
            name.startsWith("AJ2") -> Model("Jimny", "黑色")
            name.startsWith("AJ-") -> Model("Jimny", null)
            name.startsWith("AR1") -> Model("Rubicon", "黑色")
            name.startsWith("AR-") -> Model("Rubicon", null)
            else -> null
        } ?: return name

        val serial = name.substringAfter('-', missingDelimiterValue = "").trim()
        val colour = model.colour?.let { " $it" }.orEmpty()
        return if (serial.isEmpty()) {
            "${model.brand}$colour"
        } else {
            "${model.brand}$colour $serial"
        }
    }

    /** Shown only if a raw name somehow slips through. */
    const val UNKNOWN: String = "Unknown device"
}
