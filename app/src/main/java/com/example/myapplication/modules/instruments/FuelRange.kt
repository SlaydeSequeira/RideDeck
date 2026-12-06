package com.example.myapplication.modules.instruments

import android.content.Context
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.Fix
import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.bearingDegrees
import com.example.myapplication.core.distance
import com.example.myapplication.core.distanceMeters
import com.example.myapplication.core.parseDecimal
import com.example.myapplication.modules.DetailLine
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.ModuleMessage
import com.example.myapplication.modules.OverlayScaffold
import com.example.myapplication.modules.nav.NavApi
import com.example.myapplication.modules.nav.Place
import com.example.myapplication.modules.openLocationSettings
import com.example.myapplication.modules.rememberLocationRequest
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.GlyphIcon
import com.example.myapplication.ui.LevelBar
import com.example.myapplication.ui.PillButton
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideDialog
import com.example.myapplication.ui.RideFonts
import com.example.myapplication.ui.RideTextField
import com.example.myapplication.ui.RoundButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.max

/** Lower than this, the tile is the range and a bar. */
private val FUEL_ROWS_FROM = 100.dp

/**
 * From this height the caption fits over the reading as well as the buttons under it. A 3 x 2
 * tile is lower than this on many phones (a 360 x 780 dp screen with navigation buttons, most
 * phones on their side), so a lower panel drops the caption rather than the buttons: they are
 * the only way to Filled up and Find fuel.
 */
private val FUEL_CAPTION_FROM = 118.dp

private const val METERS_PER_MILE = 1609.344

// The odometer follows the ride tracker's rules for which GPS steps are real.
private const val ODO_FRESH_MS = 3_000L
private const val ODO_WORST_ACCURACY_M = 30f
private const val ODO_MOVING_MPS = 0.8f
private const val ODO_STOPPED_STEP_M = 10.0
private const val ODO_GAP_MS = 10_000L
private const val ODO_LEAP_MPS = 70.0

/**
 * Up to this long without a usable position (a tunnel, an underpass, poor signal) the bike is
 * taken to have ridden the straight line across. After a longer silence the phone may have
 * gone somewhere without the bike, so nothing is counted.
 */
private const val ODO_BRIDGE_MS = 15 * 60_000L

/** The count is written to storage after this much more road. */
private const val ODO_SAVE_EVERY_M = 200.0

private const val FUEL_PREFS = "ride_fuel"
private const val KEY_RANGE_M = "range_m"
private const val KEY_RESERVE_M = "reserve_m"
private const val KEY_USED_M = "used_m"
private const val KEY_FILLED_AT = "filled_at"

/**
 * How far the tank still goes: the rider's full-tank range less the distance
 * ridden since the last fill-up, counted from GPS while the app is open or
 * recording. Keeps its count when the app closes. Compose state; main thread.
 */
internal class FuelService(context: Context, services: RideServices) : AutoCloseable {
    private val prefs = context.getSharedPreferences(FUEL_PREFS, Context.MODE_PRIVATE)

    /** Range on a full tank in metres, or null until the rider has said. */
    var rangeM: Double? by mutableStateOf(prefs.getFloat(KEY_RANGE_M, 0f).toDouble().takeIf { it > 0.0 })
        private set

    /** Warn when this much range is left. */
    var reserveM: Double by mutableDoubleStateOf(prefs.getFloat(KEY_RESERVE_M, DEFAULT_RESERVE_M.toFloat()).toDouble())
        private set

    /** Ridden since the last fill-up. */
    var usedM: Double by mutableDoubleStateOf(prefs.getFloat(KEY_USED_M, 0f).toDouble())
        private set

    var filledAtMs: Long by mutableLongStateOf(prefs.getLong(KEY_FILLED_AT, 0L))
        private set

    private var savedUsedM = usedM
    private val odometer = FuelOdometer()

