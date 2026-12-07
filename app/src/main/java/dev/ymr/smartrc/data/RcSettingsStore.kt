package dev.ymr.smartrc.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.ymr.smartrc.protocol.AxisShaper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "rc_settings")

/**
 * Screen orientation preference.
 *
 * [SYSTEM] defers to the OS (including the user's rotation lock), the other two pin
 * the controller to a fixed orientation -- which is what most people want for a
 * transmitter: the sticks should not rotate away from under their thumbs.
 */
enum class AppOrientation(val storageKey: String) {
    SYSTEM("system"),
    PORTRAIT("portrait"),
    LANDSCAPE("landscape"),
    ;

    companion object {
        fun fromKey(key: String?): AppOrientation =
            entries.firstOrNull { it.storageKey == key } ?: SYSTEM
    }
}

/**
 * Persisted driver preferences.
 *
 * Holds the last paired car, trim and dual rates, low-speed mode, hand layout,
 * tilt steering and the orientation override, so settings survive a restart.
 */
data class RcSettings(
    val lastDeviceAddress: String? = null,
    val lastDeviceName: String? = null,
    /** 0..90, 45 = no trim. Ten logical steering units per step. */
    val steeringTrim: Int = DEFAULT_TRIM,
    /** 0..100 steering dual-rate slider. */
    val steeringDualRate: Int = AxisShaper.DEFAULT_STEER_DR,
    /** 0..100 throttle dual-rate slider. */
    val throttleDualRate: Int = AxisShaper.DEFAULT_THROTTLE_DR,
    val lowSpeed: Boolean = false,
    /** Swaps which half of the screen carries throttle vs steering. */
    val rightHandLayout: Boolean = true,
    /** Tilt-to-steer using the accelerometer. */
    val tiltSteering: Boolean = false,
    val dragBrake: Boolean = false,
    /** Portrait / landscape / follow-system. */
    val orientation: AppOrientation = AppOrientation.SYSTEM,
    /** Master switch for engine sound and haptics. */
    val soundEnabled: Boolean = true,
    /** Engine note only. */
    val engineSound: Boolean = true,
    /** Impact-style haptic pulses only. */
    val haptics: Boolean = true,
) {
    companion object {
        const val DEFAULT_TRIM = 45
    }
}

/** Thin DataStore wrapper; no Android types leak past this class. */
class RcSettingsStore(private val context: Context) {

    val settings: Flow<RcSettings> = context.dataStore.data.map { prefs ->
        RcSettings(
            lastDeviceAddress = prefs[KEY_ADDRESS],
            lastDeviceName = prefs[KEY_NAME],
            steeringTrim = prefs[KEY_TRIM] ?: RcSettings.DEFAULT_TRIM,
            steeringDualRate = prefs[KEY_STEER_DR] ?: AxisShaper.DEFAULT_STEER_DR,
            throttleDualRate = prefs[KEY_THROTTLE_DR] ?: AxisShaper.DEFAULT_THROTTLE_DR,
            lowSpeed = prefs[KEY_LOW_SPEED] ?: false,
            rightHandLayout = prefs[KEY_RIGHT_HAND] ?: true,
            tiltSteering = prefs[KEY_TILT] ?: false,
            dragBrake = prefs[KEY_DRAG_BRAKE] ?: false,
            orientation = AppOrientation.fromKey(prefs[KEY_ORIENTATION]),
            soundEnabled = prefs[KEY_SOUND_ENABLED] ?: true,
            engineSound = prefs[KEY_ENGINE_SOUND] ?: true,
            haptics = prefs[KEY_HAPTICS] ?: true,
        )
    }

    suspend fun rememberDevice(address: String, name: String?) = edit { prefs ->
        prefs[KEY_ADDRESS] = address
        if (name != null) prefs[KEY_NAME] = name
    }

    suspend fun setTrim(value: Int) = edit { it[KEY_TRIM] = value.coerceIn(0, 90) }

    suspend fun setSteeringDualRate(value: Int) = edit { it[KEY_STEER_DR] = value.coerceIn(0, 100) }

    suspend fun setThrottleDualRate(value: Int) = edit { it[KEY_THROTTLE_DR] = value.coerceIn(0, 100) }

    suspend fun setLowSpeed(enabled: Boolean) = edit { it[KEY_LOW_SPEED] = enabled }

    suspend fun setRightHandLayout(enabled: Boolean) = edit { it[KEY_RIGHT_HAND] = enabled }

    suspend fun setTiltSteering(enabled: Boolean) = edit { it[KEY_TILT] = enabled }

    suspend fun setDragBrake(enabled: Boolean) = edit { it[KEY_DRAG_BRAKE] = enabled }

    suspend fun setOrientation(orientation: AppOrientation) =
        edit { it[KEY_ORIENTATION] = orientation.storageKey }

    suspend fun setSoundEnabled(enabled: Boolean) = edit { it[KEY_SOUND_ENABLED] = enabled }

    suspend fun setEngineSound(enabled: Boolean) = edit { it[KEY_ENGINE_SOUND] = enabled }

    suspend fun setHaptics(enabled: Boolean) = edit { it[KEY_HAPTICS] = enabled }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) =
        context.dataStore.edit { block(it) }

    private companion object {
        val KEY_ADDRESS = stringPreferencesKey("address")
        val KEY_NAME = stringPreferencesKey("name")
        val KEY_TRIM = intPreferencesKey("turn_middle")
        val KEY_STEER_DR = intPreferencesKey("turn_dr")
        val KEY_THROTTLE_DR = intPreferencesKey("accelerator_dr")
        val KEY_LOW_SPEED = booleanPreferencesKey("low_speed")
        val KEY_RIGHT_HAND = booleanPreferencesKey("right_hand")
        val KEY_TILT = booleanPreferencesKey("sensor")
        val KEY_DRAG_BRAKE = booleanPreferencesKey("drag_brake")
        val KEY_ORIENTATION = stringPreferencesKey("screen_orientation")
        val KEY_SOUND_ENABLED = booleanPreferencesKey("sound_enabled")
        val KEY_ENGINE_SOUND = booleanPreferencesKey("engine_sound")
        val KEY_HAPTICS = booleanPreferencesKey("haptics")
    }
}
