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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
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
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** GPS wanders a little while standing still; anything slower than this is shown as zero. */
private const val SPEEDOMETER_STANDING_MPS = 0.5f

/** The top eighth of the dial is drawn red, like the red zone on a real instrument. */
private const val SPEEDOMETER_RED_ZONE = 0.125f

/** Tiles shorter than this get the number alone; taller ones get the dial around it. */
private val SPEEDOMETER_DIAL_FROM = 96.dp

// Dials the scale can stretch to, in the unit being shown.
private val SPEEDOMETER_KMH_SCALES = floatArrayOf(40f, 60f, 80f, 100f, 120f, 160f, 200f, 240f, 300f)
private val SPEEDOMETER_MPH_SCALES = floatArrayOf(40f, 60f, 80f, 100f, 120f, 160f, 200f)

/**
 * Speed from GPS. A small tile shows the number; a larger one wraps it in an
 * arc gauge like the one on the app icon.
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
    val shown = if (signal == RideSignal.OK && measured != null) {
        if (measured < SPEEDOMETER_STANDING_MPS) 0f else units.speedValue(measured)
    } else {
        null
    }
    val fullScale = remember(shown, units, vehicle) { readings.fullScale(vehicle, units, shown) }

    // Read only while drawing, so the needle glides without recomposing the tile.
    val fraction = animateFloatAsState(
        targetValue = ((shown ?: 0f) / fullScale).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 600, easing = LinearOutSlowInEasing),
        label = "speed",
    )

    val number = shown?.roundToInt()?.toString() ?: "--"
    val unit = units.speedUnit
    val spoken = if (shown != null) "Speed $number $unit" else listOfNotNull("Speed unknown.", signal.sentence).joinToString(" ")

    RideTile {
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
            if (height < SPEEDOMETER_DIAL_FROM) {
                SpeedometerStrip(number, unit, signal, live = shown != null, fraction = { fraction.value })
            } else {
                SpeedometerDial(width, height, number, unit, signal, live = shown != null, fullScale, fraction = { fraction.value })
            }
        }
    }
}

/** Remembers what the speedometer needs from one reading to the next. */
private class SpeedometerReadings {
    private var lastFix: Fix? = null
    private var lastSpeed: Float? = null
    private var peak = 0f
    private var peakFor: Pair<Vehicle, UnitSystem>? = null

    /** The speed for [fix] in metres per second: the phone's own figure, or one worked out from the last two positions. */
    fun speedOf(fix: Fix): Float? {
        val previous = lastFix
        if (previous === fix) return lastSpeed
        val reported = fix.speedMps
        val speed = when {
            reported != null -> reported
            previous == null -> null
            else -> {
                val seconds = (fix.elapsedRealtimeMs - previous.elapsedRealtimeMs) / 1000f
                if (seconds < 0.3f || seconds > 5f) {
                    null
                } else {
                    val hop = distanceMeters(previous.point, fix.point)
                    // A hop inside the reading's own error is noise, not movement.
                    if (hop < max(2.0, (fix.accuracyM ?: 0f) * 0.5)) 0f else (hop / seconds).toFloat()
                }
            }
        }
        lastFix = fix
        lastSpeed = speed
        return speed
    }

