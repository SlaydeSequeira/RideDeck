package com.example.myapplication.modules.instruments

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.core.Quantity
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.altitude
import com.example.myapplication.core.formatDuration
import com.example.myapplication.core.speed
import com.example.myapplication.core.tripDistance
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import com.example.myapplication.ui.RoundButton
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.min

/** The page's content never grows wider than this, so it reads well on a tablet or a phone held sideways. */
private val RIDE_PAGE_MAX_WIDTH = 720.dp

/** Narrower than this, the current ride's figures go two to a line instead of three. */
private val RIDE_PAGE_THREE_ACROSS_FROM = 360.dp

/**
 * Opens the ride page over the whole dashboard, the way the music library
 * opens: the current ride with everything measured about it, then the rides
 * finished before it. Back, or the close button, puts the dashboard back.
 */
internal fun showRidePage(services: RideServices) {
    services.overlay.show { RidePage(services, onClose = services.overlay::dismiss) }
}

@Composable
private fun RidePage(services: RideServices, onClose: () -> Unit) {
    val session = remember(services) { services.service { RideSession(services) } }
    val units = services.settings.units
    val phase = session.phase
    // A finished ride is already in the list of past rides; it is shown once, on top.
    val past = session.pastRides.let { rides ->
        if (phase == RideSessionPhase.FINISHED) rides.filterNot { it.startedAtMs == session.startedAtMs } else rides
    }

    BackHandler(onBack = onClose)
    Column(
        Modifier
            .fillMaxSize()
            .background(RideColors.Background)
            // Swallow every touch, so nothing reaches the dashboard hidden underneath.
            .pointerInput(Unit) {}
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Rides",
                color = RideColors.OnSurface,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            RoundButton(Glyph.Close, "Close", onClose)
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item(key = "current") {
                CurrentRideCard(session, units, Modifier.widthIn(max = RIDE_PAGE_MAX_WIDTH).fillMaxWidth())
            }
            item(key = "past-title") {
                PastRidesTitle(past, units, Modifier.widthIn(max = RIDE_PAGE_MAX_WIDTH).fillMaxWidth())
            }
            if (past.isEmpty()) {
                item(key = "past-empty") {
                    Text(
                        "Rides you finish are listed here, the last ${RideHistoryStore.MAX_RIDES} of them.",
                        color = RideColors.Muted,
                        fontSize = 16.sp,
                        modifier = Modifier.widthIn(max = RIDE_PAGE_MAX_WIDTH).fillMaxWidth().padding(horizontal = 4.dp),
                    )
                }
            } else {
                items(past) { ride ->
                    PastRideCard(ride, units, Modifier.widthIn(max = RIDE_PAGE_MAX_WIDTH).fillMaxWidth())
                }
            }
        }
    }
}

/** The ride under way (or just finished): a big clock and every figure the tile has no room for. */
@Composable
private fun CurrentRideCard(session: RideSession, units: UnitSystem, modifier: Modifier) {
    val phase = session.phase
    val shape = RoundedCornerShape(22.dp)
    val running = phase == RideSessionPhase.RUNNING
    Column(
        modifier
            .clip(shape)
            .background(RideColors.Surface)
            .border(1.dp, if (running) RideColors.Accent.copy(alpha = 0.5f) else RideColors.Outline, shape)
            .semantics(mergeDescendants = true) {}
            .padding(20.dp),
    ) {
        if (phase == RideSessionPhase.IDLE) {
            Text("No ride under way", color = RideColors.OnSurface, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "Tap Start ride on the ride tile and it is measured here as you go.",
                color = RideColors.Muted,
                fontSize = 16.sp,
            )
        } else {
            CurrentRideFigures(session, units)
        }
    }
}

/** The clock and figures of a ride that has been started. */
@Composable
private fun CurrentRideFigures(session: RideSession, units: UnitSystem) {
    val phase = session.phase
    val running = phase == RideSessionPhase.RUNNING
    val elapsed = if (running) sessionRunningClock(session) else session.elapsedMs()
    val moving = min(session.movingMs, elapsed)
    val (label, color) = when (phase) {
        RideSessionPhase.RUNNING -> "Riding now" to RideColors.Good
        RideSessionPhase.PAUSED -> "Paused" to RideColors.Warn
        else -> "Finished" to RideColors.Muted
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        RideDot(color, pulsing = running, size = 10.dp)
        Spacer(Modifier.width(10.dp))
        PageCaption(label, color = color, modifier = Modifier.weight(1f))
        if (session.startedAtMs > 0L) {
            PageCaption("Started ${rideTimeOfDay(session.startedAtMs)}")
        }
    }
    Text(
        formatDuration(elapsed),
        color = RideColors.OnSurface,
        fontSize = 72.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = RideFonts.Display,
        maxLines = 1,
        softWrap = false,
    )
    PageCaption("Riding time, pauses left out")
    Spacer(Modifier.height(18.dp))

    val stats = listOf(
        PageFigure("Distance", units.tripDistance(session.distanceM)),
        PageFigure("Avg speed", units.speed(session.averageSpeedMps)),
        PageFigure("Top speed", units.speed(session.topSpeedMps)),
        PageFigure("Moving", formatDuration(moving)),
        // Time the clock ran with the bike standing: lights, fuel, traffic.
        PageFigure("Stopped", formatDuration(elapsed - moving)),
        PageFigure("Climb", if (session.climbKnown) units.altitude(session.climbM) else null),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= RIDE_PAGE_THREE_ACROSS_FROM) 3 else 2
        PageFigures(stats, columns, valueSize = 32.sp, rowGap = 14.dp)
    }
}

