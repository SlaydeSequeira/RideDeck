package com.example.myapplication.modules.instruments

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.myapplication.core.Quantity
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.formatDuration
import com.example.myapplication.core.speed
import com.example.myapplication.core.tripDistance
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.GlyphIcon
import com.example.myapplication.ui.PillButton
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideDialog
import kotlinx.coroutines.delay
import kotlin.math.min

/** How long "End ride?" stays up before the tile goes back to normal by itself. */
private const val SESSION_CONFIRM_MS = 4_000L

/**
 * After the buttons change (a ride ended, say), the main one ignores taps this
 * long: a glove's double tap or a bounce on "End ride" must not land on the
 * "New ride" that takes its place and wipe the ride just finished.
 */
private const val SESSION_SETTLE_MS = 800L

/** Narrower than this, the main button shows only its icon; its name is still read out. */
private val SESSION_LABEL_FROM = 96.dp

/** About what "1:02:03" or "199 km/h" needs at the wide layout's size. */
private val SESSION_STAT_MIN_WIDTH = 72.dp

/** Narrower figures than this get short captions: "AVG SPEED", the longest, needs about 60 dp. */
private val SESSION_CAPTION_FROM = 62.dp

/**
 * The wide layout's least height: one line of figures (35 dp) over the buttons (44 dp) and
 * the gap between them. A lower wide tile (two rows on a phone held sideways) cut the
 * figures off at the bottom, so it gets the small layout instead.
 */
private val SESSION_WIDE_FROM_HEIGHT = 85.dp

/**
 * Below this height the small layout's time row would be under 30 dp, too low for both the
 * time and the 17 sp distance (which was cut off at the bottom), so the distance is dropped.
 */
private val SESSION_SMALL_LOW_BELOW = 80.dp

/**
 * The ride tracker: start a ride and it counts time, distance, average and top
 * speed until the rider ends it. The counting itself lives in [RideSession].
 * Tapping the tile away from its buttons opens the ride page ([showRidePage]).
 */
