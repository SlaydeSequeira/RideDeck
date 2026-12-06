package com.example.myapplication.modules.instruments

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.core.Fix
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.Vehicle
import com.example.myapplication.core.distanceMeters
import com.example.myapplication.core.speedUnit
import com.example.myapplication.core.speedValue
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * GPS reads a few km/h even standing still, more where buildings or trees hide part of the
 * sky; anything slower than this (3.6 km/h, 2.2 mph) is shown as zero.
 */
private const val SPEEDOMETER_STANDING_MPS = 1.0f

/**
 * Two positions only give a speed when both are at least this sharp, in metres. The coarse
 * ones (Wi-Fi or mobile network, which stand in while GPS can't see the sky) sit tens of
 * metres off, and a second's hop between them reads as a wild speed, or as standing still.
 */
private const val SPEEDOMETER_SHARP_FIX_M = 15f

/**
 * A speed is worked out from two positions about a second or more apart, in seconds. Over a
 * shorter hop the positions' own wander outweighs the distance covered, so a receiver sending
 * several positions a second would read as standing still at riding speeds. A little under a
 * second, so that one sending a position every second, give or take, is measured on each.
 */
private const val SPEEDOMETER_MEASURE_OVER_S = 0.9f

/** Positions further apart than this, in seconds, are a gap in the signal, not a measure of speed. */
private const val SPEEDOMETER_MEASURE_WITHIN_S = 5f

/**
 * About 320 km/h, the same ceiling the ride session holds its top speed to. Nothing on a road
 * is faster, so a faster reading is a fault and never becomes the top speed.
 */
private const val SPEEDOMETER_MAX_MPS = 90f

/** The top eighth of the scale is the red zone, as on a real instrument. */
private const val SPEEDOMETER_RED_ZONE = 0.125f

/**
 * Tiles shorter than this get the number beside or over a row of bars; taller ones can hold the
 * dial. Narrower ones get the number over its bars too: a dial that small leaves no room for a
 * number that can be read in its middle.
 */
private val SPEEDOMETER_DIAL_FROM = 96.dp

/** Tiles this many times as wide as they are tall get a bar graph beside the number: a dial would leave the sides empty. */
private const val SPEEDOMETER_WIDE_RATIO = 2.3f

/** Short tiles narrower than this stack the number over its bars; wider ones set them side by side. */
private val SPEEDOMETER_SIDE_BY_SIDE_FROM = 170.dp

/**
 * Strips narrower than this set the unit beside the bars instead of beside the number, which
 * then gets the whole width. A two-column tile on a 411 dp phone (129 dp) keeps the unit by
 * the number; the same tile under the settings button (77 dp), or on a smaller phone, does not.
 */
private val SPEEDOMETER_STRIP_SIDE_BY_SIDE_FROM = 124.dp

/** Wide tiles from this height also get the caption, the scale's numbers and the top speed. */
private val SPEEDOMETER_SCALED_FROM = 120.dp

// Dials the scale can stretch to, in the unit being shown.
private val SPEEDOMETER_KMH_SCALES = floatArrayOf(40f, 60f, 80f, 100f, 120f, 160f, 200f, 240f, 300f)
private val SPEEDOMETER_MPH_SCALES = floatArrayOf(40f, 60f, 80f, 100f, 120f, 160f, 200f)

/**
 * The colour of each bar along the scale: ice blue at walking pace, through
 * the app's blue and violet, to hot pink and red at the top.
 */
private val SPEEDOMETER_HEAT = listOf(
    0.00f to Color(0xFF19E0FF),
    0.40f to RideColors.Accent,
    0.70f to Color(0xFF8B5CFF),
    0.875f to Color(0xFFFF3D8B),
    1.00f to RideColors.Danger,
)

/** A bar that isn't lit: dim, like an LED that is off. */
private val SPEEDOMETER_UNLIT = Color(0xFF232B36)

/** The red zone's bars, unlit: a faint red, so the zone shows before it is reached. */
private val SPEEDOMETER_UNLIT_RED = Color(0x4DFF4D42)

/**
 * Speed from GPS. A small tile shows the number over a row of bars; a larger
 * one wraps it in a dial of bars that grow and warm in colour along the scale,
 * lighting up with the speed like the instrument cluster of a sports bike.
 */
