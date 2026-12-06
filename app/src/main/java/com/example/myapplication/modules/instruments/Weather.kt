package com.example.myapplication.modules.instruments

import android.content.Context
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.Fix
import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.Quantity
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.distanceMeters
import com.example.myapplication.core.speed
import com.example.myapplication.core.prefersFahrenheit
import com.example.myapplication.core.temperatureIn
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.LocationGate
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.ModuleMessage
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.GlyphIcon
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// Open-Meteo: free weather data, no account or key. https://open-meteo.com
private const val WEATHER_ENDPOINT = "https://api.open-meteo.com/v1/forecast"
// The hours start at the current one, whose numbers are about the hour before it (see
// weatherHourStart), so five of them give this hour and the three after it.
private const val WEATHER_QUERY =
    "current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,precipitation,is_day" +
        "&hourly=precipitation_probability,weather_code,is_day&forecast_hours=5&wind_speed_unit=ms&timezone=auto"

private const val WEATHER_REFRESH_MS = 15 * 60_000L
private const val WEATHER_REFRESH_M = 5_000.0

/** Shortest time between two automatic attempts, whether or not the last one worked. */
private const val WEATHER_ATTEMPT_GAP_MS = 60_000L

/** A position reading older than this is not taken as where the rider is now. */
private const val WEATHER_FIX_FRESH_MS = 5 * 60_000L

/** Weather fetched farther than this from the rider is not shown as theirs (the same reach as the wind tile's). */
private const val WEATHER_NEAR_M = 25_000.0

/** Shortest time between two attempts the rider asks for by tapping "Retry": only a double tap is ignored. */
private const val WEATHER_RETRY_GAP_MS = 2_000L

/** Up to this age the tile may say what the sky is doing "now". */
private const val WEATHER_NOW_FOR_MS = 30 * 60_000L

private const val WEATHER_HOUR_MS = 3_600_000L

/** From this age the tile says how old its numbers are. */
private const val WEATHER_AGEING_MS = 20 * 60_000L

/** Weather this old says nothing about now, so it is not shown at all. */
internal const val WEATHER_TOO_OLD_MS = 3 * 3_600_000L

private const val WEATHER_PREFS = "ride_weather"
private const val WEATHER_KEY_BODY = "body"
private const val WEATHER_KEY_AT = "fetched_at"
private const val WEATHER_KEY_LAT = "lat"
private const val WEATHER_KEY_LON = "lon"

/**
 * The weather where the rider is: temperature, sky, the chance of rain in the
 * next few hours and the wind. From Open-Meteo, for the position rounded to
 * about a kilometre.
 */
@Composable
fun WeatherModule(services: RideServices, modifier: Modifier = Modifier) {
    val service = remember(services) { services.service { WeatherService(services.appContext, services.scope) } }
    val fix by services.location.fix.collectAsStateWithLifecycle()
    val units = services.settings.units
    // Read again when the phone's language or region changes. Not from the language alone:
    // phones all over the world are left on English (United States).
    val context = LocalContext.current
    val fahrenheit = remember(LocalConfiguration.current, context) { prefersFahrenheit(context) }
    // Looked at again every minute: nothing else changes when a saved answer grows too old to show,
    // and without this the tile stayed on "Getting the weather…" after it did, never asking for the
    // location that was denied or switched off.
    val tick by senseClock(60_000L)
    val latest = service.report
    val showSaved = remember(tick, latest) { latest?.let { weatherAgeMs(it) in 0 until WEATHER_TOO_OLD_MS } == true }

    RideTile {
        if (fix == null && showSaved) {
            // No position yet, but the last answer is recent enough to be worth showing while the phone finds itself.
            Box(modifier) { WeatherTile(service, units, fahrenheit, here = null) }
        } else {
            LocationGate(services, modifier) { reading ->
                // Every reading is offered; the service decides whether a refresh is actually due.
                SideEffect { service.onPosition(reading) }
                WeatherTile(service, units, fahrenheit, here = reading.point)
            }
        }
    }
}

