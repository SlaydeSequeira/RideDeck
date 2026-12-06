package com.example.myapplication.modules.controls

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.myapplication.core.MediaVolume
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.ScreenLight
import com.example.myapplication.core.prefersFahrenheit
import com.example.myapplication.core.rememberMediaVolume
import com.example.myapplication.core.temperatureIn
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.instruments.RideTile
import com.example.myapplication.modules.instruments.senseClock
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.GlyphIcon
import com.example.myapplication.ui.StepCapsule
import com.example.myapplication.ui.StepEnd
import com.example.myapplication.ui.StepReading
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Lower than this, the tile is one row of buttons. */
private val CONTROLS_ROWS_FROM = 100.dp

/** From this height the volume gets a row of its own as well. */
private val CONTROLS_TALL_FROM = 170.dp

/** From this width brightness and volume sit side by side. */
private val CONTROLS_WIDE_FROM = 340.dp

/** From this width a tall tile's status row has room for the headset's details and the phone's heat. */
private val CONTROLS_DETAIL_FROM = 160.dp

/** Between the headset chip, the heat and the lock in the status row. */
private val STATUS_GAP = 6.dp

/** The headset chip keeps at least this much room beside the heat badge: its sign and a word or two. */
private val ROUTE_CHIP_MIN = 48.dp

/** Room enough for the chip with a warm phone's temperature stacked under its sign. */
private val ROUTE_CHIP_STACKED_MIN = 36.dp

/** Battery temperatures from which the phone counts as warm, then hot: past this it slows down and stops charging. */
private const val PHONE_WARM_C = 40f
private const val PHONE_HOT_C = 45f

/** Android sends nothing an app may hear when Bluetooth is switched on or off, so the tile looks this often. */
private const val BLUETOOTH_LOOK_MS = 4_000L

/**
 * The phone settings a rider reaches for on the move, on one tile: screen
 * brightness with a setting for full sun, which headset the sound goes to,
 * the media volume, a lock against rain on the screen, and a warning when
 * the phone gets hot on its mount.
 */
@Composable
fun QuickControlsModule(services: RideServices, modifier: Modifier = Modifier) {
    val light = remember(services) { services.service { ScreenLight() } }
    val volume = rememberMediaVolume()
    val route = rememberAudioRoute()
    val heat = rememberPhoneHeat()
    val context = LocalContext.current
    // Read again when the phone's language or region changes. Not from the language alone:
    // phones all over the world are left on English (United States).
    val fahrenheit = remember(LocalConfiguration.current, context) { prefersFahrenheit(context) }
    val controls = Controls(
        light = light,
        volume = volume,
        route = route,
        heatC = heat,
        fahrenheit = fahrenheit,
        onRoute = { openAudioOutput(context, route) },
        onLock = { showTouchLock(services) },
    )
    RideTile {
        BoxWithConstraints(modifier.fillMaxSize()) {
            when {
                maxHeight < CONTROLS_ROWS_FROM -> ControlsStrip(controls, maxWidth, maxHeight)
                maxHeight < CONTROLS_TALL_FROM && maxWidth >= CONTROLS_WIDE_FROM -> ControlsWide(controls)
                maxHeight < CONTROLS_TALL_FROM -> ControlsTwoRows(controls)
                else -> ControlsTall(controls, maxWidth, maxHeight)
            }
        }
    }
}

private class Controls(
    val light: ScreenLight,
    val volume: MediaVolume,
    val route: AudioRoute,
    /** The battery's temperature, or null until the phone has said. */
    val heatC: Float?,
    val fahrenheit: Boolean,
    val onRoute: () -> Unit,
    val onLock: () -> Unit,
)

// ---------------------------------------------------------------------------
// Layouts by tile size
// ---------------------------------------------------------------------------

