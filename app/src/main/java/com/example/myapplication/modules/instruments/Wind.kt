package com.example.myapplication.modules.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.distanceMeters
import com.example.myapplication.core.speed
import com.example.myapplication.modules.DetailLine
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.ModuleMessage
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Lower than this, the tile is one reading and its caption. */
private val WIND_ROWS_FROM = 100.dp

/** Faster than this, the GPS direction is the bike's heading and the wind can be split into head and cross... */
private const val WIND_HEADING_FROM_MPS = 4.2

/**
 * ...and once split, it stays split down to this (about 10 km/h). With one speed for both, riding
 * at about 15 km/h in slow traffic flipped the whole tile back and forth every few seconds.
 */
private const val WIND_HEADING_UNTIL_MPS = 2.8

/**
 * Lower than this under the rose, the small lines share one line, or the later one is left out.
 * Stacked, they squeezed the reading above them to a sliver on a two-by-two tile.
 */
private val WIND_STACK_FROM = 60.dp

/** Narrower than this, a reading leaves out its unit, as the weather tile does: beside it, the number shrank to the unit's size. */
private val WIND_UNIT_FROM = 60.dp

/** From this age the tile says how old its wind is, as the weather tile does. */
private const val WIND_AGEING_MS = 20 * 60_000L

/** Side gusts from here make a bike work to hold its line (about 30 km/h)... */
private const val WIND_SIDE_WARN_MPS = 8.3

/** ...and from here they can push it across a lane (about 50 km/h). */
private const val WIND_SIDE_DANGER_MPS = 13.9

/**
 * Wind fetched further away than this is from somewhere else. The report's place is rounded to
 * about a kilometre and a refresh is asked for from 5 km on, so this leaves room for a few failed ones.
 */
private const val WIND_NEAR_M = 25_000.0

/** Below this the wind is too light to be worth splitting up. */
private const val WIND_CALM_MPS = 1.0

/** The wind as it meets the bike. */
internal class WindView(
    /** The wind's speed, its gusts, and the direction it comes from, as forecast for here. */
    val speedMps: Double,
    val gustMps: Double?,
    val fromDeg: Double,
    /** The direction it comes from compared with the way the bike goes (0 is head-on), or null when not moving. */
    val relativeDeg: Double?,
    /** Positive into the rider's face, negative from behind. */
    val headMps: Double?,
    /** How hard it pushes sideways, the gusts included; null when not moving. */
    val sideMps: Double?,
    val sideGustMps: Double?,
    /** "left" or "right": where the side wind comes from. */
    val sideFrom: String?,
) {
    val sideColor: Color
        get() {
            val worst = sideGustMps ?: sideMps ?: return RideColors.OnSurface
            return when {
                worst >= WIND_SIDE_DANGER_MPS -> RideColors.Danger
                worst >= WIND_SIDE_WARN_MPS -> RideColors.Warn
                else -> RideColors.OnSurface
            }
        }
}

/**
 * The wind on the bike: how hard it pushes sideways and whether it is in the
 * rider's face, from the forecast wind (Open-Meteo, shared with the weather
 * tile) and the direction the bike is going. Gusts are what move a bike across
 * a lane, so they are what turns the tile amber or red.
 */