@Composable
private fun WeatherTile(service: WeatherService, units: UnitSystem, fahrenheit: Boolean, here: GeoPoint?) {
    // Looked at twice a minute so that the age shown, and the moment old data is dropped, keep up with the clock.
    val tick by senseClock(30_000L)
    val latest = service.report
    val ageMs = remember(tick, latest) { latest?.let { weatherAgeMs(it) } ?: 0L }
    // Weather from a place the rider has left is not theirs. With no data signal the last report
    // stays (even the one saved at home before the ride), and was shown "for this area" up to
    // 3 hours on. Without a position there is nothing to compare it with, so it is kept.
    val near = latest == null || here == null || distanceMeters(latest.at, here) <= WEATHER_NEAR_M
    val report = latest?.takeIf { ageMs in 0 until WEATHER_TOO_OLD_MS && near }

    // The lines of words here take the room they need and the temperature gets what is left,
    // so a larger system font only pushed the temperature out of the tile (at the largest
    // settings it was gone). Text here never grows past the size the layouts were made for;
    // a smaller font setting still shrinks it.
    val density = LocalDensity.current
    val tileDensity = remember(density) { Density(density.density, min(density.fontScale, 1f)) }
    CompositionLocalProvider(LocalDensity provides tileDensity) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val w = maxWidth
            val h = maxHeight
            when {
                report != null -> WeatherReadout(
                    report = report,
                    units = units,
                    fahrenheit = fahrenheit,
                    // Only mentioned once it matters: the data is getting on, or the last refresh failed.
                    age = if (service.failed || ageMs >= WEATHER_AGEING_MS) weatherAgeText(ageMs) else null,
                    ageMs = ageMs,
                    w = w,
                    h = h,
                )
                service.loading -> ModuleMessage("Getting the weather…")
                service.failed -> WeatherProblem(
                    "Couldn't get the weather.",
                    "No weather. Tap to retry.",
                    compact = h < 110.dp || w < 150.dp,
                    onRetry = service::retry,
                )
                // The answer on show grew too old and nothing is fetching: no new position came in
                // (GPS indoors gives none). Saying "Getting the weather…" here was untrue, and left
                // no way to refresh by hand.
                latest != null && service.canRetry -> WeatherProblem(
                    "The weather is out of date.",
                    "Weather out of date. Tap to refresh.",
                    compact = h < 110.dp || w < 150.dp,
                    onRetry = service::retry,
                    action = "Refresh",
                )
                // Nothing yet, or no position to ask about: the first fresh reading starts a fetch.
                else -> ModuleMessage("Getting the weather…")
            }
        }
    }
}

/** Shown when there is nothing to show and trying again might help. [short] is the words for a small tile. */
@Composable
private fun WeatherProblem(text: String, short: String, compact: Boolean, onRetry: () -> Unit, action: String = "Retry") {
    if (!compact) {
        ModuleMessage(text, action = action, onAction = onRetry)
        return
    }
    // Too small for a separate button, so the whole tile is the button.
    Box(
        Modifier
            .fillMaxSize()
            .clickable(role = Role.Button, onClickLabel = "Try again", onClick = onRetry)
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = short,
            color = RideColors.Muted,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WeatherReadout(
    report: WeatherReport,
    units: UnitSystem,
    fahrenheit: Boolean,
    age: String?,
    ageMs: Long,
    w: Dp,
    h: Dp,
) {
    val temperature = temperatureIn(report.temperatureC, fahrenheit)
    val kind = weatherKind(report.code)
    val name = weatherName(report.code)
    // An answer can be shown for hours: the hours already over drop off the forecast.
    val nowMs = report.fetchedAtMs + ageMs
    val hours = report.hoursFrom(nowMs)
    val rain = weatherRain(report, hours, current = ageMs < WEATHER_NOW_FOR_MS)
    val wind = report.windMps?.let { units.speed(it.toFloat()) }
    val spoken = buildString {
        append("Weather: ${temperature.value} degrees ${if (fahrenheit) "Fahrenheit" else "Celsius"}")
        if (name.isNotEmpty()) append(", ${name.lowercase(Locale.US)}")
        if (rain != null) append(". ${rain.text}")
        if (wind != null) {
            append(". Wind ${wind.value} ${wind.unit}")
            report.windFromDeg?.let { append(" from the ${SenseWindNames[senseWindIndex(it)]}") }
        }
        if (age != null) append(". Last updated $age ago")
    }

    // Read out as the one sentence above, not again word by word.
    Box(Modifier.fillMaxSize().clearAndSetSemantics { contentDescription = spoken }) {
        when {
            h < 100.dp -> WeatherSmall(report, temperature, kind, rain, wind, age, wide = w >= 230.dp)
            h >= 230.dp && w >= 170.dp ->
                WeatherLarge(report, fahrenheit, temperature, kind, name, rain, wind, age, hours, nowMs, w, h)
            // Also a tile too tall for the medium layout but too narrow for the large one: in the
            // medium layout its temperature stayed as small as on a tile half its height.
            w < 160.dp || h >= 230.dp -> WeatherNarrow(report, temperature, kind, name, rain, wind, age, tall = h >= 170.dp)
            else -> WeatherMedium(report, temperature, kind, name, rain, wind, age, iconMax = w * 0.38f)
        }
    }
}

/** One row high: the sky and the temperature, plus rain and wind if the tile is wide. */
@Composable
private fun WeatherSmall(
    report: WeatherReport,
    temperature: Quantity,
    kind: WeatherKind,
    rain: WeatherRain?,
    wind: Quantity?,
    age: String?,
    wide: Boolean,
) {
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WeatherIcon(kind, report.isDay, Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true))
            if (wide) {
                WeatherTemperature(temperature, Modifier.fillMaxHeight(), showUnit = true)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    if (rain != null) WeatherRainFit(rain, 13)
                    if (wind != null) WeatherWind(wind, report.windFromDeg)
                }
            } else {
                WeatherTemperature(temperature, Modifier.weight(1f).fillMaxHeight(), showUnit = false)
            }
        }
        if (age != null) {
            // No room for words: an amber dot says "these numbers are not fresh".
            Box(Modifier.align(Alignment.TopStart).padding(6.dp).size(6.dp).background(RideColors.Warn, CircleShape))
        }
    }
}