@Composable
fun SpeedometerModule(services: RideServices, modifier: Modifier = Modifier) {
    val location = rideLocation(services)
    val signal = location.signal
    val units = services.settings.units
    val vehicle = services.settings.vehicle

    val readings = remember { SpeedometerReadings() }
    val fix = location.fix
    // Every reading is passed through, shown or not: working out a missing speed needs the one before.
    val measured = if (fix != null) remember(fix) { readings.speedOf(fix) } else null
    // Whether the phone measured this speed itself, rather than it being worked out from positions.
    val reported = fix?.speedMps?.isFinite() == true
    val simulated = fix?.simulated == true
    val shown = if (signal == RideSignal.OK && measured != null) {
        if (measured < SPEEDOMETER_STANDING_MPS) 0f else units.speedValue(measured)
    } else {
        null
    }
    // Fresh positions that still give no speed (coarse Wi-Fi ones in a garage, say) are a weak
    // signal, not a broken instrument: say so, as the gear indicator does, instead of a bare "--".
    // The tap still follows the raw signal; a weak one has nothing to tap for either way.
    val shownSignal = if (signal == RideSignal.OK && measured == null) RideSignal.WEAK else signal
    val fullScale = remember(shown, units, vehicle, reported, simulated) {
        readings.fullScale(vehicle, units, shown, reported = reported, simulated = simulated)
    }
    val peak = readings.peak
    // Near the top of the scale the number itself turns red.
    val hot = shown != null && shown / fullScale >= 1f - SPEEDOMETER_RED_ZONE

    // Read only while drawing, so the bars light up smoothly without recomposing the tile.
    val fraction = animateFloatAsState(
        targetValue = ((shown ?: 0f) / fullScale).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 600, easing = LinearOutSlowInEasing),
        label = "speed",
    )

    val number = shown?.roundToInt()?.toString() ?: "--"
    val unit = units.speedUnit
    val spoken = if (shown != null) "Speed $number $unit" else listOfNotNull("Speed unknown.", shownSignal.sentence).joinToString(" ")

    // The unit, the warning and the scale's numbers take the room their text needs and the speed
    // gets what is left, so a larger system font (up to 200% on Android 14) shrank the speed to a
    // sliver, or below FitText's smallest size. Text here never grows past the size the layout was
    // made for, as on the clock; a smaller font setting still shrinks it.
    val density = LocalDensity.current
    val tileDensity = remember(density) { Density(density.density, min(density.fontScale, 1f)) }
    RideTile {
        CompositionLocalProvider(LocalDensity provides tileDensity) {
            BoxWithConstraints(
                modifier
                    .fillMaxSize()
                    .then(
                        if (signal.needsRider) {
                            Modifier.clickable(
                                onClickLabel = signal.action,
                                role = Role.Button,
                                onClick = location.resolve,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .clearAndSetSemantics { contentDescription = spoken },
            ) {
                val width = maxWidth
                val height = maxHeight
                val reading = SpeedReading(number, unit, shownSignal, live = shown != null, hot = hot)
                when (speedometerForm(width, height)) {
                    SpeedometerForm.STRIP -> SpeedometerStrip(width, height, reading, fraction = { fraction.value })
                    SpeedometerForm.WIDE -> SpeedometerWide(width, height, reading, fullScale, peak, fraction = { fraction.value })
                    SpeedometerForm.DIAL -> SpeedometerDial(width, height, reading, fullScale, peak, fraction = { fraction.value })
                }
            }
        }
    }
}

/** The ways the speedometer can fill its tile. */
internal enum class SpeedometerForm {
    /** The number and its unit over a small row of bars. */
    STRIP,

    /** The number beside a bar graph. */
    WIDE,

    /** The number in the middle of a dial of bars. */
    DIAL,
}

/** Which form suits a tile of [width] by [height]. */
internal fun speedometerForm(width: Dp, height: Dp): SpeedometerForm = when {
    width < SPEEDOMETER_DIAL_FROM || (height < SPEEDOMETER_DIAL_FROM && width < SPEEDOMETER_SIDE_BY_SIDE_FROM) ->
        SpeedometerForm.STRIP
    height < SPEEDOMETER_DIAL_FROM || width >= height * SPEEDOMETER_WIDE_RATIO -> SpeedometerForm.WIDE
    else -> SpeedometerForm.DIAL
}

/** What the speedometer shows, in words. */
private class SpeedReading(
    val number: String,
    val unit: String,
    val signal: RideSignal,
    /** True when [number] is a current speed. */
    val live: Boolean,
    /** True in the red zone, where the number turns red. */
    val hot: Boolean,
) {
    val color: Color
        get() = when {
            !live -> RideColors.Muted
            hot -> RideColors.Danger
            else -> RideColors.OnSurface
        }
}

/** Remembers what the speedometer needs from one reading to the next. */
internal class SpeedometerReadings {
    private var lastFix: Fix? = null
    private var lastSpeed: Float? = null

    /** The sharp position a missing speed is measured from; null until there is one to measure from. */
    private var anchor: Fix? = null
    private var lastShown: Float? = null
    private var lastShownReported = false

    /** The highest speed so far that two readings in a row agreed on, in the unit being shown. */
    var peak = 0f
        private set
    private var peakFor: Triple<Vehicle, UnitSystem, Boolean>? = null

    /**
     * The speed for [fix] in metres per second: the phone's own figure, or one worked out
     * from two sharp positions at least a second apart.
     */
    fun speedOf(fix: Fix): Float? {
        if (lastFix === fix) return lastSpeed
        val reported = fix.speedMps?.takeIf { it.isFinite() }
        val worked = workedOutSpeed(fix)
        // A faulty GPS chip, or an app faking positions, can send a speed that isn't a number.
        val speed = (reported ?: worked)?.takeIf { it.isFinite() }
        lastFix = fix
        lastSpeed = speed
        return speed
    }

    /**
     * The speed from [fix] and the anchor before it. The anchor moves on only once a second or
     * more has passed, so a receiver that sends several positions a second is measured over a
     * whole second rather than over hops shorter than its own wander; in between, the last
     * speed holds.
     */
    private fun workedOutSpeed(fix: Fix): Float? {
        val accuracy = fix.accuracyM ?: Float.MAX_VALUE
        // A coarse position breaks the chain: a sharp one is never measured from a coarse one.
        if (accuracy > SPEEDOMETER_SHARP_FIX_M) {
            anchor = null
            return null
        }
        val from = anchor
        // Nor across the demo ride starting or stopping: its positions are in Berlin.
        if (from == null || from.simulated != fix.simulated) {
            anchor = fix
            return null
        }
        val seconds = (fix.elapsedRealtimeMs - from.elapsedRealtimeMs) / 1000f
        if (seconds >= 0f && seconds < SPEEDOMETER_MEASURE_OVER_S) return lastSpeed
        anchor = fix
        if (seconds < 0f || seconds > SPEEDOMETER_MEASURE_WITHIN_S) return null
        val error = max(from.accuracyM ?: Float.MAX_VALUE, accuracy)
        val hop = distanceMeters(from.point, fix.point)
        // A hop inside the readings' own error is noise, not movement.
        return if (hop < max(2.0, error * 0.5)) 0f else (hop / seconds).toFloat()
    }

    /**
     * The value at the end of the dial. It starts from what suits the vehicle
     * and moves up a size whenever the rider goes past it, then stays there.
     * [reported] says the phone measured [shown] itself; [simulated] that it comes from the demo ride.
     */
    fun fullScale(
        vehicle: Vehicle,
        units: UnitSystem,
        shown: Float?,
        reported: Boolean = true,
        simulated: Boolean = false,
    ): Float {
        // The demo ride's speeds are made up: starting or stopping it starts the top speed again,
        // so the demo's never stays on the dial through a real ride.
        val key = Triple(vehicle, units, simulated)
        if (key != peakFor) {
            peakFor = key
            peak = 0f
            lastShown = null
            lastShownReported = false
        }
        // Only a speed two readings in a row agree on moves the dial up and the top speed: a single
        // wild one, a GPS glitch, would otherwise leave both stretched for the rest of the ride.
        // As for the ride's top speed, both must be the phone's own: one worked out from two
        // positions jumps whenever a position does (indoors, say). And nothing past what a road
        // allows counts, which also keeps "TOP" from ever showing an absurd number.
        val before = lastShown
        if (shown != null && before != null && reported && lastShownReported) {
            val held = min(shown, before)
            if (held <= units.speedValue(SPEEDOMETER_MAX_MPS)) peak = max(peak, held)
        }
        lastShown = shown
        lastShownReported = reported
        val metric = units == UnitSystem.METRIC
        val base = when (vehicle) {
            Vehicle.MOTORCYCLE -> if (metric) 160f else 100f
            Vehicle.BICYCLE -> if (metric) 60f else 40f
            Vehicle.CAR -> if (metric) 200f else 120f
        }
        val scales = if (metric) SPEEDOMETER_KMH_SCALES else SPEEDOMETER_MPH_SCALES
        return scales.firstOrNull { it >= base && it >= peak } ?: scales.last()
    }
}

/** The colour of the scale at [along], 0..1 of the way up it. */
private fun speedometerHeat(along: Float): Color {
    val at = along.coerceIn(0f, 1f)
    val upper = SPEEDOMETER_HEAT.indexOfFirst { it.first >= at }.coerceAtLeast(1)
    val (fromAt, from) = SPEEDOMETER_HEAT[upper - 1]
    val (toAt, to) = SPEEDOMETER_HEAT[upper]
    return lerp(from, to, ((at - fromAt) / (toAt - fromAt)).coerceIn(0f, 1f))
}

/** The smallest form: the number and its unit over a row of bars that light up with speed. */
@Composable
private fun SpeedometerStrip(width: Dp, height: Dp, reading: SpeedReading, fraction: () -> Float) {
    // On a low tile (one row on a small phone, or in landscape) the bars give up some of their
    // height, so that the number keeps most of the tile and stays readable.
    val barsHeight = ((height - 18.dp) * 0.3f).coerceIn(4.dp, 14.dp)
    // Beside the number, the unit took a fixed share of a narrow tile (two columns under the
    // settings button) and left the speed under 20 dp wide. There the number gets the whole
    // width and the unit moves down beside the bars.
    val stacked = speedometerStripStacked(width)
    Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp)) {
        if (stacked) {
            FitText(
                text = reading.number,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                color = reading.color,
                weight = FontWeight.Bold,
                alignment = Alignment.BottomStart,
            )
        } else {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                FitText(
                    text = reading.number,
                    modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                    color = reading.color,
                    weight = FontWeight.Bold,
                )
                Spacer(Modifier.width(6.dp))
                // The unit shares the number's baseline; a warning, when there is one, sits above it.
                SpeedometerUnit(reading, 12f, Modifier.alignBy(LastBaseline))
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(barsHeight)) {
                Canvas(Modifier.fillMaxSize()) { drawSpeedometerBarsFace(peakFraction = 0f, labels = null) }
                SpeedometerBarsLit(labelled = false, fraction, Modifier.fillMaxSize())
            }
            if (stacked) {
                Spacer(Modifier.width(6.dp))
                SpeedometerUnit(reading, 12f)
            }
        }
    }
}

