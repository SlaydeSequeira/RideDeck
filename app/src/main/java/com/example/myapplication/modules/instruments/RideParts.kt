package com.example.myapplication.modules.instruments

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.Fix
import com.example.myapplication.core.RideServices
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.openLocationSettings
import com.example.myapplication.modules.rememberLocationRequest
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import kotlinx.coroutines.delay

/*
 * Pieces shared by the speedometer, ride tracker, clock and altitude tiles.
 */

/**
 * How far an instrument can trust the position it has, with the words to
 * show when it can't: [sentence] where there is room, [word] where there isn't.
 */
internal enum class RideSignal(val sentence: String?, val word: String?, val action: String? = null) {
    OK(null, null),

    /**
     * Positions still come, but too seldom to measure by: indoors, between tall
     * buildings, or with a phone whose GPS is weak. Indoors the phone falls back on
     * Wi-Fi, which Android lets it scan only every half a minute or so.
     */
    WEAK("Weak GPS signal", "Weak GPS"),

    /** There was a position, but nothing new has arrived for a long while. */
    STALE("No GPS signal", "No GPS"),

    /** Allowed to look, still looking. */
    WAITING("Waiting for GPS…", "Searching"),

    /** The rider hasn't allowed this app to see the phone's location. */
    OFF("Tap to allow location", "Allow GPS", action = "Allow location"),

    /** The phone's own Location switch is off. */
    SWITCHED_OFF("Tap to turn on location", "Location off", action = "Turn on location"),

    /**
     * Only an approximate location is allowed: a kilometre or more out, rarely
     * updated and without speed or height, so there is nothing to measure.
     */
    APPROXIMATE("Tap for precise location", "Approximate", action = "Allow precise location"),
    ;

    /** True when a tap from the rider can put this right: [action] says what the tap does. */
    val needsRider: Boolean get() = action != null
}

/** The rider's position as an instrument sees it. */
internal class RideLocation(
    /** The newest reading, however old. Check [signal] before showing it as current. */
    val fix: Fix?,
    val signal: RideSignal,
    /** What a tap does when [RideSignal.needsRider]: the location prompt, or the phone's Location settings. */
    val resolve: () -> Unit,
)

/** With no new position for this long, the GPS signal counts as lost rather than weak. */
private const val RIDE_SIGNAL_LOST_MS = 60_000L

/**
 * The newest position together with whether it can be trusted. Unlike the
 * shared LocationGate this never replaces the tile with a message, so an
 * instrument can keep its face on screen and say quietly what is missing.
 */
@Composable
internal fun rideLocation(services: RideServices, staleAfterMs: Long = 5_000L): RideLocation {
    val granted by services.location.permissionGranted.collectAsStateWithLifecycle()
    val precise by services.location.precise.collectAsStateWithLifecycle()
    val locationOn by services.location.locationOn.collectAsStateWithLifecycle()
    val simulating by services.location.simulating.collectAsStateWithLifecycle()
    val fix by services.location.fix.collectAsStateWithLifecycle()
    val prompt = rememberLocationRequest(services)
    val context = LocalContext.current

    val current = fix
    val stale = current != null && rideIsStale(current, staleAfterMs)
    val lost = current != null && rideIsStale(current, RIDE_SIGNAL_LOST_MS)
    val signal = when {
        // The demo ride needs no permission or GPS: it makes its own positions.
        simulating && current != null && !stale -> RideSignal.OK
        !granted -> RideSignal.OFF
        !locationOn -> RideSignal.SWITCHED_OFF
        !precise -> RideSignal.APPROXIMATE
        current != null && !stale -> RideSignal.OK
        current == null -> RideSignal.WAITING
        // Positions that are merely late are a weak signal, not a lost one.
        lost -> RideSignal.STALE
        else -> RideSignal.WEAK
    }
    val resolve: () -> Unit = when (signal) {
        RideSignal.OFF, RideSignal.APPROXIMATE -> prompt
        RideSignal.SWITCHED_OFF -> { { context.openLocationSettings() } }
        else -> { {} }
    }
    return RideLocation(current, signal, resolve)
}

/**
 * True once [fix] is more than [afterMs] old. A lost signal sends no event,
 * it just stops sending, so this watches the clock and recomposes the caller
 * at the moment the reading goes out of date.
 */
@Composable
internal fun rideIsStale(fix: Fix, afterMs: Long): Boolean {
    var expired by remember { mutableLongStateOf(Long.MIN_VALUE) }
    LaunchedEffect(fix.elapsedRealtimeMs, afterMs) {
        val wait = afterMs - fix.ageMs
        if (wait > 0) delay(wait + 50)
        expired = fix.elapsedRealtimeMs
    }
    return expired == fix.elapsedRealtimeMs || fix.ageMs > afterMs
}

/**
 * Wraps a tile so that each line of text is only as tall as its own size
 * needs. Material's default gives every line 24 sp, which wastes most of a
 * small tile on the gaps around an 11 sp caption.
 */
@Composable
internal fun RideTile(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = TextUnit.Unspecified),
        content = content,
    )
}

/** A number with its unit set smaller beside it, sharing one baseline. */
@Composable
internal fun RideReading(
    value: String,
    unit: String?,
    size: TextUnit,
    modifier: Modifier = Modifier,
    color: Color = RideColors.OnSurface,
) {
    val unitSize = if (size.value * 0.62f < 11f) 11.sp else size * 0.62f
    Text(
        text = buildAnnotatedString {
            withStyle(SpanStyle(color = color, fontSize = size, fontWeight = FontWeight.SemiBold)) { append(value) }
            if (unit != null) {
                withStyle(SpanStyle(color = RideColors.Muted, fontSize = unitSize, fontWeight = FontWeight.Medium)) {
                    append(" ")
                    append(unit)
                }
            }
        },
        modifier = modifier,
        fontFamily = RideFonts.Display,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        // "tnum" gives every digit the same width, so a changing number doesn't shuffle sideways.
        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
    )
}

/** A secondary number: its caption above, the reading below. */
@Composable
internal fun RideStat(
    label: String,
    value: String,
    unit: String?,
    modifier: Modifier = Modifier,
    valueSize: TextUnit = 17.sp,
    valueColor: Color = RideColors.OnSurface,
) {
    Column(modifier) {
        ModuleLabel(label)
        RideReading(value, unit, valueSize, color = valueColor)
    }
}

/** A small status light. [pulsing] makes it breathe slowly, for "this is live". */
@Composable
internal fun RideDot(color: Color, modifier: Modifier = Modifier, pulsing: Boolean = false, size: Dp = 8.dp) {
    if (pulsing) {
        val breath = rememberInfiniteTransition(label = "live").animateFloat(
            initialValue = 1f,
            targetValue = 0.35f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 900), RepeatMode.Reverse),
            label = "live",
        )
        // Read inside the layer block so each frame only redraws the dot.
        Box(modifier.size(size).graphicsLayer { alpha = breath.value }.clip(CircleShape).background(color))
    } else {
        Box(modifier.size(size).clip(CircleShape).background(color))
    }
}
