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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.Fix
import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.bearingDegrees
import com.example.myapplication.core.distance
import com.example.myapplication.core.distanceMeters
import com.example.myapplication.modules.DetailLine
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.ModuleMessage
import com.example.myapplication.modules.OverlayScaffold
import com.example.myapplication.modules.nav.NavApi
import com.example.myapplication.modules.nav.Place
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
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/** Lower than this, the tile is the range and a bar. */
private val FUEL_ROWS_FROM = 100.dp

/** From this height there is room for the buttons under the reading. */
private val FUEL_BUTTONS_FROM = 118.dp

private const val METERS_PER_MILE = 1609.344

// The odometer follows the ride tracker's rules for which GPS steps are real.
private const val ODO_FRESH_MS = 3_000L
private const val ODO_WORST_ACCURACY_M = 30f
private const val ODO_MOVING_MPS = 0.8f
private const val ODO_STOPPED_STEP_M = 10.0
private const val ODO_GAP_MS = 10_000L
private const val ODO_LEAP_MPS = 70.0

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
    private var anchor: GeoPoint? = null
    private var anchorMs = 0L
    private var leaps = 0

    init {
        services.scope.launch {
            services.location.fix.collect { fix -> if (fix != null) runCatching { onFix(fix) } }
        }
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

    override fun close() = save()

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
        val step = step(fix)
        if (step <= 0.0 || rangeM == null) return
        usedM += step
        if (usedM - savedUsedM >= ODO_SAVE_EVERY_M) save()
    }

    /** Metres moved since the last counted position, or 0 when this one doesn't count. */
    private fun step(fix: Fix): Double {
        // The demo ride burns no fuel.
        if (fix.simulated) {
            anchor = null
            return 0.0
        }
        if (fix.ageMs > ODO_FRESH_MS) return 0.0
        val accuracy = fix.accuracyM ?: ODO_WORST_ACCURACY_M
        if (accuracy > ODO_WORST_ACCURACY_M) return 0.0
        val now = fix.elapsedRealtimeMs
        val from = anchor
        if (from == null || now - anchorMs > ODO_GAP_MS || now < anchorMs) {
            // The first position, or the first after a gap: what happened in between wasn't seen.
            anchor = fix.point
            anchorMs = now
            leaps = 0
            return 0.0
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

    companion object {
        const val DEFAULT_RESERVE_M = 50_000.0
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
                append(". Double-tap to change.")
            }
            BoxWithConstraints(modifier.fillMaxSize()) {
                val tall = maxHeight >= FUEL_BUTTONS_FROM
                when {
                    maxHeight < FUEL_ROWS_FROM -> FuelStrip(left / range, reading.value, reading.unit, state, spoken) { editing = true }
                    else -> FuelPanel(
                        fraction = left / range,
                        value = reading.value,
                        unit = reading.unit,
                        state = state,
                        spoken = spoken,
                        usedText = units.distance(fuel.usedM).let { "${it.value} ${it.unit} since fill-up" },
                        buttons = tall,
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
        FuelSetupDialog(fuel, units, onDone = { editing = false })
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

/** One row: the pump, the range and its bar. */
@Composable
private fun FuelStrip(fraction: Double, value: String, unit: String, state: FuelState, spoken: String, onEdit: () -> Unit) {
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
        GlyphIcon(Glyph.Fuel, if (state == FuelState.PLENTY) RideColors.Muted else state.color, Modifier.size(22.dp))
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
    spoken: String,
    usedText: String,
    buttons: Boolean,
    roomy: Boolean,
    onEdit: () -> Unit,
    onFilled: () -> Unit,
    onFind: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.Fuel, RideColors.Muted, Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                ModuleLabel("Fuel range", Modifier.weight(1f))
                state.word?.let { ModuleLabel(it, color = state.color) }
            }
            FuelReading(value, unit, if (state == FuelState.PLENTY) RideColors.OnSurface else state.color, Modifier.weight(1f))
            LevelBar(fraction.toFloat(), Modifier.fillMaxWidth(), fill = state.color, thickness = 8.dp)
            if (roomy) {
                DetailLine(listOf(usedText, "tap to change"), Modifier.fillMaxWidth().padding(top = 6.dp), stack = false, fontSize = 12.sp)
            }
        }
        if (buttons) {
            Spacer(Modifier.height(8.dp))
            FuelButtons(state, onFilled, onFind)
        }
    }
}

private val FUEL_BUTTON_HEIGHT = 40.dp
private val FUEL_BUTTON_GAP = 8.dp

/**
 * "Filled up" and "Find fuel". Side by side in words when both fit; narrower,
 * "Find fuel" becomes a pump button and "Filled up" keeps its words, because
 * the range is only right if the rider can tell how to reset it. "Find fuel"
 * is lit once fuel is the next thing to think about.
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
                    RoundButton(Glyph.Check, "Filled up", onFilled, size = FUEL_BUTTON_HEIGHT)
                    RoundButton(Glyph.Fuel, "Find fuel", onFind, size = FUEL_BUTTON_HEIGHT, container = findContainer, content = findContent)
                }
            }
        }
    }
}

@Composable
private fun FuelReading(value: String, unit: String, color: Color, modifier: Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FitText(
            text = value,
            modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
            color = color,
            maxSize = 60.sp,
            alignment = Alignment.CenterStart,
        )
        Text(
            text = unit,
            modifier = Modifier.alignByBaseline().padding(start = 4.dp),
            color = RideColors.Muted,
            fontSize = 14.sp,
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
private fun FuelSetupDialog(fuel: FuelService, units: UnitSystem, onDone: () -> Unit) {
    val metric = units == UnitSystem.METRIC
    val unit = if (metric) "km" else "mi"
    val perUnit = if (metric) 1000.0 else METERS_PER_MILE
    fun shown(m: Double) = (m / perUnit).roundToInt().toString()
    fun meters(text: String) = text.trim().replace(',', '.').toDoubleOrNull()?.times(perUnit)

    var rangeText by remember { mutableStateOf(fuel.rangeM?.let(::shown).orEmpty()) }
    var reserveText by remember { mutableStateOf(shown(fuel.reserveM)) }
    var usedText by remember { mutableStateOf(shown(fuel.usedM)) }

    val range = meters(rangeText)
    val reserve = meters(reserveText)
    val used = meters(usedText)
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
                fuel.setUp(range, reserve, used)
                onDone()
            }
        },
        onDismiss = onDone,
        confirmEnabled = valid,
    ) {
        FuelFieldLabel("Range on a full tank ($unit)")
        RideTextField(rangeText, { rangeText = it.filter { c -> c.isDigit() }.take(4) }, "e.g. ${choices[2]}", keyboardType = KeyboardType.Number)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in choices) {
                FuelChip("$choice", selected = rangeText == "$choice") { rangeText = "$choice" }
            }
        }
        if (rangeText.isNotEmpty() && !rangeOk) {
            FuelFieldNote(if (metric) "Between 20 and 2,000 km" else "Between 12 and 1,240 mi")
        }

        FuelFieldLabel("Warn me with this much left ($unit)")
        RideTextField(reserveText, { reserveText = it.filter { c -> c.isDigit() }.take(4) }, if (metric) "e.g. 50" else "e.g. 30", keyboardType = KeyboardType.Number)
        if (rangeOk && !reserveOk) FuelFieldNote("Up to half the range")

        FuelFieldLabel("Ridden since you filled up ($unit)")
        RideTextField(usedText, { usedText = it.filter { c -> c.isDigit() }.take(4) }, "0", keyboardType = KeyboardType.Number)
        if (rangeOk && !usedOk) FuelFieldNote("Up to one and a half times the range")

        Text(
            text = "RideDeck counts the distance while it's open or recording a ride. Tap Filled up at the pump.",
            color = RideColors.Muted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        )
    }
}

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

@Composable
private fun FuelNearbyPage(services: RideServices, onClose: () -> Unit) {
    val fix by services.location.fix.collectAsStateWithLifecycle()
    val units = services.settings.units
    var attempt by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf<FuelSearch>(FuelSearch.Loading) }
    val here = fix?.point

    // Searched once per attempt, from where the rider was then: the list doesn't reshuffle while they read it.
    LaunchedEffect(attempt, here != null) {
        val from = services.location.fix.value?.point ?: return@LaunchedEffect
        search = FuelSearch.Loading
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
            here == null -> FuelPageMessage("Waiting for GPS…")
            current is FuelSearch.Loading -> FuelPageMessage("Looking for fuel near you…")
            current is FuelSearch.Failed -> FuelPageMessage("Couldn't search for fuel. Check the connection.", "Try again") { attempt++ }
            current is FuelSearch.Found -> if (current.places.isEmpty()) {
                FuelPageMessage("No fuel stations found within 10 km.", "Search again") { attempt++ }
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
