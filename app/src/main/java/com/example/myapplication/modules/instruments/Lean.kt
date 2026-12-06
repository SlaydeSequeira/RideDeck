package com.example.myapplication.modules.instruments

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import com.example.myapplication.core.Fix
import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.angleDifference
import com.example.myapplication.core.distanceMeters
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.LocationGate
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private const val LEAN_GRAVITY = 9.81f

/** Below this speed a turn is steering, not leaning, and GPS courses are too jumpy to use. */
private const val LEAN_MIN_SPEED_MPS = 3.0f

private const val LEAN_SMOOTHING_S = 0.4f

/** No estimate is ever reported past this; sin(65°) is the same limit for the gyroscope sum. */
private const val LEAN_LIMIT_DEG = 65f
private const val LEAN_LIMIT_SIN = 0.9063f

/** The gauge runs this far each side of upright. */
private const val LEAN_SCALE_DEG = 60f

/** A speed older than this is no longer the rider's speed. */
private const val LEAN_SPEED_FRESH_MS = 4_000L

/** The screen is told about a new angle at most this often, however fast the gyroscope reports. */
private const val LEAN_PUBLISH_NANOS = 60_000_000L

private const val LEAN_PREFS = "ride_lean"
private const val LEAN_KEY_LEFT = "max_left"
private const val LEAN_KEY_RIGHT = "max_right"

/**
 * How far the bike is leaning into a corner, and the furthest it has leaned
 * each way. Always an estimate: see [LeanEstimator] for why and how.
 */
@Composable
fun LeanModule(services: RideServices, modifier: Modifier = Modifier) {
    val estimator = remember(services) { services.service { LeanEstimator(services.appContext) } }
    SenseWhileStarted(estimator, onStart = estimator::start, onStop = estimator::stop)
    // Once a second, so the reading is cleared when the speed it depends on stops arriving.
    val clock by senseClock(1_000L)
    LaunchedEffect(clock) { estimator.refresh() }

    RideTile {
        LocationGate(services, modifier) { fix ->
            SideEffect { estimator.onFix(fix) }
            LeanTile(estimator)
        }
    }
}

@Composable
private fun LeanTile(estimator: LeanEstimator) {
    val live = estimator.live
    val degrees = estimator.leanDeg.roundToInt()
    val reading = when {
        !live -> "--"
        degrees > 0 -> "$degrees° L"
        degrees < 0 -> "${-degrees}° R"
        else -> "0°"
    }
    val note = if (estimator.fromGps) "estimated · GPS" else "estimated"
    val maxLeft = estimator.maxLeftDeg.roundToInt()
    val maxRight = estimator.maxRightDeg.roundToInt()
    val spoken = buildString {
        append("Lean angle, estimated: ")
        append(
            when {
                !live -> "no reading"
                degrees > 0 -> "$degrees degrees left"
                degrees < 0 -> "${-degrees} degrees right"
                else -> "upright"
            },
        )
        append(". Furthest so far: $maxLeft left, $maxRight right.")
    }

    BoxWithConstraints(Modifier.fillMaxSize().semantics { contentDescription = spoken }) {
        val w = maxWidth
        val h = maxHeight
        val pad = if (minOf(w, h) < 140.dp) 10.dp else 12.dp
        if (w >= 170.dp && w >= h * 1.35f) {
            // Wider than tall: the gauge on the left, the furthest angles down the right.
            Row(Modifier.fillMaxSize().padding(pad), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (h >= 150.dp) ModuleLabel("Lean angle", Modifier.padding(bottom = 4.dp))
                    LeanGauge(estimator, reading, note, Modifier.weight(1f).fillMaxWidth())
                }
                LeanMaxColumn(maxLeft, maxRight, estimator::reset, Modifier.width(60.dp).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize().padding(pad), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (h >= 170.dp) ModuleLabel("Lean angle")
                LeanGauge(estimator, reading, note, Modifier.weight(1f).fillMaxWidth())
                LeanMaxBar(maxLeft, maxRight, showSides = w >= 170.dp, onReset = estimator::reset)
            }
        }
    }
}

/**
 * The arc with the number under it. In a low box the number tucks up inside
 * the arc; given the height, it sits clear below it and can be larger.
 */