/** One row: dimmer and brighter first, then the lock and the headset as width allows. */
@Composable
private fun ControlsStrip(c: Controls, width: Dp, height: Dp) {
    val gap = 8.dp
    val room = width - 16.dp
    // Dimmer and brighter always show both: the narrowest tile, beside the settings button,
    // has less room than two full-sized buttons take, so there they shrink to fit.
    val tall = (height - 12.dp).coerceIn(36.dp, 48.dp)
    val button = tall.coerceAtMost((room - gap) / 2).coerceAtLeast(0.dp)
    val fits = ((room + gap) / (button + gap)).toInt()
    val lock = fits >= 3
    val buttons = if (lock) 3 else 2
    val routeRoom = room - (button + gap) * buttons
    Row(
        Modifier.fillMaxSize().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
    ) {
        // The capsule keeps the tile's height even where it is narrowed: its ends are no wider
        // for being short, and a taller end is easier to hit and its sign easier to see.
        BrightnessRow(c, tall, Modifier.width(minOf(room, tall * 2 + gap).coerceAtLeast(0.dp)), withReading = false)
        if (routeRoom >= 96.dp) RouteChip(c, Modifier.weight(1f), detail = false)
        if (lock) LockButton(c, button)
    }
}

/** Brightness on top; the headset, the phone's heat and the lock below. */
@Composable
private fun ControlsTwoRows(c: Controls) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        // Weighted, so the status row is measured first: a large system font squeezes the
        // brightness reading, never the lock.
        BrightnessRow(c, 44.dp, Modifier.weight(1f, fill = false))
        StatusRow(c, 44.dp, detail = false)
    }
}

/** A wide, low tile: brightness and volume side by side, the status line below. */
@Composable
private fun ControlsWide(c: Controls) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        // Weighted, so the status row is measured first: a large system font squeezes the
        // readings, never the lock.
        Row(
            Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BrightnessRow(c, 48.dp, Modifier.weight(1f))
            VolumeRow(c, 48.dp, Modifier.weight(1f))
        }
        StatusRow(c, 44.dp, detail = true)
    }
}

/** Brightness, volume and status, one row each. */
@Composable
private fun ControlsTall(c: Controls, width: Dp, height: Dp) {
    val button = ((height - 44.dp) / 3).coerceIn(44.dp, 60.dp)
    Column(
        Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        // Weighted, so the status row is measured first: a large system font squeezes the
        // readings, never the lock.
        BrightnessRow(c, button, Modifier.weight(1f, fill = false))
        VolumeRow(c, button, Modifier.weight(1f, fill = false))
        // In a tile two cells wide, the headset needs all the room the lock leaves.
        StatusRow(c, button, detail = width >= CONTROLS_DETAIL_FROM)
    }
}

// ---------------------------------------------------------------------------
// Rows
// ---------------------------------------------------------------------------

/**
 * Screen brightness as one capsule: dimmer at the left end, brighter at the
 * right, and Auto, Sun or the level between them (a tap there switches full
 * sun on and off). A long press on either end goes back to automatic.
 */
@Composable
private fun BrightnessRow(c: Controls, height: Dp, modifier: Modifier = Modifier, withReading: Boolean = true) {
    val light = c.light
    val sun = light.mode == ScreenLight.Mode.SUN
    StepCapsule(
        down = StepEnd(
            Glyph.SunSmall, "Dimmer", light::dimmer,
            enabled = light.canDim, onLongClick = light::auto, longClickLabel = "Automatic brightness",
        ),
        // Lit while at full sun, so even the smallest tile shows that it is on.
        up = StepEnd(
            Glyph.Sun, "Brighter", light::brighter,
            enabled = light.canBrighten, active = sun, onLongClick = light::auto, longClickLabel = "Automatic brightness",
        ),
        reading = if (withReading) {
            StepReading(
                value = light.label,
                level = light.fraction,
                spoken = "Screen brightness ${light.label}",
                valueColor = if (sun) RideColors.Warn else RideColors.OnSurface,
                onClick = light::toggle,
                clickLabel = if (light.mode == ScreenLight.Mode.AUTO) "Full brightness for sunlight" else "Automatic brightness",
            )
        } else {
            null
        },
        modifier = modifier.fillMaxWidth(),
        height = height,
        lit = if (sun) RideColors.Warn else RideColors.Accent,
    )
}

/** The media volume as one capsule: down at the left end, up at the right, the level between them. */
@Composable
private fun VolumeRow(c: Controls, height: Dp, modifier: Modifier = Modifier) {
    val level = c.volume.level
    val percent = level?.let { (it * 100).roundToInt() }
    StepCapsule(
        down = StepEnd(Glyph.VolumeDown, "Volume down", { c.volume.step(up = false) }, enabled = level != null),
        up = StepEnd(Glyph.VolumeUp, "Volume up", { c.volume.step(up = true) }, enabled = level != null),
        reading = StepReading(
            value = percent?.let { "$it%" } ?: "Fixed",
            level = level,
            spoken = if (percent != null) "Volume $percent percent" else "This phone's volume can't be changed",
        ),
        modifier = modifier.fillMaxWidth(),
        height = height,
    )
}