    /**
     * Saves the count when the app goes out of sight. In the background Android may end the app
     * without onDestroy (a swipe from Recents, memory, a maker's battery saver), and the last
     * stretch under [ODO_SAVE_EVERY_M] would be lost, every time on the side of too much range.
     * Android finishes the write before it reports the app stopped.
     */
    private val lifecycle = services.lifecycleOwner.lifecycle
    private val saveOnStop = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP && usedM != savedUsedM) save()
    }

    init {
        services.scope.launch {
            services.location.fix.collect { fix -> if (fix != null) runCatching { onFix(fix) } }
        }
        lifecycle.addObserver(saveOnStop)
    }

    /** What is left, never below zero; null until set up. */
    val leftM: Double? get() = rangeM?.let { max(it - usedM, 0.0) }

    fun setUp(rangeM: Double, reserveM: Double, usedM: Double) {
        this.rangeM = rangeM
        this.reserveM = reserveM
        this.usedM = usedM
        save()
    }

    fun filledUp() {
        usedM = 0.0
        filledAtMs = System.currentTimeMillis()
        save()
    }

    override fun close() {
        lifecycle.removeObserver(saveOnStop)
        save()
    }

    private fun save() {
        savedUsedM = usedM
        prefs.edit {
            putFloat(KEY_RANGE_M, (rangeM ?: 0.0).toFloat())
            putFloat(KEY_RESERVE_M, reserveM.toFloat())
            putFloat(KEY_USED_M, usedM.toFloat())
            putLong(KEY_FILLED_AT, filledAtMs)
        }
    }

    private fun onFix(fix: Fix) {
        val step = odometer.step(fix)
        if (step <= 0.0 || rangeM == null) return
        usedM += step
        if (usedM - savedUsedM >= ODO_SAVE_EVERY_M) save()
    }

    companion object {
        const val DEFAULT_RESERVE_M = 50_000.0

        /** True once the rider has said how far a tank goes, so there is distance to count. */
        fun isSetUp(context: Context): Boolean = runCatching {
            context.getSharedPreferences(FUEL_PREFS, Context.MODE_PRIVATE).getFloat(KEY_RANGE_M, 0f) > 0f
        }.getOrDefault(false)
    }
}

/**
 * Starts the fuel count at launch once a range is set, whatever layout is on screen. Otherwise
 * it only starts when a fuel tile first shows, and a ride on a layout without one never comes
 * off the range. Call from the activity's onCreate.
 */
internal fun resumeFuelCount(services: RideServices) {
    if (FuelService.isSetUp(services.appContext)) services.service { FuelService(services.appContext, services) }
}

/**
 * Which GPS steps are road ridden, by the ride tracker's rules. Kept apart from
 * [FuelService] so the rules can be tried without a phone.
 */
internal class FuelOdometer {
    private var anchor: GeoPoint? = null
    private var anchorMs = 0L
    private var lastSeenMs = 0L
    private var leaps = 0

