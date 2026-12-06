package com.example.myapplication.modules.nav

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideFonts
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// Everything below is drawn in a square whose side is 1, then scaled.
private const val SHAFT = 0.12f // thickness of an arrow's line
private const val HEAD = 0.26f // length of an arrowhead, tip to base
private const val SMALLEST_NUMBER_SP = 11f

/**
 * The picture for [maneuver]: which way to go, readable at a glance. A screen
 * reader hears the written instruction instead, as the words beside the arrow
 * only name the road and would leave out which way to turn.
 */
@Composable
internal fun TurnArrow(
    maneuver: Maneuver,
    modifier: Modifier = Modifier,
    tint: Color = RideColors.Accent,
    quiet: Color = RideColors.Outline,
) {
    val measurer = rememberTextMeasurer()
    Canvas(modifier.semantics { contentDescription = maneuver.instruction }) {
        val side = min(size.width, size.height)
        if (side <= 0f) return@Canvas
        translate((size.width - side) / 2f, (size.height - side) / 2f) {
            when (maneuver.kind) {
                TurnKind.ROUNDABOUT -> roundabout(maneuver, side, tint, quiet, measurer)
                TurnKind.DESTINATION -> flag(side, tint)
                TurnKind.STRAIGHT -> straight(side, tint)
                // The right-hand pictures are the left-hand ones in a mirror.
                TurnKind.SLIGHT_RIGHT, TurnKind.RIGHT, TurnKind.SHARP_RIGHT,
                TurnKind.UTURN_RIGHT, TurnKind.KEEP_RIGHT, TurnKind.MERGE_RIGHT,
                -> scale(scaleX = -1f, scaleY = 1f, pivot = Offset(side / 2f, side / 2f)) {
                    leftHanded(maneuver.kind, side, tint, quiet)
                }
                else -> leftHanded(maneuver.kind, side, tint, quiet)
            }
        }
    }
}

private fun DrawScope.leftHanded(kind: TurnKind, s: Float, tint: Color, quiet: Color) {
    when (kind) {
        TurnKind.SLIGHT_LEFT, TurnKind.SLIGHT_RIGHT -> {
            line(s, tint) {
                moveTo(0.60f * s, 0.90f * s)
                lineTo(0.60f * s, 0.60f * s)
                quadraticTo(0.60f * s, 0.48f * s, 0.424f * s, 0.304f * s)
            }
            head(s, tint, tipX = 0.24f, tipY = 0.12f, direction = -45f)
        }
        TurnKind.LEFT, TurnKind.RIGHT -> {
            line(s, tint) {
                moveTo(0.70f * s, 0.90f * s)
                lineTo(0.70f * s, 0.56f * s)
                quadraticTo(0.70f * s, 0.38f * s, 0.52f * s, 0.38f * s)
                lineTo(0.38f * s, 0.38f * s)
            }
            head(s, tint, tipX = 0.12f, tipY = 0.38f, direction = -90f)
        }
        TurnKind.SHARP_LEFT, TurnKind.SHARP_RIGHT -> {
            line(s, tint) {
                moveTo(0.68f * s, 0.90f * s)
                lineTo(0.68f * s, 0.30f * s)
                lineTo(0.50f * s, 0.48f * s)
            }
            head(s, tint, tipX = 0.316f, tipY = 0.664f, direction = -135f)
        }
        TurnKind.UTURN_LEFT, TurnKind.UTURN_RIGHT -> {
            line(s, tint) {
                moveTo(0.70f * s, 0.90f * s)
                lineTo(0.70f * s, 0.44f * s)
                // Over the top, from the right-hand side to the left.
                arcTo(Rect(0.34f * s, 0.26f * s, 0.70f * s, 0.62f * s), 0f, -180f, false)
                lineTo(0.34f * s, 0.50f * s)
            }
            head(s, tint, tipX = 0.34f, tipY = 0.76f, direction = 180f)
        }
        TurnKind.KEEP_LEFT, TurnKind.KEEP_RIGHT -> {
            // A fork: the branch not taken is drawn quietly behind.
            line(s, quiet) {
                moveTo(0.50f * s, 0.62f * s)
                quadraticTo(0.50f * s, 0.46f * s, 0.616f * s, 0.344f * s)
                lineTo(0.74f * s, 0.22f * s)
            }
            line(s, tint) {
                moveTo(0.50f * s, 0.90f * s)
                lineTo(0.50f * s, 0.62f * s)
                quadraticTo(0.50f * s, 0.46f * s, 0.384f * s, 0.344f * s)
            }
            head(s, tint, tipX = 0.20f, tipY = 0.16f, direction = -45f)
        }
        TurnKind.MERGE_LEFT, TurnKind.MERGE_RIGHT -> {
            // The road being joined is drawn quietly; the rider comes in from the side.
            line(s, quiet) {
                moveTo(0.40f * s, 0.90f * s)
                lineTo(0.40f * s, 0.60f * s)
            }
            line(s, tint) {
                moveTo(0.72f * s, 0.90f * s)
                lineTo(0.72f * s, 0.80f * s)
                cubicTo(0.72f * s, 0.62f * s, 0.40f * s, 0.66f * s, 0.40f * s, 0.48f * s)
                lineTo(0.40f * s, 0.36f * s)
            }
            head(s, tint, tipX = 0.40f, tipY = 0.10f, direction = 0f)
        }
        else -> straight(s, tint)
    }
}

