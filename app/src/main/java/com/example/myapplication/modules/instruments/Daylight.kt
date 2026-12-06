package com.example.myapplication.modules.instruments

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.Sun
import com.example.myapplication.core.SunPosition
import com.example.myapplication.modules.DetailLine
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.ModuleMessage
import com.example.myapplication.ui.RideColors
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Lower than this, the tile is the countdown and its caption alone. */
private val DAYLIGHT_ROWS_FROM = 100.dp

/** From this size the day's sun curve fits underneath. */
private val DAYLIGHT_CURVE_FROM_HEIGHT = 180.dp
private val DAYLIGHT_CURVE_FROM_WIDTH = 220.dp

/** Under this long to sunset or dark, the countdown turns amber. */
private const val DAYLIGHT_SOON_MS = 30 * 60_000L

/** Glare: the sun at most this high... */
private const val GLARE_MAX_DEG = 15.0

/** ...and within this angle of straight ahead (or straight behind). */
private const val GLARE_CONE_DEG = 30.0

/** Faster than this, the direction the GPS reports is the direction the bike is going. */
private const val GLARE_FROM_MPS = 4.2

/** A glare warning must hold this long before it shows, and be gone this long before it goes. */
private const val GLARE_ON_MS = 5_000L
private const val GLARE_OFF_MS = 10_000L

internal enum class Glare(val word: String, val short: String, val sentence: String) {
    AHEAD("Low sun ahead", "Ahead", "Low sun ahead. You may be dazzled."),
    BEHIND("Sun behind you", "Behind", "Low sun behind you. Drivers coming towards you are dazzled and may not see you."),
}

/** What the tile shows for one minute at one place. */
internal class DaylightView(
    val caption: String,
    val value: String,
    val valueColor: Color,
    /** Clock times under the reading; they share a line when it is wide enough. */
    val details: List<String>,
    val spoken: String,
)

/**
 * How long the daylight lasts: the time to sunset and to dark, or when the
 * sun comes up. Warns of low sun straight ahead, and of low sun behind, when
 * drivers coming the other way are the ones dazzled. Worked out on the phone.
 */
@Composable
fun DaylightModule(services: RideServices, modifier: Modifier = Modifier) {
    val location = rideLocation(services)
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val tick by senseClock(30_000L)
    // The rider's own 12 or 24 hour habit, in the phone's time zone. Changing either is no
    // configuration change, and the zone changes by itself as the rider crosses into another,
    // so both are keys: looked at only every ten minutes, times stayed in the old zone as long.
    val clock = remember(configuration, DateFormat.is24HourFormat(context), TimeZone.getDefault().id) {
        DateFormat.getTimeFormat(context)
    }
    val glareFilter = remember { GlareFilter() }

    val fix = location.fix
    if (fix == null) {
        ModuleMessage(
            text = location.signal.sentence ?: "Waiting for GPS…",
            modifier = modifier,
            action = location.signal.action,
            onAction = location.resolve,
        )
        return
    }
    // Sun times barely move with a kilometre or a minute: worked out again only when either changes.
    val lat = (fix.point.lat * 100).roundToInt() / 100.0
    val lon = (fix.point.lon * 100).roundToInt() / 100.0
    val minute = System.currentTimeMillis() / 60_000L
    val view = remember(minute, lat, lon, clock, tick / 60_000L) {
        daylightView(System.currentTimeMillis(), lat, lon) { clock.format(Date(it)) }
    }

    // The day's curve, for the largest tiles; it changes with the date and the place, not the minute.
    // Looked at every quarter of an hour rather than every hour, so that it starts the new day at
    // midnight also where the clock is half or three quarters of an hour off UTC (India, Nepal).
    val curve = remember(lat, lon, minute / 15) { SunCurve(lat, lon) }

    val live = location.signal == RideSignal.OK
    val speed = fix.speedMps ?: 0f
    val heading = fix.bearingDeg
    val candidate = if (live && speed >= GLARE_FROM_MPS && heading != null) {
        glareFor(Sun.position(System.currentTimeMillis(), fix.point.lat, fix.point.lon), heading.toDouble())
    } else {
        null
    }
    if (!live) glareFilter.reset()
    val glare = glareFilter.update(candidate, fix.elapsedRealtimeMs)
    val spoken = listOfNotNull(view.spoken, glare?.sentence).joinToString(" ")

    // The caption and the clock times under the reading take the room they need and the reading
    // gets what is left, so a larger system font (up to 200% on Android 14) squeezed the countdown
    // on a two-row tile to a clipped sliver. Text here never grows past the size the layout was
    // made for (a smaller font setting still shrinks it).
    val density = LocalDensity.current
    val tileDensity = remember(density) { Density(density.density, min(density.fontScale, 1f)) }
    RideTile {
        CompositionLocalProvider(LocalDensity provides tileDensity) {
            BoxWithConstraints(
                modifier
                    .fillMaxSize()
                    .then(
                        if (location.signal.needsRider) {
                            Modifier.clickable(role = Role.Button, onClickLabel = location.signal.action, onClick = location.resolve)
                        } else {
                            Modifier
                        },
                    )
                    .clearAndSetSemantics { contentDescription = spoken },
            ) {
                when {
                    maxHeight < DAYLIGHT_ROWS_FROM -> DaylightStrip(view, glare)
                    maxHeight >= DAYLIGHT_CURVE_FROM_HEIGHT && maxWidth >= DAYLIGHT_CURVE_FROM_WIDTH ->
                        DaylightPanel(view, glare, curve = curve, nowMs = minute * 60_000L)
                    else -> DaylightPanel(view, glare, curve = null, nowMs = minute * 60_000L)
                }
            }
        }
    }
}