    /** Metres moved since the last counted position, or 0 when this one doesn't count. [ageMs] is how old [fix] is. */
    fun step(fix: Fix, ageMs: Long = fix.ageMs): Double {
        // The demo ride burns no fuel.
        if (fix.simulated) {
            anchor = null
            return 0.0
        }
        if (ageMs > ODO_FRESH_MS) return 0.0
        val accuracy = fix.accuracyM ?: ODO_WORST_ACCURACY_M
        if (accuracy > ODO_WORST_ACCURACY_M) return 0.0
        val now = fix.elapsedRealtimeMs
        val from = anchor
        val unseenMs = now - lastSeenMs
        lastSeenMs = now
        if (from == null || now - anchorMs > ODO_GAP_MS || now < anchorMs) {
            // The first position, or the first in a while. With positions coming all along the rider
            // was standing still. After a stretch with none fit to use, the bike rode on meanwhile:
            // as the ride tracker reckons, the straight line across is the best guess at how far.
            var across = 0.0
            if (from != null && unseenMs > ODO_GAP_MS && unseenMs <= ODO_BRIDGE_MS) {
                val meters = distanceMeters(from, fix.point)
                val seconds = (now - anchorMs) / 1000.0
                if (meters >= max(ODO_STOPPED_STEP_M, accuracy.toDouble()) && meters / seconds <= ODO_LEAP_MPS) across = meters
            }
            anchor = fix.point
            anchorMs = now
            leaps = 0
            return across
        }
        val meters = distanceMeters(from, fix.point)
        val moving = (fix.speedMps ?: 0f) >= ODO_MOVING_MPS
        // Standing still, GPS wanders by several metres: that is not distance.
        if (meters < if (moving) max(3.0, accuracy * 0.3) else ODO_STOPPED_STEP_M) return 0.0
        val seconds = (now - anchorMs) / 1000.0
        if (seconds > 0 && meters / seconds > ODO_LEAP_MPS) {
            // A jump no bike makes. Three in a row means the GPS has settled somewhere new.
            if (++leaps >= 3) {
                anchor = fix.point
                anchorMs = now
                leaps = 0
            }
            return 0.0
        }
        leaps = 0
        anchor = fix.point
        anchorMs = now
        return meters
    }
}

/**
 * How far the tank still goes, as a number and a bar, with "Filled up" for
 * the pump and, when it gets low, the fuel stations nearby.
 */
@Composable
fun FuelModule(services: RideServices, modifier: Modifier = Modifier) {
    val fuel = remember(services) { services.service { FuelService(services.appContext, services) } }
    val units = services.settings.units
    // The count only runs on precise positions. Without them the range stays where it was for the
    // whole tank, so the tile has to say the count has stopped, or a full-looking tank runs dry.
    val notCounting = fuelNotCounting(rideLocation(services))
    var editing by remember { mutableStateOf(false) }
    var confirmingFill by remember { mutableStateOf(false) }
    val findFuel = { showFuelNearby(services) }

    RideTile {
        val range = fuel.rangeM
        val left = fuel.leftM
        if (range == null || left == null) {
            ModuleMessage(
                text = "How far does a full tank take you?",
                modifier = modifier,
                action = "Set your range",
                onAction = { editing = true },
            )
        } else {
            val state = fuelState(left, fuel.reserveM)
            val reading = units.distance(left)
            val spoken = buildString {
                append("Fuel range ${reading.value} ${if (reading.unit == "km") "kilometres" else if (reading.unit == "mi") "miles" else reading.unit}")
                state.word?.let { append(", $it") }
                notCounting?.let { append(", ${it.word}, not counting the distance") }
                append(". Double-tap to change.")
            }
            BoxWithConstraints(modifier.fillMaxSize()) {
                val captioned = maxHeight >= FUEL_CAPTION_FROM
                when {
                    maxHeight < FUEL_ROWS_FROM -> FuelStrip(left / range, reading.value, reading.unit, state, notCounting != null, spoken) { editing = true }
                    else -> FuelPanel(
                        fraction = left / range,
                        value = reading.value,
                        unit = reading.unit,
                        state = state,
                        notCounting = notCounting,
                        spoken = spoken,
                        usedText = units.distance(fuel.usedM).let { "${it.value} ${it.unit} since fill-up" },
                        caption = captioned,
                        roomy = maxHeight >= 170.dp,
                        onEdit = { editing = true },
                        onFilled = { confirmingFill = true },
                        onFind = findFuel,
                    )
                }
            }
        }
    }

    if (editing) {
        FuelSetupDialog(fuel, units, notCounting, onDone = { editing = false })
    }
    if (confirmingFill) {
        RideDialog(
            title = "Filled up?",
            confirm = "Filled up",
            onConfirm = {
                fuel.filledUp()
                confirmingFill = false
            },
            onDismiss = { confirmingFill = false },
        ) {
            Text(
                "The range starts again from a full tank.",
                color = RideColors.Muted,
                fontSize = 15.sp,
            )
        }
    }
}