@Composable
private fun LeanGauge(estimator: LeanEstimator, reading: String, note: String, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val w = maxWidth
        val h = maxHeight
        val stroke = (minOf(w, h) * 0.085f).coerceIn(5.dp, 12.dp)
        // Radius of the middle of the band. The arc is a third of a circle, so
        // it is 1.732 radii wide and half a radius tall, plus room for its ends.
        val radius = minOf((w - stroke * 1.9f) / 1.732f, h * 1.1f).coerceAtLeast(12.dp)
        val arcBottom = radius * 0.5f + stroke * 2f
        val noteHeight = 15.dp
        val clear = h - noteHeight - arcBottom >= 28.dp
        val numberTop = if (clear) arcBottom + 2.dp else stroke * 1.5f + 4.dp
        val numberWidth = if (clear) w else radius * 1.732f * 0.62f

        LeanArc(estimator, radius, stroke, Modifier.fillMaxSize())
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .padding(top = numberTop)
                .width(numberWidth)
                .height((h - numberTop).coerceAtLeast(0.dp)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            FitText(
                text = reading,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                color = if (estimator.live) RideColors.OnSurface else RideColors.Muted,
            )
            Text(
                text = note,
                color = RideColors.Muted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The gauge itself: an arc from 60° left to 60° right of upright. It fills
 * from the top towards the side the bike is leaning to, with a marker on the
 * end. The last 15° each way are red, and amber notches mark the furthest
 * angle reached on each side.
 */
@Composable
private fun LeanArc(estimator: LeanEstimator, radius: Dp, stroke: Dp, modifier: Modifier) {
    val live = estimator.live
    val lean by animateFloatAsState(
        targetValue = if (live) estimator.leanDeg.coerceIn(-LEAN_SCALE_DEG, LEAN_SCALE_DEG) else 0f,
        // GPS gives a new angle once or twice a second, the gyroscope many times: glide between the first, just steady the second.
        animationSpec = tween(durationMillis = if (estimator.fromGps) 500 else 140, easing = LinearOutSlowInEasing),
        label = "lean angle",
    )
    val maxLeft = estimator.maxLeftDeg
    val maxRight = estimator.maxRightDeg

    Canvas(modifier) {
        val r = radius.toPx()
        val band = stroke.toPx()
        val cx = size.width / 2f
        val cy = band + r
        val topLeft = Offset(cx - r, cy - r)
        val box = Size(2 * r, 2 * r)
        val up = 270f // straight up, in the canvas's degrees: clockwise from three o'clock
        val flat = Stroke(band)
        val rounded = Stroke(band, cap = StrokeCap.Round)

        // Red ends first, so that the grey middle squares off their inner ends.
        val red = RideColors.Danger.copy(alpha = 0.55f)
        drawArc(red, up - LEAN_SCALE_DEG, 15f, false, topLeft, box, style = rounded)
        drawArc(red, up + LEAN_SCALE_DEG - 15f, 15f, false, topLeft, box, style = rounded)
        drawArc(RideColors.Outline, up - 45f, 90f, false, topLeft, box, style = flat)

        // Leaning left moves the marker left, which is anticlockwise: a negative sweep.
        val shown = lean
        val color = when {
            !live -> RideColors.Muted
            abs(shown) >= 45f -> RideColors.Danger
            abs(shown) >= 35f -> RideColors.Warn
            else -> RideColors.Accent
        }
        if (abs(shown) >= 0.5f) drawArc(color, up, -shown, false, topLeft, box, style = flat)

        /** A line across the band at [fromUp] degrees clockwise of upright, reaching [inside] further in. */
        fun notch(fromUp: Float, color: Color, width: Float, inside: Float = 0f) {
            val angle = Math.toRadians((up + fromUp).toDouble())
            val dx = cos(angle).toFloat()
            val dy = sin(angle).toFloat()
            val near = r - band / 2f - inside
            val far = r + band / 2f
            drawLine(color, Offset(cx + near * dx, cy + near * dy), Offset(cx + far * dx, cy + far * dy), strokeWidth = width)
        }

        // Fine gaps every 15° turn the band into a scale that can be counted.
        for (mark in -45..45 step 15) notch(mark.toFloat(), RideColors.Surface, 1.5.dp.toPx())
        if (maxLeft >= 1f) notch(-min(maxLeft, LEAN_SCALE_DEG), RideColors.Warn, 2.5.dp.toPx(), inside = 3.dp.toPx())
        if (maxRight >= 1f) notch(min(maxRight, LEAN_SCALE_DEG), RideColors.Warn, 2.5.dp.toPx(), inside = 3.dp.toPx())

        val angle = Math.toRadians((up - shown).toDouble())
        val at = Offset(cx + r * cos(angle).toFloat(), cy + r * sin(angle).toFloat())
        drawCircle(RideColors.Surface, band * 0.95f, at) // a dark rim that lifts the marker off the band
        drawCircle(if (live) RideColors.OnSurface else RideColors.Muted, band * 0.68f, at)
    }
}

/** For square and tall tiles: the furthest angles in one bar along the bottom. Tapping it starts them again from zero. */
@Composable
private fun LeanMaxBar(maxLeft: Int, maxRight: Int, showSides: Boolean, onReset: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(RideColors.SurfaceHigh)
            .clickable(role = Role.Button, onClickLabel = "Reset the furthest lean angles", onClick = onReset)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            LeanMaxValue(if (showSides) "L" else null, maxLeft, sideFirst = true)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LeanResetIcon(RideColors.Muted, Modifier.size(15.dp))
            ModuleLabel("Max")
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            LeanMaxValue(if (showSides) "R" else null, maxRight, sideFirst = false)
        }
    }
}

/** For wide tiles: the furthest angles in a column down the right, with the reset button under them. */
@Composable
private fun LeanMaxColumn(maxLeft: Int, maxRight: Int, onReset: () -> Unit, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.End) {
        ModuleLabel("Max")
        LeanMaxValue("L", maxLeft, sideFirst = true)
        LeanMaxValue("R", maxRight, sideFirst = true)
        Spacer(Modifier.weight(1f))
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(RideColors.SurfaceHigh)
                .clickable(role = Role.Button, onClick = onReset)
                .semantics { contentDescription = "Reset the furthest lean angles" },
            contentAlignment = Alignment.Center,
        ) {
            LeanResetIcon(RideColors.OnSurface, Modifier.size(20.dp))
        }
    }
}

