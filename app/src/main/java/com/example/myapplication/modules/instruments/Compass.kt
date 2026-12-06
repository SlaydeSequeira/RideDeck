package com.example.myapplication.modules.instruments

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Surface
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.angleDifference
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.ModuleMessage
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

// Above the first speed the GPS knows which way the rider is going better than
// any magnetometer bolted near a steel tank. The gap between the two speeds
// stops the tile flipping between its two sources at walking pace.
private const val COMPASS_COURSE_ON_MPS = 3.0f
private const val COMPASS_COURSE_OFF_MPS = 2.0f
private const val COMPASS_COURSE_FRESH_MS = 5_000L

private const val COMPASS_SMOOTHING_S = 0.25f

/** A dial this big has room for the letters N, E, S and W inside its ring of ticks. */
private val COMPASS_LETTERS_FROM = 80.dp
private val COMPASS_LETTER_RING = 24.dp

/**
 * Which way the rider is heading: the compass point, the degrees and, when
 * there is room, a dial that turns under a fixed marker.
 */
@Composable
fun CompassModule(services: RideServices, modifier: Modifier = Modifier) {
    val view = LocalView.current
    val sensor = remember(services) { CompassSensor(services.appContext) }
    // The sensor asks for this itself when it needs it, because the screen can
    // be turned upside down without this tile being told.
    SideEffect { sensor.screenRotation = { view.display?.rotation ?: Surface.ROTATION_0 } }
    SenseWhileStarted(sensor, onStart = sensor::start, onStop = sensor::stop)

    val fix by services.location.fix.collectAsStateWithLifecycle()
    // Without a compass sensor the GPS course is the only heading, and Android gives no
    // course without precise location, so the tile has to say when that is missing.
    val ride = rideLocation(services)
    // Once a second, so that a GPS course which has stopped arriving is noticed.
    val clock by senseClock(1_000L)

    val usingCourse = remember { BooleanArray(1) }
    val reading = fix
    val course: Float? = reading
        ?.takeIf { clock - it.elapsedRealtimeMs < COMPASS_COURSE_FRESH_MS }
        ?.let { recent ->
            val needed = if (usingCourse[0]) COMPASS_COURSE_OFF_MPS else COMPASS_COURSE_ON_MPS
            recent.bearingDeg?.takeIf { (recent.speedMps ?: 0f) >= needed }
        }
    usingCourse[0] = course != null

    // Magnetic north and true north differ by an amount that depends on where
    // you are; it only needs working out again after moving a fair distance.
    val area = reading?.point?.let { (it.lat * 10).roundToInt() * 10_000 + (it.lon * 10).roundToInt() }
    val declination = remember(area) {
        reading?.let { compassDeclination(it.point.lat, it.point.lon, it.altitudeM ?: 0.0) } ?: 0f
    }

    val heading: Float? = course ?: sensor.heading?.let { compassWrap(it + declination) }
    val fromGps = course != null

    RideTile {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val w = maxWidth
        val h = maxHeight
        val noCompassFix = when (ride.signal) {
            RideSignal.OFF -> "No compass in this phone. Your heading needs location." to "Allow"
            RideSignal.SWITCHED_OFF -> "No compass in this phone. Your heading needs Location on." to "Turn on"
            RideSignal.APPROXIMATE -> "No compass in this phone. Your heading needs precise location." to "Allow"
            else -> null
        }
        if (heading == null && !sensor.available && noCompassFix != null) {
            ModuleMessage(noCompassFix.first, action = noCompassFix.second, onAction = ride.resolve)
        } else if (heading == null && !sensor.available) {
            ModuleMessage("No compass in this phone. Your heading shows once you're riding.")
        } else {
            val dial = compassDialAngle(heading, slow = fromGps)
            val degrees = heading?.roundToInt()?.mod(360)
            val wind = degrees?.let { senseWindIndex(it.toDouble()) }
            val cardinal = wind?.let { SenseWinds[it] } ?: "--"
            val degreesText = degrees?.let { "$it°" } ?: ""
            val unsure = !fromGps && sensor.lowAccuracy
            val sourceColor = if (unsure) RideColors.Warn else RideColors.Muted
            val source = when {
                heading == null -> ""
                fromGps -> "GPS"
                // Amber alone wouldn't say what is wrong: wave the phone in a figure of eight.
                unsure -> "Calibrate"
                else -> "Magnetic"
            }
            // The smallest tiles keep their room for the heading: the amber "MAG" stands in for "CALIBRATE".
            val sourceShort = if (source == "Magnetic" || source == "Calibrate") "Mag" else source
            val spoken = when {
                degrees == null || wind == null -> "Compass: waiting for a reading"
                fromGps -> "Heading ${SenseWindNames[wind]}, $degrees degrees, from GPS"
                unsure -> "Heading ${SenseWindNames[wind]}, $degrees degrees, from the phone's compass, which needs calibrating"
                else -> "Heading ${SenseWindNames[wind]}, $degrees degrees, from the phone's compass"
            }
            Box(Modifier.fillMaxSize().semantics { contentDescription = spoken }) {
                when {
                    h < 100.dp && w >= 230.dp -> CompassStrip(cardinal, degreesText, sourceShort, sourceColor, dial)
                    h < 100.dp -> CompassCompact(cardinal, degreesText, sourceShort, sourceColor)
                    w >= h * 1.45f -> CompassWide(cardinal, degreesText, source, sourceColor, dial, roomy = h >= 150.dp)
                    else -> CompassRound(
                        cardinal = cardinal,
                        degrees = degreesText,
                        source = source,
                        sourceColor = sourceColor,
                        dial = dial,
                        caption = h >= w + 24.dp || (w >= 170.dp && h >= 170.dp),
                        padding = if (minOf(w, h) < 140.dp) 10.dp else 12.dp,
                    )
                }
            }
        }
    }
    }
}

