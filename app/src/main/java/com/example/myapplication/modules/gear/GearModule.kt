package com.example.myapplication.modules.gear

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.parseDecimal
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.ModuleMessage
import com.example.myapplication.modules.instruments.RideLocation
import com.example.myapplication.modules.instruments.RideSignal
import com.example.myapplication.modules.instruments.RideTile
import com.example.myapplication.modules.instruments.SenseWhileStarted
import com.example.myapplication.modules.instruments.rideLocation
import com.example.myapplication.modules.instruments.senseClock
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideDialog
import com.example.myapplication.ui.RideFonts
import com.example.myapplication.ui.RideTextField
import com.example.myapplication.ui.RoundButton
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** Lower than this, the tile is one row: the gear and one word. */
private val GEAR_ROW_FROM = 100.dp

/** From this size there is room for numbered segments and the bike's details. */
private val GEAR_LARGE_FROM_HEIGHT = 190.dp
private val GEAR_LARGE_FROM_WIDTH = 230.dp

/**
 * Narrower than this (a tile two cells wide) the words beside the gear take their short
 * forms; the long ones would squeeze the gear off the tile. This is at the phone's normal font
 * size; a larger one moves it up by as much as the words grow.
 */
private val GEAR_NARROW_BELOW = 165.dp

/** The widest each long note beside the gear can be, measured to see whether they fit. */
private val LONG_NOTES = listOf("Pull away in 1st", "Engine brake", "▼ 25% downhill")

/** The size of the notes beside the gear; with a large font they may shrink down to [NOTE_MIN_SP]. */
private const val NOTE_SP = 15
private const val NOTE_MIN_SP = 10

/** Between the notes beside the gear. */
private val NOTE_GAP = 6.dp

/** Asked inside the tile after a long stop. */
private const val PRE_RIDE_QUESTION = "Riding solo or two-up?"

/** A new advice shows in the accent colour this long, so the change catches the eye. */
private const val GEAR_FLASH_MS = 1_500L

/** Slopes shown on the tile start here; gentler ones count as level. */
private const val SHOWN_SLOPE_FROM = 0.015

private const val LB_PER_KG = 2.20462
private val CC_RANGE = 50..2500
private val GEARS_RANGE = 3..7
private val CC_CHOICES = listOf(110, 125, 150, 200, 250, 400, 650, 1000)

/**
 * Which gear suits the road right now, from GPS speed, the slope and the
 * load. The first time it asks about the bike; before each ride it only asks
 * whether there is a passenger, inside the tile, never as a pop-up.
 */
@Composable
fun GearModule(services: RideServices, modifier: Modifier = Modifier) {
    val gear = remember(services) { services.service { GearService(services) } }
    SenseWhileStarted(gear, onStart = gear::startBarometer, onStop = gear::stopBarometer)
    val location = rideLocation(services)
    val bikes = gear.bikes
    val profile = bikes.profile
    val units = services.settings.units
    var editing by remember { mutableStateOf(false) }
    // Looks again every half minute whether the bike has now stood long enough to ask before the next ride.
    val tick by senseClock(30_000L)
    val wallNow = remember(tick) { System.currentTimeMillis() }

    RideTile {
        Box(modifier.fillMaxSize()) {
            if (profile == null) {
                ModuleMessage(
                    text = "Tell RideDeck about your bike to get gear advice.",
                    action = "Set up bike",
                    onAction = { editing = true },
                )
            } else {
                // The question only comes up at a speed known to be low. While GPS is still searching
                // (or has lost the sky, or gives no speed) the bike may already be on its way.
                val speed = gear.speedMps
                val slow = location.signal == RideSignal.OK && speed != null && speed < ASKING_BELOW_MPS
                if (slow && bikes.needsCheck(wallNow)) {
                    PreRideCard(profile, bikes.twoUp, onAnswer = bikes::confirm, onEdit = { editing = true })
                } else {
                    AdviceTile(gear, profile, bikes.twoUp, location, onEdit = { editing = true })
                }
            }
        }
    }
    if (editing) {
        BikeSetupDialog(
            initial = profile,
            initialTwoUp = bikes.twoUp,
            units = units,
            onSave = { saved, twoUp ->
                bikes.save(saved, twoUp)
                editing = false
            },
            onDismiss = { editing = false },
        )
    }
}

