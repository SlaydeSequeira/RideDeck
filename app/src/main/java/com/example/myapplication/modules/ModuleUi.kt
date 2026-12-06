package com.example.myapplication.modules

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.Fix
import com.example.myapplication.core.RideServices
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import com.example.myapplication.ui.RoundButton

/*
 * Shared building blocks so that tiles from different modules look alike.
 *
 * A tile's host gives it a rounded, dark background and a size, which can be
 * anything from about 130 x 60 dp to the whole screen. A module fills the
 * space it is given and decides what to show from the size it gets.
 */

private val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

/** A "no" that comes back faster than this was Android answering by itself, not the rider. */
const val NO_PROMPT_MS = 700L

/**
 * Returns what an "Allow" button for location should do: show Android's prompt.
 *
 * Once the rider has said no twice, Android stops showing that prompt and
 * answers "no" by itself straight away, so the tap would do nothing the rider
 * could see. In that case this opens the app's page in the phone's settings
 * instead, the one place location can still be turned on.
 */
@Composable
fun rememberLocationRequest(services: RideServices): () -> Unit {
    val context = LocalContext.current
    val askedAt = remember { longArrayOf(0L) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        services.location.refreshPermission()
        val instant = SystemClock.elapsedRealtime() - askedAt[0] < NO_PROMPT_MS
        // An empty answer means the request was interrupted, which is not a "no". Precise
        // location is what counts: Android also refuses by itself to upgrade from approximate.
        if (instant && answers.isNotEmpty() && answers[Manifest.permission.ACCESS_FINE_LOCATION] != true) {
            context.openAppSettings()
        }
    }
    return remember(launcher, context) {
        {
            askedAt[0] = SystemClock.elapsedRealtime()
            try {
                launcher.launch(LOCATION_PERMISSIONS)
            } catch (_: ActivityNotFoundException) {
                context.openAppSettings()
            }
        }
    }
}

/** Opens the phone's Location settings, for when its Location switch is off. */
fun Context.openLocationSettings() {
    try {
        startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        openAppSettings()
    }
}

/** Opens this app's page in the phone's settings, where its permissions can be changed. */
fun Context.openAppSettings() {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // A phone without that settings page: there is nowhere to send the rider.
    }
}

/**
 * One line of text drawn as large as its box allows. Meant for the main
 * reading of an instrument ("54", "12:05"), which must stay readable at any
 * tile size. Give it a bounded size through [modifier].
 */
@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = RideColors.OnSurface,
    weight: FontWeight = FontWeight.SemiBold,
    maxSize: TextUnit = 160.sp,
    minSize: TextUnit = 10.sp,
    alignment: Alignment = Alignment.Center,
) {
    Box(modifier, contentAlignment = alignment) {
        BasicText(
            text = text,
            // "tnum" gives every digit the same width, so a changing number doesn't shuffle sideways.
            style = TextStyle(
                color = color,
                fontWeight = weight,
                fontFamily = RideFonts.Display,
                fontFeatureSettings = "tnum",
            ),
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = minSize, maxFontSize = maxSize, stepSize = 1.sp),
        )
    }
}

/** The small grey caption that names a reading: "SPEED", "ALTITUDE". */
@Composable
fun ModuleLabel(text: String, modifier: Modifier = Modifier, color: Color = RideColors.Muted) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = RideFonts.Display,
        letterSpacing = 1.2.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Small grey detail under a reading, such as "Sunset 4:02 PM · Dark 4:41 PM".
 * Its [parts] share one line when they fit. When they don't, each gets a line
 * of its own ([stack]), or the later parts are left out, so no part is ever
 * cut off in the middle. A part too long for a line of its own is set a little
 * smaller first, so the time at its end ("First light 6:02 AM") stays whole.
 */
