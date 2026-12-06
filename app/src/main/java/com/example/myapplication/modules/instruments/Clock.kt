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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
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
import kotlin.math.roundToInt

/** Tiles shorter than this show everything on one line; taller ones stack date, time and battery. */
private val CLOCK_STACKED_FROM = 96.dp

/** From this width there is room for the date beside the time, and for words beside the battery. */
private val CLOCK_WIDE_FROM = 170.dp

private const val CLOCK_BATTERY_LOW = 20
private const val CLOCK_BATTERY_CRITICAL = 10

/**
 * The time, the date and how much charge the phone has left: the three things
 * a rider otherwise has to wake the status bar for.
 */
@Composable
fun ClockModule(services: RideServices, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val now = clockNow(services)
    val battery = clockBattery()
    // Read again whenever the minute changes or the app comes back, which is when the setting can have changed.
    val twentyFourHour = remember(now) { runCatching { DateFormat.is24HourFormat(context) }.getOrDefault(true) }
    val face = remember(now, twentyFourHour) { clockFace(now, twentyFourHour) }

    val spoken = buildString {
        append(face.spoken)
        if (battery != null) {
            append(". Battery ").append(battery.percent).append(" percent")
            if (battery.charging) append(", charging")
        }
    }

    RideTile {
        BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics { contentDescription = spoken }) {
            val wide = maxWidth >= CLOCK_WIDE_FROM
            if (maxHeight < CLOCK_STACKED_FROM) {
                ClockStrip(face, battery, wide)
            } else {
                ClockStacked(face, battery, wide, pad = if (minOf(maxWidth, maxHeight) < 140.dp) 10.dp else 12.dp)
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
    /** "Sun 6 Dec", in the order the rider's language uses. */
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
        date = best("EEEdMMM", "EEE d MMM"),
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

    LaunchedEffect(lifecycle) {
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
        // "Full" while plugged in counts too: the charger is doing its job.
        charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
    )
}

private fun clockBatteryColor(battery: ClockBattery): Color = when {
    battery.charging -> RideColors.Good
    battery.percent < CLOCK_BATTERY_CRITICAL -> RideColors.Danger
    battery.percent < CLOCK_BATTERY_LOW -> RideColors.Warn
    else -> RideColors.OnSurface
}

/** One line: the time on the left; date (or AM/PM) and battery stacked on the right. */
@Composable
private fun ClockStrip(face: ClockFace, battery: ClockBattery?, wide: Boolean) {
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
        Spacer(Modifier.width(8.dp))
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.End,
        ) {
            if (wide) {
                ModuleLabel(face.date)
            } else if (face.marker != null) {
                ModuleLabel(face.marker)
            }
            if (battery != null) {
                if (wide) {
                    ClockBatteryLine(battery, words = false)
                } else {
                    // Too narrow for icon and number side by side without squeezing the time. With
                    // AM or PM above them, three lines would crowd the tile: the number alone will do.
                    val color = clockBatteryColor(battery)
                    if (face.marker == null) ClockBatteryIcon(battery, color, Modifier.size(22.dp, 11.dp))
                    ClockPercent(battery, color, small = true)
                }
            }
        }
    }
}

/** Taller tiles: the date as a caption, the time as large as it goes, the battery underneath. */
@Composable
private fun ClockStacked(face: ClockFace, battery: ClockBattery?, wide: Boolean, pad: Dp) {
    Column(Modifier.fillMaxSize().padding(pad)) {
        ModuleLabel(face.date)
        Row(Modifier.weight(1f).fillMaxWidth()) {
            FitText(
                text = face.time,
                modifier = Modifier.weight(1f, fill = false).fillMaxHeight().alignByBaseline(),
                weight = FontWeight.Bold,
                alignment = Alignment.CenterStart,
            )
            if (face.marker != null) ClockMarker(face.marker, Modifier.alignByBaseline().padding(start = 6.dp))
        }
        if (battery != null) {
            Spacer(Modifier.height(4.dp))
            ClockBatteryLine(battery, words = wide)
        }
    }
}

/** "AM" or "PM", small, sitting on the same line as the time. */
@Composable
private fun ClockMarker(marker: String, modifier: Modifier = Modifier) {
    Text(
        text = marker,
        modifier = modifier,
        color = RideColors.Muted,
        fontSize = 14.sp,
        fontFamily = RideFonts.Display,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        softWrap = false,
    )
}

/** The battery drawing with its percentage beside it and, with [words], what it is doing. */
@Composable
private fun ClockBatteryLine(battery: ClockBattery, words: Boolean) {
    val color = clockBatteryColor(battery)
    Row(verticalAlignment = Alignment.CenterVertically) {
        ClockBatteryIcon(battery, color, Modifier.size(26.dp, 13.dp))
        Spacer(Modifier.width(6.dp))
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