@Composable
fun SessionModule(services: RideServices, modifier: Modifier = Modifier) {
    val session = remember(services) { services.service { RideSession(services) } }
    val location = rideLocation(services)
    val signal = location.signal
    val units = services.settings.units
    val haptics = LocalHapticFeedback.current

    val phase = session.phase
    val inProgress = phase == RideSessionPhase.RUNNING || phase == RideSessionPhase.PAUSED

    // Ending a ride takes two taps on two different buttons, so a glove
    // brushing the screen can't do it. The question withdraws itself.
    var askedToStop by remember { mutableStateOf(false) }
    LaunchedEffect(phase) { askedToStop = false }
    LaunchedEffect(askedToStop) {
        if (askedToStop) {
            delay(SESSION_CONFIRM_MS)
            askedToStop = false
        }
    }
    val confirming = askedToStop && inProgress

    val elapsed = if (phase == RideSessionPhase.RUNNING) sessionRunningClock(session) else session.elapsedMs()

    val status = when {
        confirming -> SessionStatus("End ride?", RideColors.Danger, alert = true)
        phase == RideSessionPhase.RUNNING -> when (signal) {
            RideSignal.OK -> SessionStatus("Live", RideColors.Good, pulsing = true)
            RideSignal.OFF, RideSignal.SWITCHED_OFF -> SessionStatus("GPS off", RideColors.Accent, alert = true)
            RideSignal.APPROXIMATE -> SessionStatus("Precise off", RideColors.Accent, alert = true)
            RideSignal.WEAK -> SessionStatus("Weak GPS", RideColors.Warn, alert = true)
            else -> SessionStatus("No GPS", RideColors.Warn, alert = true)
        }
        phase == RideSessionPhase.PAUSED -> SessionStatus("Paused", RideColors.Warn)
        phase == RideSessionPhase.FINISHED -> SessionStatus("Finished", RideColors.Muted)
        signal == RideSignal.APPROXIMATE -> SessionStatus("Precise off", RideColors.Accent, alert = true)
        signal.needsRider -> SessionStatus("GPS off", RideColors.Accent, alert = true)
        else -> SessionStatus("Ready", RideColors.Muted)
    }

    val view = SessionView(
        phase = phase,
        confirming = confirming,
        time = formatDuration(elapsed),
        distance = units.tripDistance(session.distanceM),
        average = units.speed(session.averageSpeedMps),
        top = units.speed(session.topSpeedMps),
        moving = formatDuration(min(session.movingMs, elapsed)),
        status = status,
        ink = if (phase == RideSessionPhase.IDLE) RideColors.Muted else RideColors.OnSurface,
        onAllow = if (signal.needsRider) location.resolve else null,
        onStart = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            session.start()
        },
        onPause = session::pause,
        onResume = session::resume,
        onAskStop = { askedToStop = true },
        onKeepRiding = { askedToStop = false },
        onStop = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            session.finish()
        },
        onClear = session::reset,
    )

    // Everything on this tile is laid out in rows and buttons of a set height, with the time
    // filling what is left. A larger system font only pushed the figures out of the bottom of
    // their rows and crowded the time out beside a long status, so text here never grows past
    // the size the layout was made for (a smaller font setting still shrinks it).
    val density = LocalDensity.current
    val tileDensity = remember(density) { Density(density.density, min(density.fontScale, 1f)) }
    RideTile {
        CompositionLocalProvider(LocalDensity provides tileDensity) {
            // Tapping anywhere on the tile that isn't a button opens the ride page: the whole ride
            // and the rides before it. The buttons (and the time, while it asks for location)
            // take their own taps first, so this never gets in their way.
            BoxWithConstraints(
                modifier
                    .fillMaxSize()
                    .clickable(onClickLabel = "Open ride details", role = Role.Button) { showRidePage(services) },
            ) {
                val pad = if (maxHeight < 150.dp || maxWidth < 200.dp) 10.dp else 12.dp
                val width = maxWidth - pad * 2
                val height = maxHeight - pad * 2
                Box(Modifier.fillMaxSize().padding(pad)) {
                    when {
                        width >= 300.dp && height >= SESSION_WIDE_FROM_HEIGHT && height < 200.dp -> SessionWide(view, width, height)
                        height >= 200.dp -> SessionRoomy(view, width)
                        height >= 132.dp -> SessionMedium(view, width, height)
                        else -> SessionSmall(view, width, height)
                    }
                }
            }
        }
    }
}

/**
 * The ride as the settings sheet shows it while one is under way. On a layout
 * without a ride tile this is the one place to see that a ride is still
 * recording (and keeping GPS on in the background), and to end it.
 */