@Composable
private fun LeanMaxValue(side: String?, degrees: Int, sideFirst: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (side != null && sideFirst) LeanSide(side)
        Text(
            text = "$degrees°",
            color = RideColors.OnSurface,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = RideFonts.Display,
            maxLines = 1,
        )
        if (side != null && !sideFirst) LeanSide(side)
    }
}

@Composable
private fun LeanSide(side: String) {
    Text(
        text = side,
        color = RideColors.Muted,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = RideFonts.Display,
        maxLines = 1,
    )
}

/** A circular arrow: "start again". */
@Composable
private fun LeanResetIcon(tint: Color, modifier: Modifier) {
    Canvas(modifier) {
        val s = min(size.width, size.height)
        val r = s * 0.34f
        val c = Offset(size.width / 2f, size.height / 2f)
        // Most of a circle, clockwise, ending at the upper right...
        drawArc(
            color = tint,
            startAngle = 20f,
            sweepAngle = 285f,
            useCenter = false,
            topLeft = Offset(c.x - r, c.y - r),
            size = Size(2 * r, 2 * r),
            style = Stroke(s * 0.13f, cap = StrokeCap.Round),
        )
        // ...in an arrowhead that points on round it.
        val end = Math.toRadians(305.0)
        val outX = cos(end).toFloat()
        val outY = sin(end).toFloat()
        val alongX = -outY
        val alongY = outX
        val tipX = c.x + r * outX
        val tipY = c.y + r * outY
        val head = s * 0.22f
        val arrow = Path().apply {
            moveTo(tipX + alongX * head, tipY + alongY * head)
            lineTo(tipX + outX * head * 0.8f, tipY + outY * head * 0.8f)
            lineTo(tipX - outX * head * 0.8f, tipY - outY * head * 0.8f)
            close()
        }
        drawPath(arrow, tint)
    }
}

/**
 * Works out how far the bike is leaning.
 *
 * A phone cannot measure this directly on a motorcycle. In a steady corner the
 * pull of gravity and the cornering force add up to a force that runs straight
 * down through the bike, so to the phone's accelerometer a leaned-over bike
 * feels exactly like an upright one. What does give the lean away is how fast
 * the bike is turning for the speed it is doing: the tighter and faster the
 * turn, the further over it has to be.
 *
 * Turn rate comes from the gyroscope where there is one. Measuring it about
 * the phone's own idea of "up" works however the phone is mounted, and because
 * that "up" leans with the bike the sum is lean = asin(speed x rate / g).
 * Without a gyroscope, or on the demo ride (where the phone is lying on a
 * desk), the change in GPS course is used instead. That is a turn rate about
 * true vertical, for which the sum is lean = atan(speed x rate / g).
 *
 * Positive angles lean left. The sensors only run between [start] and [stop].
 */