// ---------------------------------------------------------------------------
// The advice
// ---------------------------------------------------------------------------

/** Everything the tile shows, worked out once per position. */
private class GearView(
    /** "4", or "–" without a position. */
    val digit: String,
    /** The advised gear, or null without a position. */
    val advised: Int?,
    val total: Int,
    val stopped: Boolean,
    val engineBrake: Boolean,
    /** The slope in whole percent, or null on the level or while unknown. */
    val slopePercent: Int?,
    val twoUp: Boolean,
    val fine: Set<Int>,
    /** What is missing, such as "No GPS"; null when all is well. */
    val status: String?,
    /** Where the slope comes from, once there is one. */
    val source: String?,
    val bike: String,
    val spoken: String,
) {
    /** The gear shows grey: stopped, or without a position to go on. */
    val muted: Boolean get() = stopped || advised == null
}

private fun gearView(gear: GearService, profile: BikeProfile, twoUp: Boolean, location: RideLocation): GearView {
    // Fresh positions without a speed (from Wi-Fi or the mobile network) give no gear: as good as no GPS.
    val signal = if (location.signal == RideSignal.OK && gear.speedMps == null) RideSignal.STALE else location.signal
    val live = signal == RideSignal.OK
    val advice = if (live) gear.advice else null
    val stopped = advice == null || advice.state == GearState.STOPPED
    val engineBrake = advice?.state == GearState.ENGINE_BRAKE
    val grade = gear.slope
    val slopePercent = grade?.takeIf { abs(it) >= SHOWN_SLOPE_FROM }?.let { (it * 100).roundToInt() }?.takeIf { it != 0 }
    val source = when (gear.slopeSource) {
        SlopeSource.BAROMETER -> "Slope from barometer"
        SlopeSource.GPS -> "Slope from GPS height"
        null -> null
    }
    val bike = "${profile.cc} cc · ${profile.gears} gears · ${if (twoUp) "two-up" else "solo"}"
    val spoken = when {
        advice == null -> "Gear advice. ${signal.sentence ?: "Waiting for GPS"}. Set for $bike."
        stopped -> "Stopped. Pull away in first. Set for $bike. Double-tap to edit."
        else -> buildString {
            append("Suggested gear ${advice.gear} of ${profile.gears}")
            if (engineBrake) append(", for engine braking")
            if (slopePercent != null) {
                append(if (slopePercent > 0) ". Uphill, " else ". Downhill, ")
                append(abs(slopePercent)).append(" percent")
            }
            if (twoUp) append(", with passenger")
            append(".")
        }
    }
    return GearView(
        digit = advice?.gear?.toString() ?: "–",
        advised = advice?.gear,
        total = profile.gears,
        stopped = stopped,
        engineBrake = engineBrake,
        slopePercent = slopePercent,
        twoUp = twoUp,
        fine = if (advice == null) emptySet() else gear.fine,
        status = signal.word,
        source = source,
        bike = bike,
        spoken = spoken,
    )
}