@Composable
fun WindModule(services: RideServices, modifier: Modifier = Modifier) {
    val weather = remember(services) { services.service { WeatherService(services.appContext, services.scope) } }
    val location = rideLocation(services)
    val units = services.settings.units
    val fix = location.fix
    // The Fix, not its point: the service skips a reading kept from hours ago (from before the
    // app went to the background) instead of fetching the weather of a place long left.
    if (fix != null) SideEffect { weather.onPosition(fix) }

    // Looked at twice a minute, so that wind too old to show is dropped on time, and a refresh is
    // asked for, even while no new position comes in (no signal indoors, or location not allowed).
    val tick by senseClock(30_000L)
    val latest = weather.report
    val ageMs = remember(tick, latest) { latest?.let { weatherAgeMs(it) } ?: 0L }
    // Wind from somewhere the rider has left is not the wind on the bike. With no data signal the
    // last report stays (even the one saved at home before the ride), and it was split against the
    // heading here, colouring a crosswind that wasn't there. Without a fix there is nothing to split
    // it against, so it is kept.
    val near = latest == null || fix == null || distanceMeters(latest.at, fix.point) <= WIND_NEAR_M
    val report = latest?.takeIf { ageMs in 0 until WEATHER_TOO_OLD_MS && near }
    val windMps = report?.windMps
    val fromDeg = report?.windFromDeg
    val split = remember { booleanArrayOf(false) }

    // The captions, unit and small lines sit in rows of a set size, with the reading filling what
    // is left. A larger system font (up to 200% on Android 14) squeezed the reading to nothing on
    // the usual tile sizes, so text here never grows past the size the layout was made for (a
    // smaller font setting still shrinks it), as on the weather and altitude tiles.
    val density = LocalDensity.current
    val tileDensity = remember(density) { Density(density.density, minOf(density.fontScale, 1f)) }
    RideTile {
        if (windMps == null || fromDeg == null) {
            when {
                fix == null -> ModuleMessage(
                    text = location.signal.sentence ?: "Waiting for GPS…",
                    modifier = modifier,
                    action = location.signal.action,
                    onAction = location.resolve,
                )
                weather.loading || (!weather.failed && report == null) -> ModuleMessage("Getting the wind…", modifier)
                else -> ModuleMessage("Couldn't get the wind.", modifier, action = "Retry", onAction = weather::retry)
            }
            return@RideTile
        }
        // Android promises a bearing from 0 to 360, but a position from a faulty or mock provider is only
        // as good as that provider: a bearing that is not a number would make every sum below not a
        // number either, and rounding the readings then throws.
        val heading = fix?.bearingDeg?.takeIf { it.isFinite() }
        val splitFrom = if (split[0]) WIND_HEADING_UNTIL_MPS else WIND_HEADING_FROM_MPS
        val moving = location.signal == RideSignal.OK && (fix?.speedMps ?: 0f) >= splitFrom && heading != null
        split[0] = moving
        val view = windView(windMps, report.windGustMps, fromDeg, if (moving) heading?.toDouble() else null)
        // As on the weather tile, the age is only mentioned once it matters: the numbers are getting on, or the last refresh failed.
        val age = if (weather.failed || ageMs >= WIND_AGEING_MS) windAgeText(ageMs) else null
        val spoken = windSpoken(view, units, age)
        CompositionLocalProvider(LocalDensity provides tileDensity) {
            BoxWithConstraints(
                modifier
                    .fillMaxSize()
                    .then(
                        // Location off or only approximate gives no heading to split the wind by: a tap puts that right.
                        if (location.signal.needsRider) {
                            Modifier.clickable(role = Role.Button, onClickLabel = location.signal.action, onClick = location.resolve)
                        } else {
                            Modifier
                        },
                    )
                    .clearAndSetSemantics { contentDescription = spoken },
            ) {
                val roomy = maxWidth >= 230.dp && maxHeight >= 150.dp
                if (maxHeight < WIND_ROWS_FROM) {
                    WindStrip(view, units)
                } else {
                    WindPanel(view, units, roomy, hint = windHint(view, location.signal, roomy), age = age)
                }
                if (age != null && !roomy) {
                    // No room for words: an amber dot says these numbers are not fresh, as on the weather tile.
                    Box(Modifier.align(Alignment.TopStart).padding(6.dp).size(6.dp).background(RideColors.Warn, CircleShape))
                }
            }
        }
    }
}

internal fun windView(speedMps: Double, gustMps: Double?, fromDeg: Double, headingDeg: Double?): WindView {
    // The forecast's mean and gust are read separately and can come from different models, so the
    // gust is sometimes below the mean. That means no gust worth the name: kept, the warning colour
    // was judged on less than the steady side wind, and the big reading sat under its "Steady" line.
    val gust = gustMps?.takeIf { it > speedMps }
    if (headingDeg == null || speedMps < WIND_CALM_MPS) {
        return WindView(speedMps, gust, fromDeg, headingDeg?.let { relative(fromDeg, it) }, null, null, null, null)
    }
    val relative = relative(fromDeg, headingDeg)
    val radians = Math.toRadians(relative)
    val side = speedMps * sin(radians) // positive: from the right
    return WindView(
        speedMps = speedMps,
        gustMps = gust,
        fromDeg = fromDeg,
        relativeDeg = relative,
        headMps = speedMps * cos(radians),
        sideMps = abs(side),
        sideGustMps = gust?.let { abs(it * sin(radians)) },
        sideFrom = if (side >= 0) "right" else "left",
    )
}

/** [fromDeg] seen from a bike heading [headingDeg]: 0 head-on, 90 from the right, -90 from the left. */
private fun relative(fromDeg: Double, headingDeg: Double): Double = ((fromDeg - headingDeg) % 360.0 + 540.0) % 360.0 - 180.0

/**
 * The line a roomy tile adds while the bike's heading is unknown: what the location lacks when that
 * is why, or else that riding splits the wind. Riding in a calm the heading is known, so nothing.
 */
private fun windHint(view: WindView, signal: RideSignal, roomy: Boolean): String? =
    if (!roomy || view.relativeDeg != null) null else signal.sentence ?: "Ride to see it on the bike"

/** "5 min", "2 h": how old the wind on show is, in the weather tile's words. */
internal fun windAgeText(ageMs: Long): String {
    val minutes = (ageMs / 60_000L).coerceAtLeast(1L)
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h"
}