private enum class FuelState(val word: String?, val color: Color) {
    PLENTY(null, RideColors.Good),
    LOW("Low", RideColors.Warn),
    RESERVE("Reserve", RideColors.Danger),
}

private fun fuelState(leftM: Double, reserveM: Double): FuelState = when {
    leftM <= reserveM -> FuelState.RESERVE
    leftM <= reserveM * 2 -> FuelState.LOW
    else -> FuelState.PLENTY
}

/** Why the distance isn't being counted: [word] on the tile, [sentence] in the setup, and the tap that puts it right. */
private class FuelNotCounting(val word: String, val sentence: String, val action: String, val resolve: () -> Unit)

/**
 * Null while the count can run. The odometer drops positions rougher than [ODO_WORST_ACCURACY_M],
 * so approximate location, a kilometre or more out, counts nothing, the same as none at all.
 * The demo ride comes through as OK: it burns no fuel anyway.
 */
private fun fuelNotCounting(location: RideLocation): FuelNotCounting? {
    val signal = location.signal
    val action = signal.action ?: return null
    return when (signal) {
        RideSignal.APPROXIMATE -> FuelNotCounting(
            "Precise off",
            "Precise location is off, so RideDeck can't count the distance and the range won't go down.",
            action,
            location.resolve,
        )
        RideSignal.SWITCHED_OFF -> FuelNotCounting(
            "Location off",
            "Location is off on this phone, so RideDeck can't count the distance and the range won't go down.",
            action,
            location.resolve,
        )
        else -> FuelNotCounting(
            "GPS off",
            "RideDeck isn't allowed to see your location, so it can't count the distance and the range won't go down.",
            action,
            location.resolve,
        )
    }
}

/**
 * "Precise off · not counting", in the colour that asks the rider to act, and a tap on it puts
 * it right. Kept out of the range's own tap, which opens the setup. With [glyph] it leads with
 * the pump, for where it stands in the caption's place.
 */
@Composable
private fun FuelNotCountingLine(notCounting: FuelNotCounting, glyph: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClickLabel = notCounting.action, onClick = notCounting.resolve),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph) {
            GlyphIcon(Glyph.Fuel, RideColors.Accent, Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
        }
        DetailLine(listOf(notCounting.word, "not counting"), Modifier.weight(1f), stack = false, color = RideColors.Accent, fontSize = 12.sp)
    }
}