/** True when a strip [width] wide is too narrow to set the unit beside the number. */
internal fun speedometerStripStacked(width: Dp): Boolean = width < SPEEDOMETER_STRIP_SIDE_BY_SIDE_FROM

/**
 * For a wide, low tile: the number large on the left and, beside it, a bar
 * graph that rises and warms in colour along the scale, like the rev counter
 * of a sports bike's display.
 */
@Composable
private fun SpeedometerWide(
    width: Dp,
    height: Dp,
    reading: SpeedReading,
    fullScale: Float,
    peak: Float,
    fraction: () -> Float,
) {
    val compact = height < SPEEDOMETER_DIAL_FROM
    val scaled = height >= SPEEDOMETER_SCALED_FROM
    val peakFraction = (peak / fullScale).coerceIn(0f, 1f)
    val measurer = rememberTextMeasurer(cacheSize = 16)
    val labelStyle = TextStyle(
        color = RideColors.Muted,
        fontSize = 11.sp,
        fontFamily = RideFonts.Display,
        fontWeight = FontWeight.Medium,
    )
    // A narrow strip gives the number half its width, or the digits come out too small to read.
    val numberShare = when {
        width < 300.dp -> 0.5f
        compact -> 0.36f
        else -> 0.42f
    }
    val unitSp = if (compact) 12f else (height.value * 0.11f).coerceIn(13f, 18f)

    Row(
        Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = if (compact) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(numberShare).fillMaxHeight()) {
            if (scaled) ModuleLabel("Speed")
            Row(Modifier.weight(1f).fillMaxWidth()) {
                FitText(
                    text = reading.number,
                    modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                    color = reading.color,
                    weight = FontWeight.Bold,
                )
                Spacer(Modifier.width(6.dp))
                SpeedometerUnit(reading, unitSp, Modifier.alignBy(LastBaseline))
            }
        }
        Spacer(Modifier.width(if (compact) 12.dp else 16.dp))
        Box(Modifier.weight(1f - numberShare).fillMaxHeight().padding(vertical = if (compact) 4.dp else 0.dp)) {
            // The face only changes with the scale; the lit bars move every frame.
            Canvas(Modifier.fillMaxSize()) {
                drawSpeedometerBarsFace(peakFraction, if (scaled) SpeedometerBarLabels(fullScale, measurer, labelStyle) else null)
            }
            SpeedometerBarsLit(labelled = scaled, fraction, Modifier.fillMaxSize())
            // The short end of the graph leaves its top-left corner free: the top speed goes there.
            // The graph rises to the right in a right-to-left language too, so this is the left corner there as well.
            if (scaled && peak >= 1f) SpeedometerTop(peak, 13f, Modifier.align(AbsoluteAlignment.TopLeft))
        }
    }
}

