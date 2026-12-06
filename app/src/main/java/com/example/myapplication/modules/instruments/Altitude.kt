package com.example.myapplication.modules.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.core.Fix
import com.example.myapplication.core.Quantity
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.altitude
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min

/** Tiles shorter than this show one line; taller ones add the climb and descent underneath. */
private val ALTITUDE_STACKED_FROM = 96.dp

/** From this width the caption has room for the whole status sentence beside "ALTITUDE". */
private val ALTITUDE_SENTENCE_FROM = 280.dp

/** From this width a one-line tile also has room for the climb so far. */
private val ALTITUDE_WIDE_FROM = 170.dp

/** A reading older than this on arrival is yesterday's news and is skipped. */
private const val ALTITUDE_FRESH_MS = 5_000L

/** Readings the phone itself rates worse than this (metres) are skipped. */
private const val ALTITUDE_WORST_ACCURACY_M = 35f

/** After this long without a reading, counting starts again from the new height. */
private const val ALTITUDE_GAP_S = 60.0

/** Height from GPS jitters by metres from one second to the next; it is averaged over about this long. */
private const val ALTITUDE_SMOOTHING_S = 6.0

/** The height has to move this far (metres) one way before it counts as climbing or descending. */
private const val ALTITUDE_STEP_M = 4.0

/** Slower than this (m/s) the rider is taken to be standing, and wandering readings are ignored. */
private const val ALTITUDE_STANDING_MPS = 0.8f

/**
 * Reported height moving faster than this (m/s) is a jump in the readings, not a
 * road: the phone switched how it measures height, or the demo ride started or
 * stopped. Even a 20% grade at motorway speed climbs about 5.5 m/s.
 */
private const val ALTITUDE_JUMP_MPS = 10.0

/**
 * After such a jump the smoothed height takes at least this long to catch up, and a
 * big jump longer. None of that counts.
 */
private const val ALTITUDE_SETTLE_S = 20.0

/** The arrow shows which way the height went over a stretch this long... */
private const val ALTITUDE_TREND_S = 8.0

/** ...provided it changed faster than this, in metres per second (about a 2% slope at town speed). */
private const val ALTITUDE_TREND_MPS = 0.3

internal enum class AltitudeTrend(val word: String?) {
    CLIMBING("climbing"),
    LEVEL(null),
    DESCENDING("descending"),
}

/**
 * Follows the rider's height above sea level and adds up the climbing and
 * descending. One of these lives for as long as the app is open (it comes from
 * RideServices.service), so the totals survive the tile leaving the screen.
 *
 * Its properties are Compose state. Use from the main thread.
 */
internal class AltitudeTracker(services: RideServices) {
    /** Smoothed height in metres, or null until the phone has reported one. */
    var heightM: Double? by mutableStateOf(null)
        private set

    /**
     * False while positions keep coming but none with a height worth using (in a tunnel or a car
     * park the phone may only have Wi-Fi and cell-tower positions, which mostly carry none): then
     * [heightM] and [trend] are out of date, although the position itself is not.
     */
    var current: Boolean by mutableStateOf(false)
        private set

    /** Metres climbed since the app started or since [reset]. */
    var climbM: Double by mutableDoubleStateOf(0.0)
        private set

    /** Metres descended since the app started or since [reset]. */
    var descentM: Double by mutableDoubleStateOf(0.0)
        private set

    var trend: AltitudeTrend by mutableStateOf(AltitudeTrend.LEVEL)
        private set

    /** The height at which the last counted climb or descent ended. */
    private var anchorM = 0.0
    private var lastMs = 0L

    /** The last height as the phone reported it, before smoothing. */
    private var lastReportedM = 0.0

    /** Until this time a jump in the readings is still settling, and nothing is counted. */
    private var settleUntilMs = 0L

    // Where the height was at the start of the stretch the trend arrow is judged over.
    private var trendFromM = 0.0
    private var trendFromMs = 0L

    init {
        services.scope.launch {
            services.location.fix.collect { fix ->
                if (fix != null) runCatching { accept(fix) }
            }
        }
    }

    /** Starts the climb and descent again from zero. */
    fun reset() {
        climbM = 0.0
        descentM = 0.0
        heightM?.let { anchorM = it }
    }