private class LeanEstimator(context: Context) : SensorEventListener {

    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val gyroscope: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravity: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val prefs = context.getSharedPreferences(LEAN_PREFS, Context.MODE_PRIVATE)

    /** The estimate in degrees, smoothed. Positive is leaning left. */
    var leanDeg: Float by mutableFloatStateOf(0f)
        private set

    var maxLeftDeg: Float by mutableFloatStateOf(savedMax(LEAN_KEY_LEFT))
        private set

    var maxRightDeg: Float by mutableFloatStateOf(savedMax(LEAN_KEY_RIGHT))
        private set

    /** False while there is no recent speed to work from, so no estimate to show. */
    var live: Boolean by mutableStateOf(false)
        private set

    /** True while the turn rate comes from GPS course, which is coarser, rather than the gyroscope. */
    var fromGps: Boolean by mutableStateOf(gyroscope == null || gravity == null)
        private set

    private var listening = false
    private val up = FloatArray(3)
    private var upKnown = false
    private var simulated = false

    private var speedMps = 0f
    private var speedAtMs = 0L
    private var lastFixAtMs = 0L
    private var lastPoint: GeoPoint? = null
    private var lastCourseDeg: Float? = null
    private var lastCourseAtMs = 0L

    private var smoothed = 0f
    private var peakLeft = maxLeftDeg
    private var peakRight = maxRightDeg
    private var peaksUnsaved = false
    private var lastGyroNanos = 0L
    private var lastPublishNanos = 0L

    fun start() {
        val sensors = manager ?: return
        if (listening || gyroscope == null || gravity == null) return
        listening = try {
            // The gyroscope is read fast so that engine vibration averages out instead of leaking through.
            sensors.registerListener(this, gyroscope, SensorManager.SENSOR_DELAY_GAME) &&
                sensors.registerListener(this, gravity, SensorManager.SENSOR_DELAY_UI)
        } catch (_: Exception) {
            false
        }
        if (!listening) silence()
    }

    fun stop() {
        if (listening) {
            listening = false
            silence()
        }
        upKnown = false
        lastGyroNanos = 0L
        savePeaks()
    }

    /** Forgets the furthest angles reached. */
    fun reset() {
        peakLeft = 0f
        peakRight = 0f
        maxLeftDeg = 0f
        maxRightDeg = 0f
        peaksUnsaved = true
        savePeaks()
    }

    /** Call about once a second. Clears the reading when the speed it depends on has stopped arriving. */
    fun refresh() {
        val speedKnown = hasFreshSpeed()
        if (speedKnown != live) live = speedKnown
        if (!speedKnown) {
            smoothed = 0f
            if (leanDeg != 0f) leanDeg = 0f
        }
    }