@Composable
fun DetailLine(
    parts: List<String>,
    modifier: Modifier = Modifier,
    stack: Boolean = true,
    centred: Boolean = false,
    color: Color = RideColors.Muted,
    fontSize: TextUnit = 13.sp,
) {
    if (parts.isEmpty()) return
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.merge(TextStyle(fontSize = fontSize))
    BoxWithConstraints(modifier, contentAlignment = if (centred) Alignment.TopCenter else Alignment.TopStart) {
        val room = constraints.maxWidth
        // The most parts, from the first, that share one line.
        val shown = remember(parts, room, style, measurer) {
            (parts.size downTo 1).firstOrNull { count ->
                measurer.measure(parts.take(count).joinToString(DETAIL_JOIN), style, maxLines = 1, softWrap = false).size.width <= room
            } ?: 1
        }
        if (shown < parts.size && stack) {
            // A part too long for a line of its own is set smaller first, so the time at its end stays whole.
            val sizes = remember(parts, room, style, measurer) { parts.map { fittingSize(it, style, room, measurer) } }
            Column(horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start) {
                parts.forEachIndexed { i, part -> DetailText(part, color, sizes[i]) }
            }
        } else {
            DetailText(parts.take(shown).joinToString(DETAIL_JOIN), color, fontSize)
        }
    }
}

private const val DETAIL_JOIN = " · "

/** The smallest a detail on a line of its own shrinks to; only past this is it shortened with "…". */
private val DETAIL_MIN_SIZE = 10.sp

/** The largest size, from [style]'s down to [DETAIL_MIN_SIZE] in half steps, at which [text] fits [room] pixels. */
private fun fittingSize(text: String, style: TextStyle, room: Int, measurer: TextMeasurer): TextUnit {
    val full = style.fontSize
    if (!full.isSp) return full
    val smallest = minOf(DETAIL_MIN_SIZE.value, full.value)
    var size = full.value
    while (size > smallest &&
        measurer.measure(text, style.copy(fontSize = size.sp), maxLines = 1, softWrap = false).size.width > room
    ) {
        size = maxOf(smallest, size - 0.5f)
    }
    return size.sp
}