private fun DrawScope.straight(s: Float, tint: Color) {
    line(s, tint) {
        moveTo(0.50f * s, 0.90f * s)
        lineTo(0.50f * s, 0.36f * s)
    }
    head(s, tint, tipX = 0.50f, tipY = 0.10f, direction = 0f)
}

private fun DrawScope.flag(s: Float, tint: Color) {
    drawLine(tint, Offset(0.32f * s, 0.90f * s), Offset(0.32f * s, 0.14f * s), strokeWidth = 0.09f * s, cap = StrokeCap.Round)
    val cloth = Path().apply {
        moveTo(0.32f * s, 0.16f * s)
        lineTo(0.80f * s, 0.31f * s)
        lineTo(0.32f * s, 0.46f * s)
        close()
    }
    drawPath(cloth, tint)
    drawPath(cloth, tint, style = Stroke(width = 0.06f * s, join = StrokeJoin.Round))
}

/**
 * A ring with the way in at the bottom, the part of the ring that is ridden
 * picked out, and an arrow leaving in the real direction of the exit. The
 * exit number sits in the middle when there is room for it.
 */
private fun DrawScope.roundabout(maneuver: Maneuver, s: Float, tint: Color, quiet: Color, measurer: TextMeasurer) {
    val cx = 0.50f * s
    val cy = 0.46f * s
    val radius = 0.20f * s
    val thick = 0.11f * s
    // An exit pointing straight back down would hide behind the way in.
    val exit = maneuver.exitAngle.coerceIn(-150f, 150f)

    drawCircle(quiet, radius, Offset(cx, cy), style = Stroke(width = 0.09f * s))
    drawLine(tint, Offset(cx, 0.94f * s), Offset(cx, cy + radius), strokeWidth = thick, cap = StrokeCap.Round)

    // Angles here are clockwise from "up"; the canvas counts clockwise from "right", hence the -90.
    // The way in is at the bottom, 180 degrees.
    val sweep = if (maneuver.clockwise) {
        ((exit - 180f) % 360f + 360f) % 360f
    } else {
        -(((180f - exit) % 360f + 360f) % 360f)
    }
    drawArc(
        color = tint,
        startAngle = 90f,
        sweepAngle = if (sweep == 0f) (if (maneuver.clockwise) 360f else -360f) else sweep,
        useCenter = false,
        topLeft = Offset(cx - radius, cy - radius),
        size = Size(radius * 2, radius * 2),
        style = Stroke(width = thick, cap = StrokeCap.Round),
    )

    val angle = Math.toRadians(exit.toDouble())
    val outX = sin(angle).toFloat()
    val outY = -cos(angle).toFloat()
    val headLength = 0.20f
    val tipAt = radius + 0.25f * s
    drawLine(
        tint,
        Offset(cx + outX * radius, cy + outY * radius),
        Offset(cx + outX * (tipAt - headLength * s), cy + outY * (tipAt - headLength * s)),
        strokeWidth = thick,
        cap = StrokeCap.Round,
    )
    head(s, tint, tipX = (cx + outX * tipAt) / s, tipY = (cy + outY * tipAt) / s, direction = exit, length = headLength)

    val number = maneuver.roundaboutExit ?: return
    val fontSize = (0.22f * s).toSp()
    if (fontSize.value < SMALLEST_NUMBER_SP) return
    val text = measurer.measure(
        text = number.toString(),
        style = TextStyle(color = tint, fontSize = fontSize, fontWeight = FontWeight.Bold, fontFamily = RideFonts.Display),
        maxLines = 1,
    )
    drawText(text, topLeft = Offset(cx - text.size.width / 2f, cy - text.size.height / 2f))
}

/** A thick line with rounded ends and corners. */
private inline fun DrawScope.line(s: Float, color: Color, build: Path.() -> Unit) {
    drawPath(
        Path().apply(build),
        color,
        style = Stroke(width = SHAFT * s, cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/**
 * An arrowhead with its tip at ([tipX], [tipY]) in the unit square, pointing
 * in [direction] degrees clockwise from "up". The line it finishes should end
 * [length] behind the tip, at the middle of the head's base.
 */
private fun DrawScope.head(s: Float, color: Color, tipX: Float, tipY: Float, direction: Float, length: Float = HEAD) {
    val angle = Math.toRadians(direction.toDouble())
    val forwardX = sin(angle).toFloat()
    val forwardY = -cos(angle).toFloat()
    val sideX = -forwardY
    val sideY = forwardX
    val tx = tipX * s
    val ty = tipY * s
    val baseX = tx - forwardX * length * s
    val baseY = ty - forwardY * length * s
    val half = length * s * 0.62f
    val shape = Path().apply {
        moveTo(tx, ty)
        lineTo(baseX + sideX * half, baseY + sideY * half)
        lineTo(baseX - sideX * half, baseY - sideY * half)
        close()
    }
    drawPath(shape, color)
    drawPath(shape, color, style = Stroke(width = length * s * 0.2f, join = StrokeJoin.Round)) // softens the points
}