private fun windSpoken(view: WindView, units: UnitSystem, age: String?): String {
    val wind = units.speed(view.speedMps.toFloat())
    return buildString {
        append("Wind ${wind.value} ${wind.unit} from the ${SenseWindNames[senseWindIndex(view.fromDeg)]}")
        view.gustMps?.let { append(", gusts ${units.speed(it.toFloat()).value}") }
        append(".")
        if (view.sideMps != null) {
            append(" Crosswind ${units.speed(view.sideMps.toFloat()).value} from the ${view.sideFrom}")
            view.sideGustMps?.let { append(", gusting ${units.speed(it.toFloat()).value}") }
            append(".")
            val head = view.headMps ?: 0.0
            if (abs(head) >= WIND_CALM_MPS) {
                append(if (head > 0) " Headwind " else " Tailwind ")
                append(units.speed(abs(head).toFloat()).value).append(".")
            }
        }
        if (age != null) append(" Last updated $age ago.")
    }
}

/** One row: the side wind while riding, else the wind and where it comes from. */
@Composable
private fun WindStrip(view: WindView, units: UnitSystem) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WindRose(view, Modifier.fillMaxHeight().aspectRatio(1f))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            val side = view.sideMps
            if (side != null) {
                // On a two-cell strip the whole caption doesn't fit: the side it comes from is the part kept.
                WindCaption(listOfNotNull("Side wind · ${view.sideFrom}", view.sideFrom))
                WindReading(units.speed((view.sideGustMps ?: side).toFloat()).value, units, view.sideColor, Modifier.weight(1f))
            } else {
                WindCaption(listOf("Wind · ${SenseWinds[senseWindIndex(view.fromDeg)]}", "Wind"))
                WindReading(units.speed(view.speedMps.toFloat()).value, units, RideColors.OnSurface, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WindPanel(view: WindView, units: UnitSystem, roomy: Boolean, hint: String?, age: String?) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // On a two-cell tile both captions don't fit: the name gives way to where the wind comes from,
            // which was left a lone "…" beside it (or cut to "FROM THE RI…" on a 360 dp wide phone).
            WindCaption(listOf(if (view.sideMps != null) "Side wind" else "Wind"), Modifier.weight(1f))
            val from = view.sideFrom ?: SenseWinds[senseWindIndex(view.fromDeg)]
            WindCaption(
                texts = listOf(if (view.sideFrom != null) "from the $from" else "from $from", from),
                color = if (view.sideMps != null) view.sideColor else RideColors.Muted,
            )
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val numbersHeight = (maxHeight * 0.42f).coerceIn(44.dp, 96.dp)
            val roseSize = minOf(maxHeight, maxWidth * 0.5f)
            if (maxHeight > maxWidth * 0.85f) {
                // Taller than wide: the rose over the numbers.
                val stack = numbersHeight >= WIND_STACK_FROM
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    WindRose(view, Modifier.weight(1f).fillMaxWidth().padding(vertical = 4.dp))
                    WindNumbers(view, units, hint, centred = true, stack = stack, modifier = Modifier.fillMaxWidth().height(numbersHeight))
                }
            } else {
                // Side by side, the rose never taking more than half, so the numbers keep their room.
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    WindRose(view, Modifier.size(roseSize).padding(vertical = 4.dp))
                    Spacer(Modifier.width(10.dp))
                    WindNumbers(view, units, hint, centred = false, stack = true, modifier = Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        if (roomy) {
            Text(
                text = if (age != null) "Forecast from $age ago, for this area" else "Forecast for this area, not measured on the bike",
                color = if (age != null) RideColors.Warn else RideColors.Muted.copy(alpha = 0.7f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The reading that matters most, large, with what else shapes it in small lines under it. */
@Composable
private fun WindNumbers(view: WindView, units: UnitSystem, hint: String?, centred: Boolean, stack: Boolean, modifier: Modifier) {
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        val side = view.sideMps
        // Riding, the gusts across are what matter; standing, the plain wind.
        val main = if (side != null) view.sideGustMps ?: side else view.speedMps
        WindReading(
            value = units.speed(main.toFloat()).value,
            units = units,
            color = if (side != null) view.sideColor else RideColors.OnSurface,
            modifier = Modifier.weight(1f),
            centred = centred,
        )
        val lines = buildList {
            if (side != null && view.sideGustMps != null) add("Steady ${units.speed(side.toFloat()).value}")
            val head = view.headMps
            if (head != null && abs(head) >= WIND_CALM_MPS) {
                add((if (head > 0) "Head " else "Tail ") + units.speed(abs(head).toFloat()).value)
            }
            if (side == null) view.gustMps?.let { add("Gusts ${units.speed(it.toFloat()).value}") }
            if (hint != null) add(hint)
        }
        DetailLine(lines, Modifier.fillMaxWidth(), stack = stack, centred = centred)
    }
}

@Composable
private fun WindReading(value: String, units: UnitSystem, color: Color, modifier: Modifier, centred: Boolean = false) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // The unit takes its room first: on a two-cell strip it left the number no bigger than itself.
        val showUnit = maxWidth >= WIND_UNIT_FROM
        Row(
            Modifier.fillMaxSize(),
            horizontalArrangement = if (centred) Arrangement.Center else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FitText(
                text = value,
                modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                color = color,
                maxSize = 56.sp,
                alignment = if (centred) Alignment.Center else Alignment.CenterStart,
            )
            if (showUnit) {
                Text(
                    text = units.speed(0f).unit,
                    modifier = Modifier.alignByBaseline().padding(start = 4.dp),
                    color = RideColors.Muted,
                    fontSize = 13.sp,
                    fontFamily = RideFonts.Display,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * A caption in the first of [texts] that fits whole, or none when none does. Cut short, a caption
 * lost the very word that mattered ("SIDE WIND · RI…") or was left a lone "…".
 */
@Composable
private fun WindCaption(texts: List<String>, modifier: Modifier = Modifier, color: Color = RideColors.Muted) {
    Layout(content = { texts.forEach { ModuleLabel(it, color = color) } }, modifier = modifier) { measurables, constraints ->
        val whole = measurables.firstOrNull { it.maxIntrinsicWidth(constraints.maxHeight) <= constraints.maxWidth }
        if (whole == null) {
            layout(constraints.minWidth, constraints.minHeight) {}
        } else {
            val placeable = whole.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
        }
    }
}

/**
 * The wind drawn round the bike seen from above, nose up: an arrow blowing in
 * from where the wind comes. Standing still there is no "ahead", so north is up.
 */
@Composable
private fun WindRose(view: WindView, modifier: Modifier) {
    val color = if (view.sideMps != null) view.sideColor else RideColors.Accent
    Canvas(modifier) {
        val radius = size.minDimension / 2f
        val centre = Offset(size.width / 2f, size.height / 2f)
        drawCircle(RideColors.Outline, radius - 1.dp.toPx(), centre, style = Stroke(width = 1.dp.toPx()))
        val riding = view.relativeDeg != null && view.sideMps != null
        if (riding) {
            drawBike(centre, radius)
        } else {
            // North mark.
            val north = Path().apply {
                moveTo(centre.x, centre.y - radius + 2.dp.toPx())
                lineTo(centre.x - 4.dp.toPx(), centre.y - radius + 9.dp.toPx())
                lineTo(centre.x + 4.dp.toPx(), centre.y - radius + 9.dp.toPx())
                close()
            }
            drawPath(north, RideColors.Muted)
        }
        // The arrow comes in from the wind's side and points the way it blows.
        val angle = if (riding) view.relativeDeg!!.toFloat() else view.fromDeg.toFloat()
        rotate(angle, pivot = centre) {
            val tail = Offset(centre.x, centre.y - radius * 0.92f)
            // Riding, it stops short of the bike.
            val head = Offset(centre.x, centre.y - radius * (if (riding) 0.52f else 0.05f))
            drawLine(color, tail, head, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            val wing = radius * 0.16f
            drawLine(color, head, Offset(head.x - wing, head.y - wing), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            drawLine(color, head, Offset(head.x + wing, head.y - wing), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

/**
 * A motorcycle from above, nose up: the front tyre, swept-back handlebar,
 * tank, seat and the wider rear tyre. Sizes are shares of the rose's radius.
 */
private fun DrawScope.drawBike(centre: Offset, radius: Float) {
    val color = RideColors.OnSurface
    fun at(x: Float, y: Float) = Offset(centre.x + x * radius, centre.y + y * radius)
    fun pill(top: Float, width: Float, height: Float) = drawRoundRect(
        color = color,
        topLeft = at(-width / 2f, top),
        size = Size(width * radius, height * radius),
        cornerRadius = CornerRadius(width * radius / 2f),
    )
    pill(top = -0.42f, width = 0.08f, height = 0.22f) // front tyre
    pill(top = 0.16f, width = 0.11f, height = 0.26f) // rear tyre
    pill(top = -0.02f, width = 0.14f, height = 0.22f) // seat
    drawOval(color, topLeft = at(-0.11f, -0.22f), size = Size(0.22f * radius, 0.28f * radius)) // tank
    val bar = Path().apply {
        at(-0.26f, -0.16f).let { moveTo(it.x, it.y) }
        at(-0.10f, -0.22f).let { lineTo(it.x, it.y) }
        at(0.10f, -0.22f).let { lineTo(it.x, it.y) }
        at(0.26f, -0.16f).let { lineTo(it.x, it.y) }
    }
    drawPath(bar, color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}