@Composable
internal fun RideUnderwayCard(services: RideServices, modifier: Modifier = Modifier) {
    // Only a running ride is picked up when the app opens. A paused one is fetched here too,
    // or on a layout without a ride tile there would be no sign of it and no way to end it.
    val session = remember(services) {
        services.existing(RideSession::class.java)
            ?: if (RideSession.savedInProgress(services.appContext)) services.service { RideSession(services) } else null
    } ?: return
    val phase = session.phase
    val running = phase == RideSessionPhase.RUNNING
    if (!running && phase != RideSessionPhase.PAUSED) return
    val elapsed = if (running) sessionRunningClock(session) else session.elapsedMs()
    var ending by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(RideColors.Surface)
            .border(1.dp, RideColors.Outline, shape)
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RideDot(if (running) RideColors.Good else RideColors.Warn, pulsing = running, size = 10.dp)
        Column(Modifier.weight(1f)) {
            Text(
                if (running) "Ride recording" else "Ride paused",
                color = RideColors.OnSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${formatDuration(elapsed)} · ${services.settings.units.tripDistance(session.distanceM)}",
                color = RideColors.Muted,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PillButton("End ride", Glyph.Stop, { ending = true }, content = RideColors.Danger, height = 48.dp)
    }
    if (ending) {
        RideDialog(
            title = "End this ride?",
            confirm = "End ride",
            onConfirm = {
                ending = false
                session.finish()
            },
            onDismiss = { ending = false },
            destructive = true,
        ) {
            Text(
                "Recording stops. The ride's totals stay on the ride tile until you start a new ride.",
                color = RideColors.Muted,
                fontSize = 15.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

/** What the tile says about the ride's state, next to the status light. */
private class SessionStatus(
    val label: String,
    val color: Color,
    val pulsing: Boolean = false,
    /** Needs saying even on the smallest tile, where it takes the place of the distance. */
    val alert: Boolean = false,
)

/** Everything a layout needs to draw the ride, already turned into words. */
private class SessionView(
    val phase: RideSessionPhase,
    val confirming: Boolean,
    val time: String,
    val distance: Quantity,
    val average: Quantity,
    val top: Quantity,
    val moving: String,
    val status: SessionStatus,
    /** Colour of the numbers: dimmed before a ride has started. */
    val ink: Color,
    /** Set when location isn't allowed yet; tapping the time then asks for it. */
    val onAllow: (() -> Unit)?,
    val onStart: () -> Unit,
    val onPause: () -> Unit,
    val onResume: () -> Unit,
    val onAskStop: () -> Unit,
    val onKeepRiding: () -> Unit,
    val onStop: () -> Unit,
    val onClear: () -> Unit,
)

/**
 * Riding time that ticks over once a second, in step with the seconds on
 * show, and only while the app is on screen.
 */
@Composable
internal fun sessionRunningClock(session: RideSession): Long {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var shown by remember { mutableLongStateOf(session.elapsedMs()) }
    LaunchedEffect(session, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                shown = session.elapsedMs()
                delay(1_000L - shown % 1_000L + 15L)
            }
        }
    }
    return shown
}

/**
 * Smallest: the time, the distance beside it, and the buttons. On a very low tile
 * (two rows on a 16:9 phone) the distance gives way so the time can stay readable;
 * the ride page still has it. A warning keeps its place: it needs saying.
 */
@Composable
private fun SessionSmall(view: SessionView, width: Dp, height: Dp) {
    val low = height < SESSION_SMALL_LOW_BELOW
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.weight(1f).fillMaxWidth().sessionAllow(view),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SessionClock(view, Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline())
            if (view.status.alert) {
                ModuleLabel(
                    view.status.label,
                    Modifier.alignByBaseline().padding(start = 8.dp),
                    color = view.status.color,
                )
            } else if (!low) {
                RideReading(
                    view.distance.value,
                    view.distance.unit,
                    17.sp,
                    Modifier.alignByBaseline().padding(start = 8.dp),
                    color = view.ink,
                )
            }
        }
        if (!low) Spacer(Modifier.height(6.dp))
        SessionButtons(view, width, Modifier.fillMaxWidth().height(if (low) 40.dp else 44.dp))
    }
}

/** The default size: the time, then the other numbers as a grid, then the buttons. */
@Composable
private fun SessionMedium(view: SessionView, width: Dp, height: Dp) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.weight(1f).fillMaxWidth().sessionAllow(view),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SessionClock(view, Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline())
            ModuleLabel(
                view.status.label,
                Modifier.alignByBaseline().padding(start = 8.dp),
                color = view.status.color,
            )
        }
        Spacer(Modifier.height(4.dp))
        // A slightly shorter tile keeps the time large and gives up the second row of numbers.
        SessionStats(view, columns = 2, rows = if (height >= 160.dp) 2 else 1, valueSize = 17.sp, rowHeight = 35.dp, width = width)
        Spacer(Modifier.height(6.dp))
        SessionButtons(view, width, Modifier.fillMaxWidth().height(44.dp))
    }
}