/** One row: the pump, the range and its bar. The pump turns the accent colour while the count has stopped. */
@Composable
private fun FuelStrip(fraction: Double, value: String, unit: String, state: FuelState, notCounting: Boolean, spoken: String, onEdit: () -> Unit) {
    Row(
        Modifier
            .fillMaxSize()
            .clickable(role = Role.Button, onClickLabel = "Change your range", onClick = onEdit)
            .clearAndSetSemantics {
                contentDescription = spoken
                onClick(label = "Change your range") {
                    onEdit()
                    true
                }
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val pump = when {
            notCounting -> RideColors.Accent
            state == FuelState.PLENTY -> RideColors.Muted
            else -> state.color
        }
        GlyphIcon(Glyph.Fuel, pump, Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            FuelReading(value, unit, if (state == FuelState.PLENTY) RideColors.OnSurface else state.color, Modifier.weight(1f))
            LevelBar(fraction.toFloat(), Modifier.fillMaxWidth(), fill = state.color, thickness = 5.dp)
        }
    }
}

@Composable
private fun FuelPanel(
    fraction: Double,
    value: String,
    unit: String,
    state: FuelState,
    notCounting: FuelNotCounting?,
    spoken: String,
    usedText: String,
    caption: Boolean,
    roomy: Boolean,
    onEdit: () -> Unit,
    onFilled: () -> Unit,
    onFind: () -> Unit,
) {
    // Without the caption the tile is a low one, so the rest sits closer: the reading stays at
    // least as large as on the lowest tile that has a caption.
    val gap = if (caption) 8.dp else 6.dp
    // A stopped count is said on every panel. A roomy one says it in place of the distance since
    // the fill-up; a lower one at the top, in the caption's place, or over the reading where there
    // is no caption: a smaller number is better than a number nobody knows has stopped.
    val notCountingOnTop = if (roomy) null else notCounting
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = if (caption) 10.dp else 8.dp)) {
        if (notCountingOnTop != null) {
            FuelNotCountingLine(notCountingOnTop, glyph = true, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp))
        }
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClickLabel = "Change your range", onClick = onEdit)
                .clearAndSetSemantics {
                    contentDescription = spoken
                    onClick(label = "Change your range") {
                        onEdit()
                        true
                    }
                },
        ) {
            if (caption && notCountingOnTop == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlyphIcon(Glyph.Fuel, if (notCounting != null) RideColors.Accent else RideColors.Muted, Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    ModuleLabel("Fuel range", Modifier.weight(1f))
                    state.word?.let { ModuleLabel(it, color = state.color) }
                }
            }
            FuelReading(value, unit, if (state == FuelState.PLENTY) RideColors.OnSurface else state.color, Modifier.weight(1f))
            LevelBar(fraction.toFloat(), Modifier.fillMaxWidth(), fill = state.color, thickness = if (caption) 8.dp else 6.dp)
            if (roomy && notCounting == null) {
                DetailLine(listOf(usedText, "tap to change"), Modifier.fillMaxWidth().padding(top = 6.dp), stack = false, fontSize = 12.sp)
            }
        }
        if (roomy && notCounting != null) {
            FuelNotCountingLine(notCounting, glyph = false, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        }
        Spacer(Modifier.height(gap))
        FuelButtons(state, onFilled, onFind)
    }
}

private val FUEL_BUTTON_HEIGHT = 40.dp
private val FUEL_BUTTON_GAP = 8.dp

/**
 * "Filled up" and "Find fuel". Side by side in words when both fit; narrower,
 * "Find fuel" becomes a pump button and "Filled up" keeps its words, because
 * the range is only right if the rider can tell how to reset it. Narrower
 * still, both are round, and smaller when two full-size ones don't fit.
 * "Find fuel" is lit once fuel is the next thing to think about.
 */
@Composable
private fun FuelButtons(state: FuelState, onFilled: () -> Unit, onFind: () -> Unit) {
    val lit = state != FuelState.PLENTY
    val findContainer = if (lit) state.color else RideColors.SurfaceHigh
    val findContent = if (lit) Color.Black else RideColors.OnSurface
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // A pill's words in the compact size PillButton uses at this height, plus its padding.
        val style = LocalTextStyle.current.merge(TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
        fun pillWidth(label: String) = with(density) { measurer.measure(label, style, maxLines = 1).size.width.toDp() } + 40.dp
        val half = (maxWidth - FUEL_BUTTON_GAP) / 2
        val filledWidth = pillWidth("Filled up")
        val bothInWords = half >= filledWidth && half >= pillWidth("Find fuel")
        val filledInWords = maxWidth - FUEL_BUTTON_HEIGHT - FUEL_BUTTON_GAP >= filledWidth
        // Two round buttons need 88 dp. A Row gives the second only what the first leaves, so on a
        // narrower tile (two columns on a 320 dp screen) it came out an oval, or not at all.
        val round = minOf(FUEL_BUTTON_HEIGHT, half).coerceAtLeast(0.dp)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(FUEL_BUTTON_GAP, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                bothInWords -> {
                    PillButton("Filled up", null, onFilled, Modifier.weight(1f), height = FUEL_BUTTON_HEIGHT)
                    PillButton("Find fuel", null, onFind, Modifier.weight(1f), findContainer, findContent, FUEL_BUTTON_HEIGHT)
                }
                filledInWords -> {
                    PillButton("Filled up", null, onFilled, Modifier.weight(1f), height = FUEL_BUTTON_HEIGHT)
                    RoundButton(Glyph.Fuel, "Find fuel", onFind, size = FUEL_BUTTON_HEIGHT, container = findContainer, content = findContent)
                }
                else -> {
                    RoundButton(Glyph.Check, "Filled up", onFilled, size = round)
                    RoundButton(Glyph.Fuel, "Find fuel", onFind, size = round, container = findContainer, content = findContent)
                }
            }
        }
    }
}

