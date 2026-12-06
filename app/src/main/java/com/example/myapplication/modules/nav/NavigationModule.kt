package com.example.myapplication.modules.nav

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.Quantity
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.distance
import com.example.myapplication.modules.DetailLine
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.openLocationSettings
import com.example.myapplication.modules.rememberLocationRequest
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.GlyphIcon
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import com.example.myapplication.ui.RoundButton
import kotlinx.coroutines.delay
import java.util.Date
import java.util.TimeZone
import kotlin.math.ceil

// Below this height the tile is a strip: the classic layout shows it like that across the top of the map.
private val BANNER_BELOW = 106.dp
private val WIDE_FROM = 280.dp

// The tall arrangement stacks more rows, and a narrow tile has to stack more
// of them than a wide one, so it needs more height before it can switch.
private val TALL_FROM = 200.dp
private val NARROW_TALL_FROM = 260.dp

/** From this height the street name under the arrow may run to a second line. */
private val TWO_LINE_HEADLINE_FROM = 240.dp

/** From this height a wide tile stacks its two 48 dp buttons, padding included. */
private val WIDE_BUTTONS_STACK_FROM = 128.dp

/** Narrower than this, a strip keeps its end button but gives the voice button's room to the distance. */
private val BANNER_VOICE_FROM = 280.dp

/** What a strip always keeps for the distance and the street, beside the arrow and the buttons. */
private val BANNER_WORDS_MIN = 64.dp

/** Narrower than this, a strip has no room for the big arrow beside the distance. */
private val BANNER_ARROW_FROM = 190.dp

/** Narrower than this, a strip that can't put its button under the words keeps no picture or text button beside them. */
private val ONE_BUTTON_BESIDE_FROM = 280.dp

/** What the words of a narrow strip keep beside two round buttons; with less, the main action gives way. */
private val TIGHT_WORDS_MIN = 72.dp

/** Narrower than this, words with two buttons beside them are left too little room to be read. */
private val TWO_BUTTONS_BESIDE_FROM = 440.dp

/** The round "!" shown with a problem. */
private val ALERT_BADGE = 32.dp

private val RECENT_ROW = 48.dp
private val LATER_ROW = 40.dp

/** How long the "end route" button waits for its second tap. */
private const val CONFIRM_MS = 3_500L

/** What the tile is showing, a coarser thing than [NavState] so related states share a look. */
private enum class Phase { IDLE, FINDING, GUIDING, ARRIVED, FAILED }

/** Which arrangement suits the space the tile has been given. */
private enum class TileShape { BANNER, COMPACT, WIDE, TALL }

/**
 * The navigation tile: a "Where to?" prompt when idle, then the next turn,
 * how far away it is and when the rider will arrive. It fits anything from a
 * strip across the map to a tall panel with the turns after next listed.
 */
@Composable
fun NavigationModule(services: RideServices, modifier: Modifier = Modifier) {
    // Going through services.navigation makes sure the app-wide set-up has run too.
    val engine = remember(services) { services.navigation as? NavigationEngine ?: navigationEngine(services) }
    val state by engine.state.collectAsStateWithLifecycle()
    val phase = when (state) {
        NavState.Idle -> Phase.IDLE
        NavState.WaitingForFix, NavState.Routing -> Phase.FINDING
        NavState.Guiding, NavState.Rerouting -> Phase.GUIDING
        NavState.Arrived -> Phase.ARRIVED
        is NavState.Failed -> Phase.FAILED
    }

    BoxWithConstraints(modifier) {
        val width = maxWidth
        val height = maxHeight
        val shape = when {
            height < BANNER_BELOW -> TileShape.BANNER
            width >= WIDE_FROM -> if (height >= TALL_FROM) TileShape.TALL else TileShape.WIDE
            else -> if (height >= NARROW_TALL_FROM) TileShape.TALL else TileShape.COMPACT
        }
        AnimatedContent(
            targetState = phase,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) },
            label = "navigation tile",
        ) { shown ->
            when (shown) {
                Phase.IDLE -> IdleView(engine, shape, height)
                Phase.FINDING -> FindingView(services, engine, shape, width, height)
                Phase.GUIDING -> GuidingView(services, engine, shape, width, height)
                Phase.ARRIVED -> ArrivedView(engine, shape, width, height)
                Phase.FAILED -> FailedView(engine, shape, width, height)
            }
        }
    }
}