internal fun daylightView(now: Long, lat: Double, lon: Double, time: (Long) -> String): DaylightView {
    val sun = Sun.position(now, lat, lon)
    fun next(deg: Double, rising: Boolean) = Sun.nextCrossing(now, lat, lon, deg, rising)

    if (sun.elevationDeg > Sun.SUNRISE_DEG) {
        val sunset = next(Sun.SUNRISE_DEG, rising = false)
            ?: return DaylightView("Sun", "Up all day", RideColors.OnSurface, emptyList(), "The sun doesn't set today.")
        // Dark only if it comes before the sun is back, as at dusk below. On the first night of the
        // season that the sun doesn't get 6° under the horizon, the next dark is the night after,
        // and the afternoon said "Dark 01:08" for a dark that was a day away.
        val afterSunset = Sun.nextCrossing(sunset, lat, lon, Sun.SUNRISE_DEG, rising = true)
        val dark = next(Sun.CIVIL_DEG, rising = false)?.takeIf { afterSunset == null || it < afterSunset }
        val left = sunset - now
        return DaylightView(
            caption = "Sunset in",
            value = countdown(left),
            valueColor = if (left < DAYLIGHT_SOON_MS) RideColors.Warn else RideColors.OnSurface,
            details = listOfNotNull("Sunset ${time(sunset)}", dark?.let { "Dark ${time(it)}" }),
            spoken = "Sunset in ${spokenDuration(left)}, at ${time(sunset)}." + (dark?.let { " Dark at ${time(it)}." } ?: ""),
        )
    }
    if (sun.elevationDeg > Sun.CIVIL_DEG) {
        val rising = Sun.position(now + 5 * 60_000L, lat, lon).elevationDeg > sun.elevationDeg
        val sunrise = next(Sun.SUNRISE_DEG, rising = true)
        // Dusk counts down to dark only when dark comes before the sun is back. Far north in summer
        // the sun never gets 6° under the horizon, and that dusk said "Dark in 0 min" till midnight;
        // in a polar winter the sun climbs into twilight and sinks again without rising, and that
        // morning said "Sunrise in 0 min" with the time now as the sunrise.
        val dark = next(Sun.CIVIL_DEG, rising = false)?.takeIf { sunrise == null || it < sunrise }
        if (dark != null) {
            return DaylightView(
                caption = "Dark in",
                value = countdown(dark - now),
                valueColor = RideColors.Warn,
                details = listOfNotNull("Lights on", sunrise?.let { "Sunrise ${time(it)}" }),
                spoken = "The sun has set. Dark in ${spokenDuration(dark - now)}.",
            )
        }
        if (sunrise != null) {
            val sunset = Sun.nextCrossing(sunrise, lat, lon, Sun.SUNRISE_DEG, rising = false)
            return DaylightView(
                caption = "Sunrise in",
                value = countdown(sunrise - now),
                valueColor = RideColors.OnSurface,
                details = listOfNotNull("Sunrise ${time(sunrise)}", sunset?.let { "Sunset ${time(it)}" }),
                spoken = (if (rising) "Dawn." else "It won't get dark tonight.") +
                    " Sunrise in ${spokenDuration(sunrise - now)}, at ${time(sunrise)}.",
            )
        }
        // Twilight for days on end, close to a pole: told below as a day the sun doesn't rise.
    }
    val sunrise = next(Sun.SUNRISE_DEG, rising = true)
        ?: return DaylightView("Sun", "Down all day", RideColors.Muted, emptyList(), "The sun doesn't rise today.")
    val firstLight = next(Sun.CIVIL_DEG, rising = true)
    return DaylightView(
        caption = "Sunrise",
        value = time(sunrise),
        valueColor = RideColors.OnSurface,
        details = listOfNotNull(firstLight?.let { "First light ${time(it)}" }, "in ${countdown(sunrise - now)}"),
        spoken = "Night. Sunrise at ${time(sunrise)}, in ${spokenDuration(sunrise - now)}.",
    )
}