/** "Previous rides", with the totals across all of them when there are any. */
@Composable
private fun PastRidesTitle(past: List<RideRecord>, units: UnitSystem, modifier: Modifier) {
    Column(modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp)) {
        Text("Previous rides", color = RideColors.OnSurface, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        if (past.isNotEmpty()) {
            val distance = units.tripDistance(past.sumOf { it.distanceM })
            val time = rideHoursAndMinutes(past.sumOf { it.rideMs })
            Text(
                "${past.size} ${if (past.size == 1) "ride" else "rides"} · ${distance.value} ${distance.unit} · $time",
                color = RideColors.Muted,
                fontSize = 15.sp,
            )
        }
    }
}

/** One finished ride: when it was, how far, and how it went. */
@Composable
private fun PastRideCard(ride: RideRecord, units: UnitSystem, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier
            .clip(shape)
            .background(RideColors.Surface)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 18.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    rideDay(ride.startedAtMs),
                    color = RideColors.OnSurface,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(rideTimeOfDay(ride.startedAtMs), color = RideColors.Muted, fontSize = 14.sp, maxLines = 1)
            }
            val distance = units.tripDistance(ride.distanceM)
            RideReading(distance.value, distance.unit, 30.sp)
        }
        Spacer(Modifier.height(12.dp))
        val valueSize = 19.sp
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Four to a line need about 3.3 times the figure's size each ("1:02:03", "48 km/h").
            // With a large system font that no longer fits and the figures were cut short, so
            // they go two to a line instead; the rider's font setting is kept.
            val fourAcross = maxWidth / 4 >= with(LocalDensity.current) { valueSize.toDp() } * 3.3f
            PageFigures(
                listOf(
                    PageFigure("Time", formatDuration(ride.rideMs)),
                    PageFigure("Avg", units.speed(ride.averageSpeedMps)),
                    PageFigure("Top", units.speed(ride.topSpeedMps)),
                    PageFigure("Climb", ride.climbM?.let { units.altitude(it) }),
                ),
                columns = if (fourAcross) 4 else 2,
                valueSize = valueSize,
                rowGap = if (fourAcross) 0.dp else 8.dp,
            )
        }
    }
}

/** A caption and a figure. A null [quantity] means not measured, shown as a dash. */
private class PageFigure(val label: String, val value: String, val unit: String?) {
    constructor(label: String, quantity: Quantity?) : this(label, quantity?.value ?: "–", quantity?.unit)
    constructor(label: String, text: String) : this(label, text, null)
}

/** [figures] in a grid, [columns] to a line. */
@Composable
private fun PageFigures(figures: List<PageFigure>, columns: Int, valueSize: TextUnit, rowGap: Dp) {
    Column(verticalArrangement = Arrangement.spacedBy(rowGap)) {
        figures.chunked(columns).forEach { line ->
            Row(Modifier.fillMaxWidth()) {
                line.forEach { figure ->
                    Column(Modifier.weight(1f)) {
                        PageCaption(figure.label)
                        RideReading(figure.value, figure.unit, valueSize)
                    }
                }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** The tile's caption style, a size up for a page read at arm's length. */
@Composable
private fun PageCaption(text: String, modifier: Modifier = Modifier, color: Color = RideColors.Muted) {
    Text(
        text.uppercase(),
        modifier = modifier,
        color = color,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = RideFonts.Display,
        letterSpacing = 1.2.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** "Today", "Yesterday", "Sat 5 Dec", or with the year once it isn't this year's. */
@Composable
private fun rideDay(atMs: Long): String {
    if (DateUtils.isToday(atMs)) return "Today"
    if (DateUtils.isToday(atMs + DateUtils.DAY_IN_MILLIS)) return "Yesterday"
    // Read from the configuration, so the page follows a change of the phone's language.
    val locale = LocalConfiguration.current.locales[0]
    val thisYear = remember { Calendar.getInstance().get(Calendar.YEAR) }
    val then = Calendar.getInstance().apply { timeInMillis = atMs }.get(Calendar.YEAR)
    val skeleton = if (then == thisYear) "EEEdMMM" else "EEEdMMMyyyy"
    return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(Date(atMs))
}

/** The time of day in the phone's own 12 or 24 hour style. */
@Composable
private fun rideTimeOfDay(atMs: Long): String = DateFormat.getTimeFormat(LocalContext.current).format(Date(atMs))

/** A long stretch of riding: "3 h 25 min", or "40 min" under an hour. */
private fun rideHoursAndMinutes(ms: Long): String {
    val minutes = (ms / 60_000L).coerceAtLeast(0L)
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}
