package com.example.myapplication.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The capsule's fill: a faint white, so it reads as one control on any tile. */
private val STEP_FILL = Color.White.copy(alpha = 0.08f)

/** Each end is at least this wide, so a gloved thumb finds it. */
private val STEP_END_MIN = 48.dp

/** The value between the ends needs this much room; with less, the ends share the capsule alone. */
private val STEP_READING_MIN = 56.dp

/** From this width between the ends, the value and its bars sit side by side rather than stacked. */
private val STEP_SIDE_BY_SIDE_FROM = 140.dp

/** One end of a [StepCapsule]: its sign, what a tap does, and whether it can be tapped now. */
internal class StepEnd(
    val glyph: Glyph,
    val description: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    /** Lit in amber: the setting is held at this end on purpose, such as full brightness for sunlight. */
    val active: Boolean = false,
    /** A long press, when given, works even while a tap can't: the way back to an automatic setting. */
    val onLongClick: (() -> Unit)? = null,
    val longClickLabel: String? = null,
)

/** What sits between the ends: the setting's value, how far along it is, and what a tap on it does, if anything. */
internal class StepReading(
    val value: String,
    /** 0..1, or null when the phone can't say. */
    val level: Float?,
    val spoken: String,
    val valueColor: Color = RideColors.OnSurface,
    val onClick: (() -> Unit)? = null,
    val clickLabel: String? = null,
)

/**
 * A setting that steps down and up, as one control rather than a pair of
 * look-alike buttons: a capsule whose left end steps it down and right end up,
 * with the value and ten level bars between them when there is room. The music
 * player's volume has the same shape.
 */
@Composable
internal fun StepCapsule(
    down: StepEnd,
    up: StepEnd,
    reading: StepReading?,
    modifier: Modifier = Modifier,
    height: Dp = 48.dp,
    lit: Color = RideColors.Accent,
) {
    BoxWithConstraints(modifier.height(height).clip(CircleShape).background(STEP_FILL)) {
        val width = maxWidth
        // Ends grow with the capsule's height, but never so far that a tall, narrow tile loses
        // the value between them: they give up width to it down to their own least.
        val end = if (reading != null) {
            maxOf(minOf(height * 1.05f, (width - STEP_READING_MIN) / 2), STEP_END_MIN)
        } else {
            maxOf(height * 1.05f, STEP_END_MIN)
        }
        val middle = width - end * 2
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (reading != null && middle >= STEP_READING_MIN) {
                StepButton(down, Modifier.width(end).fillMaxHeight(), height)
                StepMiddle(reading, lit, height, side = middle >= STEP_SIDE_BY_SIDE_FROM, Modifier.weight(1f).fillMaxHeight())
                StepButton(up, Modifier.width(end).fillMaxHeight(), height)
            } else {
                // No room for the value: the ends share the capsule, with a hairline between them.
                StepButton(down, Modifier.weight(1f).fillMaxHeight(), height)
                Box(Modifier.width(1.dp).fillMaxHeight(0.46f).background(RideColors.Outline))
                StepButton(up, Modifier.weight(1f).fillMaxHeight(), height)
            }
        }
    }
}

@Composable
private fun StepButton(end: StepEnd, modifier: Modifier, height: Dp) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier
            .then(if (end.active) Modifier.background(RideColors.Warn) else Modifier)
            .combinedClickable(
                enabled = end.enabled || end.onLongClick != null,
                role = Role.Button,
                onClickLabel = end.description,
                onLongClickLabel = end.longClickLabel,
                onLongClick = end.onLongClick?.let { long ->
                    {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        long()
                    }
                },
                onClick = { if (end.enabled) end.onClick() },
            )
            .semantics { contentDescription = end.description },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(
            end.glyph,
            if (end.active) Color.Black else RideColors.OnSurface,
            Modifier.size(height * 0.42f).alpha(if (end.enabled || end.active) 1f else 0.35f),
        )
    }
}

/** The value, large enough to read at a glance, with ten bars for where it sits. */
@Composable
private fun StepMiddle(reading: StepReading, lit: Color, height: Dp, side: Boolean, modifier: Modifier) {
    val tap = reading.onClick
    val semantics = Modifier.clearAndSetSemantics {
        contentDescription = reading.spoken
        if (tap != null) {
            role = Role.Button
            onClick(label = reading.clickLabel) {
                tap()
                true
            }
        } else {
            // Says the new value after every step, for a rider who can't look.
            liveRegion = LiveRegionMode.Polite
        }
    }
    val tappable = if (tap != null) {
        Modifier.clickable(role = Role.Button, onClickLabel = reading.clickLabel, onClick = tap)
    } else {
        Modifier
    }
    val meterHeight = (height * 0.36f).coerceIn(10.dp, 20.dp)
    if (side) {
        Row(
            modifier.then(tappable).then(semantics).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        ) {
            StepValue(reading, Modifier.weight(1f, fill = false))
            // With no level to show (automatic brightness, a fixed volume) the value stands alone.
            if (reading.level != null) LevelMeter(reading.level, lit, Modifier.width(76.dp).height(meterHeight))
        }
    } else {
        Column(
            modifier.then(tappable).then(semantics).padding(horizontal = 4.dp, vertical = height * 0.1f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        ) {
            StepValue(reading)
            if (reading.level != null && height >= 44.dp) LevelMeter(reading.level, lit, Modifier.width(52.dp).height(8.dp))
        }
    }
}

@Composable
private fun StepValue(reading: StepReading, modifier: Modifier = Modifier) {
    Text(
        text = reading.value,
        modifier = modifier,
        color = reading.valueColor,
        // Its usual size wherever it fits; smaller with a large system font or on a narrow phone, rather than cut off.
        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 17.sp, stepSize = 1.sp),
        fontFamily = RideFonts.Display,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
    )
}