/** "1h 42m" or "42 min", rounded up so it never says "0 min" too early. */
private fun countdown(ms: Long): String {
    val minutes = ((ms + 59_999L) / 60_000L).coerceAtLeast(0L)
    val hours = minutes / 60
    return if (hours > 0) "${hours}h ${(minutes % 60).toString().padStart(2, '0')}m" else "$minutes min"
}

private fun spokenDuration(ms: Long): String {
    val minutes = ((ms + 59_999L) / 60_000L).coerceAtLeast(0L)
    val hours = minutes / 60
    val rest = minutes % 60
    val restWords = if (rest == 1L) "1 minute" else "$rest minutes"
    return when {
        hours == 0L -> restWords
        rest == 0L -> if (hours == 1L) "1 hour" else "$hours hours"
        else -> "${if (hours == 1L) "1 hour" else "$hours hours"} $restWords"
    }
}

private fun glareFor(sun: SunPosition, headingDeg: Double): Glare? {
    if (sun.elevationDeg < -0.5 || sun.elevationDeg > GLARE_MAX_DEG) return null
    val off = abs(((sun.azimuthDeg - headingDeg) % 360.0 + 540.0) % 360.0 - 180.0)
    return when {
        off <= GLARE_CONE_DEG -> Glare.AHEAD
        off >= 180.0 - GLARE_CONE_DEG -> Glare.BEHIND
        else -> null
    }
}

/** Shows a glare warning only once it has held for a few seconds, so a bend in the road doesn't flash it. */
internal class GlareFilter {
    private var shown: Glare? = null
    private var pending: Glare? = null
    private var pendingSince = 0L

    fun reset() {
        shown = null
        pending = null
    }

    fun update(candidate: Glare?, timeMs: Long): Glare? {
        if (candidate == shown) {
            // Its start time goes too: kept, a later change counted from this old start and
            // skipped its wait, so after one short bend the warning went out at every next one.
            pending = null
            pendingSince = 0L
            return shown
        }
        if (candidate != pending || pendingSince == 0L) {
            pending = candidate
            pendingSince = timeMs
        }
        if (timeMs - pendingSince >= if (candidate == null) GLARE_OFF_MS else GLARE_ON_MS) {
            shown = candidate
            pending = null
            pendingSince = 0L
        }
        return shown
    }
}

/** One row: the caption over the countdown; low sun takes over the caption in amber. */
@Composable
private fun DaylightStrip(view: DaylightView, glare: Glare?) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (glare != null) {
            ModuleLabel("Low sun", color = RideColors.Warn)
            FitText(glare.short, Modifier.weight(1f).fillMaxWidth(), color = RideColors.Warn, alignment = Alignment.CenterStart)
        } else {
            ModuleLabel(view.caption)
            FitText(view.value, Modifier.weight(1f).fillMaxWidth(), color = view.valueColor, alignment = Alignment.CenterStart)
        }
    }
}

@Composable
private fun DaylightPanel(view: DaylightView, glare: Glare?, curve: SunCurve?, nowMs: Long) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        DaylightHeader(view.caption, glare)
        FitText(
            text = view.value,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            color = view.valueColor,
            maxSize = 64.sp,
            alignment = Alignment.CenterStart,
        )
        DetailLine(view.details, Modifier.fillMaxWidth())
        if (curve != null) {
            Spacer(Modifier.height(8.dp))
            SunCurveView(curve, nowMs, Modifier.fillMaxWidth().weight(1f))
        }
    }
}

/** Room kept between the caption and the low-sun warning when they share a line. */
private val DAYLIGHT_HEADER_GAP = 8.dp