/**
 * The range and its unit, both sized in dp from the room the tile has. Grown with a large
 * system font, the unit would crowd the number out of a narrow tile, and the number, unable
 * to shrink far enough, would be cut off: "212" read as "21".
 */
@Composable
private fun FuelReading(value: String, unit: String, color: Color, modifier: Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FitText(
            text = value,
            modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
            color = color,
            maxSize = 60.sp,
            minSize = senseSp(10.dp),
            alignment = Alignment.CenterStart,
        )
        Text(
            text = unit,
            modifier = Modifier.alignByBaseline().padding(start = 4.dp),
            color = RideColors.Muted,
            fontSize = senseSp(14.dp),
            fontFamily = RideFonts.Display,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------
// Setting the range
// ---------------------------------------------------------------------------

@Composable
private fun FuelSetupDialog(fuel: FuelService, units: UnitSystem, notCounting: FuelNotCounting?, onDone: () -> Unit) {
    val metric = units == UnitSystem.METRIC
    val unit = if (metric) "km" else "mi"
    val perUnit = if (metric) 1000.0 else METERS_PER_MILE
    fun shown(m: Double) = fuelShown(m / perUnit)
    fun meters(text: String) = parseDecimal(text)?.times(perUnit)

    // What each field said when the dialog opened. A field left as it was saves the value it
    // stands for rather than its rounded text, so changing only the warning doesn't round the
    // range, or drop the distance counted while the dialog was open.
    val initialRange = remember { fuel.rangeM?.let(::shown).orEmpty() }
    val initialReserve = remember { shown(fuel.reserveM) }
    val initialUsed = remember { shown(fuel.usedM) }
    var rangeText by remember { mutableStateOf(initialRange) }
    var reserveText by remember { mutableStateOf(initialReserve) }
    var usedText by remember { mutableStateOf(initialUsed) }

    val range = meters(rangeText)
    val reserve = meters(reserveText)
    // The empty field shows "0", so that is what it means.
    val used = if (usedText.isEmpty()) 0.0 else meters(usedText)
    val rangeOk = range != null && range in 20_000.0..2_000_000.0
    val reserveOk = rangeOk && reserve != null && reserve in 0.0..range / 2
    val usedOk = rangeOk && used != null && used in 0.0..range * 1.5
    val valid = rangeOk && reserveOk && usedOk
    val choices = if (metric) listOf(150, 200, 250, 300, 400) else listOf(100, 150, 200, 250)

    RideDialog(
        title = "Fuel range",
        confirm = "Save",
        onConfirm = {
            if (valid) {
                fuel.setUp(
                    rangeM = if (rangeText == initialRange) fuel.rangeM ?: range else range,
                    reserveM = if (reserveText == initialReserve) fuel.reserveM else reserve,
                    usedM = if (usedText == initialUsed) fuel.usedM else used,
                )
                onDone()
            }
        },
        onDismiss = onDone,
        confirmEnabled = valid,
    ) {
        // Decimal, not Number: asked for Number, a keyboard may show the digits alone, with no key
        // for the point or comma of "37.4".
        FuelFieldLabel("Range on a full tank ($unit)")
        RideTextField(rangeText, { rangeText = fuelTyped(it) }, "e.g. ${choices[2]}", keyboardType = KeyboardType.Decimal)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in choices) {
                FuelChip("$choice", selected = rangeText == "$choice") { rangeText = "$choice" }
            }
        }
        if (rangeText.isNotEmpty() && !rangeOk) {
            // 20 km is 12.4 mi: a whole 12 would be turned down.
            FuelFieldNote(if (metric) "Between 20 and 2,000 km" else "Between 13 and 1,240 mi")
        }

        FuelFieldLabel("Warn me with this much left ($unit)")
        RideTextField(reserveText, { reserveText = fuelTyped(it) }, if (metric) "e.g. 50" else "e.g. 30", keyboardType = KeyboardType.Decimal)
        if (rangeOk && !reserveOk) FuelFieldNote("Up to half the range")

        FuelFieldLabel("Ridden since you filled up ($unit)")
        RideTextField(usedText, { usedText = fuelTyped(it) }, "0", keyboardType = KeyboardType.Decimal)
        if (rangeOk && !usedOk) FuelFieldNote("Up to one and a half times the range")

        Text(
            text = "RideDeck counts the distance while it's open or recording a ride. Tap Filled up at the pump.",
            color = RideColors.Muted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
        // The lowest tile has no room for this line or its button, so the setup it opens carries both.
        if (notCounting != null) {
            Text(notCounting.sentence, color = RideColors.Accent, fontSize = 13.sp, lineHeight = 18.sp)
            PillButton(notCounting.action, null, notCounting.resolve, height = 48.dp)
        }
    }
}

/**
 * A distance in km or mi for a setup field: one decimal, as a trip meter shows it, and none
 * when it is whole, so "250" still matches its quick choice.
 */
internal fun fuelShown(value: Double): String = String.format(Locale.US, "%.1f", value).removeSuffix(".0")

/** The decimal mark Arabic keyboards type, U+066B. */
private val ARABIC_DECIMAL_MARK = Char(0x066B)

/**
 * What the rider typed, kept to a number the setup can read. Digits from Arabic, Persian or
 * Devanagari keyboards become 0 to 9, the only digits the number reader knows, and one decimal
 * mark is kept, a point or a comma as the keyboard gives it, so that "37.4" off a trip meter
 * isn't taken for 374.
 */
internal fun fuelTyped(text: String): String = buildString {
    for (c in text) {
        if (c.isDigit()) {
            append(c.digitToInt())
        } else if ((c == '.' || c == ',' || c == ARABIC_DECIMAL_MARK) && none { it == '.' || it == ',' }) {
            append(if (c == ',') ',' else '.')
        }
    }
}.take(6)

@Composable
private fun FuelFieldLabel(text: String) {
    Text(text, color = RideColors.OnSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun FuelFieldNote(text: String) {
    Text(text, color = RideColors.Danger, fontSize = 13.sp)
}

@Composable
private fun FuelChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(40.dp)
            .width(64.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) RideColors.Accent else RideColors.SurfaceHigh)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) Color.Black else RideColors.OnSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---------------------------------------------------------------------------
// Fuel nearby
// ---------------------------------------------------------------------------

/** Opens the list of fuel stations near the rider, over the whole screen. */
fun showFuelNearby(services: RideServices) {
    services.overlay.show { FuelNearbyPage(services, onClose = services.overlay::dismiss) }
}

private sealed interface FuelSearch {
    data object Loading : FuelSearch
    data class Found(val from: GeoPoint, val places: List<Place>) : FuelSearch
    data object Failed : FuelSearch
}

/**
 * How old a position may be to search from. The newest position stays in the hub while the
 * app is out of sight with GPS off, so after riding with the app in the background it can be
 * far behind the rider. The same limit the hub puts on a last known position.
 */
private const val FUEL_SEARCH_FIX_MAX_AGE_MS = 120_000L

/**
 * How old a position may be to search from with approximate location only. Android sends one at
 * most every ten minutes then, so this is a little over that: any older, and it was left in the
 * hub from before the app went out of sight, perhaps hours and many kilometres back.
 */
private const val FUEL_SEARCH_APPROXIMATE_MAX_AGE_MS = 15 * 60_000L

/**
 * True when a position [ageMs] old says where the rider is now. With approximate location only
 * ([precise] false), positions come seldom and a kilometre or more out anyway, so an older one will do.
 */
internal fun fuelSearchFixIsCurrent(ageMs: Long, precise: Boolean): Boolean =
    ageMs <= FUEL_SEARCH_FIX_MAX_AGE_MS || (!precise && ageMs <= FUEL_SEARCH_APPROXIMATE_MAX_AGE_MS)

private fun fuelSearchCanStartFrom(fix: Fix, services: RideServices): Boolean =
    fuelSearchFixIsCurrent(fix.ageMs, services.location.precise.value)

@Composable
private fun FuelNearbyPage(services: RideServices, onClose: () -> Unit) {
    val fix by services.location.fix.collectAsStateWithLifecycle()
    val granted by services.location.permissionGranted.collectAsStateWithLifecycle()
    val locationOn by services.location.locationOn.collectAsStateWithLifecycle()
    val askPermission = rememberLocationRequest(services)
    val context = LocalContext.current
    val units = services.settings.units
    var attempt by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf<FuelSearch>(FuelSearch.Loading) }
    val here = fix?.takeIf { fuelSearchCanStartFrom(it, services) }?.point

    // Searched once per attempt, from where the rider was then: the list doesn't reshuffle while they read it.
    LaunchedEffect(attempt) {
        search = FuelSearch.Loading
        val from = services.location.fix.filterNotNull().first { fuelSearchCanStartFrom(it, services) }.point
        search = try {
            val places = NavApi.nearbyFuel(from).sortedBy { distanceMeters(from, it.point) }
            FuelSearch.Found(from, places)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            FuelSearch.Failed
        }
    }

    OverlayScaffold(title = "Fuel nearby", onClose = onClose) {
        val current = search
        when {
            current is FuelSearch.Failed -> FuelPageMessage("Couldn't search for fuel. Check the connection.", "Try again") { attempt++ }
            current is FuelSearch.Found -> if (current.places.isEmpty()) {
                FuelPageMessage("No fuel stations found within ${units.distance(10_000.0)}.", "Search again") { attempt++ }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    items(current.places) { place ->
                        FuelPlaceRow(place, current.from, units) {
                            services.navigation.navigateTo(place.point, place.name)
                            onClose()
                        }
                    }
                    item {
                        Text(
                            text = "Station data © OpenStreetMap contributors, found with Photon",
                            color = RideColors.Muted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                        )
                    }
                }
            }
            here != null -> FuelPageMessage("Looking for fuel near you…")
            // No position will come until the rider puts this right, so say how rather than wait.
            !granted -> FuelPageMessage("Location is off for this app.", "Allow", askPermission)
            !locationOn -> FuelPageMessage("Location is off on this phone.", "Turn on") { context.openLocationSettings() }
            else -> FuelPageMessage("Waiting for GPS…")
        }
    }
}

@Composable
private fun FuelPlaceRow(place: Place, from: GeoPoint, units: UnitSystem, onClick: () -> Unit) {
    val away = units.distance(distanceMeters(from, place.point))
    val direction = SenseWinds[senseWindIndex(bearingDegrees(from, place.point))]
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "Navigate there", onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(RideColors.SurfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            GlyphIcon(Glyph.Fuel, RideColors.Accent, Modifier.size(24.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(place.name, color = RideColors.OnSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            place.detail?.let { Text(it, color = RideColors.Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text("${away.value} ${away.unit}", color = RideColors.OnSurface, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFamily = RideFonts.Display)
            Text(direction, color = RideColors.Muted, fontSize = 13.sp, fontFamily = RideFonts.Display)
        }
    }
}

@Composable
private fun FuelPageMessage(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = RideColors.Muted, fontSize = 16.sp, textAlign = TextAlign.Center)
        if (action != null) PillButton(action, null, onAction, height = 48.dp)
    }
}