/** The usual size, around three cells by two. */
@Composable
private fun WeatherMedium(
    report: WeatherReport,
    temperature: Quantity,
    kind: WeatherKind,
    name: String,
    rain: WeatherRain?,
    wind: Quantity?,
    age: String?,
    iconMax: Dp,
) {
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The caption in the tile's top left corner, where every other tile has it, with the
            // picture under it, so that the temperature beside them keeps the full height of both.
            Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                WeatherCaption(age, roomy = false)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    // Capped like the large tile's picture: filling the height of a squarish tile, it
                    // left the temperature beside it a sliver.
                    WeatherIcon(
                        kind,
                        report.isDay,
                        Modifier.heightIn(max = iconMax).fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true),
                    )
                }
            }
            WeatherTemperature(temperature, Modifier.weight(1f).fillMaxHeight(), showUnit = true)
        }
        WeatherName(name, 15)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                if (rain != null) WeatherRainFit(rain, 13)
            }
            if (wind != null) WeatherWind(wind, report.windFromDeg)
        }
    }
}

/** Two cells wide: everything stacked, with more of it the taller the tile is. */
@Composable
private fun WeatherNarrow(
    report: WeatherReport,
    temperature: Quantity,
    kind: WeatherKind,
    name: String,
    rain: WeatherRain?,
    wind: Quantity?,
    age: String?,
    tall: Boolean,
) {
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (tall) {
            WeatherCaption(age, roomy = false)
            WeatherIcon(kind, report.isDay, Modifier.size(52.dp))
            WeatherTemperature(temperature, Modifier.weight(1f).fillMaxWidth(), showUnit = true)
        } else {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WeatherIcon(kind, report.isDay, Modifier.size(42.dp))
                WeatherTemperature(temperature, Modifier.weight(1f).fillMaxHeight(), showUnit = false)
            }
        }
        WeatherName(name, 14)
        if (rain != null) WeatherRainLine(rain.brief, rain.level, 12)
        if (tall && wind != null) WeatherWind(wind, report.windFromDeg)
        if (!tall && age != null) ModuleLabel("$age old", color = RideColors.Warn)
    }
}

/** A big tile: everything above, plus how it feels and the next few hours. */
@Composable
private fun WeatherLarge(
    report: WeatherReport,
    fahrenheit: Boolean,
    temperature: Quantity,
    kind: WeatherKind,
    name: String,
    rain: WeatherRain?,
    wind: Quantity?,
    age: String?,
    hours: List<WeatherHour>,
    nowMs: Long,
    w: Dp,
    h: Dp,
) {
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        WeatherCaption(age, roomy = true)
        Row(
            Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WeatherIcon(kind, report.isDay, Modifier.size(minOf(h * 0.3f, w * 0.38f, 110.dp)))
            WeatherTemperature(temperature, Modifier.weight(1f).fillMaxHeight(), showUnit = true)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { WeatherName(name, 18) }
            if (wind != null) WeatherWind(wind, report.windFromDeg)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                if (rain != null) WeatherRainFit(rain, 14)
            }
            report.feelsLikeC?.let { feels ->
                Text(
                    text = "Feels ${temperatureIn(feels, fahrenheit).value}°",
                    color = RideColors.Muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                )
            }
        }
        if (hours.size >= 2) WeatherHours(hours, nowMs, report.isDay)
    }
}

