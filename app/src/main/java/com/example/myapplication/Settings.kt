package com.example.myapplication

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.Vehicle
import java.util.Locale
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * Choices that should survive closing the app. Everything except
 * [mapFraction] is Compose state: a screen that reads it redraws when it changes.
 */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("ride", Context.MODE_PRIVATE)

    /** Share of the classic layout given to the map, 0..1. */
    var mapFraction: Float
        get() = prefs.getFloat(KEY_MAP_FRACTION, DEFAULT_MAP_FRACTION)
        set(value) = prefs.edit { putFloat(KEY_MAP_FRACTION, value) }

    var darkMap: Boolean by saved(prefs.getBoolean(KEY_DARK_MAP, false)) { putBoolean(KEY_DARK_MAP, it) }

    var northUp: Boolean by saved(prefs.getBoolean(KEY_NORTH_UP, false)) { putBoolean(KEY_NORTH_UP, it) }

    /** Kilometres or miles, for every speed and distance in the app. */
    var units: UnitSystem by saved(
        enumOr(prefs.getString(KEY_UNITS, null), if (Locale.getDefault().country in MILE_COUNTRIES) UnitSystem.IMPERIAL else UnitSystem.METRIC),
    ) { putString(KEY_UNITS, it.name) }

    /** What the rider is on, which decides the roads navigation may use. */
    var vehicle: Vehicle by saved(enumOr(prefs.getString(KEY_VEHICLE, null), Vehicle.MOTORCYCLE)) {
        putString(KEY_VEHICLE, it.name)
    }

    private fun <T> saved(initial: T, write: SharedPreferences.Editor.(T) -> Unit) =
        object : ReadWriteProperty<Any?, T> {
            private val state = mutableStateOf(initial)

            override fun getValue(thisRef: Any?, property: KProperty<*>): T = state.value

            override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
                state.value = value
                prefs.edit { write(value) }
            }
        }

    companion object {
        const val DEFAULT_MAP_FRACTION = 0.68f
        private const val KEY_MAP_FRACTION = "map_fraction"
        private const val KEY_DARK_MAP = "dark_map"
        private const val KEY_NORTH_UP = "north_up"
        private const val KEY_UNITS = "units"
        private const val KEY_VEHICLE = "vehicle"

        /** Countries whose road signs are in miles. */
        private val MILE_COUNTRIES = setOf("US", "GB", "LR", "MM")

        private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: fallback
    }
}