    /**
     * Takes the newest position reading. Speed always comes from here; when
     * the gyroscope is not in use, so does the turn rate.
     */
    fun onFix(fix: Fix) {
        if (fix.elapsedRealtimeMs == lastFixAtMs) return // the same reading, offered again
        val sinceLast = if (lastFixAtMs == 0L) 0f else (fix.elapsedRealtimeMs - lastFixAtMs) / 1000f
        val previousPoint = lastPoint
        lastFixAtMs = fix.elapsedRealtimeMs
        lastPoint = fix.point
        simulated = fix.simulated

        val byGps = simulated || !listening
        if (byGps != fromGps) fromGps = byGps

        if (fix.ageMs > LEAN_SPEED_FRESH_MS) return // left over from before the app opened: not the speed now
        val speed = fix.speedMps
            ?: if (previousPoint != null && sinceLast in 0.3f..3f) {
                (distanceMeters(previousPoint, fix.point) / sinceLast).toFloat()
            } else {
                return
            }
        speedMps = speed
        speedAtMs = fix.elapsedRealtimeMs
        if (!live) live = true
        if (!byGps) return

        val course = fix.bearingDeg
        val previousCourse = lastCourseDeg
        val sinceCourse = if (lastCourseAtMs == 0L) 0f else (fix.elapsedRealtimeMs - lastCourseAtMs) / 1000f
        if (course != null) {
            lastCourseDeg = course
            lastCourseAtMs = fix.elapsedRealtimeMs
        }
        val raw = if (course != null && previousCourse != null && sinceCourse in 0.2f..3f && speed >= LEAN_MIN_SPEED_MPS) {
            // Compass bearings grow clockwise, so a growing course is a right turn: flip the sign to make left positive.
            val turned = angleDifference(previousCourse.toDouble(), course.toDouble())
            val leftRadPerS = (-Math.toRadians(turned) / sinceCourse).toFloat()
            Math.toDegrees(atan(speed * leftRadPerS / LEAN_GRAVITY).toDouble()).toFloat()
        } else {
            0f
        }
        blend(raw.coerceIn(-LEAN_LIMIT_DEG, LEAN_LIMIT_DEG), sinceLast.coerceIn(0f, 2f))
    }

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values ?: return
        if (values.size < 3) return
        when (event.sensor?.type) {
            Sensor.TYPE_GRAVITY -> {
                // Despite the name this points away from the ground: it is what
                // the accelerometer reads at rest. So it is "up", as the phone feels it.
                val length = sqrt(values[0] * values[0] + values[1] * values[1] + values[2] * values[2])
                if (length > 1f) {
                    up[0] = values[0] / length
                    up[1] = values[1] / length
                    up[2] = values[2] / length
                    upKnown = true
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                val seconds = if (lastGyroNanos == 0L) 0f else ((event.timestamp - lastGyroNanos) / 1e9f).coerceIn(0f, 0.25f)
                lastGyroNanos = event.timestamp
                if (simulated || !upKnown) return
                val speedKnown = hasFreshSpeed()
                if (speedKnown != live) live = speedKnown
                val speed = if (speedKnown) speedMps else 0f
                // The gyroscope counts anticlockwise turning as positive, seen from
                // the positive end of each axis. Seen from above, that is a left turn.
                val leftRadPerS = values[0] * up[0] + values[1] * up[1] + values[2] * up[2]
                val raw = if (speed >= LEAN_MIN_SPEED_MPS) {
                    val sine = (speed * leftRadPerS / LEAN_GRAVITY).coerceIn(-LEAN_LIMIT_SIN, LEAN_LIMIT_SIN)
                    Math.toDegrees(asin(sine).toDouble()).toFloat()
                } else {
                    0f
                }
                blend(raw, seconds)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    /** Eases the estimate towards [rawDeg], given that [seconds] have passed since the last value. */
    private fun blend(rawDeg: Float, seconds: Float) {
        if (seconds > 0f) smoothed += (rawDeg - smoothed) * (1f - exp(-seconds / LEAN_SMOOTHING_S))
        if (smoothed > peakLeft) {
            peakLeft = smoothed
            peaksUnsaved = true
        }
        if (-smoothed > peakRight) {
            peakRight = -smoothed
            peaksUnsaved = true
        }
        val now = SystemClock.elapsedRealtimeNanos()
        if (now - lastPublishNanos < LEAN_PUBLISH_NANOS) return
        var published = false
        if (abs(smoothed - leanDeg) >= 0.2f) {
            leanDeg = smoothed
            published = true
        }
        if (peakLeft - maxLeftDeg >= 0.05f) {
            maxLeftDeg = peakLeft
            published = true
        }
        if (peakRight - maxRightDeg >= 0.05f) {
            maxRightDeg = peakRight
            published = true
        }
        if (published) lastPublishNanos = now
    }

    private fun hasFreshSpeed() = speedAtMs != 0L && SystemClock.elapsedRealtime() - speedAtMs < LEAN_SPEED_FRESH_MS

    private fun silence() {
        try {
            manager?.unregisterListener(this)
        } catch (_: Exception) {
            // Nothing useful to do: the listener is gone either way.
        }
    }

    private fun savedMax(key: String): Float = try {
        prefs.getFloat(key, 0f).takeIf { it.isFinite() }?.coerceIn(0f, LEAN_LIMIT_DEG) ?: 0f
    } catch (_: Exception) {
        0f
    }

    private fun savePeaks() {
        if (!peaksUnsaved) return
        peaksUnsaved = false
        prefs.edit {
            putFloat(LEAN_KEY_LEFT, peakLeft)
            putFloat(LEAN_KEY_RIGHT, peakRight)
        }
    }
}