@Composable
private fun AdviceTile(gear: GearService, profile: BikeProfile, twoUp: Boolean, location: RideLocation, onEdit: () -> Unit) {
    val view = gearView(gear, profile, twoUp, location)
    // A tap fixes a missing location permission; once stopped it opens the bike's details. Never while riding.
    val tap: (() -> Unit)? = when {
        location.signal.needsRider -> location.resolve
        view.muted -> onEdit
        else -> null
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(if (tap != null) Modifier.clickable(role = Role.Button, onClick = tap) else Modifier)
            .clearAndSetSemantics {
                contentDescription = view.spoken
                if (tap != null) {
                    role = Role.Button
                    onClick {
                        tap()
                        true
                    }
                }
            },
    ) {
        // How much wider the long notes are at the phone's font size than at the normal one. The
        // font size setting doesn't scale text evenly from Android 14 on, so they are measured.
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        val noteStyle = gearNoteStyle(RideColors.OnSurface)
        val (grown, atNormalFont) = remember(measurer, density, noteStyle) {
            fun widest(at: Density) = LONG_NOTES.maxOf {
                measurer.measure(it, noteStyle, maxLines = 1, softWrap = false, density = at).size.width
            } / density.density
            val now = widest(density)
            val normal = widest(Density(density.density, 1f))
            (now - normal).coerceAtLeast(0f).dp to normal.dp
        }
        // The long notes only where they leave the gear the room it has with them at the normal font size.
        val narrow = maxWidth < GEAR_NARROW_BELOW + grown
        // However large the font, the notes never take more than that room, or half the row where that is more.
        val row = maxWidth - 32.dp
        val notesMax = maxOf(row * 0.5f, row - (GEAR_NARROW_BELOW - 32.dp - atNormalFont)).coerceAtLeast(0.dp)
        when {
            maxHeight < GEAR_ROW_FROM -> GearStrip(view)
            maxHeight >= GEAR_LARGE_FROM_HEIGHT && maxWidth >= GEAR_LARGE_FROM_WIDTH -> GearPanel(view, large = true, narrow = narrow, notesMax = notesMax)
            else -> GearPanel(view, large = false, narrow = narrow, notesMax = notesMax)
        }
    }
}

/** One row: the gear, and to its right the caption over the one word that matters most. */
@Composable
private fun GearStrip(view: GearView) {
    Row(
        Modifier.fillMaxSize().padding(start = 12.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GearDigit(view, Modifier.weight(1f).fillMaxHeight(), totalSize = 13)
        Spacer(Modifier.width(6.dp))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (view.engineBrake) {
                // On one line under the caption, "Engine brake" is wide enough to squeeze the gear
                // off a tile two cells wide: it takes the caption's line instead.
                ModuleLabel("Engine", color = RideColors.Warn)
                ModuleLabel("brake", color = RideColors.Warn)
            } else {
                ModuleLabel("Gear")
                val (word, color) = stripWord(view)
                if (word != null) ModuleLabel(word, color = color)
            }
        }
    }
}

private fun stripWord(view: GearView): Pair<String?, Color> = when {
    view.status != null -> view.status to RideColors.Warn
    view.stopped -> "Stopped" to RideColors.Muted
    view.slopePercent != null -> slopeText(view.slopePercent) to RideColors.OnSurface
    view.twoUp -> "2 up" to RideColors.Muted
    else -> null to RideColors.Muted
}

private fun slopeText(percent: Int): String = if (percent > 0) "▲ $percent%" else "▼ ${-percent}%"

/**
 * The gear large on the left with what shapes it on the right, the gears as segments below.
 * On a [narrow] tile the notes are short, on two lines where they must be, and "Stopped"
 * moves up into the caption row.
 */