/** The smallest tile: the compass point large, the degrees beside it. */
@Composable
private fun CompassCompact(cardinal: String, degrees: String, source: String, sourceColor: Color) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FitText(cardinal, Modifier.weight(1f).fillMaxHeight(), alignment = Alignment.CenterStart)
        Column(horizontalAlignment = Alignment.End) {
            // Weighted so the label is measured first: on a short tile the degrees shrink
            // instead of squeezing out the source, the only calibrate warning here.
            CompassDegrees(degrees, 18.sp, Modifier.weight(1f, fill = false))
            if (source.isNotEmpty()) ModuleLabel(source, color = sourceColor)
        }
    }
}

/** A wide, low tile: the reading, then a strip of compass that slides past a marker. */
@Composable
private fun CompassStrip(cardinal: String, degrees: String, source: String, sourceColor: Color, dial: State<Float>) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FitText(cardinal, Modifier.width(54.dp).fillMaxHeight(), alignment = Alignment.CenterStart)
        Column {
            // As in CompassCompact: the label keeps its room, the degrees take what is left.
            CompassDegrees(degrees, 18.sp, Modifier.weight(1f, fill = false))
            if (source.isNotEmpty()) ModuleLabel(source, color = sourceColor)
        }
        CompassTape(dial, Modifier.weight(1f).fillMaxHeight())
    }
}

/** A tile wider than it is tall: the dial on the left, the reading on the right. */
@Composable
private fun CompassWide(
    cardinal: String,
    degrees: String,
    source: String,
    sourceColor: Color,
    dial: State<Float>,
    roomy: Boolean,
) {
    Row(
        Modifier.fillMaxSize().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompassRose(dial, Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true), arrow = true)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (roomy) ModuleLabel("Heading")
            FitText(cardinal, Modifier.weight(1f).fillMaxWidth(), alignment = Alignment.CenterStart)
            CompassDegrees(degrees, if (roomy) 26.sp else 20.sp)
            CompassSource(source, sourceColor)
        }
    }
}

/**
 * Where the heading comes from, under the reading. "Magnetic" and "Calibrate"
 * become "Mag" when the column is too narrow for the whole word, rather than
 * being cut off.
 */
@Composable
private fun CompassSource(source: String, color: Color) {
    if (source.isEmpty()) return
    // The word is measured as ModuleLabel draws it, because its width grows with the phone's
    // font size setting, and on Android 14 and later not in step with any size in dp.
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(
        TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, fontFamily = RideFonts.Display, letterSpacing = 1.2.sp),
    )
    BoxWithConstraints {
        val room = constraints.maxWidth
        val shortens = source == "Magnetic" || source == "Calibrate"
        val fits = remember(source, style, measurer, room) {
            !shortens || measurer.measure(source.uppercase(), style, maxLines = 1, softWrap = false).size.width <= room
        }
        ModuleLabel(if (fits) source else "Mag", color = color)
    }
}