private fun paddingFor(shape: TileShape): Dp = if (shape == TileShape.COMPACT || shape == TileShape.BANNER) 10.dp else 12.dp

// ------------------------------------------------------------------- idle

@Composable
private fun IdleView(engine: NavigationEngine, shape: TileShape, height: Dp) {
    val recents by engine.recents.collectAsStateWithLifecycle()
    val pad = paddingFor(shape)
    val showLabel = shape != TileShape.BANNER
    val barHeight = (height - pad * 2).coerceIn(44.dp, 56.dp)
    // Recent places only where they fit whole, under the search bar.
    val room = height - pad * 2 - barHeight - (if (showLabel) 24.dp else 0.dp) - 8.dp
    val rows = if (showLabel) (room / RECENT_ROW).toInt().coerceIn(0, recents.size) else 0

    Column(
        Modifier.fillMaxSize().padding(pad),
        verticalArrangement = if (rows == 0) Arrangement.Center else Arrangement.Top,
    ) {
        if (showLabel) ModuleLabel("Navigation", Modifier.padding(start = 4.dp, bottom = 8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .height(barHeight)
                .clip(RoundedCornerShape(barHeight / 2))
                .background(RideColors.SurfaceHigh)
                .clickable(role = Role.Button, onClickLabel = "Search for a destination", onClick = engine::openSearch)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlyphIcon(Glyph.Search, RideColors.Accent, Modifier.size(22.dp))
            Text(
                "Where to?",
                color = RideColors.OnSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (rows > 0) {
            Spacer(Modifier.height(8.dp))
            recents.take(rows).forEach { place ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(RECENT_ROW)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClickLabel = "Navigate to ${place.name}") { engine.navigateTo(place) }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlyphIcon(Glyph.Pin, RideColors.Muted, Modifier.size(20.dp))
                    Text(
                        place.name,
                        color = RideColors.OnSurface,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// ------------------------------------------- finding, arrived, failed

@Composable
private fun FindingView(services: RideServices, engine: NavigationEngine, shape: TileShape, width: Dp, height: Dp) {
    val state by engine.state.collectAsStateWithLifecycle()
    val name by engine.destinationName.collectAsStateWithLifecycle()
    val granted by services.location.permissionGranted.collectAsStateWithLifecycle()
    val precise by services.location.precise.collectAsStateWithLifecycle()
    val locationOn by services.location.locationOn.collectAsStateWithLifecycle()
    val askPermission = rememberLocationRequest(services)
    val context = LocalContext.current

    val waiting = state == NavState.WaitingForFix
    // Some waits never end by themselves: say why, with the way out, instead of spinning forever.
    val blocker: Pair<String, () -> Unit>? = when {
        !waiting -> null
        !granted -> "Location is off for this app" to askPermission
        !locationOn -> "Location is off on this phone" to { context.openLocationSettings() }
        // Approximate location is a kilometre or more out: no use for finding the road.
        !precise -> "Navigation needs precise location" to askPermission
        else -> null
    }
    val blocked = blocker != null
    StatusLayout(
        shape = shape,
        width = width,
        height = height,
        leading = {
            if (blocked) {
                AlertBadge()
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = RideColors.Accent,
                    strokeWidth = 3.dp,
                    trackColor = RideColors.Outline,
                )
            }
        },
        title = when {
            blocker != null -> blocker.first
            waiting -> "Waiting for GPS…"
            else -> "Finding a route…"
        },
        subtitle = "to $name",
        twoButtons = blocked,
        actions = { room ->
            if (blocker != null) {
                val turnOn = granted && !locationOn
                when (room) {
                    ActionRoom.FULL -> NavPill(if (turnOn) "Turn on" else "Allow", onClick = blocker.second)
                    ActionRoom.ROUND -> MainRoundButton(Glyph.Pin, if (turnOn) "Turn on location" else "Allow location", blocker.second)
                    ActionRoom.CLOSE_ONLY -> Unit
                }
            }
            RoundButton(Glyph.Close, "Cancel", engine::stopNavigation, size = 48.dp)
        },
    )
}

@Composable
private fun ArrivedView(engine: NavigationEngine, shape: TileShape, width: Dp, height: Dp) {
    val name by engine.destinationName.collectAsStateWithLifecycle()
    StatusLayout(
        shape = shape,
        width = width,
        height = height,
        leading = {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(RideColors.Good.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(Glyph.Flag, RideColors.Good, Modifier.size(22.dp))
            }
        },
        title = "You have arrived",
        subtitle = name.takeIf { it.isNotEmpty() && it != NavigationEngine.DROPPED_PIN },
        actions = { room ->
            if (room == ActionRoom.FULL) NavPill("Done", onClick = engine::stopNavigation)
            else MainRoundButton(Glyph.Check, "Done", engine::stopNavigation)
        },
    )
}

@Composable
private fun FailedView(engine: NavigationEngine, shape: TileShape, width: Dp, height: Dp) {
    val state by engine.state.collectAsStateWithLifecycle()
    // Remembered, because the state has already moved on while this view fades out.
    var message by remember { mutableStateOf("") }
    val current = (state as? NavState.Failed)?.message
    LaunchedEffect(current) { if (current != null) message = current }

    StatusLayout(
        shape = shape,
        width = width,
        height = height,
        // A small tile needs its whole width for the message.
        leading = { if (shape != TileShape.COMPACT) AlertBadge() },
        title = current ?: message,
        subtitle = null,
        twoButtons = true,
        actions = { room ->
            when (room) {
                ActionRoom.FULL -> NavPill("Try again", onClick = engine::retry)
                ActionRoom.ROUND -> RetryButton(engine::retry)
                ActionRoom.CLOSE_ONLY -> Unit
            }
            RoundButton(Glyph.Close, "Close", engine::stopNavigation, size = 48.dp)
        },
    )
}

/** How the buttons of a state that isn't live guidance are shown, for the room the words leave them. */
private enum class ActionRoom {
    /** As usual: the main action is a text button. */
    FULL,

    /** In a narrow strip: every button round. */
    ROUND,

    /** In a strip narrower still: only the round close button, so the words can be read. */
    CLOSE_ONLY,
}

/**
 * The frame shared by every state that isn't live guidance: something to
 * look at, one or two lines of text, and buttons. The buttons sit low in a
 * tile so that they stay out of its top-right corner. [twoButtons] says the
 * actions are a text button and a round one, too wide to sit beside the
 * words in a strip of ordinary width.
 */
@Composable
private fun StatusLayout(
    shape: TileShape,
    width: Dp,
    height: Dp,
    leading: @Composable () -> Unit,
    title: String,
    subtitle: String?,
    twoButtons: Boolean = false,
    actions: @Composable RowScope.(ActionRoom) -> Unit,
) {
    val pad = paddingFor(shape)
    // Lines of words grow with the phone's font size setting, so their room is worked out in sp.
    val density = LocalDensity.current
    val titleLine = with(density) { (if (shape == TileShape.TALL) 23.sp else 20.sp).toDp() }
    // The second line needs the height of its letters; the empty space under them may be cut.
    val bothLines = titleLine + 2.dp + with(density) { 20.sp.toDp() }
    // The height left for words above a row of 48 dp buttons.
    val above = height - pad * 2 - 56.dp
    // Beside two buttons the words of a 300 dp strip got a sliver ("No / inte…"), so such a strip puts
    // its buttons underneath them, as a small tile does, whenever a line of words still fits above.
    val restacked = twoButtons && (shape == TileShape.BANNER || shape == TileShape.WIDE) &&
        width < TWO_BUTTONS_BESIDE_FROM && above >= titleLine
    val stacked = restacked || shape == TileShape.COMPACT || shape == TileShape.TALL
    // Above its buttons a low tile has room for one line: a second one would be shown cut in half.
    val roomy = !stacked || above >= bothLines
    // A strip too low to put its buttons under the words (the 80 dp banner over a map tile, which can
    // be under 160 dp wide) left the words nothing and squeezed Close out. Narrow, it drops the
    // picture before the words and makes its text button round; narrower still, the main action gives
    // way so that the words and Close both fit.
    val tight = shape == TileShape.BANNER && !stacked &&
        width < (if (twoButtons) TWO_BUTTONS_BESIDE_FROM else ONE_BUTTON_BESIDE_FROM)
    val room = when {
        !tight -> ActionRoom.FULL
        // The padding at both ends, the gap after the words, and two 48 dp buttons 8 dp apart.
        !twoButtons || width - pad * 2 - 12.dp - 104.dp >= TIGHT_WORDS_MIN -> ActionRoom.ROUND
        else -> ActionRoom.CLOSE_ONLY
    }
    val shownSubtitle = subtitle.takeIf { roomy }
    val text: @Composable (Modifier) -> Unit = { textModifier ->
        Column(textModifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                color = RideColors.OnSurface,
                fontSize = if (shape == TileShape.TALL) 18.sp else 16.sp,
                lineHeight = if (shape == TileShape.TALL) 23.sp else 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = if (shownSubtitle == null) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (shownSubtitle != null) {
                Text(shownSubtitle, color = RideColors.Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (!stacked) {
        Row(
            Modifier.fillMaxSize().padding(pad),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!tight) leading()
            text(Modifier.weight(1f))
            Row(
                Modifier.align(if (shape == TileShape.BANNER) Alignment.CenterVertically else Alignment.Bottom),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { actions(room) }
        }
    } else {
        Column(Modifier.fillMaxSize().padding(pad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.weight(1f).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // A strip lower than the warning badge would squash it flat.
                if (!restacked || above >= ALERT_BADGE) leading()
                text(Modifier.weight(1f))
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) { actions(room) }
        }
    }
}

/** The main action of a state as a round button, where a strip has no room for its text one. */
@Composable
private fun MainRoundButton(glyph: Glyph, description: String, onClick: () -> Unit) {
    RoundButton(glyph, description, onClick, size = 48.dp, container = RideColors.Accent, content = Color.Black)
}

/** "Try again" as a round button: an arrow going round, as there is no such glyph among the app's own. */
@Composable
private fun RetryButton(onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(RideColors.Accent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Try again" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(24.dp)) {
            val s = size.minDimension
            // Most of a circle, clockwise from the top right round to the top left...
            drawArc(
                color = Color.Black,
                startAngle = -60f,
                sweepAngle = 300f,
                useCenter = false,
                topLeft = Offset(0.18f * s, 0.18f * s),
                size = Size(0.64f * s, 0.64f * s),
                style = Stroke(width = 0.1f * s, cap = StrokeCap.Round),
            )
            // ...ending in a head that points on round, towards the gap.
            drawPath(
                Path().apply {
                    moveTo(0.47f * s, 0.15f * s)
                    lineTo(0.38f * s, 0.33f * s)
                    lineTo(0.27f * s, 0.14f * s)
                    close()
                },
                Color.Black,
            )
        }
    }
}

@Composable
private fun AlertBadge() {
    Box(Modifier.size(ALERT_BADGE).clip(CircleShape).background(RideColors.Warn), contentAlignment = Alignment.Center) {
        Text("!", color = Color.Black, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

/** A text button for the main action of a state. */
@Composable
private fun NavPill(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(RideColors.Accent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.Black, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

// --------------------------------------------------------------- guidance

@Composable
private fun GuidingView(services: RideServices, engine: NavigationEngine, shape: TileShape, width: Dp, height: Dp) {
    val guidance by engine.guidance.collectAsStateWithLifecycle()
    val state by engine.state.collectAsStateWithLifecycle()
    val name by engine.destinationName.collectAsStateWithLifecycle()
    // Null for a moment after a route ends, while this view is fading out.
    val live = guidance ?: return

    val units = services.settings.units
    val context = LocalContext.current
    // A formatter keeps the time zone it was made in. Riding into another time zone (or the phone's
    // zone being changed) mid-route would otherwise show the arrival in the old zone's time.
    val zone = TimeZone.getDefault().id
    val clock = remember(context, DateFormat.is24HourFormat(context), zone) { DateFormat.getTimeFormat(context) }
    val view = GuidanceText(
        distance = units.distance(live.distanceToNextM),
        headline = headline(live.next, name),
        arrival = clock.format(Date(live.arrivalAtMs)),
        left = units.distance(live.remainingM).toString(),
        duration = duration(live.remainingS),
        rerouting = state == NavState.Rerouting,
    )
    val progress by animateFloatAsState(live.progress, tween(900, easing = LinearEasing), label = "trip progress")

    Box(Modifier.fillMaxSize()) {
        when (shape) {
            TileShape.BANNER -> BannerGuidance(engine, live, view, width, height)
            TileShape.WIDE -> WideGuidance(engine, live, view, width, height)
            TileShape.COMPACT -> CompactGuidance(engine, live, view, height)
            TileShape.TALL -> TallGuidance(engine, live, view, units, name, width, height)
        }
        // How much of the trip is done, as a hairline along the bottom edge.
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(RideColors.Outline)) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(RideColors.Accent))
        }
    }
}

/** The words and numbers of the current guidance, already formatted for the rider's settings. */
private class GuidanceText(
    val distance: Quantity,
    val headline: String,
    val arrival: String,
    val left: String,
    val duration: String,
    val rerouting: Boolean,
)

/** A strip: arrow, distance over street name, buttons. */
@Composable
private fun BannerGuidance(engine: NavigationEngine, live: Guidance, view: GuidanceText, width: Dp, height: Dp) {
    // In a strip under about 250 dp wide (a 3 x 1 tile, or a 3 x 2 one in a landscape layout on a
    // small phone) the arrow and both buttons left the distance a sliver or nothing, and squashed the
    // end button. Ending the route can't be left out, so the voice button gives way first, then the
    // arrow shrinks.
    val withVoice = width >= BANNER_VOICE_FROM
    val buttons = if (withVoice) 108.dp else 54.dp // 44 dp each, with the gap before each
    // 34 dp: the padding at both ends and the gap after the arrow.
    val arrow = minOf(height - 20.dp, width - 34.dp - buttons - BANNER_WORDS_MIN).coerceIn(36.dp, 72.dp)
    // Narrower still (a banner over a small map tile), even the smallest arrow left the distance
    // about 7 dp. The arrow moves down beside the street name, small, and the distance gets its room.
    val bigArrow = width >= BANNER_ARROW_FROM
    Row(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (bigArrow) Arrow(live.next, Modifier.size(arrow))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            DistanceReadout(view.distance, Modifier.weight(1f).fillMaxWidth(), unitSize = 16.sp)
            if (bigArrow) {
                Headline(view, fontSize = 15.sp)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Arrow(live.next, Modifier.size(22.dp))
                    Headline(view, fontSize = 15.sp)
                }
            }
        }
        if (withVoice) MuteButton(engine, 44.dp)
        EndButton(engine, 44.dp)
    }
}

/**
 * Short but wide: arrow, then the distance over the street and the trip line. When the
 * tile has the height for it the two buttons stack at the right-hand end, so the street
 * and arrival time get every bit of width between arrow and buttons; in a shorter tile
 * they sit beside that text instead.
 */
@Composable
private fun WideGuidance(engine: NavigationEngine, live: Guidance, view: GuidanceText, width: Dp, height: Dp) {
    val pad = 12.dp
    val stacked = height >= WIDE_BUTTONS_STACK_FROM
    // A wide arrow in a tile that is only just wide enough would squeeze the street name.
    val arrow = minOf(height - 28.dp, width * 0.26f).coerceIn(48.dp, 100.dp)
    Row(Modifier.fillMaxSize().padding(pad), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Arrow(live.next, Modifier.size(arrow).align(Alignment.CenterVertically))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            DistanceReadout(view.distance, Modifier.weight(1f).fillMaxWidth(), unitSize = 18.sp)
            if (stacked) {
                Headline(view, fontSize = 16.sp, showRerouting = false)
                TripLine(view)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Headline(view, fontSize = 16.sp, showRerouting = false)
                        TripLine(view)
                    }
                    MuteButton(engine, 48.dp)
                    EndButton(engine, 48.dp)
                }
            }
        }
        if (stacked) {
            Column(
                Modifier.fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            ) {
                MuteButton(engine, 48.dp)
                EndButton(engine, 48.dp)
            }
        }
    }
}

/** What is left of the trip, "1.6 mi · 10:01", or the rerouting note in its place. */
@Composable
private fun TripLine(view: GuidanceText) {
    if (view.rerouting) {
        Text("Rerouting…", color = RideColors.Warn, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    } else {
        // Where the arrival time doesn't fit whole it is left out, rather than cut to "12.3 km · 1…".
        DetailLine(listOf(view.left, view.arrival), stack = false)
    }
}

/** The smallest tile: arrow and distance on top, arrival time and buttons below. */
@Composable
private fun CompactGuidance(engine: NavigationEngine, live: Guidance, view: GuidanceText, height: Dp) {
    // The arrival time is a caption over a figure, two 24 sp lines, and may lose the empty space
    // under the figure: 44 dp at the usual font size. Held at 44 dp, a large font cut it in half.
    val bottomRow = maxOf(44.dp, with(LocalDensity.current) { 24.sp.toDp() } * 2 - 4.dp)
    Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.weight(1f).fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Arrow(live.next, Modifier.size((height - 76.dp).coerceIn(32.dp, 72.dp)))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                DistanceReadout(view.distance, Modifier.weight(1f).fillMaxWidth(), unitSize = 14.sp)
                Headline(view, fontSize = 14.sp)
            }
        }
        Row(
            Modifier.fillMaxWidth().height(bottomRow),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Stat("Arrive", view.arrival, Modifier.weight(1f))
            MuteButton(engine, 44.dp)
            EndButton(engine, 44.dp)
        }
    }
}

/** Room to spare: a big arrow, the street on its own line, the turns after next, and the trip figures. */
@Composable
private fun TallGuidance(
    engine: NavigationEngine,
    live: Guidance,
    view: GuidanceText,
    units: UnitSystem,
    destinationName: String,
    width: Dp,
    height: Dp,
) {
    val roomy = width >= WIDE_FROM
    val pad = 12.dp
    val arrow = minOf(width * 0.34f, 128.dp, (height - 150.dp).coerceAtLeast(56.dp))
    val headlineLines = if (height >= TWO_LINE_HEADLINE_FROM) 2 else 1
    // Lines of words grow with the phone's font size setting, so their room is worked out in sp:
    // counted in dp, a large font let the upcoming turns run over the figures at the bottom.
    val density = LocalDensity.current
    val headlineHeight = with(density) { (if (roomy) 27.sp else 22.sp).toDp() } * headlineLines
    val statHeight = with(density) { 24.sp.toDp() } * 2 // a caption over a figure
    val footerHeight = if (roomy) maxOf(statHeight, 48.dp) else statHeight + 50.dp
    // Whatever height is left over shows upcoming turns, as many as fit whole.
    val spare = height - pad * 2 - arrow - headlineHeight - footerHeight - 34.dp
    val laterRows = (spare / LATER_ROW).toInt().coerceIn(0, live.later.size)

    Column(Modifier.fillMaxSize().padding(pad), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().height(arrow),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Arrow(live.next, Modifier.size(arrow))
            DistanceReadout(view.distance, Modifier.weight(1f).fillMaxHeight(), unitSize = if (roomy) 22.sp else 16.sp)
        }
        Headline(view, fontSize = if (roomy) 21.sp else 17.sp, maxLines = headlineLines)

        Column(Modifier.weight(1f).fillMaxWidth()) {
            if (laterRows > 0) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(RideColors.Outline))
                live.later.take(laterRows).forEach { upcoming ->
                    Row(
                        Modifier.fillMaxWidth().height(LATER_ROW),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TurnArrow(upcoming.maneuver, Modifier.size(26.dp), tint = RideColors.Muted)
                        Text(
                            headline(upcoming.maneuver, destinationName),
                            color = RideColors.OnSurface,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            units.distance(upcoming.distanceM).toString(),
                            color = RideColors.Muted,
                            fontSize = 14.sp,
                            fontFamily = RideFonts.Display,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (roomy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                // The three figures need about 356 dp with the buttons. Measured first, they pushed the
                // end button out of a tile 280 to 330 dp wide, leaving no way to end the route. Now the
                // buttons keep their room and a figure that doesn't fit whole is left out.
                WholeItemsRow(gap = 18.dp, modifier = Modifier.weight(1f)) {
                    Stat("Arrive", view.arrival)
                    Stat("Left", view.left)
                    Stat("Time", view.duration)
                }
                MuteButton(engine, 48.dp)
                EndButton(engine, 48.dp)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Stat("Arrive", view.arrival)
                Stat("Left", view.left)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MuteButton(engine, 48.dp)
                EndButton(engine, 48.dp)
            }
        }
    }
}

/** The arrow for the next turn, cross-fading when the turn changes. */
@Composable
private fun Arrow(maneuver: Maneuver, modifier: Modifier) {
    Crossfade(targetState = maneuver, modifier = modifier, animationSpec = tween(220), label = "turn arrow") { shown ->
        TurnArrow(shown, Modifier.fillMaxSize())
    }
}

/** The distance to the turn: the number as large as the space allows, its unit small beside it. */
@Composable
private fun DistanceReadout(quantity: Quantity, modifier: Modifier, unitSize: TextUnit) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        FitText(
            quantity.value,
            Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
            alignment = Alignment.CenterStart,
        )
        Text(
            quantity.unit,
            Modifier.padding(start = 4.dp).alignByBaseline(),
            color = RideColors.Muted,
            fontSize = unitSize,
            fontFamily = RideFonts.Display,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** The street or instruction under the distance. In small tiles it doubles as the "Rerouting…" note. */
@Composable
private fun Headline(view: GuidanceText, fontSize: TextUnit, maxLines: Int = 1, showRerouting: Boolean = true) {
    val rerouting = view.rerouting && showRerouting
    Text(
        if (rerouting) "Rerouting…" else view.headline,
        color = if (rerouting) RideColors.Warn else RideColors.OnSurface,
        fontSize = fontSize,
        lineHeight = fontSize * 1.25f,
        fontWeight = FontWeight.SemiBold,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A captioned figure, like the small read-outs on an instrument cluster. */
@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        ModuleLabel(label)
        Text(
            value,
            color = RideColors.OnSurface,
            // Its usual size wherever it fits; smaller where it doesn't, such as a 12-hour arrival
            // time ("10:05 PM") in a 3 x 2 tile on a 360 dp phone, which was cut to "10:0…".
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 17.sp, stepSize = 1.sp),
            fontFamily = RideFonts.Display,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Its items in a row, [gap] apart: as many as fit whole, from the first. The
 * rest are left out rather than squeezed or cut. The first is always shown.
 */
@Composable
private fun WholeItemsRow(gap: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val shown = placeables.take(wholeItemsThatFit(placeables.map { it.width }, gapPx, constraints.maxWidth))
        val used = shown.sumOf { it.width } + gapPx * (shown.size - 1).coerceAtLeast(0)
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else used.coerceAtLeast(constraints.minWidth)
        val height = (shown.maxOfOrNull { it.height } ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            var x = 0
            for (placeable in shown) {
                placeable.placeRelative(x, (height - placeable.height) / 2)
                x += placeable.width + gapPx
            }
        }
    }
}

/** How many of [widths], from the first, fit in [room] with [gap] between them. Never none of a non-empty list. */
internal fun wholeItemsThatFit(widths: List<Int>, gap: Int, room: Int): Int {
    var used = 0
    var count = 0
    for (width in widths) {
        val next = if (count == 0) width else used + gap + width
        if (count > 0 && next > room) break
        used = next
        count++
    }
    return count
}

@Composable
private fun MuteButton(engine: NavigationEngine, size: Dp) {
    val muted by engine.muted.collectAsStateWithLifecycle()
    val available by engine.voiceAvailable.collectAsStateWithLifecycle()
    val silent = muted || !available
    RoundButton(
        glyph = if (silent) Glyph.SpeakerOff else Glyph.Speaker,
        description = when {
            !available -> "Spoken directions aren't available on this phone"
            muted -> "Spoken directions are off. Turn them on"
            else -> "Spoken directions are on. Turn them off"
        },
        onClick = { engine.setMuted(!muted) },
        size = size,
        content = if (silent) RideColors.Muted else RideColors.OnSurface,
        enabled = available,
    )
}

/**
 * Ends the route, on the second tap. A glove brushing the screen must not
 * throw away a route mid-ride, so the first tap only arms the button: it
 * turns red for a few seconds and a second tap confirms.
 */
@Composable
private fun EndButton(engine: NavigationEngine, size: Dp) {
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(CONFIRM_MS)
            armed = false
        }
    }
    val container by animateColorAsState(
        if (armed) RideColors.Danger else RideColors.SurfaceHigh,
        label = "end route",
    )
    RoundButton(
        glyph = if (armed) Glyph.Check else Glyph.Close,
        description = if (armed) "Tap again to end the route" else "End route",
        onClick = { if (armed) engine.stopNavigation() else armed = true },
        // Never squeezed by a narrow row: a 23 dp button is no target for a glove.
        modifier = Modifier.requiredSize(size),
        size = size,
        container = container,
        content = if (armed) Color.Black else RideColors.Danger,
    )
}

/** The one line that says what the turn is: the road it leads onto when that has a name. */
private fun headline(maneuver: Maneuver, destinationName: String): String = when (maneuver.kind) {
    TurnKind.DESTINATION ->
        destinationName.takeIf { it.isNotEmpty() && it != NavigationEngine.DROPPED_PIN } ?: "Your destination"
    TurnKind.ROUNDABOUT -> {
        val exit = maneuver.roundaboutExit
        when {
            exit != null && maneuver.street != null -> "Exit $exit · ${maneuver.street}"
            exit != null -> "Take exit $exit"
            else -> maneuver.street ?: maneuver.instruction.trimEnd('.')
        }
    }
    else -> maneuver.street ?: maneuver.instruction.trimEnd('.')
}

/** Riding time left: "18 min" or "1 h 05". */
private fun duration(seconds: Double): String {
    val minutes = ceil(seconds.coerceAtLeast(0.0) / 60.0).toInt()
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')}"
}