/**
 * The caption, and the low-sun warning beside it when both fit whole, or under it when
 * they don't. In one row the warning took all the room and left the caption nothing, so
 * on a two-column tile the rider saw a bare "1h 42m" just when the sun was low and the
 * sunset mattered most.
 */
@Composable
private fun DaylightHeader(caption: String, glare: Glare?) {
    if (glare == null) {
        ModuleLabel(caption)
        return
    }
    Layout(
        content = {
            ModuleLabel(caption)
            ModuleLabel(glare.word, color = RideColors.Warn)
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val captionText = measurables[0].measure(loose)
        val glareText = measurables[1].measure(loose)
        val width = constraints.maxWidth
        if (captionText.width + DAYLIGHT_HEADER_GAP.roundToPx() + glareText.width <= width) {
            val height = max(captionText.height, glareText.height)
            layout(width, constraints.constrainHeight(height)) {
                captionText.placeRelative(0, (height - captionText.height) / 2)
                glareText.placeRelative(width - glareText.width, (height - glareText.height) / 2)
            }
        } else {
            layout(width, constraints.constrainHeight(captionText.height + glareText.height)) {
                captionText.placeRelative(0, 0)
                glareText.placeRelative(0, captionText.height)
            }
        }
    }
}

/** The sun's height through the rider's local day, every quarter of an hour. */
private class SunCurve(lat: Double, lon: Double) {
    val dayStartMs: Long
    val elevations: DoubleArray

    init {
        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        dayStartMs = calendar.timeInMillis
        elevations = DoubleArray(POINTS) { i -> Sun.position(dayStartMs + i * STEP_MS, lat, lon).elevationDeg }
    }

    companion object {
        const val POINTS = 97
        const val STEP_MS = 15 * 60_000L
    }
}

/**
 * The day drawn as the sun's path: above the horizon line in amber, below it
 * faint, with a dot for now ([nowMs]). Shows at a glance how much of the day is left.
 * The time comes in from outside: read in here, it stood still for as long as
 * Compose skipped this unchanged curve, so a parked bike's dot lagged up to an hour.
 */
@Composable
private fun SunCurveView(curve: SunCurve, nowMs: Long, modifier: Modifier) {
    Canvas(modifier) {
        val highest = max(curve.elevations.max(), 10.0)
        val lowest = curve.elevations.min().coerceAtMost(-10.0)
        val horizon = size.height * 0.62f
        val up = (horizon - 4.dp.toPx()) / highest.toFloat()
        val down = (size.height - horizon - 2.dp.toPx()) / (-lowest).toFloat()
        fun y(elevation: Double): Float = if (elevation >= 0) horizon - elevation.toFloat() * up else horizon - elevation.toFloat() * down
        fun x(index: Int): Float = size.width * index / (SunCurve.POINTS - 1)

        drawLine(RideColors.Outline, Offset(0f, horizon), Offset(size.width, horizon), strokeWidth = 1.dp.toPx())

        val day = Path()
        val night = Path()
        for (i in 0 until SunCurve.POINTS) {
            val point = Offset(x(i), y(curve.elevations[i]))
            if (i == 0) {
                day.moveTo(point.x, point.y)
                night.moveTo(point.x, point.y)
            } else {
                day.lineTo(point.x, point.y)
                night.lineTo(point.x, point.y)
            }
        }
        // Below the horizon dashed and faint, above it solid and warm: drawn twice, clipped by height.
        drawPath(
            night,
            RideColors.Muted.copy(alpha = 0.5f),
            style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))),
        )
        clipRect(0f, 0f, size.width, horizon) {
            drawPath(day, RideColors.Warn, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
        }

        val fraction = ((nowMs - curve.dayStartMs).toDouble() / (SunCurve.STEP_MS * (SunCurve.POINTS - 1))).coerceIn(0.0, 1.0)
        val position = fraction * (SunCurve.POINTS - 1)
        val index = position.toInt().coerceAtMost(SunCurve.POINTS - 2)
        val elevation = curve.elevations[index] + (curve.elevations[index + 1] - curve.elevations[index]) * (position - index)
        val dot = Offset((size.width * fraction).toFloat(), y(elevation))
        if (elevation >= 0) {
            drawCircle(RideColors.Warn.copy(alpha = 0.25f), radius = 9.dp.toPx(), center = dot)
            drawCircle(RideColors.Warn, radius = 5.dp.toPx(), center = dot)
        } else {
            drawCircle(RideColors.Muted, radius = 4.dp.toPx(), center = dot, style = Stroke(width = 1.5.dp.toPx()))
        }
    }
}