/** A square or tall tile: the dial fills it and the reading sits in the middle. */
@Composable
private fun CompassRound(
    cardinal: String,
    degrees: String,
    source: String,
    sourceColor: Color,
    dial: State<Float>,
    caption: Boolean,
    padding: Dp,
) {
    Column(Modifier.fillMaxSize().padding(padding)) {
        if (caption) ModuleLabel("Compass", Modifier.padding(bottom = 6.dp))
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val diameter = minOf(maxWidth, maxHeight)
            val radius = diameter / 2
            // The clear circle in the middle, inside the ticks and any letters.
            val inner = radius - compassBand(radius) - if (radius >= COMPASS_LETTERS_FROM) COMPASS_LETTER_RING else 4.dp
            CompassRose(dial, Modifier.size(diameter), arrow = false)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = cardinal,
                    color = RideColors.OnSurface,
                    fontSize = senseSp(inner * 0.62f),
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = RideFonts.Display,
                    maxLines = 1,
                )
                CompassDegrees(degrees, senseSp((inner * 0.34f).coerceAtLeast(13.dp)))
                when {
                    source.isEmpty() -> Unit
                    inner >= 38.dp -> ModuleLabel(source, color = sourceColor)
                    // Too small a dial for the whole word, which is most 2 x 2 tiles on phones
                    // narrower than about 390 dp. A warning still shows, as the amber "MAG"
                    // that stands in for "CALIBRATE" on the smallest tiles.
                    source == "Calibrate" && inner >= 28.dp -> ModuleLabel("Mag", color = sourceColor)
                }
            }
        }
    }
}

@Composable
private fun CompassDegrees(degrees: String, size: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier) {
    if (degrees.isEmpty()) return
    Text(
        text = degrees,
        modifier = modifier,
        color = RideColors.OnSurface,
        // Shrinks to fit instead of wrapping. In a narrow column with a large font size setting a
        // wrapped "200°" keeps only its first line, and the rider reads 20.
        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = size),
        fontWeight = FontWeight.Medium,
        fontFamily = RideFonts.Display,
        maxLines = 1,
        softWrap = false,
    )
}

/** How deep the ring of tick marks is on a dial of this [radius]. Must match the drawing in [CompassRose]. */
private fun compassBand(radius: Dp): Dp = (radius * 0.17f).coerceIn(7.dp, 20.dp)

/**
 * The compass card: a ring of ticks that turns so the rider's heading is
 * always at the top, under a fixed blue marker. North is red. With [arrow] a
 * pointer in the middle stands for the bike.
 */