@Composable
private fun DetailText(text: String, color: Color, fontSize: TextUnit) {
    Text(
        text = text,
        color = color,
        fontSize = fontSize,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Fills a tile with a short centred message, for when the module has nothing
 * to show yet or needs something from the rider. [action] adds a button.
 */
@Composable
fun ModuleMessage(
    text: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    // Lines of words grow with the phone's font size setting, so the room they take is
    // worked out from the line heights used below, in sp, rather than fixed in dp.
    val density = LocalDensity.current
    val wordsLine = density.textLineHeight(14.sp, 18.sp)
    // The button's letters need about 20 sp of its 24 sp line; a little squeeze only trims the spare.
    val button = density.textLineHeight(MESSAGE_BUTTON_TEXT, 20.sp) + 24.dp
    // A button must hold its words whole: squeezed, it shows only the first line of them,
    // "Set your" for "Set your range". Its width is the words' plus both paddings, and a hair.
    val measurer = rememberTextMeasurer()
    val buttonStyle = LocalTextStyle.current.merge(TextStyle(fontSize = MESSAGE_BUTTON_TEXT, fontWeight = FontWeight.SemiBold))
    val buttonWidth = remember(action, buttonStyle, measurer) {
        if (action == null) {
            0.dp
        } else {
            with(density) { measurer.measure(action, buttonStyle, maxLines = 1, softWrap = false).size.width.toDp() } + 62.dp
        }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        // The full message's padding and gap, its button and one line of words.
        val fullNeeds = 28.dp + button + wordsLine
        val fullFits = maxHeight >= maxOf(MESSAGE_BUTTON_FROM_HEIGHT, fullNeeds) &&
            maxWidth >= maxOf(MESSAGE_BUTTON_FROM_WIDTH, buttonWidth)
        if (!fullFits) {
            // As many lines as fit above the action, so a tall, narrow tile isn't cut to two.
            val line = density.textLineHeight(13.sp, 16.sp)
            val actionRoom = if (action != null) density.textLineHeight(14.sp, 17.sp) + 2.dp else 0.dp
            val room = maxHeight - 12.dp - actionRoom
            // At the largest font sizes a one-row tile can hold a single line. Words and action
            // together would cut the action through its letters, so the action is shown on its own.
            val wordsFit = action == null || room >= line
            CompactMessage(text, action, onAction, lines = (room / line).toInt().coerceIn(1, 4), showWords = wordsFit)
        } else {
            // As many lines of words as leave room for the button.
            val lines = if (action == null) 3 else ((maxHeight - 28.dp - button) / wordsLine).toInt().coerceIn(1, 3)
            FullMessage(text, action, onAction, lines)
        }
    }
}

/** Lower or narrower than these, a message has no room for a button under its words. */
private val MESSAGE_BUTTON_FROM_HEIGHT = 100.dp
private val MESSAGE_BUTTON_FROM_WIDTH = 120.dp

/** The size of the words on a message's button. */
private val MESSAGE_BUTTON_TEXT = 15.sp

/**
 * How tall a line of [fontSize] text with [lineHeight] is laid out. A large font setting grows
 * big sizes less than small ones, and a line keeps its height in proportion to its font size,
 * so converting the line height on its own would come out too short.
 */
private fun Density.textLineHeight(fontSize: TextUnit, lineHeight: TextUnit): Dp =
    fontSize.toDp() * (lineHeight.value / fontSize.value)

/**
 * A low tile's message: the words, the action in blue under them, and the whole tile to tap.
 * Without [showWords] only the action is drawn, and TalkBack still reads the words first.
 */
@Composable
private fun CompactMessage(text: String, action: String?, onAction: () -> Unit, lines: Int, showWords: Boolean = true) {
    Column(
        Modifier
            .fillMaxSize()
            .then(
                if (action != null) Modifier.clickable(role = Role.Button, onClickLabel = action, onClick = onAction)
                else Modifier,
            )
            .then(if (showWords) Modifier else Modifier.semantics { contentDescription = "$text $action" })
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (showWords) {
            Text(
                text = text,
                color = RideColors.Muted,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
                maxLines = lines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (action != null) {
            Text(
                text = action,
                color = RideColors.Accent,
                fontSize = 14.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FullMessage(text: String, action: String?, onAction: () -> Unit, lines: Int) {
    Column(
        Modifier.fillMaxSize().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            color = RideColors.Muted,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis,
        )
        if (action != null) {
            Text(
                text = action,
                color = Color.Black,
                fontSize = MESSAGE_BUTTON_TEXT,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(22.dp))
                    .background(RideColors.Accent)
                    .clickable(role = Role.Button, onClick = onAction)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
    }
}

/**
 * Shows [content] with the newest position once there is one. Until then it
 * explains why not: either the rider hasn't allowed location (with a button to
 * allow it) or the phone is still finding itself. [content] runs again for
 * every new reading, about once a second.
 */
@Composable
fun LocationGate(
    services: RideServices,
    modifier: Modifier = Modifier,
    content: @Composable (Fix) -> Unit,
) {
    val granted by services.location.permissionGranted.collectAsStateWithLifecycle()
    val locationOn by services.location.locationOn.collectAsStateWithLifecycle()
    val fix by services.location.fix.collectAsStateWithLifecycle()
    val askPermission = rememberLocationRequest(services)
    val context = LocalContext.current

    val current = fix
    Box(modifier) {
        when {
            current != null -> content(current)
            !granted -> ModuleMessage(
                text = "Location is off for this app.",
                action = "Allow",
                onAction = askPermission,
            )
            !locationOn -> ModuleMessage(
                text = "Location is off on this phone.",
                action = "Turn on",
                onAction = { context.openLocationSettings() },
            )
            else -> ModuleMessage("Waiting for GPS…")
        }
    }
}

/**
 * The frame for a full-screen page shown through [RideServices.overlay]: a
 * solid background, a back button, a title and room for the page itself. It
 * keeps clear of the status bar, cutout, navigation bar and keyboard, closes
 * on the system back gesture, and stops touches reaching the dashboard below.
 */
@Composable
fun OverlayScaffold(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onClose)
    Column(
        modifier
            .fillMaxSize()
            .background(RideColors.Background)
            .pointerInput(Unit) {}
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RoundButton(Glyph.Back, "Back", onClose, size = 48.dp)
            Text(
                text = title,
                color = RideColors.OnSurface,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            actions()
        }
        content()
    }
}
