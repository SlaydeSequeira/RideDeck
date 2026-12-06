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
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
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

/**
 * Heights the phone rates worse than this (metres, up or down) are still shown, but nothing is
 * counted from them: a budget phone's GPS height wanders by 5 to 10 m on a flat road, and every
 * wander past the step added climb and descent that weren't there.
 */
private const val ALTITUDE_WORST_VERTICAL_M = 20f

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
        // Unknown before Android 8 and on some phones; then only the fixed step guards against wander.
        val vertical = fix.verticalAccuracyM?.takeIf { it.isFinite() } ?: 0f
        if (standing || now < settleUntilMs || vertical > ALTITUDE_WORST_VERTICAL_M) {
            // Parked, the height GPS reports still drifts by several metres, after a jump the
            // smoothed height is still catching up, and a height the phone itself doubts may be
            // off by tens of metres. None of that is climbing.
            anchorM = height
            trendFromM = height
            trendFromMs = now
            trend = AltitudeTrend.LEVEL
            return
        }

        // A phone that rates its height less sure needs a bigger move before it counts, so how much
        // climbing a flat ride records depends less on the phone's GPS chip.
        val step = maxOf(ALTITUDE_STEP_M, 0.5 * vertical)
        val change = height - anchorM
        if (change >= step) {
            climbM += change
            anchorM = height
        } else if (change <= -step) {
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

/** The smallest the height is drawn at; any smaller and it can't be read at a glance. */
private val ALTITUDE_NUMBER_MIN = 10.sp

/** Space (dp) between the height and the unit beside it. */
private const val ALTITUDE_BESIDE_GAP_DP = 6f

/** What sits beside the height: the unit with its arrow (and any warning), the unit alone, or nothing. */
internal enum class AltitudeBeside { ALL, UNIT, NOTHING }

/**
 * What fits beside the height in [room] without squeezing the height narrower than [number], its
 * width at the smallest size it is drawn at. [all] is the width of everything that normally sits
 * beside it, [unit] that of the unit alone. All widths are in dp.
 *
 * The unit, arrow and warning are laid out first and the height gets what is left. In a narrow
 * tile (two columns, or under the settings button) that was a few dp: the height stopped shrinking
 * at its smallest size and its digits were cut off, so "312" read as "3". The height matters
 * more than what sits beside it; the warning still shows in the dimmed height and is read out.
 */
internal fun altitudeBeside(room: Float, number: Float, all: Float, unit: Float): AltitudeBeside {
    val left = room - number - ALTITUDE_BESIDE_GAP_DP
    return when {
        all <= left -> AltitudeBeside.ALL
        unit <= left -> AltitudeBeside.UNIT
        else -> AltitudeBeside.NOTHING
    }
}

/** The height as FitText draws it, before its size is chosen. */
private val ALTITUDE_NUMBER_STYLE = TextStyle(
    fontWeight = FontWeight.Bold,
    fontFamily = RideFonts.Display,
    fontFeatureSettings = "tnum",
)

/** The same as ModuleLabel's, so a caption can be measured before it is placed. */
private val ALTITUDE_CAPTION_STYLE = TextStyle(
    fontSize = 11.sp,
    fontWeight = FontWeight.Medium,
    fontFamily = RideFonts.Display,
    letterSpacing = 1.2.sp,
)

private fun altitudeUnitStyle(size: Int) =
    TextStyle(fontSize = size.sp, fontFamily = RideFonts.Display, fontWeight = FontWeight.Medium)

/** The warning beside a one-line tile's height: small above a height, larger in place of the unit. */
private fun altitudeStripStatusStyle(known: Boolean) =
    TextStyle(fontSize = if (known) 11.sp else 13.sp, fontWeight = if (known) null else FontWeight.Medium)

/** Measures text as this tile draws it, in dp, so a layout can tell what fits before placing anything. */
private class AltitudeTextWidths(
    private val measurer: TextMeasurer,
    private val density: Density,
    /** The style Text starts from here; FitText starts from nothing. */
    private val textStyle: TextStyle,
) {
    private fun measure(text: String, style: TextStyle): Dp =
        with(density) { measurer.measure(text, style, maxLines = 1, softWrap = false).size.width.toDp() }

    /** The height at its smallest size, with a dp to spare for rounding. */
    fun number(text: String): Dp = measure(text, ALTITUDE_NUMBER_STYLE.copy(fontSize = ALTITUDE_NUMBER_MIN)) + 1.dp

    /** [AltitudeUnit] at [size], with or without its arrow. */
    fun unit(view: AltitudeView, size: Int, arrow: Boolean): Dp {
        val text = measure(view.height.unit, textStyle.merge(altitudeUnitStyle(size)))
        return if (arrow) text + 5.dp + (size * 0.7f).dp else text
    }

    /** Text drawn by Text in [style]. */
    fun plain(text: String, style: TextStyle): Dp = measure(text, textStyle.merge(style))

    /** A ModuleLabel caption. */
    fun caption(label: String): Dp = plain(label.uppercase(), ALTITUDE_CAPTION_STYLE)
}

@Composable
private fun rememberAltitudeTextWidths(): AltitudeTextWidths {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = LocalTextStyle.current
    return remember(measurer, density, style) { AltitudeTextWidths(measurer, density, style) }
}

/** One line: the height with its unit, and the climb so far when the tile is wide enough. */
@Composable
private fun AltitudeStrip(view: AltitudeView, wide: Boolean) {
    val widths = rememberAltitudeTextWidths()
    Row(
        Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Measured after the climb figures, so maxWidth is what is left for the height and its unit.
        BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxHeight()) {
            val status = view.signal.word
            // With no height yet a unit would label nothing, so the warning takes its place.
            val unitShown = view.known || status == null
            val all = maxOf(
                status?.let { widths.plain(it, altitudeStripStatusStyle(view.known)) } ?: 0.dp,
                if (unitShown) widths.unit(view, 13, arrow = true) else 0.dp,
            )
            val beside = altitudeBeside(
                room = maxWidth.value,
                number = widths.number(view.height.value).value,
                all = all.value,
                unit = widths.unit(view, 13, arrow = false).value,
            )
            Row(Modifier.fillMaxHeight()) {
                FitText(
                    text = view.height.value,
                    modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                    color = view.ink,
                    weight = FontWeight.Bold,
                    minSize = ALTITUDE_NUMBER_MIN,
                    alignment = Alignment.CenterStart,
                )
                if (beside != AltitudeBeside.NOTHING) {
                    Spacer(Modifier.width(ALTITUDE_BESIDE_GAP_DP.dp))
                    // The unit shares the number's baseline; a warning, when there is one, sits above it.
                    Column(Modifier.alignBy(LastBaseline)) {
                        if (beside == AltitudeBeside.ALL && status != null) {
                            Text(
                                text = status,
                                color = altitudeStatusColor(view.signal),
                                style = LocalTextStyle.current.merge(altitudeStripStatusStyle(view.known)),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        if (beside == AltitudeBeside.UNIT || unitShown) {
                            AltitudeUnit(view, size = 13, arrow = beside == AltitudeBeside.ALL)
                        }
                    }
                }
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
    val widths = rememberAltitudeTextWidths()
    val room = width - pad * 2
    val status = if (width >= ALTITUDE_SENTENCE_FROM) view.signal.sentence else view.signal.word
    // A two-column tile has room for "ALTITUDE" or the status, not both, and the status cut down to
    // "SE…" or "AL…" told the rider nothing, not even that a tap puts it right. The height and its
    // unit already say what the tile is, so the status wins.
    val captioned = status == null ||
        widths.caption("Altitude") + 10.dp + widths.caption(status) <= room
    val unitSize = if (height >= 150.dp) 20 else 15
    val beside = altitudeBeside(
        room = room.value,
        number = widths.number(view.height.value).value,
        all = widths.unit(view, unitSize, arrow = true).value,
        unit = widths.unit(view, unitSize, arrow = false).value,
    )
    Column(Modifier.fillMaxSize().padding(pad)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (captioned) ModuleLabel("Altitude")
            if (status != null) {
                if (captioned) Spacer(Modifier.width(10.dp))
                ModuleLabel(status, color = altitudeStatusColor(view.signal))
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth()) {
            FitText(
                text = view.height.value,
                modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                color = view.ink,
                weight = FontWeight.Bold,
                minSize = ALTITUDE_NUMBER_MIN,
                alignment = Alignment.CenterStart,
            )
            if (beside != AltitudeBeside.NOTHING) {
                Spacer(Modifier.width(ALTITUDE_BESIDE_GAP_DP.dp))
                AltitudeUnit(
                    view,
                    size = unitSize,
                    arrow = beside == AltitudeBeside.ALL,
                    modifier = Modifier.alignByBaseline(),
                )
            }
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

/**
 * "m" or "ft", followed by an arrow while the road is going up or down. Without [arrow] (a tile
 * too narrow for it) the way the road is going is still read out.
 */
@Composable
private fun AltitudeUnit(view: AltitudeView, size: Int, modifier: Modifier = Modifier, arrow: Boolean = true) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // AltitudeTextWidths.unit measures this same style and the arrow's size and spacing.
        Text(
            text = view.height.unit,
            modifier = Modifier.alignByBaseline(),
            color = RideColors.Muted,
            style = LocalTextStyle.current.merge(altitudeUnitStyle(size)),
            maxLines = 1,
            softWrap = false,
        )
        if (arrow) {
            Spacer(Modifier.width(5.dp))
            AltitudeTrendArrow(view.trend, Modifier.size((size * 0.7f).dp))
        }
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