/** Tall tiles: a caption, a very large time, the numbers and bigger buttons. */
@Composable
private fun SessionRoomy(view: SessionView, width: Dp) {
    val broad = width >= 300.dp
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SessionStatusLine(view, titled = true)
            Spacer(Modifier.weight(1f))
            // A quiet hint that the tile opens a page of its own.
            GlyphIcon(Glyph.Forward, RideColors.Muted, Modifier.size(16.dp))
        }
        FitText(
            text = view.time,
            modifier = Modifier.weight(1f).fillMaxWidth().sessionAllow(view),
            color = view.ink,
            weight = FontWeight.Bold,
            alignment = Alignment.CenterStart,
        )
        SessionStats(view, columns = if (broad) 4 else 2, rows = if (broad) 1 else 2, valueSize = 21.sp, rowHeight = 42.dp, width = width)
        Spacer(Modifier.height(8.dp))
        SessionButtons(view, width, Modifier.fillMaxWidth().height(52.dp))
    }
}

/** Wide and short: the time and all the numbers in one line, the buttons below on the right. */
@Composable
private fun SessionWide(view: SessionView, width: Dp, height: Dp) {
    val tall = height >= 150.dp
    val timeWidth = (width * 0.3f).coerceIn(96.dp, 180.dp)
    val rowHeight = if (tall) 42.dp else 35.dp
    val buttonsHeight = if (tall) 52.dp else 44.dp
    // Four figures to a line only where each gets room for an hour-long time. Otherwise two to
    // a line: on two lines where the height allows, else just the distance and average.
    val fourAcross = (width - timeWidth - 14.dp) / 4 >= SESSION_STAT_MIN_WIDTH
    val twoLines = height - buttonsHeight - 6.dp >= rowHeight * 2
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FitText(
                text = view.time,
                modifier = Modifier.width(timeWidth).fillMaxHeight().sessionAllow(view),
                color = view.ink,
                weight = FontWeight.Bold,
                alignment = Alignment.CenterStart,
            )
            Spacer(Modifier.width(14.dp))
            SessionStats(
                view,
                columns = if (fourAcross) 4 else 2,
                rows = if (fourAcross || !twoLines) 1 else 2,
                valueSize = if (tall) 21.sp else 17.sp,
                rowHeight = rowHeight,
                width = width - timeWidth - 14.dp,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().height(buttonsHeight), verticalAlignment = Alignment.CenterVertically) {
            SessionStatusLine(view, titled = false)
            Spacer(Modifier.weight(1f))
            SessionButtons(view, 220.dp, Modifier.width(220.dp).fillMaxHeight())
        }
    }
}

/** The status light followed by the riding time, as large as the space allows. */
@Composable
private fun SessionClock(view: SessionView, modifier: Modifier = Modifier) {
    Row(modifier) {
        RideDot(view.status.color, Modifier.align(Alignment.CenterVertically), pulsing = view.status.pulsing)
        Spacer(Modifier.width(8.dp))
        FitText(
            text = view.time,
            modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
            color = view.ink,
            weight = FontWeight.Bold,
        )
    }
}

/** "RIDE", the status light and the state in words, on one line. */
@Composable
private fun SessionStatusLine(view: SessionView, titled: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (titled) {
            ModuleLabel("Ride")
            Spacer(Modifier.width(10.dp))
        }
        RideDot(view.status.color, pulsing = view.status.pulsing)
        Spacer(Modifier.width(6.dp))
        ModuleLabel(view.status.label, color = view.status.color)
    }
}