/** The unit beside the number, with a warning above it when there is one; with no speed, the warning alone. */
@Composable
private fun SpeedometerUnit(reading: SpeedReading, unitSp: Float, modifier: Modifier = Modifier) {
    val signal = reading.signal
    Column(modifier) {
        val status = signal.word
        if (status != null) {
            val statusSp = if (reading.live) 11f else unitSp + 1f
            Text(
                text = status,
                color = if (signal.needsRider) RideColors.Accent else RideColors.Warn,
                // Set smaller where a narrow tile has no room for it, rather than cut off.
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = statusSp.sp, stepSize = 0.5.sp),
                fontWeight = if (reading.live) null else FontWeight.Medium,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (reading.live || status == null) {
            Text(
                text = reading.unit.uppercase(),
                color = RideColors.Muted,
                fontSize = unitSp.sp,
                fontFamily = RideFonts.Display,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.sp,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** "TOP 87": the highest speed so far, in amber like its mark on the scale. */
@Composable
private fun SpeedometerTop(peak: Float, sizeSp: Float, modifier: Modifier = Modifier) {
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = RideColors.Muted, letterSpacing = 1.sp)) { append("TOP ") }
            withStyle(SpanStyle(color = RideColors.Warn)) { append(peak.roundToInt().toString()) }
        },
        modifier = modifier,
        fontSize = sizeSp.sp,
        fontFamily = RideFonts.Display,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
    )
}

/** What the bar graph needs to print the scale's numbers under its bars. */
private class SpeedometerBarLabels(val fullScale: Float, val measurer: TextMeasurer, val style: TextStyle)

/** Where the bars of a bar graph go, in pixels, on a canvas of [size]. */
private class SpeedometerBars(size: Size, density: Float, labelled: Boolean) {
    /** Height of the bars' area: the numbers of the scale, when there are any, go under it. */
    val graphHeight = size.height - if (labelled) 17f * density else 0f
    val bars = (size.width / (7f * density)).toInt().coerceIn(14, 48)
    val pitch = size.width / bars
    val barWidth = max(pitch * 0.56f, 2f * density)
    val round = CornerRadius(min(barWidth / 2f, 1f * density))

    fun left(i: Int) = i * pitch + (pitch - barWidth) / 2f

    /** The bars rise from a little over a quarter of the height to all of it. */
    fun heightAt(along: Float) = graphHeight * (0.28f + 0.72f * along)

    fun height(i: Int) = heightAt(i / (bars - 1f))

    /** Where bar [i] sits on the scale, 0..1: its middle. */
    fun along(i: Int) = (i + 0.5f) / bars
}

/** The bar graph's parts that stay put: the unlit bars, the top-speed mark and the scale's numbers. */
private fun DrawScope.drawSpeedometerBarsFace(peakFraction: Float, labels: SpeedometerBarLabels?) {
    val graph = SpeedometerBars(size, density, labelled = labels != null)
    val redFrom = 1f - SPEEDOMETER_RED_ZONE
    for (i in 0 until graph.bars) {
        val barHeight = graph.height(i)
        drawRoundRect(
            color = if (graph.along(i) >= redFrom) SPEEDOMETER_UNLIT_RED else SPEEDOMETER_UNLIT,
            topLeft = Offset(graph.left(i), graph.graphHeight - barHeight),
            size = Size(graph.barWidth, barHeight),
            cornerRadius = graph.round,
        )
    }

    // The top speed so far holds an amber segment above its bar, like the peak light of a sound meter.
    if (peakFraction > 0f) {
        val i = (ceil(peakFraction * graph.bars).toInt() - 1).coerceIn(0, graph.bars - 1)
        val mark = 3.dp.toPx()
        drawRoundRect(
            color = RideColors.Warn,
            topLeft = Offset(graph.left(i), graph.graphHeight - graph.height(i) - 3.dp.toPx() - mark),
            size = Size(graph.barWidth, mark),
            cornerRadius = graph.round,
        )
    }

    if (labels == null) return
    val step = speedometerTickStep(labels.fullScale)
    val marks = (labels.fullScale / step).roundToInt().coerceAtLeast(1)
    val widest = labels.measurer.measure(labels.fullScale.roundToInt().toString(), labels.style).size.width
    val every = speedometerLabelEvery(marks, size.width, widest.toFloat(), gap = 4.dp.toPx(), short = size.width < 180.dp.toPx())
    for (i in 0..marks step every) {
        val along = i / marks.toFloat()
        val style = if (along >= redFrom - 0.001f) labels.style.copy(color = RideColors.Danger) else labels.style
        val label = labels.measurer.measure((step * i).roundToInt().toString(), style)
        drawText(
            textLayoutResult = label,
            topLeft = Offset(
                (along * size.width - label.size.width / 2f).coerceIn(0f, max(size.width - label.size.width, 0f)),
                graph.graphHeight + 3.dp.toPx(),
            ),
        )
    }
}

/**
 * How many marks apart the bar graph's numbers go: every one, every second and so on. A short
 * graph starts with every second one; then they spread out further until they have room without
 * touching. The last number is held inside the graph's right edge, so it needs all of its own
 * [widest] width and half of its neighbour's, plus a [gap]. Only steps that end on the top of the
 * scale count, so its number is always there.
 */
internal fun speedometerLabelEvery(marks: Int, width: Float, widest: Float, gap: Float, short: Boolean): Int {
    var every = if (marks > 8 || short && marks > 4) 2 else 1
    while (every < marks && (marks % every != 0 || width * every / marks < widest * 1.5f + gap)) every++
    return every
}

/**
 * The bar graph's moving part on a layer of its own, so that each frame redraws only the lit bars.
 * What only changes with the graph's size is worked out once, not every frame.
 */
@Composable
private fun SpeedometerBarsLit(labelled: Boolean, fraction: () -> Float, modifier: Modifier = Modifier) {
    Spacer(
        modifier
            .graphicsLayer()
            .drawWithCache {
                val graph = SpeedometerBars(size, density, labelled)
                val heat = Brush.horizontalGradient(*SPEEDOMETER_HEAT.toTypedArray(), startX = 0f, endX = size.width)
                // The light under the bars at full scale; it is cut off at the speed when drawn.
                val bloom = Path().apply {
                    moveTo(0f, graph.graphHeight)
                    lineTo(0f, graph.graphHeight - graph.heightAt(0f))
                    lineTo(size.width, graph.graphHeight - graph.heightAt(1f))
                    lineTo(size.width, graph.graphHeight)
                    close()
                }
                onDrawBehind { drawSpeedometerBarsLit(graph, heat, bloom, fraction()) }
            },
    )
}

/**
 * The bar graph's moving part: the bars lit up to [fraction] of the scale,
 * the last lit one white-hot, over a faint light in the scale's colours.
 */
private fun DrawScope.drawSpeedometerBarsLit(graph: SpeedometerBars, heat: Brush, bloom: Path, fraction: Float) {
    val f = fraction.coerceIn(0f, 1f)
    if (f <= 0f) return

    // Light in the gaps between the lit bars, up to the speed.
    clipRect(right = f * size.width) { drawPath(bloom, heat, alpha = 0.16f) }

    // Whole bars lit, then the one the speed is passing, fading in so the graph fills smoothly.
    val lit = f * graph.bars
    val whole = floor(lit).toInt()
    for (i in 0..min(whole, graph.bars - 1)) {
        val strength = if (i < whole) 1f else lit - whole
        if (strength <= 0.02f) continue
        val color = speedometerHeat(graph.along(i)).let { if (i == whole - 1) lerp(it, Color.White, 0.6f) else it }
        val barHeight = graph.height(i)
        drawRoundRect(
            color = color.copy(alpha = strength),
            topLeft = Offset(graph.left(i), graph.graphHeight - barHeight),
            size = Size(graph.barWidth, barHeight),
            cornerRadius = graph.round,
        )
    }
}

/** The full instrument: the dial of bars with the number in the middle. */
@Composable
private fun SpeedometerDial(
    width: Dp,
    height: Dp,
    reading: SpeedReading,
    fullScale: Float,
    peak: Float,
    fraction: () -> Float,
) {
    val pad = if (minOf(width, height) < 140.dp) 10.dp else 12.dp
    val captioned = height >= 176.dp
    val gaugeWidth = (width - pad * 2).coerceAtLeast(1.dp)
    val gaugeHeight = (height - pad * 2 - if (captioned) 18.dp else 0.dp).coerceAtLeast(1.dp)
    val shape = remember(gaugeWidth, gaugeHeight) { SpeedometerDialShape.fit(gaugeWidth.value, gaugeHeight.value) }
    val peakFraction = (peak / fullScale).coerceIn(0f, 1f)
    val live = reading.live

    val measurer = rememberTextMeasurer(cacheSize = 16)
    val labelStyle = TextStyle(
        color = RideColors.Muted,
        fontSize = shape.labelSp.sp,
        fontFamily = RideFonts.Display,
        fontWeight = FontWeight.Medium,
    )

    Box(Modifier.fillMaxSize().padding(pad)) {
        if (captioned) ModuleLabel("Speed", Modifier.align(Alignment.TopStart))
        Box(Modifier.align(Alignment.BottomCenter).size(gaugeWidth, gaugeHeight)) {
            // The face only changes with the scale; the lit bars move every frame. Kept on separate
            // layers so moving bars don't redraw the scale and its numbers.
            Canvas(Modifier.fillMaxSize()) { drawSpeedometerFace(shape, fullScale, peakFraction, measurer, labelStyle) }
            Spacer(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer()
                    .drawWithCache {
                        // The light in the middle in the colour of each bar, made once rather than every frame.
                        val center = Offset(shape.centerX * density, shape.centerY * density)
                        val radius = (shape.outer - shape.longBar) * density
                        val glows = Array(shape.bars) { i ->
                            Brush.radialGradient(listOf(speedometerHeat(i / (shape.bars - 1f)), Color.Transparent), center, radius)
                        }
                        onDrawBehind { drawSpeedometerLit(shape, fraction(), live, glows) }
                    },
            )

            Column(
                Modifier
                    .offset(x = shape.blockLeft.dp, y = shape.blockTop.dp)
                    .size(shape.blockWidth.dp, shape.blockHeight.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FitText(
                    text = reading.number,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    color = reading.color,
                    weight = FontWeight.Bold,
                )
                val statusStyle = TextStyle(
                    fontSize = shape.unitSp.sp,
                    fontFamily = RideFonts.Display,
                    fontWeight = FontWeight.Medium,
                )
                val room = with(LocalDensity.current) { shape.blockWidth.dp.roundToPx() }
                val signal = reading.signal
                val sentence = signal.sentence
                val status = if (
                    sentence != null &&
                    measurer.measure(sentence, statusStyle, maxLines = 1, softWrap = false).size.width <= room
                ) {
                    sentence
                } else {
                    signal.word
                }
                Text(
                    text = status ?: reading.unit.uppercase(),
                    color = when {
                        status == null -> RideColors.Muted
                        signal.needsRider -> RideColors.Accent
                        else -> RideColors.Warn
                    },
                    // A small dial sets a long word ("Location off") smaller rather than cutting it short.
                    autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = shape.unitSp.sp, stepSize = 0.5.sp),
                    fontFamily = RideFonts.Display,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = if (status == null) 1.sp else 0.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // The highest speed so far, between the ends of the dial, by the amber mark at that speed.
            if (!shape.topY.isNaN() && peak >= 1f) {
                Box(
                    Modifier.fillMaxWidth().offset(y = (shape.topY - shape.topSp * 0.75f).dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    SpeedometerTop(peak, shape.topSp)
                }
            }
        }
    }
}

/**
 * Where everything on the dial goes, in dp from the top-left of the gauge's
 * box. The arc opens downwards and is made as flat or as round as the box is:
 * a wide tile gets little more than a half circle, a square one three quarters.
 */
internal class SpeedometerDialShape(
    val centerX: Float,
    val centerY: Float,
    /** Radius of the bars' outer ends, which line up on a circle. */
    val outer: Float,
    /** Length of the first bar and of the last: the bars grow inwards along the scale. */
    val shortBar: Float,
    val longBar: Float,
    val barWidth: Float,
    val bars: Int,
    /** Degrees clockwise from three o'clock, as drawArc counts them. */
    val startDeg: Float,
    val sweepDeg: Float,
    /** Radius of the middle of the band holding the scale's numbers; zero when there are none. */
    val labelRadius: Float,
    val labelSp: Float,
    /** Length of the top-speed mark outside the bars; zero on dials too small for it. */
    val peakMark: Float,
    // The box in the middle that holds the speed and its unit.
    val blockLeft: Float,
    val blockTop: Float,
    val blockWidth: Float,
    val blockHeight: Float,
    val unitSp: Float,
    /** Middle of the line that gives the top speed, between the arc's ends; NaN when there is no room. */
    val topY: Float,
    val topSp: Float,
) {
    companion object {
        private const val FLATTEST = 0.139f // sine of 8 degrees: the ends dip just below the middle
        private const val ROUNDEST = 0.707f // sine of 45 degrees: three quarters of a circle

        fun fit(width: Float, height: Float): SpeedometerDialShape {
            val w = max(width, 1f)
            val h = max(height, 1f)
            // How far the ends of the arc dip below its centre, as a sine: chosen so the
            // arc fills the width and the height of its box at the same time when it can.
            val dip = (2f * h / w - 1f).coerceIn(FLATTEST, ROUNDEST)
            val dipDeg = Math.toDegrees(asin(dip.toDouble())).toFloat()
            // The whole dial's radius, the top-speed mark outside the bars included.
            val reach = min(w / 2f, h / (1f + dip))
            val peakMark = if (reach >= 70f) max(4f, reach * 0.045f) else 0f
            val outer = reach - if (peakMark > 0f) peakMark + 3f else 0f
            val longBar = max(7f, outer * 0.19f)
            val sweepDeg = 180f + 2f * dipDeg
            val arc = (outer - longBar / 2f) * Math.toRadians(sweepDeg.toDouble()).toFloat()
            val bars = (arc / max(6.5f, outer * 0.072f)).roundToInt().coerceIn(18, 44)
            val labelRing = if (outer >= 92f) max(16f, outer * 0.15f) else 0f
            // Radius of the clear space inside the bars and the numbers.
            val inner = (outer - longBar - (if (labelRing > 0f) labelRing + 6f else 6f)).coerceAtLeast(8f)
            val centerY = (h - reach * (1f + dip)) / 2f + reach
            val top = centerY - inner * 0.76f
            val bottom = min(centerY + reach * dip, centerY + inner * 0.62f)
            val blockWidth = inner * 1.62f
            // Only a round dial leaves room between its ends, below the number. The line goes most of
            // the way down to the ends, but never so high that it runs into the unit under the number;
            // pushed down that far, it must still end inside the box.
            val topSp = (outer * 0.075f).coerceIn(11f, 15f)
            val topY = max(centerY + outer * dip * 0.9f, bottom + topSp * 0.75f)
            val topRoom = dip >= 0.45f && outer >= 80f && topY + topSp * 0.25f <= h
            return SpeedometerDialShape(
                centerX = w / 2f,
                centerY = centerY,
                outer = outer,
                shortBar = longBar * 0.5f,
                longBar = longBar,
                barWidth = (arc / (bars - 1) * 0.56f).coerceIn(2.5f, 9f),
                bars = bars,
                startDeg = 180f - dipDeg,
                sweepDeg = sweepDeg,
                labelRadius = if (labelRing > 0f) outer - longBar - 4f - labelRing / 2f else 0f,
                labelSp = (outer * 0.085f).coerceIn(11f, 16f),
                peakMark = peakMark,
                blockLeft = w / 2f - blockWidth / 2f,
                blockTop = top,
                blockWidth = blockWidth,
                blockHeight = max(bottom - top, 1f),
                unitSp = (outer * 0.12f).coerceIn(12f, 19f),
                topY = if (topRoom) topY else Float.NaN,
                topSp = topSp,
            )
        }
    }
}

/** How far apart the numbered marks sit, so that a dial has six to ten of them. */
private fun speedometerTickStep(fullScale: Float): Float {
    for (step in floatArrayOf(5f, 10f, 20f, 40f, 50f, 100f)) {
        if (fullScale % step == 0f && fullScale / step <= 10f) return step
    }
    return fullScale
}

/** One bar of the dial at [along], 0..1 of the way up the scale, [widen] times its width: a crisp segment, like one LED. */
private fun DrawScope.drawSpeedometerBar(shape: SpeedometerDialShape, along: Float, color: Color, widen: Float = 1f) {
    val px = density
    val center = Offset(shape.centerX * px, shape.centerY * px)
    val angle = Math.toRadians((shape.startDeg + shape.sweepDeg * along).toDouble())
    val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
    val length = shape.shortBar + (shape.longBar - shape.shortBar) * along
    drawLine(
        color = color,
        start = center + direction * ((shape.outer - length) * px),
        end = center + direction * (shape.outer * px),
        strokeWidth = shape.barWidth * widen * px,
        cap = StrokeCap.Butt,
    )
}

/** The parts of the dial that stay put: the unlit bars, the scale's numbers and the top-speed mark. */
private fun DrawScope.drawSpeedometerFace(
    shape: SpeedometerDialShape,
    fullScale: Float,
    peakFraction: Float,
    measurer: TextMeasurer,
    labelStyle: TextStyle,
) {
    val px = density
    val center = Offset(shape.centerX * px, shape.centerY * px)
    val redFrom = 1f - SPEEDOMETER_RED_ZONE

    for (i in 0 until shape.bars) {
        val along = i / (shape.bars - 1f)
        drawSpeedometerBar(shape, along, if (along >= redFrom - 0.001f) SPEEDOMETER_UNLIT_RED else SPEEDOMETER_UNLIT)
    }

    if (shape.peakMark > 0f && peakFraction > 0f) {
        val angle = Math.toRadians((shape.startDeg + shape.sweepDeg * peakFraction).toDouble())
        val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
        val from = (shape.outer + 3f) * px
        drawLine(
            color = RideColors.Warn,
            start = center + direction * from,
            end = center + direction * (from + shape.peakMark * px),
            strokeWidth = max(2.5f, shape.barWidth * 0.8f) * px,
            cap = StrokeCap.Round,
        )
    }

    if (shape.labelRadius <= 0f) return
    val step = speedometerTickStep(fullScale)
    val marks = (fullScale / step).roundToInt().coerceAtLeast(1)
    val every = if (marks > 8) 2 else 1
    for (i in 0..marks step every) {
        val along = i / marks.toFloat()
        val angle = Math.toRadians((shape.startDeg + shape.sweepDeg * along).toDouble())
        val style = if (along >= redFrom - 0.001f) labelStyle.copy(color = RideColors.Danger) else labelStyle
        val label = measurer.measure((step * i).roundToInt().toString(), style)
        drawText(
            textLayoutResult = label,
            topLeft = Offset(
                center.x + shape.labelRadius * px * cos(angle).toFloat() - label.size.width / 2f,
                center.y + shape.labelRadius * px * sin(angle).toFloat() - label.size.height / 2f,
            ),
        )
    }
}

/**
 * The moving part: the bars lit up to [fraction] of the scale with a faint
 * light between them, the leading one white-hot, and a light in the middle
 * that warms with the speed.
 */
private fun DrawScope.drawSpeedometerLit(shape: SpeedometerDialShape, fraction: Float, live: Boolean, glows: Array<Brush>) {
    val px = density
    val f = fraction.coerceIn(0f, 1f)
    // How many bars are lit, with the fraction of the next one coming on.
    val lit = f * (shape.bars - 1)
    val whole = floor(lit).toInt().coerceIn(0, shape.bars - 1)
    if (live) {
        // The light in the middle takes the colour of the leading lit bar, and brightens with speed.
        drawCircle(
            glows[whole],
            radius = (shape.outer - shape.longBar) * px,
            center = Offset(shape.centerX * px, shape.centerY * px),
            alpha = 0.10f + 0.18f * f,
        )
    }
    if (f <= 0f) return

    val last = min(whole + 1, shape.bars - 1)
    fun strength(i: Int) = if (i <= whole) 1f else lit - whole

    // First a faint light as wide as the gaps, so the lit stretch glows as one panel...
    for (i in 0..last) {
        if (strength(i) <= 0.02f) continue
        val along = i / (shape.bars - 1f)
        drawSpeedometerBar(shape, along, speedometerHeat(along).copy(alpha = 0.16f * strength(i)), widen = 1.8f)
    }
    // ...then the bars themselves, crisp, the leading one white-hot.
    for (i in 0..last) {
        if (strength(i) <= 0.02f) continue
        val along = i / (shape.bars - 1f)
        val heat = speedometerHeat(along)
        val color = if (i == whole) lerp(heat, Color.White, 0.6f) else heat
        drawSpeedometerBar(shape, along, color.copy(alpha = strength(i)))
    }
}
