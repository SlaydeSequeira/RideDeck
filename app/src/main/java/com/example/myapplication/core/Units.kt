package com.example.myapplication.core

import android.content.Context
import android.telephony.TelephonyManager
import androidx.core.text.util.LocalePreferences
import java.util.Locale
import kotlin.math.roundToInt

/** Which units the rider reads speeds and distances in. */
enum class UnitSystem(val label: String) {
    METRIC("Kilometres"),
    IMPERIAL("Miles"),
}

/** What the rider is on. Decides which roads navigation may use. */
enum class Vehicle(val label: String) {
    MOTORCYCLE("Motorcycle"),
    BICYCLE("Bicycle"),
    CAR("Car"),
}

/** A number and its unit, kept apart so the unit can be drawn smaller. */
data class Quantity(val value: String, val unit: String) {
    override fun toString() = "$value $unit"
}

private const val KMH_PER_MPS = 3.6f
private const val MPH_PER_MPS = 2.2369363f
private const val METERS_PER_MILE = 1609.344
private const val FEET_PER_METER = 3.28084

val UnitSystem.speedUnit: String get() = if (this == UnitSystem.METRIC) "km/h" else "mph"

/** Metres per second as a plain number in km/h or mph. */
fun UnitSystem.speedValue(mps: Float): Float = mps * if (this == UnitSystem.METRIC) KMH_PER_MPS else MPH_PER_MPS

/** "54 km/h" or "34 mph", rounded to a whole number. */
fun UnitSystem.speed(mps: Float): Quantity = Quantity(speedValue(mps).roundToInt().toString(), speedUnit)

/**
 * A distance to something ahead, as short as it can be read: "40 m", "850 m",
 * "1.2 km", "12 km" (or feet and miles).
 */
fun UnitSystem.distance(meters: Double): Quantity {
    val m = meters.coerceAtLeast(0.0)
    if (this == UnitSystem.METRIC) {
        return when {
            m < 100 -> Quantity((m / 5).roundToInt().times(5).toString(), "m")
            m < 995 -> Quantity((m / 10).roundToInt().times(10).toString(), "m")
            m < 9_950 -> Quantity(decimal(m / 1000, 1), "km")
            else -> Quantity((m / 1000).roundToInt().toString(), "km")
        }
    }
    val miles = m / METERS_PER_MILE
    val feet = m * FEET_PER_METER
    return when {
        feet < 500 -> Quantity((feet / 10).roundToInt().times(10).toString(), "ft")
        miles < 0.2 -> Quantity((feet / 50).roundToInt().times(50).toString(), "ft")
        miles < 9.95 -> Quantity(decimal(miles, 1), "mi")
        else -> Quantity(miles.roundToInt().toString(), "mi")
    }
}

/** Distance covered so far, always in km or miles: "0.42 km", "12.3 km", "104 km". */
fun UnitSystem.tripDistance(meters: Double): Quantity {
    val unit = if (this == UnitSystem.METRIC) "km" else "mi"
    val amount = meters.coerceAtLeast(0.0) / if (this == UnitSystem.METRIC) 1000.0 else METERS_PER_MILE
    return when {
        amount < 10 -> Quantity(decimal(amount, 2), unit)
        amount < 100 -> Quantity(decimal(amount, 1), unit)
        else -> Quantity(amount.roundToInt().toString(), unit)
    }
}

/** A height: "312 m" or "1024 ft". */
fun UnitSystem.altitude(meters: Double): Quantity =
    if (this == UnitSystem.METRIC) Quantity(meters.roundToInt().toString(), "m")
    else Quantity((meters * FEET_PER_METER).roundToInt().toString(), "ft")

/** A temperature: "24 °C" or "75 °F". */
fun temperatureIn(celsius: Double, fahrenheit: Boolean): Quantity =
    if (!fahrenheit) Quantity(celsius.roundToInt().toString(), "°C")
    else Quantity((celsius * 9 / 5 + 32).roundToInt().toString(), "°F")

/**
 * True when the rider reads temperatures in Fahrenheit. This is not tied to the speed units:
 * a rider in Britain reads mph, but °C.
 *
 * The temperature unit picked in the phone's settings comes first (Android 14 and later have
 * one). Without it the language's region would mislead, as phones all over the world are left
 * on English (United States), so the SIM's country comes next, then the mobile network's. The SIM
 * goes first because the habit comes from home: an American riding in Canada still thinks in °F.
 */
fun prefersFahrenheit(context: Context): Boolean {
    val chosen = runCatching { Locale.getDefault(Locale.Category.FORMAT).getUnicodeLocaleType("mu") }.getOrNull()
    val phone = phoneCountries(context)
    return prefersFahrenheit(chosen, phone.sim, phone.network, Locale.getDefault().country)
}

/** Fahrenheit for an explicit unit setting of "fahrenhe", or else for the first of these countries that is known. */
internal fun prefersFahrenheit(
    chosenUnit: String?,
    simCountry: String?,
    networkCountry: String?,
    languageCountry: String?,
): Boolean {
    when (chosenUnit) {
        LocalePreferences.TemperatureUnit.FAHRENHEIT -> return true
        LocalePreferences.TemperatureUnit.CELSIUS, LocalePreferences.TemperatureUnit.KELVIN -> return false
    }
    val country = listOf(simCountry, networkCountry, languageCountry).firstOrNull { !it.isNullOrBlank() }
        ?: return false
    return country.trim().uppercase(Locale.ROOT) in FAHRENHEIT_COUNTRIES
}

/** Where weather forecasts are given in Fahrenheit: the United States, its territories and a few neighbours. */
private val FAHRENHEIT_COUNTRIES = setOf(
    "US", "PR", "GU", "VI", "AS", "MP",
    "BS", "BZ", "KY", "PW", "LR", "FM", "MH",
)

/** The countries of the mobile network the phone is on and of its SIM, as Android gives them, or null. */
class PhoneCountries(val network: String?, val sim: String?)

/** Where the phone's mobile network and SIM say it is. Neither needs a permission. */
fun phoneCountries(context: Context): PhoneCountries {
    val phone = runCatching { context.getSystemService(TelephonyManager::class.java) }.getOrNull()
    // A phone with no mobile network (a tablet, say) throws here on newer Android rather than answer.
    val network = runCatching { phone?.networkCountryIso }.getOrNull()
    val sim = runCatching { phone?.simCountryIso }.getOrNull()
    return PhoneCountries(network, sim)
}

/**
 * A number as typed. Some keyboards type the phone language's own digits (Persian, Arabic);
 * toDouble only reads 0 to 9, and would call a valid number wrong. A comma or the Arabic
 * decimal sign counts as the decimal point.
 */
internal fun parseDecimal(text: String): Double? =
    text.trim()
        .map { c -> if (Character.isDigit(c)) '0' + Character.digit(c, 10) else c }
        .joinToString("")
        .replace(',', '.')
        .replace('٫', '.')
        .toDoubleOrNull()

/** Elapsed time as "0:42", "12:05" or "1:02:03". */
fun formatDuration(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

private fun decimal(value: Double, places: Int) = String.format(Locale.US, "%.${places}f", value)