private enum class StatusSlot { LOCK, BADGE_WORDS, BADGE, CHIP }

/**
 * The headset chip, the phone's heat and the lock, laid out like a row but
 * measured lock first: the heat never squeezes the rain lock, and its badge
 * shows only where it leaves the chip [ROUTE_CHIP_MIN]. Where it doesn't, a
 * warm phone's temperature moves into the chip, so the warning still shows.
 */
@Composable
private fun StatusRow(c: Controls, button: Dp, detail: Boolean) {
    val heat = c.heatC
    val warm = heat != null && heat >= PHONE_WARM_C
    // In a small tile the heat only shows once it matters.
    val showHeat = heat != null && (detail || warm)
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val gap = STATUS_GAP.roundToPx()
        val chipMin = ROUTE_CHIP_MIN.roundToPx()
        val loose = Constraints(maxHeight = constraints.maxHeight)
        val lock = subcompose(StatusSlot.LOCK) { LockButton(c, button) }.first()
            .measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight))
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else lock.width + gap + chipMin
        val room = (width - lock.width - gap).coerceAtLeast(0)

        var badge: Placeable? = null
        var foldHeat = false
        if (heat != null && showHeat) {
            val fits = { p: Placeable -> p.width + gap + chipMin <= room }
            val wordy = if (detail) {
                subcompose(StatusSlot.BADGE_WORDS) { HeatBadge(heat, c.fahrenheit, words = true) }.first()
                    .measure(loose).takeIf { fits(it) }
            } else {
                null
            }
            val plain = if (wordy == null) {
                subcompose(StatusSlot.BADGE) { HeatBadge(heat, c.fahrenheit, words = false) }.first().measure(loose)
            } else {
                null
            }
            badge = wordy ?: plain?.takeIf { fits(it) }
            if (badge == null && warm) {
                foldHeat = room >= (if (detail) chipMin else ROUTE_CHIP_STACKED_MIN.roundToPx())
                // Too narrow even for that: the badge alone beside the lock, the more urgent of the two.
                if (!foldHeat) badge = plain?.takeIf { it.width <= room }
            }
        }

        val shownBadge = badge
        val chipWidth = if (shownBadge != null) (room - shownBadge.width - gap).coerceAtLeast(0) else room
        val chipHeat = if (foldHeat) heat else null
        val chip = subcompose(StatusSlot.CHIP) { RouteChip(c, Modifier, detail, heatC = chipHeat) }.first()
            .measure(Constraints(minWidth = chipWidth, maxWidth = chipWidth, maxHeight = constraints.maxHeight))

        val rowHeight = maxOf(lock.height, chip.height, shownBadge?.height ?: 0)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, rowHeight) {
            chip.placeRelative(0, (rowHeight - chip.height) / 2)
            // Against the lock, as in a row.
            shownBadge?.let { it.placeRelative(room - it.width, (rowHeight - it.height) / 2) }
            lock.placeRelative(width - lock.width, (rowHeight - lock.height) / 2)
        }
    }
}

@Composable
private fun LockButton(c: Controls, size: Dp) {
    ControlButton(Glyph.Lock, "Lock the screen against rain", c.onLock, size)
}

/**
 * A round button. A long press, when given, works even while the tap is
 * unavailable: it is the way back to automatic brightness from either end.
 */
@Composable
private fun ControlButton(
    glyph: Glyph,
    description: String,
    onClick: () -> Unit,
    size: Dp,
    enabled: Boolean = true,
    active: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier
            .size(size)
            .alpha(if (enabled || active) 1f else 0.35f)
            .clip(CircleShape)
            .background(if (active) RideColors.Warn else RideColors.SurfaceHigh)
            .combinedClickable(
                enabled = enabled || onLongClick != null,
                role = Role.Button,
                onClickLabel = description,
                onLongClickLabel = longClickLabel,
                onLongClick = onLongClick?.let { long ->
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        long()
                    }
                },
                onClick = { if (enabled) onClick() },
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, if (active) Color.Black else RideColors.OnSurface, Modifier.size(size * 0.5f))
    }
}

