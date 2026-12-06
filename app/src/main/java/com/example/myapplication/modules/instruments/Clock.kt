package com.example.myapplication.modules.instruments

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.myapplication.core.RideServices
import com.example.myapplication.modules.FitText
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Tiles shorter than this show everything on one line; taller ones stack date, time and battery. */
private val CLOCK_STACKED_FROM = 96.dp

/** From this width there is room for the date beside the time, and for words beside the battery. */
private val CLOCK_WIDE_FROM = 170.dp

/**
 * From this width the time has room to spare for AM or PM and the battery beside it. On a narrower
 * tile (a two-cell clock beside the settings button) they cut the time off, so a one-line tile
 * shows the time alone and a taller one leaves out AM or PM and the battery drawing.
 */
private val CLOCK_EXTRAS_FROM = 90.dp

/**
 * The most room AM or PM takes beside the time. Some languages use a whole word there (Tamil and
 * Kannada, for example), which took so much of the time's room on the usual one-row clock that
 * the time was cut off. Such a word is set smaller instead; "AM", "PM" and most others fit as they are.
 */
private val CLOCK_MARKER_MOST = 32.dp

private const val CLOCK_BATTERY_LOW = 20
private const val CLOCK_BATTERY_CRITICAL = 10

/**
 * The time, the date and how much charge the phone has left: the three things
 * a rider otherwise has to wake the status bar for.
 */
@Composable
fun ClockModule(services: RideServices, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // The activity takes a change of language in its stride instead of starting again, so the
    // clock watches for it itself rather than keep the old language's words until the next minute.
    val locales = LocalConfiguration.current.locales
    val now = clockNow(services)
    val battery = clockBattery()
    // Read again whenever the minute or the language changes or the app comes back, which is when the setting can have changed.
    val twentyFourHour = remember(now, locales) { runCatching { DateFormat.is24HourFormat(context) }.getOrDefault(true) }
    val face = remember(now, twentyFourHour, locales) { clockFace(now, twentyFourHour) }

    val spoken = buildString {
        append(face.spoken)
        if (battery != null) {
            append(". Battery ").append(battery.percent).append(" percent")
            if (battery.charging) append(", charging")
        }
    }

    // The date, AM or PM and the battery take the room their text needs and the time gets what is
    // left, so a larger system font (up to 200% on Android 14) shrank the time on the usual one-row
    // clock to under half its size, and at the largest settings pushed it out of the tile. Text here
    // never grows past the size the layout was made for; a smaller font setting still shrinks it.
    val density = LocalDensity.current
    val tileDensity = remember(density) { Density(density.density, min(density.fontScale, 1f)) }
    RideTile {
        CompositionLocalProvider(LocalDensity provides tileDensity) {
            BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics { contentDescription = spoken }) {
                val wide = maxWidth >= CLOCK_WIDE_FROM
                val extras = maxWidth >= CLOCK_EXTRAS_FROM
                if (maxHeight < CLOCK_STACKED_FROM) {
                    ClockStrip(face, battery, wide, extras, height = maxHeight)
                } else {
                    ClockStacked(face, battery, wide, extras, pad = if (minOf(maxWidth, maxHeight) < 140.dp) 10.dp else 12.dp)
                }
            }
        }
    }
}

/** The clock's face for one minute, already in the rider's language and 12 or 24 hour habit. */
private class ClockFace(
    /** "09:41" or "9:41". */
    val time: String,
    /** "AM" or "PM" on a 12-hour clock, otherwise null. */
    val marker: String?,
    /** "SUN 6 DEC", in the order and the capitals the rider's language uses. */
    val date: String,
    val spoken: String,
)

private fun clockFace(nowMs: Long, twentyFourHour: Boolean): ClockFace {
    val locale = Locale.getDefault()
    val moment = Date(nowMs)
    fun text(pattern: String, fallback: String): String =
        runCatching { SimpleDateFormat(pattern, locale).format(moment) }
            .getOrElse { SimpleDateFormat(fallback, Locale.US).format(moment) }

    fun best(skeleton: String, fallback: String): String =
        text(runCatching { DateFormat.getBestDateTimePattern(locale, skeleton) }.getOrDefault(fallback), fallback)

    return ClockFace(
        time = if (twentyFourHour) text("HH:mm", "HH:mm") else text("h:mm", "h:mm"),
        marker = if (twentyFourHour) null else text("a", "a"),
        // Captions are drawn in capitals, and only the rider's own language gets those right: plain
        // ones drop the dot of a Turkish i (April, "Nis", came out as "NIS") and keep the accents
        // that Greek leaves off capitals.
        date = best("EEEdMMM", "EEE d MMM").uppercase(locale),
        spoken = if (twentyFourHour) best("EEEEdMMMMHm", "EEEE d MMMM HH:mm") else best("EEEEdMMMMhma", "EEEE d MMMM h:mm a"),
    )
}

/**
 * The current time, changing on the minute and only while the app is on
 * screen. Also follows the clock or the time zone being changed by hand.
 */