/** The next few hours side by side: when, what the sky does, how likely rain is. */
@Composable
private fun WeatherHours(hours: List<WeatherHour>, nowMs: Long, isDay: Boolean) {
    val twentyFourHour = DateFormat.is24HourFormat(LocalContext.current)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(RideColors.Outline))
        Row(Modifier.fillMaxWidth()) {
            hours.take(4).forEachIndexed { index, hour ->
                val current = hour.startMs?.let { it <= nowMs } ?: (index == 0)
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    ModuleLabel(if (current) "Now" else weatherHourLabel(hour.hour, twentyFourHour))
                    // "Now" matches the big picture above; the hours after it have their own day or night.
                    WeatherIcon(weatherKind(hour.code), if (current) isDay else (hour.isDay ?: isDay), Modifier.size(22.dp))
                    Text(
                        text = hour.rainChance?.let { "$it%" } ?: "–",
                        color = weatherRainColor(weatherRainLevel(hour.rainChance ?: 0), quiet = RideColors.Muted),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = RideFonts.Display,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** "WEATHER", or how old the numbers are once that is worth knowing. */
@Composable
private fun WeatherCaption(age: String?, roomy: Boolean) {
    when {
        age == null -> ModuleLabel("Weather")
        roomy -> ModuleLabel("Weather · $age old", color = RideColors.Warn)
        else -> ModuleLabel("$age old", color = RideColors.Warn)
    }
}

/** The temperature as large as its box allows, with the C or F small beside it. */
@Composable
private fun WeatherTemperature(temperature: Quantity, modifier: Modifier, showUnit: Boolean) {
    // The unit stays at the number's top corner. Pinned to the box's top instead, it was left
    // on its own far above the number whenever the box is taller than the number (a squarish
    // or large tile, where the width sets the size).
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        Row(verticalAlignment = Alignment.Top) {
            FitText("${temperature.value}°", Modifier.weight(1f, fill = false), alignment = Alignment.CenterStart)
            if (showUnit) {
                Text(
                    text = temperature.unit.removePrefix("°"),
                    color = RideColors.Muted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = RideFonts.Display,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 2.dp, top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun WeatherName(name: String, size: Int) {
    if (name.isEmpty()) return
    Text(
        text = name,
        color = RideColors.OnSurface,
        fontSize = size.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * The rain in words: the whole sentence where it fits on its line, otherwise the brief one,
 * otherwise the shortest. The room depends on the phone's font and on what shares the line
 * (the temperature's digits, the wind), so the words are measured: guessed from the tile's
 * width, "Rain 60% within 3 h" was still cut to "Rain 60% withi…" on common sizes, and on a
 * 360 dp wide phone even the brief "Rain 60% in 3 h" lost its hours beside the wind.
 */
@Composable
private fun WeatherRainFit(rain: WeatherRain, size: Int) {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = size.sp, fontWeight = FontWeight.Medium))
    BoxWithConstraints {
        val room = constraints.maxWidth
        val text = remember(rain, room, style, measurer) {
            listOf(rain.text, rain.brief).firstOrNull {
                measurer.measure(it, style, maxLines = 1, softWrap = false).size.width <= room
            } ?: rain.short
        }
        WeatherRainLine(text, rain.level, size)
    }
}

@Composable
private fun WeatherRainLine(text: String, level: Int, size: Int) {
    Text(
        text = text,
        color = weatherRainColor(level, quiet = RideColors.Good),
        fontSize = size.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Wind speed with an arrow pointing the way the wind is blowing, north at the top. */
@Composable
private fun WeatherWind(speed: Quantity, fromDeg: Double?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (fromDeg != null) {
            // The service says where the wind comes from; the arrow shows where it is going.
            GlyphIcon(Glyph.Arrow, RideColors.Muted, Modifier.size(13.dp).rotate((fromDeg + 180.0).toFloat()))
        }
        Text(
            text = speed.value,
            color = RideColors.OnSurface,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = RideFonts.Display,
            maxLines = 1,
        )
        Text(text = speed.unit, color = RideColors.Muted, fontSize = 11.sp, maxLines = 1)
    }
}

private fun weatherRainLevel(chance: Int): Int = when {
    chance >= 50 -> 2
    chance >= 20 -> 1
    else -> 0
}

private fun weatherRainColor(level: Int, quiet: Color): Color = when (level) {
    2 -> RideColors.Danger
    1 -> RideColors.Warn
    else -> quiet
}

private fun weatherHourLabel(hour: Int?, twentyFourHour: Boolean): String = when {
    hour == null -> ""
    twentyFourHour -> String.format(Locale.US, "%02d:00", hour)
    hour == 0 -> "12 AM"
    hour < 12 -> "$hour AM"
    hour == 12 -> "12 PM"
    else -> "${hour - 12} PM"
}

internal fun weatherAgeMs(report: WeatherReport): Long = System.currentTimeMillis() - report.fetchedAtMs

private fun weatherAgeText(ageMs: Long): String {
    val minutes = (ageMs / 60_000L).coerceAtLeast(0L)
    return when {
        minutes < 1 -> "1 min"
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h"
    }
}

// ---------------------------------------------------------------------------
// What the numbers mean
// ---------------------------------------------------------------------------

internal data class WeatherHour(
    /** Hour of the day where the rider is, for its label. */
    val hour: Int?,
    /** When the hour begins, on the wall clock. */
    val startMs: Long?,
    val rainChance: Int?,
    val code: Int,
    /** Daylight as the hour begins; null when the service didn't say. */
    val isDay: Boolean? = null,
)

internal data class WeatherReport(
    /** The rounded position the service was asked about. */
    val at: GeoPoint,
    /** When the answer arrived, on the wall clock, because it has to make sense after a restart. */
    val fetchedAtMs: Long,
    val temperatureC: Double,
    val feelsLikeC: Double?,
    /** World Meteorological Organization weather code, or -1. */
    val code: Int,
    val isDay: Boolean,
    val windMps: Double?,
    /** Compass direction the wind blows from. */
    val windFromDeg: Double?,
    /** The strongest gusts expected now; null in answers saved before gusts were asked for. */
    val windGustMps: Double?,
    val precipitationMm: Double,
    /** The hour before the one it was fetched in first, then the ones after it. */
    val hours: List<WeatherHour>,
)

/** The hours not yet over at [nowMs], the current one first. */
private fun WeatherReport.hoursFrom(nowMs: Long): List<WeatherHour> =
    hours.filter { it.startMs == null || it.startMs + WEATHER_HOUR_MS > nowMs }

private enum class WeatherKind { CLEAR, PARTLY, CLOUD, FOG, DRIZZLE, RAIN, SNOW, THUNDER }

private fun weatherKind(code: Int): WeatherKind = when (code) {
    0, 1 -> WeatherKind.CLEAR
    2 -> WeatherKind.PARTLY
    45, 48 -> WeatherKind.FOG
    51, 53, 55, 56, 57 -> WeatherKind.DRIZZLE
    61, 63, 65, 66, 67, 80, 81, 82 -> WeatherKind.RAIN
    71, 73, 75, 77, 85, 86 -> WeatherKind.SNOW
    // Models that don't forecast hail give a strong storm as 97.
    95, 96, 97, 99 -> WeatherKind.THUNDER
    else -> WeatherKind.CLOUD
}

private fun weatherName(code: Int): String = when (code) {
    0 -> "Clear"
    1 -> "Mostly clear"
    2 -> "Partly cloudy"
    3 -> "Overcast"
    45, 48 -> "Fog"
    51, 53, 55 -> "Drizzle"
    56, 57 -> "Freezing drizzle"
    61 -> "Light rain"
    63 -> "Rain"
    65 -> "Heavy rain"
    66, 67 -> "Freezing rain"
    71 -> "Light snow"
    73 -> "Snow"
    75 -> "Heavy snow"
    77 -> "Snow grains"
    80 -> "Light showers"
    81 -> "Showers"
    82 -> "Heavy showers"
    85, 86 -> "Snow showers"
    95 -> "Thunderstorm"
    96, 99 -> "Thunderstorm, hail"
    97 -> "Heavy thunderstorm"
    else -> ""
}

/**
 * What a rider wants to know about rain, in a few words.
 * [level] is 0 for dry, 1 for "could well rain", 2 for "it is raining or probably will".
 * [brief] and [short] say the same in fewer words, for narrower lines; [short] leaves out
 * the word "Rain", which the colour of the line already says.
 */
private data class WeatherRain(val text: String, val brief: String, val level: Int, val short: String = brief)

/**
 * [hours] are the ones not yet over. [current] is false once the report is old
 * enough that what the sky was doing is no longer what it is doing "now".
 */
private fun weatherRain(report: WeatherReport, hours: List<WeatherHour>, current: Boolean): WeatherRain? {
    val now = weatherKind(report.code)
    val wet = now == WeatherKind.DRIZZLE || now == WeatherKind.RAIN || now == WeatherKind.SNOW || now == WeatherKind.THUNDER
    if (wet || report.precipitationMm >= 0.1) {
        val words = when (now) {
            WeatherKind.SNOW -> if (current) "Snowing now" else "Snow"
            WeatherKind.THUNDER -> if (current) "Storm now" else "Storms"
            else -> if (current) "Raining now" else "Rain"
        }
        return WeatherRain(words, words, 2)
    }
    val chances = hours.map { it.rainChance }
    if (chances.isEmpty() || chances.any { it == null }) {
        // No percentages from the service: fall back on what it expects the sky to do.
        if (hours.isEmpty()) return null
        val wetLater = hours.any {
            val later = weatherKind(it.code)
            later == WeatherKind.DRIZZLE || later == WeatherKind.RAIN || later == WeatherKind.SNOW || later == WeatherKind.THUNDER
        }
        return if (wetLater) WeatherRain("Rain likely soon", "Rain soon", 1) else WeatherRain("Dry for now", "Dry for now", 0)
    }
    val peak = chances.maxOf { it ?: 0 }
    if (peak < 20) return WeatherRain("Dry for now", "Dry for now", 0)
    // The hour with the highest chance ends this many hours from the start of the current one.
    val within = chances.indexOf(peak) + 1
    val text = if (within == 1) "Rain $peak% this hour" else "Rain $peak% within $within h"
    val short = if (within == 1) "$peak% now" else "$peak% in $within h"
    return WeatherRain(text, "Rain $peak% in $within h", weatherRainLevel(peak), short)
}

private fun parseWeather(body: String, at: GeoPoint, fetchedAtMs: Long): WeatherReport? = try {
    val root = JSONObject(body)
    val current = root.getJSONObject("current")
    // The hours come as local time where the rider is; this many seconds ahead of UTC.
    val utcOffsetS = root.optInt("utc_offset_seconds", 0)
    val hours = ArrayList<WeatherHour>()
    root.optJSONObject("hourly")?.let { hourly ->
        val times = hourly.optJSONArray("time")
        val chances = hourly.optJSONArray("precipitation_probability")
        val codes = hourly.optJSONArray("weather_code")
        val days = hourly.optJSONArray("is_day")
        for (i in 0 until (times?.length() ?: 0)) {
            val time = times?.optString(i)
            hours += WeatherHour(
                hour = weatherHourOfDay(time),
                startMs = weatherHourStart(time, utcOffsetS),
                rainChance = chances?.takeIf { i < it.length() && !it.isNull(i) }?.optInt(i),
                code = codes?.takeIf { i < it.length() && !it.isNull(i) }?.optInt(i, -1) ?: -1,
                // Day or night is given for the moment itself, so the hour's start is the time before.
                isDay = days?.takeIf { i in 1..it.length() && !it.isNull(i - 1) }?.optInt(i - 1)?.let { it != 0 },
            )
        }
    }
    WeatherReport(
        at = at,
        fetchedAtMs = fetchedAtMs,
        temperatureC = current.getDouble("temperature_2m"),
        feelsLikeC = current.weatherNumber("apparent_temperature"),
        code = if (current.isNull("weather_code")) -1 else current.optInt("weather_code", -1),
        isDay = current.optInt("is_day", 1) != 0,
        windMps = current.weatherNumber("wind_speed_10m"),
        windFromDeg = current.weatherNumber("wind_direction_10m"),
        windGustMps = current.weatherNumber("wind_gusts_10m"),
        precipitationMm = current.weatherNumber("precipitation") ?: 0.0,
        hours = hours,
    )
} catch (_: JSONException) {
    null
}

/**
 * The service gives the rain of the hour up to each of its times: "2026-12-05T20:00" holds
 * the chance of rain from 19:00 to 20:00. This is when that hour begins, on the wall clock,
 * for a [time] in local time [utcOffsetS] seconds ahead of UTC.
 */
internal fun weatherHourStart(time: String?, utcOffsetS: Int): Long? {
    if (time.isNullOrEmpty()) return null
    return try {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        format.parse(time)?.time?.minus(utcOffsetS * 1000L + WEATHER_HOUR_MS)
    } catch (_: ParseException) {
        null
    }
}

/** The hour of the day where the rider is that [weatherHourStart] gives the start of: 19 for "2026-12-05T20:00". */
internal fun weatherHourOfDay(time: String?): Int? =
    time?.substringAfter('T', "")?.take(2)?.toIntOrNull()?.let { (it + 23) % 24 }

private fun JSONObject.weatherNumber(name: String): Double? =
    if (isNull(name)) null else optDouble(name).takeIf { !it.isNaN() }

private fun weatherRound(degrees: Double): Double = Math.round(degrees * 100.0) / 100.0

/** Asks Open-Meteo about [at]. Blocks, so call it off the main thread. Throws when it can't get an answer. */
private fun weatherDownload(at: GeoPoint): String {
    val url = URL(String.format(Locale.US, "%s?latitude=%.2f&longitude=%.2f&%s", WEATHER_ENDPOINT, at.lat, at.lon, WEATHER_QUERY))
    val connection = url.openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.setRequestProperty("User-Agent", "RideDeck/1.0 (Android)")
        connection.setRequestProperty("Accept", "application/json")
        val status = connection.responseCode
        if (status != HttpURLConnection.HTTP_OK) throw IOException("Weather service answered $status")
        return connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

/**
 * Fetches the weather and remembers the last answer, so the tile has
 * something to show at once after a restart or without a signal. One of these
 * lives for as long as the app's screen does, however often the tile comes and goes.
 */
internal class WeatherService(context: Context, private val scope: CoroutineScope) {

    private val prefs = context.getSharedPreferences(WEATHER_PREFS, Context.MODE_PRIVATE)

    var report: WeatherReport? by mutableStateOf(saved())
        private set

    var loading: Boolean by mutableStateOf(false)
        private set

    /** True when the newest attempt failed, so anything on show comes from an earlier one. */
    var failed: Boolean by mutableStateOf(false)
        private set

    private var lastAttemptAt = 0L // on the elapsedRealtime clock; 0 means never
    private var lastPoint: GeoPoint? = null

    /** True when [retry] has a position to ask about. */
    val canRetry: Boolean get() = lastPoint != null

    /**
     * Tells the service where the rider is, from a GPS reading. A reading this old says where the
     * rider was, not where they are: the location kept from before the app went to the background
     * was offered again on return, and fetched the weather of a place left hours ago as if it were
     * fresh, holding back the right fetch for a minute. A few minutes still covers tunnels and stops.
     */
    fun onPosition(fix: Fix) {
        if (fix.ageMs > WEATHER_FIX_FRESH_MS) return
        onPosition(fix.point)
    }

    /** Tells the service where the rider is. It fetches only when the weather it has is old or from elsewhere. */
    private fun onPosition(point: GeoPoint) {
        lastPoint = point
        if (loading) return
        if (lastAttemptAt != 0L && SystemClock.elapsedRealtime() - lastAttemptAt < WEATHER_ATTEMPT_GAP_MS) return
        val current = report
        val due = current == null ||
            weatherAgeMs(current) !in 0..WEATHER_REFRESH_MS ||
            distanceMeters(current.at, point) > WEATHER_REFRESH_M
        if (due) fetch(point)
    }

    /** The rider asked to try again. */
    fun retry() {
        val point = lastPoint ?: return
        if (loading) return
        if (lastAttemptAt != 0L && SystemClock.elapsedRealtime() - lastAttemptAt < WEATHER_RETRY_GAP_MS) return
        fetch(point)
    }

    private fun fetch(point: GeoPoint) {
        // Two decimal places is about a kilometre: plenty for weather, and the
        // rider's exact position never leaves the phone.
        val at = GeoPoint(weatherRound(point.lat), weatherRound(point.lon))
        loading = true
        lastAttemptAt = SystemClock.elapsedRealtime()
        scope.launch {
            val body = withContext(Dispatchers.IO) {
                try {
                    weatherDownload(at)
                } catch (_: Exception) {
                    null
                }
            }
            val fetchedAt = System.currentTimeMillis()
            val fresh = body?.let { parseWeather(it, at, fetchedAt) }
            if (fresh != null) {
                report = fresh
                failed = false
                prefs.edit {
                    putString(WEATHER_KEY_BODY, body)
                    putLong(WEATHER_KEY_AT, fetchedAt)
                    putString(WEATHER_KEY_LAT, at.lat.toString())
                    putString(WEATHER_KEY_LON, at.lon.toString())
                }
            } else {
                failed = true
            }
            loading = false
        }
    }

    private fun saved(): WeatherReport? = try {
        val body = prefs.getString(WEATHER_KEY_BODY, null)
        val lat = prefs.getString(WEATHER_KEY_LAT, null)?.toDoubleOrNull()
        val lon = prefs.getString(WEATHER_KEY_LON, null)?.toDoubleOrNull()
        if (body == null || lat == null || lon == null) null
        else parseWeather(body, GeoPoint(lat, lon), prefs.getLong(WEATHER_KEY_AT, 0L))
    } catch (_: Exception) {
        null
    }
}

// ---------------------------------------------------------------------------
// The sky, drawn
// ---------------------------------------------------------------------------

/** A small picture of the weather, drawn in code. Colours assume it sits on a tile. */
@Composable
private fun WeatherIcon(kind: WeatherKind, isDay: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val s = min(size.width, size.height)
        translate((size.width - s) / 2f, (size.height - s) / 2f) {
            when (kind) {
                WeatherKind.CLEAR ->
                    if (isDay) weatherSun(s, 0.5f, 0.5f, 0.19f) else weatherMoon(s, 0.5f, 0.5f, 0.3f)
                WeatherKind.PARTLY -> {
                    if (isDay) weatherSun(s, 0.36f, 0.36f, 0.14f) else weatherMoon(s, 0.36f, 0.34f, 0.2f)
                    // A rim in the tile's own colour keeps the cloud from merging with what is behind it.
                    weatherCloud(s, 0.20f, 0.24f, 0.78f, RideColors.Surface, grow = 0.035f)
                    weatherCloud(s, 0.20f, 0.24f, 0.78f, RideColors.OnSurface)
                }
                WeatherKind.CLOUD -> weatherCloud(s, 0f, 0.01f, 1f, RideColors.Muted)
                WeatherKind.FOG -> {
                    weatherBar(s, 0.22f, 0.78f, 0.28f)
                    weatherBar(s, 0.12f, 0.70f, 0.44f)
                    weatherBar(s, 0.30f, 0.88f, 0.60f)
                    weatherBar(s, 0.20f, 0.66f, 0.76f)
                }
                WeatherKind.DRIZZLE -> {
                    weatherCloud(s, 0.075f, -0.10f, 0.85f, RideColors.Muted)
                    weatherDrop(s, 0.38f, 0.66f, 0.76f)
                    weatherDrop(s, 0.62f, 0.66f, 0.76f)
                    weatherDrop(s, 0.50f, 0.82f, 0.92f)
                }
                WeatherKind.RAIN -> {
                    weatherCloud(s, 0.075f, -0.10f, 0.85f, RideColors.Muted)
                    weatherDrop(s, 0.34f, 0.66f, 0.90f)
                    weatherDrop(s, 0.52f, 0.66f, 0.90f)
                    weatherDrop(s, 0.70f, 0.66f, 0.90f)
                }
                WeatherKind.SNOW -> {
                    weatherCloud(s, 0.075f, -0.10f, 0.85f, RideColors.Muted)
                    for ((x, y) in listOf(0.34f to 0.70f, 0.52f to 0.76f, 0.70f to 0.70f, 0.43f to 0.89f, 0.61f to 0.91f)) {
                        drawCircle(RideColors.OnSurface, 0.04f * s, Offset(x * s, y * s))
                    }
                }
                WeatherKind.THUNDER -> {
                    weatherCloud(s, 0.075f, -0.10f, 0.85f, RideColors.Muted)
                    val bolt = Path().apply {
                        moveTo(0.56f * s, 0.50f * s)
                        lineTo(0.40f * s, 0.74f * s)
                        lineTo(0.51f * s, 0.74f * s)
                        lineTo(0.44f * s, 0.97f * s)
                        lineTo(0.67f * s, 0.66f * s)
                        lineTo(0.55f * s, 0.66f * s)
                        lineTo(0.63f * s, 0.50f * s)
                        close()
                    }
                    drawPath(bolt, RideColors.Warn)
                }
            }
        }
    }
}

// The helpers below draw in a square of side [s]; positions are fractions of it.

private fun DrawScope.weatherSun(s: Float, cx: Float, cy: Float, r: Float) {
    drawCircle(RideColors.Warn, r * s, Offset(cx * s, cy * s))
    for (ray in 0 until 8) {
        val angle = Math.toRadians(ray * 45.0)
        val dx = cos(angle).toFloat()
        val dy = sin(angle).toFloat()
        drawLine(
            color = RideColors.Warn,
            start = Offset((cx + dx * r * 1.5f) * s, (cy + dy * r * 1.5f) * s),
            end = Offset((cx + dx * r * 2.0f) * s, (cy + dy * r * 2.0f) * s),
            strokeWidth = r * 0.36f * s,
            cap = StrokeCap.Round,
        )
    }
}

private fun DrawScope.weatherMoon(s: Float, cx: Float, cy: Float, r: Float) {
    val disc = Path().apply { addOval(Rect(center = Offset(cx * s, cy * s), radius = r * s)) }
    val bite = Path().apply {
        addOval(Rect(center = Offset((cx + r * 0.45f) * s, (cy - r * 0.35f) * s), radius = r * 0.85f * s))
    }
    drawPath(Path.combine(PathOperation.Difference, disc, bite), RideColors.OnSurface)
}

/** A cloud: three overlapping puffs on a flat base. [k] scales it, [dx] and [dy] move it, [grow] fattens it. */
private fun DrawScope.weatherCloud(s: Float, dx: Float, dy: Float, k: Float, color: Color, grow: Float = 0f) {
    fun x(v: Float) = (v * k + dx) * s
    fun y(v: Float) = (v * k + dy) * s
    val extra = grow * s
    drawCircle(color, 0.17f * k * s + extra, Offset(x(0.33f), y(0.58f)))
    drawCircle(color, 0.22f * k * s + extra, Offset(x(0.52f), y(0.45f)))
    drawCircle(color, 0.16f * k * s + extra, Offset(x(0.70f), y(0.58f)))
    drawRoundRect(
        color = color,
        topLeft = Offset(x(0.18f) - extra, y(0.56f) - extra),
        size = Size(0.68f * k * s + 2 * extra, 0.19f * k * s + 2 * extra),
        cornerRadius = CornerRadius(0.095f * k * s + extra),
    )
}

/** One slanted raindrop falling from [top] to [bottom]. */
private fun DrawScope.weatherDrop(s: Float, x: Float, top: Float, bottom: Float) {
    drawLine(
        color = RideColors.Accent,
        start = Offset((x + 0.03f) * s, top * s),
        end = Offset((x - 0.03f) * s, bottom * s),
        strokeWidth = 0.065f * s,
        cap = StrokeCap.Round,
    )
}

/** One layer of fog. */
private fun DrawScope.weatherBar(s: Float, from: Float, to: Float, y: Float) {
    drawLine(
        color = RideColors.Muted,
        start = Offset(from * s, y * s),
        end = Offset(to * s, y * s),
        strokeWidth = 0.075f * s,
        cap = StrokeCap.Round,
    )
}