    private fun accept(fix: Fix) {
        if (fix.ageMs > ALTITUDE_FRESH_MS) return
        // Android hands on whatever height a mock-location app sets (external GPS receivers use one),
        // even one that is not a number. It would stay in the smoothed height for good, and crash
        // the app when rounded for display.
        val reported = fix.altitudeM?.takeIf { it.isFinite() }
        if (reported == null || (fix.accuracyM ?: 0f) > ALTITUDE_WORST_ACCURACY_M) {
            // One such position now and then is normal; a run of them leaves the height on show behind.
            if (fix.elapsedRealtimeMs - lastMs > ALTITUDE_FRESH_MS) current = false
            return
        }
        current = true

        val now = fix.elapsedRealtimeMs
        val previous = heightM
        val seconds = (now - lastMs) / 1000.0
        if (previous == null || seconds > ALTITUDE_GAP_S || seconds < 0.0) {
            // The first height, or the first after a gap (a tunnel, the app in the background).
            // What happened in between wasn't seen, so it isn't counted: start again from here.
            startFrom(reported, now)
            return
        }
        if (seconds == 0.0) return // the same reading handed over twice
        if (abs(reported - lastReportedM) / seconds > ALTITUDE_JUMP_MPS) {
            // The smoothed height closes the same share of the gap every second, so a big jump (the
            // demo ride starting hundreds of metres below home) still has tens of metres to go after
            // ALTITUDE_SETTLE_S, and they would count as a descent. Wait until under a metre is left.
            val settleS = maxOf(ALTITUDE_SETTLE_S, ALTITUDE_SMOOTHING_S * ln(abs(reported - previous)))
            settleUntilMs = maxOf(settleUntilMs, now + (settleS * 1000).toLong())
        }
        lastMs = now
        lastReportedM = reported

        val height = previous + (reported - previous) * (1.0 - exp(-seconds / ALTITUDE_SMOOTHING_S))
        heightM = height

        // No speed from the phone means there is no telling, and moving is the safer guess.
        val standing = (fix.speedMps ?: Float.MAX_VALUE) < ALTITUDE_STANDING_MPS
        if (standing || now < settleUntilMs) {
            // Parked, the height GPS reports still drifts by several metres, and after a jump
            // the smoothed height is still catching up. None of that is climbing.
            anchorM = height
            trendFromM = height
            trendFromMs = now
            trend = AltitudeTrend.LEVEL
            return
        }

        val change = height - anchorM
        if (change >= ALTITUDE_STEP_M) {
            climbM += change
            anchorM = height
        } else if (change <= -ALTITUDE_STEP_M) {
            descentM -= change
            anchorM = height
        }

        val stretch = (now - trendFromMs) / 1000.0
        if (stretch >= ALTITUDE_TREND_S) {
            val rate = (height - trendFromM) / stretch
            trend = when {
                rate > ALTITUDE_TREND_MPS -> AltitudeTrend.CLIMBING
                rate < -ALTITUDE_TREND_MPS -> AltitudeTrend.DESCENDING
                else -> AltitudeTrend.LEVEL
            }
            trendFromM = height
            trendFromMs = now
        }
    }

    private fun startFrom(height: Double, now: Long) {
        lastMs = now
        lastReportedM = height
        settleUntilMs = 0L
        heightM = height
        anchorM = height
        trendFromM = height
        trendFromMs = now
        trend = AltitudeTrend.LEVEL
    }
}

/**
 * Height above sea level. With room it also shows how much the rider has
 * climbed and descended; pressing and holding the tile sets those back to zero.
 */
@Composable
fun AltitudeModule(services: RideServices, modifier: Modifier = Modifier) {
    val tracker = remember(services) { services.service { AltitudeTracker(services) } }
    val location = rideLocation(services)
    val signal = location.signal
    val units = services.settings.units

    val height = tracker.heightM
    val live = signal == RideSignal.OK && height != null && tracker.current
    val view = AltitudeView(
        height = height?.let { units.altitude(it) } ?: Quantity("--", units.altitude(0.0).unit),
        known = height != null,
        // A height from before the signal (or the phone's height reading) went is still roughly
        // right, so it stays, dimmed.
        ink = if (live) RideColors.OnSurface else RideColors.Muted,
        trend = if (live) tracker.trend else AltitudeTrend.LEVEL,
        climbed = units.altitude(tracker.climbM),
        descended = units.altitude(tracker.descentM),
        signal = signal,
    )

    val spoken = buildString {
        if (height != null) append("Altitude ").append(view.height) else append("Altitude unknown")
        view.trend.word?.let { append(", ").append(it) }
        signal.sentence?.let { append(". ").append(it) }
        append(". Climbed ").append(view.climbed).append(", descended ").append(view.descended)
    }

    // The captions, unit and climb figures sit in rows of a set size, with the height filling what
    // is left. A larger system font (up to 200% on Android 14) pushed the climb figures out of a
    // one-row tile and squeezed the height itself to nothing on a two-row one, so text here never
    // grows past the size the layout was made for (a smaller font setting still shrinks it).
    val density = LocalDensity.current
    val tileDensity = remember(density) { Density(density.density, min(density.fontScale, 1f)) }
    RideTile {
        CompositionLocalProvider(LocalDensity provides tileDensity) {
            BoxWithConstraints(
                modifier
                    .fillMaxSize()
                    .combinedClickable(
                        onClickLabel = signal.action,
                        role = Role.Button,
                        onLongClickLabel = "Reset climb and descent",
                        onLongClick = tracker::reset,
                        onClick = { if (signal.needsRider) location.resolve() },
                    )
                    .clearAndSetSemantics { contentDescription = spoken },
            ) {
                if (maxHeight < ALTITUDE_STACKED_FROM) {
                    AltitudeStrip(view, wide = maxWidth >= ALTITUDE_WIDE_FROM)
                } else {
                    AltitudeStacked(
                        view = view,
                        width = maxWidth,
                        height = maxHeight,
                        pad = if (minOf(maxWidth, maxHeight) < 140.dp) 10.dp else 12.dp,
                    )
                }
            }
        }
    }
}