@Composable
private fun CompassRose(dial: State<Float>, modifier: Modifier, arrow: Boolean) {
    val measurer = rememberTextMeasurer()
    Canvas(modifier) {
        val radius = min(size.width, size.height) / 2f
        val middle = center
        val band = (radius * 0.17f).coerceIn(7.dp.toPx(), 20.dp.toPx())
        val letters = radius >= COMPASS_LETTERS_FROM.toPx()
        val heading = dial.value

        drawCircle(RideColors.SurfaceHigh.copy(alpha = 0.5f), radius - band - 2.dp.toPx(), middle)
        drawCircle(RideColors.Outline, radius - 0.75.dp.toPx(), middle, style = Stroke(1.5.dp.toPx()))

        rotate(-heading, middle) {
            val top = middle.y - radius + 2.5.dp.toPx()
            for (step in 0 until 24) {
                val bearing = step * 15
                val cardinal = bearing % 90 == 0
                val half = bearing % 45 == 0
                rotate(bearing.toFloat(), middle) {
                    if (bearing == 0) {
                        // North is a red wedge, so it can be found at a glance on the smallest dial.
                        val wedge = Path().apply {
                            moveTo(middle.x, top)
                            lineTo(middle.x - band * 0.5f, top + band)
                            lineTo(middle.x + band * 0.5f, top + band)
                            close()
                        }
                        drawPath(wedge, RideColors.Danger)
                    } else {
                        drawLine(
                            color = when {
                                cardinal -> RideColors.OnSurface
                                half -> RideColors.Muted
                                else -> RideColors.Muted.copy(alpha = 0.55f)
                            },
                            start = Offset(middle.x, top),
                            end = Offset(middle.x, top + band * if (cardinal) 0.95f else if (half) 0.7f else 0.42f),
                            strokeWidth = (if (cardinal) 3.dp else 1.5.dp).toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }

        if (letters) {
            // Placed by hand rather than turned with the card, so they stay upright.
            val ring = radius - band - COMPASS_LETTER_RING.toPx() / 2f
            val style = TextStyle(
                fontFamily = RideFonts.Display,
                fontWeight = FontWeight.SemiBold,
                fontSize = (radius * 0.17f).coerceIn(13.dp.toPx(), 20.dp.toPx()).toSp(),
            )
            for (quarter in 0 until 4) {
                val angle = Math.toRadians((quarter * 90 - heading).toDouble())
                val at = Offset(middle.x + ring * sin(angle).toFloat(), middle.y - ring * cos(angle).toFloat())
                val layout = measurer.measure(SenseWinds[quarter * 2], style)
                drawText(
                    textLayoutResult = layout,
                    color = if (quarter == 0) RideColors.Danger else RideColors.OnSurface,
                    topLeft = Offset(at.x - layout.size.width / 2f, at.y - layout.size.height / 2f),
                )
            }
        }

        // The fixed marker the card turns under.
        val markerHalf = (band * 0.5f).coerceAtLeast(4.dp.toPx())
        val marker = Path().apply {
            moveTo(middle.x - markerHalf, middle.y - radius - 1.dp.toPx())
            lineTo(middle.x + markerHalf, middle.y - radius - 1.dp.toPx())
            lineTo(middle.x, middle.y - radius + band + 2.dp.toPx())
            close()
        }
        drawPath(marker, RideColors.Accent)

        if (arrow) {
            val side = (radius - band - if (letters) COMPASS_LETTER_RING.toPx() else 0f) * 1.05f
            val left = middle.x - side / 2f
            val topEdge = middle.y - side / 2f
            val pointer = Path().apply {
                moveTo(left + 0.50f * side, topEdge + 0.12f * side)
                lineTo(left + 0.78f * side, topEdge + 0.86f * side)
                lineTo(left + 0.50f * side, topEdge + 0.70f * side)
                lineTo(left + 0.22f * side, topEdge + 0.86f * side)
                close()
            }
            drawPath(pointer, RideColors.Accent)
        }
    }
}

/** A straightened-out piece of the compass card that slides sideways past a fixed marker. */
@Composable
private fun CompassTape(dial: State<Float>, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    Canvas(modifier) {
        val heading = dial.value
        val span = 110f // degrees of compass visible across the strip
        val perDegree = size.width / span
        val middle = size.width / 2f
        val top = ((size.height - 36.dp.toPx()) / 2f).coerceAtLeast(0f)
        val tickTop = top + 7.dp.toPx()
        val large = TextStyle(fontFamily = RideFonts.Display, fontWeight = FontWeight.SemiBold, fontSize = 14.dp.toSp())
        val small = TextStyle(fontFamily = RideFonts.Display, fontWeight = FontWeight.Medium, fontSize = 11.dp.toSp())

        for (step in 0 until 24) {
            val bearing = step * 15
            val away = angleDifference(heading.toDouble(), bearing.toDouble()).toFloat()
            if (abs(away) > span / 2f) continue
            val x = middle + away * perDegree
            val cardinal = bearing % 90 == 0
            val half = bearing % 45 == 0
            // Marks fade out towards the ends instead of being cut off.
            val fade = (1f - (abs(away) / (span / 2f)).pow(2)).coerceIn(0f, 1f)
            val color = when {
                bearing == 0 -> RideColors.Danger
                cardinal -> RideColors.OnSurface
                else -> RideColors.Muted
            }.copy(alpha = fade)
            drawLine(
                color = color,
                start = Offset(x, tickTop),
                end = Offset(x, tickTop + (if (cardinal) 9.dp else if (half) 7.dp else 4.dp).toPx()),
                strokeWidth = (if (cardinal) 2.5.dp else 1.5.dp).toPx(),
                cap = StrokeCap.Round,
            )
            if (half) {
                val layout = measurer.measure(SenseWinds[bearing / 45], if (cardinal) large else small)
                drawText(
                    textLayoutResult = layout,
                    color = color,
                    topLeft = Offset(x - layout.size.width / 2f, tickTop + 11.dp.toPx()),
                )
            }
        }

        val marker = Path().apply {
            moveTo(middle - 5.dp.toPx(), top)
            lineTo(middle + 5.dp.toPx(), top)
            lineTo(middle, top + 6.dp.toPx())
            close()
        }
        drawPath(marker, RideColors.Accent)
    }
}

/**
 * The angle to draw the dial at, eased towards [heading]. It is kept as a
 * running total instead of 0..360 so that going from 350° to 10° turns the
 * dial 20° through north, not 340° the other way.
 */
@Composable
private fun compassDialAngle(heading: Float?, slow: Boolean): State<Float> {
    val total = remember { FloatArray(1) }
    if (heading != null) total[0] += angleDifference(total[0].toDouble(), heading.toDouble()).toFloat()
    return animateFloatAsState(
        targetValue = total[0],
        // GPS reports a course once a second, the sensor many times: glide between the first, just steady the second.
        animationSpec = tween(durationMillis = if (slow) 700 else 180, easing = LinearOutSlowInEasing),
        label = "compass heading",
    )
}

private fun compassWrap(degrees: Float): Float = ((degrees % 360f) + 360f) % 360f

/**
 * Whether to ask the rider to calibrate the compass: the magnetometer's own status
 * ([magneticAccuracy], one of the SensorManager.SENSOR_STATUS_ values) says so, and the phone
 * doesn't overrule it. [spreadRad] is the rotation vector's fifth number: how far off the
 * heading may be, in radians. Phones without an estimate send -1, and Android's own sensor
 * fusion leaves it at 0, so only a positive value is an estimate.
 */
internal fun compassNeedsCalibrating(magneticAccuracy: Int, spreadRad: Float): Boolean {
    val flagged = magneticAccuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
        magneticAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
    return flagged && !(spreadRad > 0f && spreadRad <= 0.5f)
}

/** Degrees to add to a magnetic heading at this place to get a true one. Zero if it can't be worked out. */
private fun compassDeclination(lat: Double, lon: Double, altitudeM: Double): Float = try {
    GeomagneticField(lat.toFloat(), lon.toFloat(), altitudeM.toFloat(), System.currentTimeMillis()).declination
} catch (_: Exception) {
    0f
}

/**
 * The phone's own compass: where the rider is facing relative to magnetic
 * north, from the rotation-vector sensor (which blends the magnetometer with
 * the gyroscope and accelerometer). Runs only between [start] and [stop].
 */
private class CompassSensor(context: Context) : SensorEventListener {

    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val sensor: Sensor? = manager?.let {
        it.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: it.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    }

    // Android marks every rotation-vector reading as highly accurate, whatever state the
    // magnetometer under it is in, so whether the compass needs calibrating is asked of the
    // magnetometer itself.
    private val magnetometer: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private var magneticAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH

    val available: Boolean get() = sensor != null

    /** Smoothed heading in degrees from magnetic north, 0..360. Null before the first reading. */
    var heading: Float? by mutableStateOf(null)
        private set

    /** True while the phone itself says its compass needs calibrating. */
    var lowAccuracy: Boolean by mutableStateOf(false)
        private set

    /** Gives the screen's current rotation, one of the Surface.ROTATION_ values. */
    var screenRotation: () -> Int = { Surface.ROTATION_0 }

    private val matrix = FloatArray(9)
    private val trimmed = FloatArray(4)
    private var listening = false
    private var upright = false
    private var smoothed = Float.NaN
    private var lastEventNanos = 0L
    private var rotation = Surface.ROTATION_0
    private var rotationReadAt = 0L

    fun start() {
        val wanted = sensor ?: return
        if (listening) return
        listening = try {
            manager?.registerListener(this, wanted, SensorManager.SENSOR_DELAY_UI) == true
        } catch (_: Exception) {
            false
        }
        // Only for its calibration state, which changes slowly, so the slowest rate will do.
        // stop() takes it off again along with the rotation vector.
        val calibration = magnetometer
        if (listening && calibration != null) {
            try {
                manager?.registerListener(this, calibration, SensorManager.SENSOR_DELAY_NORMAL)
            } catch (_: Exception) {
                // The heading still works; it just can't be flagged as needing calibration.
            }
        }
    }

    fun stop() {
        if (!listening) return
        listening = false
        try {
            manager?.unregisterListener(this)
        } catch (_: Exception) {
            // Nothing useful to do: the listener is gone either way.
        }
        lastEventNanos = 0L // the next reading is taken as it comes, not blended with a stale one
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor?.type == Sensor.TYPE_MAGNETIC_FIELD) {
            // Read from every reading: onAccuracyChanged stays silent when the first one is already unreliable.
            magneticAccuracy = event.accuracy
            return
        }
        val values = event.values ?: return
        if (values.size < 3) return
        // A sensor hub that is starting up or has just reset can send NaN or infinity. One such
        // reading would leave the heading NaN for good and crash the tile when it is rounded.
        for (i in 0 until minOf(4, values.size)) if (!values[i].isFinite()) return
        // Newer phones append extra numbers that some Android versions refuse to accept.
        val vector = if (values.size > 4) {
            System.arraycopy(values, 0, trimmed, 0, 4)
            trimmed
        } else {
            values
        }
        try {
            SensorManager.getRotationMatrixFromVector(matrix, vector)
        } catch (_: IllegalArgumentException) {
            return
        }
        val raw = facing() ?: return
        if (!raw.isFinite()) return

        val seconds = if (lastEventNanos == 0L) 0f else ((event.timestamp - lastEventNanos) / 1e9f).coerceIn(0f, 0.5f)
        lastEventNanos = event.timestamp
        smoothed = if (smoothed.isNaN() || seconds == 0f) {
            raw
        } else {
            // Blend along the shorter way round, so 359° and 1° average to 0°, not 180°.
            val blend = 1f - exp(-seconds / COMPASS_SMOOTHING_S)
            compassWrap(smoothed + angleDifference(smoothed.toDouble(), raw.toDouble()).toFloat() * blend)
        }
        val shown = heading
        // A NaN shown heading is never "near" anything, so it is replaced outright.
        if (shown == null || !shown.isFinite() || abs(angleDifference(shown.toDouble(), smoothed.toDouble())) >= 0.4) heading = smoothed

        val poor = compassNeedsCalibrating(magneticAccuracy, if (values.size > 4) values[4] else -1f)
        if (poor != lowAccuracy) lowAccuracy = poor
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    /**
     * The compass direction the rider is looking in, from [matrix]. Its columns
     * are the phone's own axes written as east, north and up components.
     */
    private fun facing(): Float? {
        // How squarely the screen faces the sky: 1 lying flat, 0 standing upright.
        val skyward = abs(matrix[8])
        upright = if (upright) skyward < 0.77f else skyward < 0.64f
        val east: Float
        val north: Float
        if (upright) {
            // On a handlebar mount the phone stands up, so its top edge points at
            // the sky. The road ahead is where the back of the phone is facing.
            east = -matrix[2]
            north = -matrix[5]
        } else {
            // Lying flatter, as on a tank bag: ahead is the top of the picture,
            // which is a different edge of the phone in each screen rotation.
            when (currentRotation()) {
                Surface.ROTATION_90 -> {
                    east = matrix[0]
                    north = matrix[3]
                }
                Surface.ROTATION_180 -> {
                    east = -matrix[1]
                    north = -matrix[4]
                }
                Surface.ROTATION_270 -> {
                    east = -matrix[0]
                    north = -matrix[3]
                }
                else -> {
                    east = matrix[1]
                    north = matrix[4]
                }
            }
        }
        if (east * east + north * north < 1e-4f) return null // pointing straight up or down: no direction to speak of
        return compassWrap(Math.toDegrees(atan2(east.toDouble(), north.toDouble())).toFloat())
    }

    private fun currentRotation(): Int {
        val now = SystemClock.elapsedRealtime()
        if (rotationReadAt == 0L || now - rotationReadAt > 1_000L) {
            rotationReadAt = now
            rotation = try {
                screenRotation()
            } catch (_: Exception) {
                rotation
            }
        }
        return rotation
    }
}