/** Distance, average, top speed and moving time, [columns] to a line. */
@Composable
private fun SessionStats(
    view: SessionView,
    columns: Int,
    rows: Int,
    valueSize: TextUnit,
    rowHeight: Dp,
    /** The room the figures have across. */
    width: Dp,
    modifier: Modifier = Modifier,
) {
    // Four to a line leaves each caption little room, so those are abbreviated; so does a
    // narrow tile (one beside the settings button, say), where "AVG SPEED" was cut to "AVG SP…".
    val short = columns >= 4 || width / columns < SESSION_CAPTION_FROM
    val stats = listOf(
        Triple(if (short) "Dist" else "Distance", view.distance.value, view.distance.unit),
        Triple(if (short) "Avg" else "Avg speed", view.average.value, view.average.unit),
        Triple(if (short) "Top" else "Top speed", view.top.value, view.top.unit),
        Triple("Moving", view.moving, null),
    ).take(columns * rows)
    Column(modifier) {
        stats.chunked(columns).forEach { line ->
            Row(Modifier.fillMaxWidth().height(rowHeight), verticalAlignment = Alignment.CenterVertically) {
                line.forEach { (label, value, unit) ->
                    RideStat(label, value, unit, Modifier.weight(1f), valueSize, view.ink)
                }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * The controls for the current state: one main button and, when there is
 * something to end or clear, a smaller one to its right. [width] is the room
 * the whole row has, which decides whether the main button shows an icon too.
 */
@Composable
private fun SessionButtons(view: SessionView, width: Dp, modifier: Modifier = Modifier) {
    val icons = width >= 180.dp
    // Every state but "no ride yet" has the small button beside the main one.
    val mainWidth = if (view.phase == RideSessionPhase.IDLE && !view.confirming) width else width - 58.dp
    val labels = mainWidth >= SESSION_LABEL_FROM
    val changedAt = remember(view.phase, view.confirming) { SystemClock.uptimeMillis() }
    fun settled(action: () -> Unit): () -> Unit = {
        if (SystemClock.uptimeMillis() - changedAt >= SESSION_SETTLE_MS) action()
    }

    @Composable
    fun RowScope.Main(label: String, glyph: Glyph, container: Color, content: Color, action: () -> Unit) {
        SessionButton(
            label = label.takeIf { labels },
            glyph = glyph.takeIf { icons || !labels },
            container = container,
            content = content,
            onClick = settled(action),
            modifier = Modifier.weight(1f).fillMaxHeight(),
            description = label.takeIf { !labels },
        )
    }

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val side = Modifier.width(52.dp).fillMaxHeight()
        when {
            // "End ride" appears where Pause was, and the button that was just pressed
            // turns into "keep riding": a second tap on the same spot changes nothing.
            view.confirming -> {
                Main("End ride", Glyph.Stop, RideColors.Danger, Color.Black, view.onStop)
                SessionButton(null, Glyph.Close, RideColors.SurfaceHigh, RideColors.OnSurface, view.onKeepRiding, side, "Keep riding")
            }
            view.phase == RideSessionPhase.IDLE ->
                Main("Start ride", Glyph.Play, RideColors.Accent, Color.Black, view.onStart)
            view.phase == RideSessionPhase.RUNNING -> {
                Main("Pause", Glyph.Pause, RideColors.SurfaceHigh, RideColors.OnSurface, view.onPause)
                SessionButton(null, Glyph.Stop, RideColors.SurfaceHigh, RideColors.Danger, view.onAskStop, side, "End ride")
            }
            view.phase == RideSessionPhase.PAUSED -> {
                Main("Resume", Glyph.Play, RideColors.Accent, Color.Black, view.onResume)
                SessionButton(null, Glyph.Stop, RideColors.SurfaceHigh, RideColors.Danger, view.onAskStop, side, "End ride")
            }
            else -> {
                Main("New ride", Glyph.Play, RideColors.Accent, Color.Black, view.onStart)
                SessionButton(null, Glyph.Trash, RideColors.SurfaceHigh, RideColors.OnSurface, view.onClear, side, "Clear this ride")
            }
        }
    }
}

/** A pill-shaped button with a label, an icon or both. Icon-only buttons need a [description]. */
@Composable
private fun SessionButton(
    label: String?,
    glyph: Glyph?,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(container)
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) GlyphIcon(glyph, content, Modifier.size(18.dp))
        if (glyph != null && label != null) Spacer(Modifier.width(8.dp))
        if (label != null) {
            Text(
                text = label,
                color = content,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Makes the time tappable while location isn't allowed, so there is a way to allow it from this tile. */
private fun Modifier.sessionAllow(view: SessionView): Modifier {
    val allow = view.onAllow ?: return this
    return clickable(onClickLabel = "Allow location", role = Role.Button, onClick = allow)
}