    /**
     * The value at the end of the dial. It starts from what suits the vehicle
     * and moves up a size whenever the rider goes past it, then stays there.
     */
    fun fullScale(vehicle: Vehicle, units: UnitSystem, shown: Float?): Float {
        val key = vehicle to units
        if (key != peakFor) {
            peakFor = key
            peak = 0f
        }
        if (shown != null && shown > peak) peak = shown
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

/** The smallest form: the number, its unit and a thin bar that fills with speed. */
@Composable
private fun SpeedometerStrip(number: String, unit: String, signal: RideSignal, live: Boolean, fraction: () -> Float) {
    Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp)) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            FitText(
                text = number,
                modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                color = if (live) RideColors.OnSurface else RideColors.Muted,
                weight = FontWeight.Bold,
            )
            Spacer(Modifier.width(6.dp))
            // The unit shares the number's baseline; a warning, when there is one, sits above it.
            // With no speed a unit would label nothing, so the warning takes its place.
            Column(Modifier.alignBy(LastBaseline)) {
                val status = signal.word
                if (status != null) {
                    Text(
                        text = status,
                        color = if (signal.needsRider) RideColors.Accent else RideColors.Warn,
                        fontSize = if (live) 11.sp else 13.sp,
                        fontWeight = if (live) null else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (live || status == null) {
                    Text(
                        text = unit,
                        color = RideColors.Muted,
                        fontSize = 13.sp,
                        fontFamily = RideFonts.Display,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Canvas(Modifier.fillMaxWidth().height(4.dp).graphicsLayer()) {
            val round = CornerRadius(size.height / 2f)
            drawRoundRect(RideColors.Outline, cornerRadius = round)
            val filled = size.width * fraction().coerceIn(0f, 1f)
            if (filled > 0.5f) {
                drawRoundRect(
                    color = RideColors.Accent,
                    size = Size(max(filled, size.height), size.height),
                    cornerRadius = round,
                )
            }
        }
    }
}

/** The full instrument: an arc that fills with speed, with the number inside it. */
@Composable
private fun SpeedometerDial(
    width: Dp,
    height: Dp,
    number: String,
    unit: String,
    signal: RideSignal,
    live: Boolean,
    fullScale: Float,
    fraction: () -> Float,
) {
    val pad = if (minOf(width, height) < 140.dp) 10.dp else 12.dp
    val captioned = height >= 176.dp
    val gaugeWidth = (width - pad * 2).coerceAtLeast(1.dp)
    val gaugeHeight = (height - pad * 2 - if (captioned) 18.dp else 0.dp).coerceAtLeast(1.dp)
    val shape = remember(gaugeWidth, gaugeHeight) { SpeedometerDialShape.fit(gaugeWidth.value, gaugeHeight.value) }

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
            // The face only changes with the scale; the needle moves every frame. Kept on separate
            // layers so a moving needle doesn't redraw the ticks and numbers.
            Canvas(Modifier.fillMaxSize()) { drawSpeedometerFace(shape, fullScale, measurer, labelStyle) }
            Canvas(Modifier.fillMaxSize().graphicsLayer()) { drawSpeedometerNeedle(shape, fraction()) }

            Column(
                Modifier
                    .offset(x = shape.blockLeft.dp, y = shape.blockTop.dp)
                    .size(shape.blockWidth.dp, shape.blockHeight.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FitText(
                    text = number,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    color = if (live) RideColors.OnSurface else RideColors.Muted,
                    weight = FontWeight.Bold,
                )
                val statusStyle = TextStyle(
                    fontSize = shape.unitSp.sp,
                    fontFamily = RideFonts.Display,
                    fontWeight = FontWeight.Medium,
                )
                val room = with(LocalDensity.current) { shape.blockWidth.dp.roundToPx() }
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
                    text = status ?: unit,
                    color = when {
                        status == null -> RideColors.Muted
                        signal.needsRider -> RideColors.Accent
                        else -> RideColors.Warn
                    },
                    fontSize = shape.unitSp.sp,
                    fontFamily = RideFonts.Display,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Where everything on the dial goes, in dp from the top-left of the gauge's
 * box. The arc opens downwards and is made as flat or as round as the box is:
 * a wide tile gets little more than a half circle, a square one three quarters.
 */
private class SpeedometerDialShape(
    val centerX: Float,
    val centerY: Float,
    /** Radius of the middle of the arc's stroke. */
    val radius: Float,
    val stroke: Float,
    /** Degrees clockwise from three o'clock, as drawArc counts them. */
    val startDeg: Float,
    val sweepDeg: Float,
    /** Length of a main tick mark; zero on dials too small for ticks. */
    val tick: Float,
    /** Depth of the band holding the numbers along the scale; zero when there are none. */
    val labelRing: Float,
    val labelSp: Float,
    // The box in the middle that holds the speed and its unit.
    val blockLeft: Float,
    val blockTop: Float,
    val blockWidth: Float,
    val blockHeight: Float,
    val unitSp: Float,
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
            val outer = min(w / 2f, h / (1f + dip))
            val stroke = max(5f, outer * 0.085f)
            val tick = if (outer >= 58f) outer * 0.09f else 0f
            val labelRing = if (outer >= 92f) max(18f, outer * 0.17f) else 0f
            // Radius of the clear space inside the stroke, ticks and numbers.
            val inner = (outer - stroke - (if (tick > 0f) tick + 6f else 4f) - labelRing).coerceAtLeast(8f)
            val centerY = (h - outer * (1f + dip)) / 2f + outer
            val top = centerY - inner * 0.76f
            val bottom = min(centerY + outer * dip, centerY + inner * 0.62f)
            val blockWidth = inner * 1.62f
            return SpeedometerDialShape(
                centerX = w / 2f,
                centerY = centerY,
                radius = outer - stroke / 2f,
                stroke = stroke,
                startDeg = 180f - dipDeg,
                sweepDeg = 180f + 2f * dipDeg,
                tick = tick,
                labelRing = labelRing,
                labelSp = (outer * 0.085f).coerceIn(11f, 16f),
                blockLeft = w / 2f - blockWidth / 2f,
                blockTop = top,
                blockWidth = blockWidth,
                blockHeight = max(bottom - top, 1f),
                unitSp = (outer * 0.13f).coerceIn(12f, 20f),
            )
        }
    }
}

/** How far apart the main tick marks sit, so that a dial has six to ten of them. */
private fun speedometerTickStep(fullScale: Float): Float {
    for (step in floatArrayOf(5f, 10f, 20f, 40f, 50f, 100f)) {
        if (fullScale % step == 0f && fullScale / step <= 10f) return step
    }
    return fullScale
}

/** The parts of the dial that stay put: track, red zone, tick marks and numbers. */
private fun DrawScope.drawSpeedometerFace(
    shape: SpeedometerDialShape,
    fullScale: Float,
    measurer: TextMeasurer,
    labelStyle: TextStyle,
) {
    val px = density
    val center = Offset(shape.centerX * px, shape.centerY * px)
    val radius = shape.radius * px
    val stroke = shape.stroke * px
    val arcTopLeft = Offset(center.x - radius, center.y - radius)
    val arcSize = Size(radius * 2f, radius * 2f)
    val redFrom = 1f - SPEEDOMETER_RED_ZONE

    drawArc(
        color = RideColors.Outline,
        startAngle = shape.startDeg,
        sweepAngle = shape.sweepDeg,
        useCenter = false,
        topLeft = arcTopLeft,
        size = arcSize,
        style = Stroke(width = stroke, cap = StrokeCap.Round),
    )
    drawArc(
        color = RideColors.Danger.copy(alpha = 0.45f),
        startAngle = shape.startDeg + shape.sweepDeg * redFrom,
        sweepAngle = shape.sweepDeg * SPEEDOMETER_RED_ZONE,
        useCenter = false,
        topLeft = arcTopLeft,
        size = arcSize,
        style = Stroke(width = stroke, cap = StrokeCap.Round),
    )
    if (shape.tick <= 0f) return

    val step = speedometerTickStep(fullScale)
    val mainTicks = (fullScale / step).roundToInt().coerceAtLeast(1)
    val tickOuter = radius - stroke / 2f - 3f * px
    // Every second mark is a main one; the ones between are shorter and fainter.
    for (i in 0..mainTicks * 2) {
        val main = i % 2 == 0
        val along = i / (mainTicks * 2f)
        val angle = Math.toRadians((shape.startDeg + shape.sweepDeg * along).toDouble())
        val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
        val length = shape.tick * px * if (main) 1f else 0.55f
        drawLine(
            color = when {
                along >= redFrom - 0.001f -> RideColors.Danger
                main -> RideColors.Muted
                else -> RideColors.Outline
            },
            start = center + direction * tickOuter,
            end = center + direction * (tickOuter - length),
            strokeWidth = (if (main) 2f else 1.5f) * px,
            cap = StrokeCap.Round,
        )
    }
    if (shape.labelRing <= 0f) return

    val every = if (mainTicks > 8) 2 else 1
    val labelRadius = tickOuter - shape.tick * px - shape.labelRing * px / 2f - 2f * px
    for (i in 0..mainTicks step every) {
        val along = i / mainTicks.toFloat()
        val angle = Math.toRadians((shape.startDeg + shape.sweepDeg * along).toDouble())
        val style = if (along >= redFrom - 0.001f) labelStyle.copy(color = RideColors.Danger) else labelStyle
        val label = measurer.measure((step * i).roundToInt().toString(), style)
        drawText(
            textLayoutResult = label,
            topLeft = Offset(
                center.x + labelRadius * cos(angle).toFloat() - label.size.width / 2f,
                center.y + labelRadius * sin(angle).toFloat() - label.size.height / 2f,
            ),
        )
    }
}

/** The moving part: the lit stretch of the arc and the marker at its tip. [fraction] is 0..1 of the scale. */
private fun DrawScope.drawSpeedometerNeedle(shape: SpeedometerDialShape, fraction: Float) {
    val px = density
    val center = Offset(shape.centerX * px, shape.centerY * px)
    val radius = shape.radius * px
    val stroke = shape.stroke * px
    val arcTopLeft = Offset(center.x - radius, center.y - radius)
    val arcSize = Size(radius * 2f, radius * 2f)
    val lit = shape.sweepDeg * fraction.coerceIn(0f, 1f)
    val redFrom = shape.sweepDeg * (1f - SPEEDOMETER_RED_ZONE)

    if (lit > 0.3f) {
        // Two wider, fainter passes underneath read as a soft glow around the lit arc.
        for ((widen, alpha) in listOf(2.7f to 0.10f, 1.8f to 0.16f)) {
            drawArc(
                color = RideColors.Accent.copy(alpha = alpha),
                startAngle = shape.startDeg,
                sweepAngle = lit,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = stroke * widen, cap = StrokeCap.Round),
            )
        }
        drawArc(
            color = RideColors.Accent,
            startAngle = shape.startDeg,
            sweepAngle = min(lit, redFrom),
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        if (lit > redFrom) {
            drawArc(
                color = RideColors.Danger,
                startAngle = shape.startDeg + redFrom,
                sweepAngle = lit - redFrom,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
    }

    val angle = Math.toRadians((shape.startDeg + lit).toDouble())
    val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
    val reach = if (shape.tick > 0f) shape.tick * px * 0.9f + 4f * px else 3f * px
    drawLine(
        color = RideColors.OnSurface,
        start = center + direction * (radius + stroke / 2f + 2f * px),
        end = center + direction * (radius - stroke / 2f - reach),
        strokeWidth = max(2.5f * px, stroke * 0.34f),
        cap = StrokeCap.Round,
    )
}