@Composable
private fun clockNow(services: RideServices): Long {
    val context = LocalContext.current.applicationContext
    val lifecycle = services.lifecycleOwner.lifecycle
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Goes up whenever the clock or the time zone is changed. The wait for the next minute was
    // worked out from the old time, and showed that minute up to a minute late; this starts it afresh.
    var changes by remember { mutableIntStateOf(0) }

    LaunchedEffect(lifecycle, changes) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val current = System.currentTimeMillis()
                now = current
                delay(60_000L - current % 60_000L + 30L)
            }
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                now = System.currentTimeMillis()
                changes++
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess
        onDispose { if (registered) runCatching { context.unregisterReceiver(receiver) } }
    }
    return now
}

private data class ClockBattery(val percent: Int, val charging: Boolean)

/** The phone's charge, kept up to date while the tile is on screen. Null until the phone has said. */
@Composable
private fun clockBattery(): ClockBattery? {
    val context = LocalContext.current.applicationContext
    var battery by remember { mutableStateOf<ClockBattery?>(null) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                clockBatteryFrom(intent)?.let { battery = it }
            }
        }
        // The system keeps the latest battery report and hands it over on registering.
        val registered = runCatching {
            val latest = ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            clockBatteryFrom(latest)?.let { battery = it }
        }.isSuccess
        onDispose { if (registered) runCatching { context.unregisterReceiver(receiver) } }
    }
    return battery
}

private fun clockBatteryFrom(intent: Intent?): ClockBattery? {
    intent ?: return null
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return null
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
    return ClockBattery(
        percent = (level * 100f / scale).roundToInt().coerceIn(0, 100),
        charging = clockCharging(status, plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)),
    )
}

/**
 * Whether the battery drawing shows the charger at work. "Full" counts only while plugged in: some
 * phones go on saying "full" for a while after the cable comes out, and a bolt then had the rider
 * trust a bike socket that gives nothing. Being plugged in alone isn't enough either, as a weak
 * socket can leave the phone running down with the cable in.
 */
internal fun clockCharging(status: Int, plugged: Int): Boolean =
    status == BatteryManager.BATTERY_STATUS_CHARGING ||
        (status == BatteryManager.BATTERY_STATUS_FULL && plugged != 0)

private fun clockBatteryColor(battery: ClockBattery): Color = when {
    battery.charging -> RideColors.Good
    battery.percent < CLOCK_BATTERY_CRITICAL -> RideColors.Danger
    battery.percent < CLOCK_BATTERY_LOW -> RideColors.Warn
    else -> RideColors.OnSurface
}

/**
 * One line: the time on the left; date (or AM/PM) and battery stacked on the right. A tile too low
 * for two lines there (an older 16:9 phone, a larger display size) gets one, and one without [extras]
 * shows the time alone.
 */
@Composable
private fun ClockStrip(face: ClockFace, battery: ClockBattery?, wide: Boolean, extras: Boolean, height: Dp) {
    // Without room for both, the lower line was cut through its figures. Only the top of that line
    // has to fit, as figures don't reach below their baseline. The date gives way first, then the
    // battery: AM or PM is part of the time.
    val density = LocalDensity.current
    val twoLines = battery == null || with(density) {
        val upper = if (wide || face.marker != null) 11.sp.toDp() * 1.2f else 11.dp
        val lower = if (wide) maxOf(13.dp, 15.sp.toDp()) else 12.sp.toDp()
        height - 12.dp >= upper + 4.dp + lower
    }
    Row(
        Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f, fill = false).fillMaxHeight()) {
            FitText(
                text = face.time,
                modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                weight = FontWeight.Bold,
                alignment = Alignment.CenterStart,
            )
            if (wide && face.marker != null) ClockMarker(face.marker, Modifier.alignByBaseline().padding(start = 5.dp))
        }
        if (extras) {
            Spacer(Modifier.width(8.dp))
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.End,
            ) {
                if (wide) {
                    if (twoLines) ModuleLabel(face.date)
                } else if (face.marker != null) {
                    ClockMarker(face.marker, caption = true)
                }
                if (battery != null && (wide || face.marker == null || twoLines)) {
                    if (wide) {
                        ClockBatteryLine(battery, words = false)
                    } else {
                        // Too narrow for icon and number side by side without squeezing the time. With
                        // AM or PM above them, three lines would crowd the tile: the number alone will do.
                        val color = clockBatteryColor(battery)
                        if (face.marker == null && twoLines) ClockBatteryIcon(battery, color, Modifier.size(22.dp, 11.dp))
                        ClockPercent(battery, color, small = true)
                    }
                }
            }
        }
    }
}