/** Everything a layout needs to draw the tile, already in the rider's units. */
private class AltitudeView(
    val height: Quantity,
    /** False while there has been no height at all, and [height] is only a placeholder. */
    val known: Boolean,
    val ink: Color,
    val trend: AltitudeTrend,
    val climbed: Quantity,
    val descended: Quantity,
    val signal: RideSignal,
)

private fun altitudeStatusColor(signal: RideSignal): Color =
    if (signal.needsRider) RideColors.Accent else RideColors.Warn

/** One line: the height with its unit, and the climb so far when the tile is wide enough. */
@Composable
private fun AltitudeStrip(view: AltitudeView, wide: Boolean) {
    Row(
        Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f, fill = false).fillMaxHeight()) {
            FitText(
                text = view.height.value,
                modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                color = view.ink,
                weight = FontWeight.Bold,
                alignment = Alignment.CenterStart,
            )
            Spacer(Modifier.width(6.dp))
            // The unit shares the number's baseline; a warning, when there is one, sits above it.
            // With no height yet a unit would label nothing, so the warning takes its place.
            Column(Modifier.alignBy(LastBaseline)) {
                val status = view.signal.word
                if (status != null) {
                    Text(
                        text = status,
                        color = altitudeStatusColor(view.signal),
                        fontSize = if (view.known) 11.sp else 13.sp,
                        fontWeight = if (view.known) null else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (view.known || status == null) AltitudeUnit(view, size = 13)
            }
        }
        if (wide) {
            Spacer(Modifier.width(10.dp))
            RideStat("Climb", view.climbed.value, view.climbed.unit, valueColor = view.ink)
        }
    }
}

/** Taller tiles: a caption, the height as large as it goes, then climbed and descended. */
@Composable
private fun AltitudeStacked(view: AltitudeView, width: Dp, height: Dp, pad: Dp) {
    val pair = width >= 150.dp
    Column(Modifier.fillMaxSize().padding(pad)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ModuleLabel("Altitude")
            val status = if (width >= ALTITUDE_SENTENCE_FROM) view.signal.sentence else view.signal.word
            if (status != null) {
                Spacer(Modifier.width(10.dp))
                ModuleLabel(status, color = altitudeStatusColor(view.signal))
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            FitText(
                text = view.height.value,
                modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                color = view.ink,
                weight = FontWeight.Bold,
                alignment = Alignment.CenterStart,
            )
            Spacer(Modifier.width(6.dp))
            AltitudeUnit(view, size = if (height >= 150.dp) 20 else 15, modifier = Modifier.alignByBaseline())
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            RideStat("Climbed", view.climbed.value, view.climbed.unit, Modifier.weight(1f), valueColor = view.ink)
            if (pair) {
                RideStat("Descended", view.descended.value, view.descended.unit, Modifier.weight(1f), valueColor = view.ink)
            }
        }
        if (height >= 170.dp) {
            Spacer(Modifier.height(6.dp))
            // Without this line nobody would find the gesture.
            ModuleLabel("Hold to reset")
        }
    }
}

/** "m" or "ft", followed by an arrow while the road is going up or down. */
@Composable
private fun AltitudeUnit(view: AltitudeView, size: Int, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = view.height.unit,
            modifier = Modifier.alignByBaseline(),
            color = RideColors.Muted,
            fontSize = size.sp,
            fontFamily = RideFonts.Display,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
        Spacer(Modifier.width(5.dp))
        AltitudeTrendArrow(view.trend, Modifier.size((size * 0.7f).dp))
    }
}

/** A small filled triangle pointing the way the height is going. Level draws nothing but keeps its place. */
@Composable
private fun AltitudeTrendArrow(trend: AltitudeTrend, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (trend == AltitudeTrend.LEVEL) return@Canvas
        val up = trend == AltitudeTrend.CLIMBING
        val tipY = if (up) size.height * 0.1f else size.height * 0.9f
        val baseY = if (up) size.height * 0.9f else size.height * 0.1f
        val arrow = Path().apply {
            moveTo(size.width / 2f, tipY)
            lineTo(size.width, baseY)
            lineTo(0f, baseY)
            close()
        }
        drawPath(arrow, RideColors.Accent)
    }
}