/**
 * Where the sound goes, with what a tap on it does. With [heatC], the status
 * row had no room for the heat badge, so a warm phone's temperature shows here.
 */
@Composable
private fun RouteChip(c: Controls, modifier: Modifier, detail: Boolean, heatC: Float? = null) {
    val look = routeLook(c.route)
    val chip = modifier
        .clip(RoundedCornerShape(14.dp))
        .clickable(role = Role.Button, onClickLabel = look.action, onClick = c.onRoute)
        .semantics(mergeDescendants = true) {}
    if (heatC != null && !detail) {
        // Too narrow for the sign and a word side by side: the temperature goes under the sign.
        Column(
            chip.padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            GlyphIcon(look.glyph, look.color, Modifier.size(18.dp).semantics { contentDescription = look.short })
            Text(
                text = "${temperatureIn(heatC.toDouble(), c.fahrenheit).value}°",
                modifier = Modifier.semantics { contentDescription = heatSpoken(heatC, c.fahrenheit) },
                color = heatColor(heatC),
                autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 13.sp, stepSize = 1.sp),
                fontFamily = RideFonts.Display,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
        return
    }
    Row(
        chip.padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(look.glyph, look.color, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                text = if (detail) look.title else look.short,
                color = RideColors.OnSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail && heatC != null) {
                // The temperature first, so it is what's left when the line is cut short.
                Text(
                    text = "${temperatureIn(heatC.toDouble(), c.fahrenheit).value}° · Phone ${heatState(heatC).orEmpty()}",
                    modifier = Modifier.semantics { contentDescription = heatSpoken(heatC, c.fahrenheit) },
                    color = heatColor(heatC),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else if (detail) {
                Text(
                    text = look.detail,
                    color = if (look.color == RideColors.Warn) RideColors.Warn else RideColors.Muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun heatColor(celsius: Float): Color = when {
    celsius >= PHONE_HOT_C -> RideColors.Danger
    celsius >= PHONE_WARM_C -> RideColors.Warn
    else -> RideColors.Muted
}

private fun heatState(celsius: Float): String? = when {
    celsius >= PHONE_HOT_C -> "hot"
    celsius >= PHONE_WARM_C -> "warm"
    else -> null
}

private fun heatSpoken(celsius: Float, fahrenheit: Boolean): String {
    val reading = temperatureIn(celsius.toDouble(), fahrenheit)
    return "Phone at ${reading.value} ${reading.unit}" + (heatState(celsius)?.let { ", $it" } ?: "")
}

@Composable
private fun HeatBadge(celsius: Float, fahrenheit: Boolean, words: Boolean) {
    val color = heatColor(celsius)
    val reading = temperatureIn(celsius.toDouble(), fahrenheit)
    val state = heatState(celsius)
    Column(
        Modifier.clearAndSetSemantics { contentDescription = heatSpoken(celsius, fahrenheit) },
        horizontalAlignment = Alignment.End,
    ) {
        if (words) ModuleLabel(if (state != null) "Phone $state" else "Phone", color = color)
        Text(
            text = "${reading.value}°",
            color = if (state == null) RideColors.OnSurface else color,
            fontSize = 15.sp,
            fontFamily = RideFonts.Display,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

// ---------------------------------------------------------------------------
// Where the sound goes
// ---------------------------------------------------------------------------

private enum class AudioRouteKind { HEADSET, CALLS_ONLY, WIRED, SPEAKER, BLUETOOTH_OFF }

private data class AudioRoute(val kind: AudioRouteKind, val name: String?)

private class RouteLook(
    val glyph: Glyph,
    val color: Color,
    val title: String,
    /** For a tile with no room for [detail]. */
    val short: String,
    val detail: String,
    val action: String,
)

private fun routeLook(route: AudioRoute): RouteLook = when (route.kind) {
    AudioRouteKind.HEADSET -> RouteLook(
        Glyph.Bluetooth, RideColors.Good, route.name ?: "Bluetooth audio", route.name ?: "Connected",
        "Connected for music", "Choose where sound plays",
    )
    AudioRouteKind.CALLS_ONLY -> RouteLook(
        Glyph.Bluetooth, RideColors.Warn, route.name ?: "Headset", "Calls only",
        "Calls only, music plays on the phone", "Choose where sound plays",
    )
    AudioRouteKind.WIRED -> RouteLook(
        Glyph.Speaker, RideColors.Good, "Wired headphones", "Wired",
        "Connected", "Choose where sound plays",
    )
    AudioRouteKind.SPEAKER -> RouteLook(
        Glyph.Speaker, RideColors.Muted, "Phone speaker", "No headset",
        "No headset connected", "Open Bluetooth settings",
    )
    AudioRouteKind.BLUETOOTH_OFF -> RouteLook(
        Glyph.Bluetooth, RideColors.Muted, "Bluetooth off", "Bluetooth off",
        "Tap to turn it on", "Open Bluetooth settings",
    )
}

/**
 * Outputs that carry music: a headset's stereo link, or the newer LE Audio
 * ones. The LE Audio numbers are fixed values, so older phones simply never match them.
 */
@SuppressLint("InlinedApi")
private val MUSIC_OUTPUTS = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_HEARING_AID,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_BROADCAST,
)

// The USB headset type is new in API 26; on older phones no device ever reports it, so it is harmless there.
// Android 7 reports all USB headphones as a plain USB device, and later versions still do for
// USB-C adapters and DACs that don't describe themselves as headphones.
@SuppressLint("InlinedApi")
private val WIRED_OUTPUTS = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    AudioDeviceInfo.TYPE_USB_DEVICE,
)

/** Where the phone's sound goes, kept up to date while the tile is on screen. */
@Composable
private fun rememberAudioRoute(): AudioRoute {
    val context = LocalContext.current.applicationContext
    val audio = remember(context) { context.getSystemService(AudioManager::class.java) }
    var route by remember { mutableStateOf(readAudioRoute(context, audio)) }
    val tick by senseClock(BLUETOOTH_LOOK_MS)
    LaunchedEffect(tick) { route = readAudioRoute(context, audio) }
    DisposableEffect(audio) {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                route = readAudioRoute(context, audio)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                route = readAudioRoute(context, audio)
            }
        }
        audio?.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        onDispose { audio?.unregisterAudioDeviceCallback(callback) }
    }
    return route
}

private fun readAudioRoute(context: Context, audio: AudioManager?): AudioRoute {
    val outputs = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
    fun AudioDeviceInfo.label(): String? = productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    outputs.firstOrNull { it.type in MUSIC_OUTPUTS }?.let { return AudioRoute(AudioRouteKind.HEADSET, it.label()) }
    // A helmet set connected for calls alone: the rider expects music in it and hears none.
    outputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }?.let {
        return AudioRoute(AudioRouteKind.CALLS_ONLY, it.label())
    }
    if (outputs.any { it.type in WIRED_OUTPUTS }) return AudioRoute(AudioRouteKind.WIRED, null)
    return AudioRoute(if (bluetoothOn(context) == false) AudioRouteKind.BLUETOOTH_OFF else AudioRouteKind.SPEAKER, null)
}

/** Whether Bluetooth is switched on, or null when the phone won't say. Needs no permission from Android 12 on. */
@SuppressLint("MissingPermission")
private fun bluetoothOn(context: Context): Boolean? = try {
    context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled
} catch (_: SecurityException) {
    null
}

/**
 * With a headset connected, Android's own "play on" picker (Android 14 and
 * later), where the rider can also switch a calls-only helmet over to music;
 * otherwise the Bluetooth settings, to connect one.
 */
private fun openAudioOutput(context: Context, route: AudioRoute) {
    val connected = route.kind != AudioRouteKind.SPEAKER && route.kind != AudioRouteKind.BLUETOOTH_OFF
    if (connected && Build.VERSION.SDK_INT >= 34) {
        val shown = runCatching { MediaRouter2.getInstance(context).showSystemOutputSwitcher() }.getOrDefault(false)
        if (shown) return
    }
    try {
        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // A phone without Bluetooth settings has no headset to connect either.
    }
}

// ---------------------------------------------------------------------------
// The phone's temperature
// ---------------------------------------------------------------------------

/**
 * The battery's temperature in °C, the best sign an app gets of a phone
 * cooking on its mount in the sun. Null until the phone has said.
 */
@Composable
private fun rememberPhoneHeat(): Float? {
    val context = LocalContext.current.applicationContext
    var celsius by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(context) {
        fun read(intent: Intent?) {
            val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: return
            if (tenths != Int.MIN_VALUE && tenths in -400..1000) celsius = tenths / 10f
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = read(intent)
        }
        // The system keeps the latest battery report and hands it over on registering.
        val registered = runCatching {
            read(
                ContextCompat.registerReceiver(
                    context,
                    receiver,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                ),
            )
        }.isSuccess
        onDispose { if (registered) runCatching { context.unregisterReceiver(receiver) } }
    }
    return celsius
}

// ---------------------------------------------------------------------------
// Touch lock
// ---------------------------------------------------------------------------

/**
 * Locks the whole screen against touches, for rain: drops on a phone's
 * screen register as taps. The dashboard stays live underneath. Unlocking
 * takes a slide across, which water running down the glass doesn't do.
 */
fun showTouchLock(services: RideServices) {
    services.overlay.show { TouchLock(onUnlock = services.overlay::dismiss) }
}

private val UNLOCK_TRACK_WIDTH = 260.dp
private val UNLOCK_KNOB = 52.dp
private val UNLOCK_INSET = 4.dp
private val UNLOCK_FADE = 220.dp

/** How far across the knob must go, as a share of the track, to unlock. */
private const val UNLOCK_AT = 0.85f

@Composable
private fun TouchLock(onUnlock: () -> Unit) {
    // A raindrop on the navigation bar's Back button would otherwise send the dashboard away.
    BackHandler {}
    Box(
        Modifier
            .fillMaxSize()
            // Takes every touch, so none reaches the dashboard below.
            .pointerInput(Unit) {},
    ) {
        val density = LocalDensity.current
        val travel = with(density) { (UNLOCK_TRACK_WIDTH - UNLOCK_KNOB - UNLOCK_INSET * 2).toPx() }
        var offset by remember { mutableFloatStateOf(0f) }
        val scope = rememberCoroutineScope()
        // The knob sliding back after a slide that fell short, stopped if the rider takes hold of it again.
        val settling = remember { arrayOfNulls<Job>(1) }
        val drag = rememberDraggableState { delta -> offset = (offset + delta).coerceIn(0f, travel) }
        // In a right-to-left language the knob starts at the right and slides left, so the
        // finger's movement must count the other way round too.
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val trackShape = RoundedCornerShape(UNLOCK_KNOB / 2 + UNLOCK_INSET)

        // A fade behind the slider, so the tiles under it don't show through; the rest stays readable.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(UNLOCK_FADE)
                .background(Brush.verticalGradient(listOf(Color.Transparent, RideColors.Background.copy(alpha = 0.94f)))),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Touch lock on",
                color = RideColors.OnSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(RideColors.SurfaceHigh)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            )
            Box(
                Modifier
                    .width(UNLOCK_TRACK_WIDTH)
                    .height(UNLOCK_KNOB + UNLOCK_INSET * 2)
                    .clip(trackShape)
                    .background(RideColors.Surface)
                    .border(1.dp, RideColors.Outline, trackShape)
                    .semantics {
                        contentDescription = "Screen locked against rain"
                        role = Role.Button
                        onClick(label = "Unlock") {
                            onUnlock()
                            true
                        }
                    },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = "Slide to unlock",
                    color = RideColors.Muted,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(start = UNLOCK_KNOB / 2)
                        .alpha(1f - (offset / travel).coerceIn(0f, 1f)),
                )
                Box(
                    Modifier
                        .padding(UNLOCK_INSET)
                        .offset { IntOffset(offset.roundToInt(), 0) }
                        .size(UNLOCK_KNOB)
                        .clip(CircleShape)
                        .background(RideColors.Accent)
                        .draggable(
                            state = drag,
                            orientation = Orientation.Horizontal,
                            reverseDirection = rtl,
                            onDragStarted = { settling[0]?.cancel() },
                            onDragStopped = {
                                if (offset >= travel * UNLOCK_AT) {
                                    onUnlock()
                                } else {
                                    settling[0] = scope.launch {
                                        animate(offset, 0f, animationSpec = spring()) { value, _ -> offset = value }
                                    }
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(Glyph.Lock, Color.Black, Modifier.size(22.dp))
                }
            }
        }
    }
}