/** Taller tiles: the date as a caption, the time as large as it goes, the battery underneath. */
@Composable
private fun ClockStacked(face: ClockFace, battery: ClockBattery?, wide: Boolean, extras: Boolean, pad: Dp) {
    Column(Modifier.fillMaxSize().padding(pad)) {
        ModuleLabel(face.date)
        Row(Modifier.weight(1f).fillMaxWidth()) {
            FitText(
                text = face.time,
                modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                weight = FontWeight.Bold,
                alignment = Alignment.CenterStart,
            )
            if (extras && face.marker != null) ClockMarker(face.marker, Modifier.alignByBaseline().padding(start = 6.dp))
        }
        if (battery != null) {
            Spacer(Modifier.height(4.dp))
            ClockBatteryLine(battery, words = wide, drawing = extras)
        }
    }
}

/**
 * "AM" or "PM", small, sitting on the same line as the time; or, as a [caption], above the battery
 * on a narrow one-row clock, drawn like the captions there. A longer word is set smaller, to fit
 * [CLOCK_MARKER_MOST]: as a plain caption it took the narrow clock's row from the time.
 */
@Composable
private fun ClockMarker(marker: String, modifier: Modifier = Modifier, caption: Boolean = false) {
    Text(
        text = if (caption) marker.uppercase(LocalConfiguration.current.locales[0]) else marker,
        modifier = modifier.widthIn(max = CLOCK_MARKER_MOST),
        color = RideColors.Muted,
        // A caption never grows past the captions' size: the room left for the battery under it is worked out for that.
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = if (caption) 11.sp else 14.sp, stepSize = 1.sp),
        fontFamily = RideFonts.Display,
        fontWeight = FontWeight.Medium,
        letterSpacing = if (caption) 1.2.sp else TextUnit.Unspecified,
        maxLines = 1,
        softWrap = false,
    )
}

/** The battery drawing (left out without [drawing]) with its percentage beside it and, with [words], what it is doing. */
@Composable
private fun ClockBatteryLine(battery: ClockBattery, words: Boolean, drawing: Boolean = true) {
    val color = clockBatteryColor(battery)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (drawing) {
            ClockBatteryIcon(battery, color, Modifier.size(26.dp, 13.dp))
            Spacer(Modifier.width(6.dp))
        }
        ClockPercent(battery, color, small = false)
        val note = when {
            !words -> null
            battery.charging -> "Charging"
            battery.percent < CLOCK_BATTERY_LOW -> "Low"
            else -> null
        }
        if (note != null) {
            Spacer(Modifier.width(8.dp))
            ModuleLabel(note, color = if (battery.charging) RideColors.Muted else color)
        }
    }
}

@Composable
private fun ClockPercent(battery: ClockBattery, color: Color, small: Boolean) {
    Text(
        text = "${battery.percent}%",
        color = color,
        fontSize = if (small) 12.sp else 15.sp,
        fontFamily = RideFonts.Display,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
    )
}

/**
 * A battery the way phones draw it: an outline with a cap, filled as far as
 * the charge goes, with a lightning bolt over it while charging.
 */
@Composable
private fun ClockBatteryIcon(battery: ClockBattery, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val line = 1.5.dp.toPx()
        val capWidth = size.width * 0.09f
        val bodyWidth = size.width - capWidth - line * 0.6f

        drawRoundRect(
            color = RideColors.Muted,
            topLeft = Offset(line / 2f, line / 2f),
            size = Size(bodyWidth - line, size.height - line),
            cornerRadius = CornerRadius(size.height * 0.26f),
            style = Stroke(width = line),
        )
        drawRoundRect(
            color = RideColors.Muted,
            topLeft = Offset(bodyWidth + line * 0.6f, size.height * 0.3f),
            size = Size(capWidth, size.height * 0.4f),
            cornerRadius = CornerRadius(capWidth / 2f),
        )

        val inset = line * 1.9f
        val room = bodyWidth - inset * 2f
        val charge = room * battery.percent / 100f
        if (charge > 0f) {
            drawRoundRect(
                color = color,
                topLeft = Offset(inset, inset),
                // A sliver stays visible at one or two percent.
                size = Size(max(charge, line), size.height - inset * 2f),
                cornerRadius = CornerRadius(size.height * 0.1f),
            )
        }

        if (battery.charging) {
            val boltHeight = size.height * 0.96f
            val boltWidth = boltHeight * 0.62f
            val left = bodyWidth / 2f - boltWidth / 2f
            val top = (size.height - boltHeight) / 2f
            val bolt = Path().apply {
                moveTo(left + boltWidth * 0.62f, top)
                lineTo(left + boltWidth * 0.08f, top + boltHeight * 0.58f)
                lineTo(left + boltWidth * 0.46f, top + boltHeight * 0.58f)
                lineTo(left + boltWidth * 0.36f, top + boltHeight)
                lineTo(left + boltWidth * 0.92f, top + boltHeight * 0.40f)
                lineTo(left + boltWidth * 0.54f, top + boltHeight * 0.40f)
                close()
            }
            // A dark edge first, so the bolt stands clear of the fill behind it.
            drawPath(bolt, RideColors.Surface, style = Stroke(width = line * 1.6f, join = StrokeJoin.Round))
            drawPath(bolt, RideColors.OnSurface)
        }
    }
}
