package com.example.myapplication.modules.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.UnitSystem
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

/** Faster than this, the GPS direction is the bike's heading and the wind can be split into head and cross. */
private const val WIND_HEADING_FROM_MPS = 4.2

/** Side gusts from here make a bike work to hold its line (about 30 km/h)... */
private const val WIND_SIDE_WARN_MPS = 8.3

/** ...and from here they can push it across a lane (about 50 km/h). */
private const val WIND_SIDE_DANGER_MPS = 13.9

/** Below this the wind is too light to be worth splitting up. */
private const val WIND_CALM_MPS = 1.0

/** The wind as it meets the bike. */
private class WindView(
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
    if (fix != null) SideEffect { weather.onPosition(fix.point) }

    val report = weather.report?.takeIf { weatherAgeMs(it) in 0 until WEATHER_TOO_OLD_MS }
    val windMps = report?.windMps
    val fromDeg = report?.windFromDeg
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
        val moving = location.signal == RideSignal.OK && (fix?.speedMps ?: 0f) >= WIND_HEADING_FROM_MPS && fix?.bearingDeg != null
        val view = windView(windMps, report.windGustMps, fromDeg, if (moving) fix?.bearingDeg?.toDouble() else null)
        val spoken = windSpoken(view, units)
        BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics { contentDescription = spoken }) {
            if (maxHeight < WIND_ROWS_FROM) WindStrip(view, units) else WindPanel(view, units, roomy = maxWidth >= 230.dp && maxHeight >= 150.dp)
        }
    }
}

private fun windView(speedMps: Double, gustMps: Double?, fromDeg: Double, headingDeg: Double?): WindView {
    if (headingDeg == null || speedMps < WIND_CALM_MPS) {
        return WindView(speedMps, gustMps, fromDeg, headingDeg?.let { relative(fromDeg, it) }, null, null, null, null)
    }
    val relative = relative(fromDeg, headingDeg)
    val radians = Math.toRadians(relative)
    val side = speedMps * sin(radians) // positive: from the right
    return WindView(
        speedMps = speedMps,
        gustMps = gustMps,
        fromDeg = fromDeg,
        relativeDeg = relative,
        headMps = speedMps * cos(radians),
        sideMps = abs(side),
        sideGustMps = gustMps?.let { abs(it * sin(radians)) },
        sideFrom = if (side >= 0) "right" else "left",
    )
}

/** [fromDeg] seen from a bike heading [headingDeg]: 0 head-on, 90 from the right, -90 from the left. */
private fun relative(fromDeg: Double, headingDeg: Double): Double = ((fromDeg - headingDeg) % 360.0 + 540.0) % 360.0 - 180.0

private fun windSpoken(view: WindView, units: UnitSystem): String {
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
                ModuleLabel("Side wind · ${view.sideFrom}")
                WindReading(units.speed((view.sideGustMps ?: side).toFloat()).value, units, view.sideColor, Modifier.weight(1f))
            } else {
                ModuleLabel("Wind · ${SenseWinds[senseWindIndex(view.fromDeg)]}")
                WindReading(units.speed(view.speedMps.toFloat()).value, units, RideColors.OnSurface, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WindPanel(view: WindView, units: UnitSystem, roomy: Boolean) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ModuleLabel(if (view.sideMps != null) "Side wind" else "Wind", Modifier.weight(1f))
            ModuleLabel(
                text = view.sideFrom?.let { "from the $it" } ?: "from ${SenseWinds[senseWindIndex(view.fromDeg)]}",
                color = if (view.sideMps != null) view.sideColor else RideColors.Muted,
            )
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val numbersHeight = (maxHeight * 0.42f).coerceIn(44.dp, 96.dp)
            val roseSize = minOf(maxHeight, maxWidth * 0.5f)
            if (maxHeight > maxWidth * 0.85f) {
                // Taller than wide: the rose over the numbers.
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    WindRose(view, Modifier.weight(1f).fillMaxWidth().padding(vertical = 4.dp))
                    WindNumbers(view, units, roomy, centred = true, Modifier.fillMaxWidth().height(numbersHeight))
                }
            } else {
                // Side by side, the rose never taking more than half, so the numbers keep their room.
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    WindRose(view, Modifier.size(roseSize).padding(vertical = 4.dp))
                    Spacer(Modifier.width(10.dp))
                    WindNumbers(view, units, roomy, centred = false, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        if (roomy) {
            Text(
                text = "Forecast for this area, not measured on the bike",
                color = RideColors.Muted.copy(alpha = 0.7f),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The reading that matters most, large, with what else shapes it in small lines under it. */
@Composable
private fun WindNumbers(view: WindView, units: UnitSystem, roomy: Boolean, centred: Boolean, modifier: Modifier) {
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
            if (side == null && roomy) add("Ride to see it on the bike")
        }
        DetailLine(lines, Modifier.fillMaxWidth(), centred = centred)
    }
}

@Composable
private fun WindReading(value: String, units: UnitSystem, color: Color, modifier: Modifier, centred: Boolean = false) {
    Row(
        modifier.fillMaxWidth(),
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
