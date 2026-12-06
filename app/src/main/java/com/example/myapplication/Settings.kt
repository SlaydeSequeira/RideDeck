package com.example.myapplication

import android.content.Context
import android.content.SharedPreferences
import android.telephony.TelephonyManager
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

    /** Kilometres or miles, for every speed and distance in the app. Until the rider picks, whichever the road signs here use. */
    var units: UnitSystem by saved(enumOr(prefs.getString(KEY_UNITS, null), roadUnits(context))) {
        putString(KEY_UNITS, it.name)
    }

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

        private inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
            enumValues<E>().firstOrNull { it.name == name } ?: fallback
    }
}

/**
 * Countries whose road signs are in miles. Their territories and neighbours sign in miles too, and
 * phones there are mostly left on English (United States) or (United Kingdom): going by the mobile
 * network, these would otherwise start in kilometres where the language alone gave miles.
 */
private val MILE_COUNTRIES = setOf(
    "US", "GB", "LR", "MM",
    // United States territories
    "PR", "GU", "VI", "AS", "MP",
    // Crown dependencies and British overseas territories
    "IM", "JE", "GG", "AI", "VG", "IO", "KY", "FK", "MS", "SH", "TC",
    // The Caribbean and the Pacific
    "AG", "BS", "BZ", "DM", "GD", "KN", "LC", "VC", "MH", "FM", "PW",
)

/**
 * The units on the road signs where the phone is. The language setting alone would mislead:
 * phones all over the world (India, Canada, the Philippines...) are left on English (United
 * States), so the mobile network's country comes first, then the SIM's.
 */
private fun roadUnits(context: Context): UnitSystem {
    val phone = context.getSystemService(TelephonyManager::class.java)
    // A phone with no mobile network (a tablet, say) throws here on newer Android rather than answer.
    val network = runCatching { phone?.networkCountryIso }.getOrNull()
    val sim = runCatching { phone?.simCountryIso }.getOrNull()
    return roadUnits(network, sim, Locale.getDefault().country)
}

/** Miles when the first of these countries that is known signs its roads in miles, otherwise kilometres. */
internal fun roadUnits(networkCountry: String?, simCountry: String?, languageCountry: String?): UnitSystem {
    val country = listOf(networkCountry, simCountry, languageCountry).firstOrNull { !it.isNullOrBlank() }
        ?: return UnitSystem.METRIC
    return if (country.trim().uppercase(Locale.ROOT) in MILE_COUNTRIES) UnitSystem.IMPERIAL else UnitSystem.METRIC
}
