package com.example.myapplication.core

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
 * True where people read temperatures in Fahrenheit: the phone's own setting
 * where it has one (Android 14 and later), otherwise its region. This is not
 * tied to the speed units: a rider in Britain reads mph, but °C.
 */
fun prefersFahrenheit(): Boolean = runCatching {
    LocalePreferences.getTemperatureUnit() == LocalePreferences.TemperatureUnit.FAHRENHEIT
}.getOrDefault(false)

/** Elapsed time as "0:42", "12:05" or "1:02:03". */
fun formatDuration(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

private fun decimal(value: Double, places: Int) = String.format(Locale.US, "%.${places}f", value)