@Composable
private fun GearPanel(view: GearView, large: Boolean, narrow: Boolean, notesMax: Dp) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ModuleLabel("Gear", Modifier.weight(1f))
            when {
                view.status != null -> ModuleLabel(view.status, color = RideColors.Warn)
                // As the one-row strip says it. Beside the gear "Pull away in 1st" needs 60 dp even on two
                // lines, more with a larger font: on a phone 360 dp wide it crowded out the gear and its total.
                // Ahead of the slope's source, which a large tile only gives up for this with a large font.
                narrow && view.stopped && view.advised != null -> ModuleLabel("Stopped")
                large && view.source != null -> ModuleLabel(view.source)
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GearDigit(view, Modifier.weight(1f).fillMaxHeight().padding(vertical = 2.dp), totalSize = if (large) 20 else 15)
            Spacer(Modifier.width(8.dp))
            val notes = gearNotes(view, narrow)
            BoxWithConstraints(Modifier.widthIn(max = notesMax)) {
                // Two rows high, with a large font or a tall status bar, three notes don't fit beside the
                // gear: the last ones go whole rather than show cut in half. The passenger goes first; it
                // is still said aloud, and shown on the bike's line of a large tile.
                val line = with(LocalDensity.current) { NOTE_SP.sp.toDp() } * 1.2f
                var count = notes.size
                while (count > 1 && line * notes.take(count).sumOf { it.lines } + NOTE_GAP * (count - 1) > maxHeight) count--
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(NOTE_GAP)) {
                    for (note in notes.take(count)) GearNote(note.text, note.color)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        GearSegments(view, numbers = large)
        if (large) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = view.bike + if (view.muted) " · Tap to edit" else "",
                color = RideColors.Muted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private class GearNoteLine(val text: String, val color: Color) {
    val lines: Int get() = text.count { it == '\n' } + 1
}

/** The notes beside the gear, the one that matters most first. */
private fun gearNotes(view: GearView, narrow: Boolean): List<GearNoteLine> = buildList {
    if (view.stopped) {
        // Without a position the bike may be anywhere, a tunnel at speed too: only the load is said.
        if (view.advised != null && !narrow) add(GearNoteLine("Pull away in 1st", RideColors.OnSurface))
        // Narrow, the answer pills' short "2 up": "Two-up" leaves too little for the gear's total.
        add(GearNoteLine(if (!view.twoUp) "Solo" else if (narrow) "2 up" else "Two-up", RideColors.Muted))
    } else {
        if (view.engineBrake) add(GearNoteLine(if (narrow) "Engine\nbrake" else "Engine brake", RideColors.Warn))
        // Narrow, the arrow alone says which way, and engine braking already says downhill.
        if (view.slopePercent != null && !(narrow && view.engineBrake)) {
            val way = if (narrow) "" else if (view.slopePercent > 0) " uphill" else " downhill"
            add(GearNoteLine(slopeText(view.slopePercent) + way, RideColors.OnSurface))
        }
        if (view.twoUp) add(GearNoteLine(if (narrow) "2 up" else "Two-up", RideColors.Muted))
    }
}

@Composable
private fun gearNoteStyle(color: Color): TextStyle = LocalTextStyle.current.merge(
    TextStyle(
        color = color,
        fontSize = NOTE_SP.sp,
        fontFamily = RideFonts.Display,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.End,
    ),
)

/**
 * One note beside the gear; a short one may take two lines, at its own line breaks only. Where
 * even the short words are too wide for their room (a very large font) they shrink rather than
 * take the gear's.
 */
@Composable
private fun GearNote(text: String, color: Color) {
    BasicText(
        text = text,
        style = gearNoteStyle(color),
        maxLines = 2,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = NOTE_MIN_SP.sp, maxFontSize = NOTE_SP.sp, stepSize = 1.sp),
    )
}

/**
 * The advised gear as large as the room allows, with "/5" beside it where that fits whole. A
 * new advice slides in from the direction it moved and flashes in the accent colour.
 */
@Composable
private fun GearDigit(view: GearView, modifier: Modifier, totalSize: Int) {
    val slide = remember { Animatable(0f) }
    var flash by remember { mutableStateOf(false) }
    val previous = remember { intArrayOf(-1) }
    LaunchedEffect(view.advised) {
        flash = false
        val now = view.advised ?: return@LaunchedEffect
        val before = previous[0]
        previous[0] = now
        if (before == -1 || before == now) return@LaunchedEffect
        flash = !view.stopped
        slide.snapTo(0.35f * sign((now - before).toFloat()))
        slide.animateTo(0f, tween(180))
        kotlinx.coroutines.delay(GEAR_FLASH_MS)
        flash = false
    }
    val color by animateColorAsState(
        targetValue = when {
            view.muted -> RideColors.Muted
            view.engineBrake -> RideColors.Warn
            flash -> RideColors.Accent
            else -> RideColors.OnSurface
        },
        label = "gear colour",
    )
    Row(modifier) {
        FitText(
            text = view.digit,
            modifier = Modifier
                .fillMaxHeight()
                .alignByBaseline()
                .graphicsLayer {
                    translationY = slide.value * size.height
                    alpha = 1f - abs(slide.value)
                },
            color = color,
            weight = FontWeight.Bold,
            alignment = Alignment.CenterStart,
        )
        Text(
            text = "/${view.total}",
            modifier = Modifier
                .alignByBaseline()
                // Whole or not at all. The gear takes its room first; where too little is left (a tile
                // two cells wide on a phone 360 dp wide, or a large font) "/5" would be cut in half.
                .layout { measurable, constraints ->
                    val total = measurable.measure(constraints.copy(maxWidth = Constraints.Infinity))
                    if (total.width > constraints.maxWidth) {
                        layout(0, 0) {}
                    } else {
                        layout(total.width, total.height) { total.place(0, 0) }
                    }
                }
                .padding(start = 3.dp),
            color = RideColors.Muted,
            fontSize = totalSize.sp,
            fontFamily = RideFonts.Display,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * One segment per gear. The advised one is lit; the others that would also
 * do are lit faintly. The phone can't see which gear the rider is in, so the
 * honest message is: anywhere lit is fine, the bright one is best.
 */
@Composable
private fun GearSegments(view: GearView, numbers: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (g in 1..view.total) {
            val advised = g == view.advised
            val color = when {
                advised && view.muted -> RideColors.Muted
                advised && view.engineBrake -> RideColors.Warn
                advised -> RideColors.Accent
                !view.muted && g in view.fine -> RideColors.Accent.copy(alpha = 0.32f)
                else -> RideColors.SurfaceHigh
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(if (numbers) 8.dp else 6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(color),
                )
                if (numbers) {
                    Text(
                        text = "$g",
                        color = if (advised && !view.muted) RideColors.OnSurface else RideColors.Muted,
                        fontSize = 12.sp,
                        fontFamily = RideFonts.Display,
                        fontWeight = if (advised) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Before each ride
// ---------------------------------------------------------------------------

/**
 * After a long stop: solo or two-up today? The bike and rider rarely change
 * between rides, the passenger does. The last answer is lit, so one tap on it
 * also means "same as before". Riding off without answering keeps it.
 */
@Composable
private fun PreRideCard(profile: BikeProfile, twoUp: Boolean, onAnswer: (Boolean) -> Unit, onEdit: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxHeight < GEAR_ROW_FROM) {
            // "Riding" over the answers when the row is tall enough to keep them a good size to tap. The
            // caption grows with the phone's font size, so its room is worked out from sp.
            val captionRoom = with(LocalDensity.current) { 13.sp.toDp() } + 13.dp
            val captioned = maxHeight - captionRoom >= 32.dp
            val height = if (captioned) (maxHeight - captionRoom).coerceIn(32.dp, 44.dp) else (maxHeight - 12.dp).coerceIn(36.dp, 48.dp)
            Column(
                Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                if (captioned) ModuleLabel("Riding", Modifier.padding(start = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AnswerPill("Solo", selected = !twoUp, height, Modifier.weight(1f)) { onAnswer(false) }
                    AnswerPill("2 up", selected = twoUp, height, Modifier.weight(1f)) { onAnswer(true) }
                }
            }
        } else {
            val captioned = maxHeight >= 150.dp
            val density = LocalDensity.current
            // Too narrow for the question on one line, it may take a second where the tile is tall
            // enough. The room for two lines with the answers, and for the bike's line under them,
            // grows with the phone's font size, so it is worked out from sp.
            val twoLines = with(density) { (16.sp.toDp() * 2 + (if (captioned) 11.sp.toDp() else 0.dp)) * 1.2f } + 60.dp
            val bikeRoom = with(density) { 13.sp.toDp() * 1.2f } + 4.dp
            val questionLines = if (maxHeight >= twoLines) 2 else 1
            // Where the question needs two lines and the tile is too short for the bike's line as well
            // (two and three cells wide on a phone 360 dp wide, where two rows are about 110 dp tall),
            // the question comes first: cut short, it asks nothing. Once answered, a tap on the tile edits.
            val measurer = rememberTextMeasurer()
            val questionStyle = LocalTextStyle.current.merge(TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold))
            val oneLine = measurer.measure(PRE_RIDE_QUESTION, questionStyle, maxLines = 1, softWrap = false).size.width <=
                with(density) { (maxWidth - 24.dp).roundToPx() }
            val bikeShown = oneLine || questionLines == 1 || maxHeight >= twoLines + bikeRoom
            // A narrow tile leaves out the gear count, which would push "Edit" off the end.
            val narrow = maxWidth < GEAR_NARROW_BELOW
            Column(
                Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (captioned) ModuleLabel("Before you ride")
                Text(
                    text = PRE_RIDE_QUESTION,
                    color = RideColors.OnSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = questionLines,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnswerPill("Solo", selected = !twoUp, 44.dp, Modifier.weight(1f)) { onAnswer(false) }
                    AnswerPill("2 up", selected = twoUp, 44.dp, Modifier.weight(1f)) { onAnswer(true) }
                }
                if (bikeShown) {
                    Text(
                        text = if (narrow) "${profile.cc} cc · Edit" else "${profile.cc} cc · ${profile.gears} gears · Edit",
                        color = RideColors.Muted,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClickLabel = "Edit your bike", onClick = onEdit)
                            .padding(vertical = 2.dp),
                    )
                }
            }
        }
    }
}

/** A pill to tap. With [lastTime] the lit one is the rider's answer from last time, and is announced so. */
@Composable
private fun AnswerPill(
    label: String,
    selected: Boolean,
    height: Dp,
    modifier: Modifier = Modifier,
    lastTime: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(if (selected) RideColors.Accent else RideColors.SurfaceHigh)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { if (selected) contentDescription = if (lastTime) "$label, as last time" else "$label, selected" },
        contentAlignment = Alignment.Center,
    ) {
        // Shrinks to fit rather than break inside the word ("Sol", or "100" on the 1000 pill) with a
        // large font size, a wider phone font or a narrow tile.
        BasicText(
            text = label,
            modifier = Modifier.padding(horizontal = 4.dp),
            style = LocalTextStyle.current.merge(
                TextStyle(color = if (selected) Color.Black else RideColors.OnSurface, fontWeight = FontWeight.SemiBold),
            ),
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 16.sp, stepSize = 1.sp),
        )
    }
}

// ---------------------------------------------------------------------------
// Setting the bike up
// ---------------------------------------------------------------------------

@Composable
private fun BikeSetupDialog(
    initial: BikeProfile?,
    initialTwoUp: Boolean,
    units: UnitSystem,
    onSave: (BikeProfile, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val metric = units == UnitSystem.METRIC
    val unit = if (metric) "kg" else "lb"
    fun shown(kg: Double): String = (if (metric) kg else kg * LB_PER_KG).roundToInt().toString()
    fun kilos(text: String): Double? = parseDecimal(text)?.let { if (metric) it else it / LB_PER_KG }

    var ccText by remember { mutableStateOf(initial?.cc?.toString().orEmpty()) }
    var gears by remember { mutableIntStateOf(initial?.gears ?: 5) }
    var gearsTouched by remember { mutableStateOf(initial != null) }
    var bikeText by remember { mutableStateOf(initial?.let { shown(it.bikeKg) }.orEmpty()) }
    var bikeTouched by remember { mutableStateOf(initial != null) }
    var riderText by remember { mutableStateOf(shown(initial?.riderKg ?: DEFAULT_RIDER_KG)) }
    var passengerText by remember { mutableStateOf(shown(initial?.passengerKg ?: DEFAULT_PASSENGER_KG)) }
    var twoUp by remember { mutableStateOf(initialTwoUp) }

    fun setCc(text: String) {
        ccText = text.filter { it.isDigit() }.take(4)
        val cc = ccText.toIntOrNull() ?: return
        if (cc in CC_RANGE) {
            // Sensible starting values until the rider sets their own.
            if (!gearsTouched) gears = defaultGears(cc)
            if (!bikeTouched) bikeText = shown(defaultBikeKg(cc))
        }
    }

    val cc = ccText.toIntOrNull()
    val ccOk = cc != null && cc in CC_RANGE
    val bikeKg = kilos(bikeText)
    val riderKg = kilos(riderText)
    val passengerKg = kilos(passengerText)
    val bikeOk = bikeKg != null && bikeKg in 60.0..450.0
    val riderOk = riderKg != null && riderKg in 30.0..200.0
    val passengerOk = passengerKg != null && passengerKg in 20.0..150.0
    val valid = ccOk && bikeOk && riderOk && passengerOk

    fun range(fromKg: Int, toKg: Int) =
        if (metric) "Between $fromKg and $toKg kg" else "Between ${(fromKg * LB_PER_KG).roundToInt()} and ${(toKg * LB_PER_KG).roundToInt()} lb"

    val gearsHint = when {
        cc == null || !ccOk -> null
        cc >= 600 && gears < 6 -> "Most bikes this size have 6 gears."
        cc <= 125 && gears > 5 -> "Most bikes this size have 4 or 5 gears."
        else -> null
    }
    val weightHint = if (ccOk && bikeOk) {
        val usual = defaultBikeKg(cc)
        if (bikeKg < usual * 0.6 || bikeKg > usual * 1.6) "That's unusual for a $cc cc bike. Check it's in $unit." else null
    } else {
        null
    }

    RideDialog(
        title = "Your bike",
        confirm = "Save",
        onConfirm = {
            if (valid) {
                onSave(BikeProfile(cc, gears, bikeKg, riderKg, passengerKg), twoUp)
            }
        },
        onDismiss = onDismiss,
        confirmEnabled = valid,
    ) {
        Text(
            text = "A rough guide from GPS speed and the slope of the road. It can't hear your engine: ride by the road, not the screen.",
            color = RideColors.Muted,
            fontSize = 14.sp,
            lineHeight = 19.sp,
        )

        FieldLabel("Engine size (cc)")
        RideTextField(ccText, ::setCc, "e.g. 150", keyboardType = KeyboardType.Number)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in CC_CHOICES) {
                AnswerPill("$choice", selected = cc == choice, 40.dp, Modifier.width(64.dp), lastTime = false) { setCc("$choice") }
            }
        }
        if (ccText.isNotEmpty() && !ccOk) FieldNote("Between 50 and 2,500 cc", RideColors.Danger)

        FieldLabel("Gears")
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundButton(
                glyph = Glyph.Minus,
                description = "Fewer gears",
                onClick = {
                    gears = (gears - 1).coerceIn(GEARS_RANGE)
                    gearsTouched = true
                },
                size = 44.dp,
                enabled = gears > GEARS_RANGE.first,
            )
            Text(
                text = "$gears gears",
                color = RideColors.OnSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            RoundButton(
                glyph = Glyph.Plus,
                description = "More gears",
                onClick = {
                    gears = (gears + 1).coerceIn(GEARS_RANGE)
                    gearsTouched = true
                },
                size = 44.dp,
                enabled = gears < GEARS_RANGE.last,
            )
        }
        if (gearsHint != null) FieldNote(gearsHint, RideColors.Warn)

        FieldLabel("Bike weight, ready to ride ($unit)")
        RideTextField(
            bikeText,
            {
                bikeText = it
                bikeTouched = true
            },
            if (metric) "e.g. 140" else "e.g. 310",
            keyboardType = KeyboardType.Number,
        )
        when {
            bikeText.isNotEmpty() && !bikeOk -> FieldNote(range(60, 450), RideColors.Danger)
            weightHint != null -> FieldNote(weightHint, RideColors.Warn)
        }

        FieldLabel("Your weight with riding gear ($unit)")
        RideTextField(riderText, { riderText = it }, if (metric) "e.g. 75" else "e.g. 165", keyboardType = KeyboardType.Number)
        if (!riderOk) FieldNote(range(30, 200), RideColors.Danger)

        FieldLabel("Passenger's weight ($unit)")
        RideTextField(passengerText, { passengerText = it }, if (metric) "e.g. 65" else "e.g. 145", keyboardType = KeyboardType.Number)
        if (!passengerOk) FieldNote(range(20, 150), RideColors.Danger)

        FieldLabel("This ride")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AnswerPill("Solo", selected = !twoUp, 44.dp, Modifier.weight(1f), lastTime = false) { twoUp = false }
            AnswerPill("2 up", selected = twoUp, 44.dp, Modifier.weight(1f), lastTime = false) { twoUp = true }
        }
        Text(
            text = "For bikes with a gearbox: scooters and automatics change gear by themselves. Stays on this phone.",
            color = RideColors.Muted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(
        text = text,
        color = RideColors.OnSurface,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun FieldNote(text: String, color: Color) {
    Text(text = text, color = color, fontSize = 13.sp, lineHeight = 17.sp)
}
