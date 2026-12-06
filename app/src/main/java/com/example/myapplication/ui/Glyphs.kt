package com.example.myapplication.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** The app's icons, drawn in code so no icon library is needed. */
enum class Glyph {
    Play, Pause, Next, Previous, Plus, Minus, Library,
    Arrow, North, Sun, Moon, Back, Forward, Close, Note,
    Gear, Search, Check, Trash, Pencil, Stop, Speaker, SpeakerOff,
    Record, Pin, Flag, Grid, Corner,
    VolumeDown, VolumeUp, Bluetooth, SunSmall, Heart,
    Lock, Fuel,
}

@Composable
fun GlyphIcon(glyph: Glyph, tint: Color, modifier: Modifier = Modifier) {
    // Back and forward follow the reading direction, so a right-to-left language turns them round,
    // as it does the screens they sit on. Music's previous and next stay as they are, like a tape's.
    val mirrored = (glyph == Glyph.Back || glyph == Glyph.Forward) &&
        LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier) {
        val s = min(size.width, size.height)
        scale(scaleX = if (mirrored) -1f else 1f, scaleY = 1f) {
            translate((size.width - s) / 2f, (size.height - s) / 2f) { drawGlyph(glyph, tint, s) }
        }
    }
}

/** Large round touch target: the main control element across the app. */
@Composable
fun RoundButton(
    glyph: Glyph,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    container: Color = RideColors.SurfaceHigh,
    content: Color = RideColors.OnSurface,
    enabled: Boolean = true,
) {
    Box(
        modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(CircleShape)
            .background(container)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, content, Modifier.size(size * 0.5f))
    }
}

/** Draws [glyph] into a square of side [s] whose top-left is the origin. */
private fun DrawScope.drawGlyph(glyph: Glyph, tint: Color, s: Float) {
    fun p(x: Float, y: Float) = Offset(x * s, y * s)
    val line = Stroke(width = 0.1f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val soften = Stroke(width = 0.06f * s, join = StrokeJoin.Round)

    // Both take x, y pairs in the unit square. (Kotlin forbids vararg of Offset.)
    fun trace(xy: FloatArray) = Path().apply {
        moveTo(xy[0] * s, xy[1] * s)
        for (i in 2 until xy.size step 2) lineTo(xy[i] * s, xy[i + 1] * s)
    }

    fun polygon(vararg xy: Float) = trace(xy).apply { close() }

    fun solid(path: Path) {
        drawPath(path, tint)
        drawPath(path, tint, style = soften) // rounds the corners
    }

    fun bar(left: Float, top: Float, right: Float, bottom: Float) = drawRoundRect(
        color = tint,
        topLeft = p(left, top),
        size = Size((right - left) * s, (bottom - top) * s),
        cornerRadius = CornerRadius(0.04f * s),
    )

    fun polyline(vararg xy: Float) = drawPath(trace(xy), tint, style = line)

    when (glyph) {
        Glyph.Play -> solid(polygon(0.32f, 0.22f, 0.32f, 0.78f, 0.80f, 0.50f))
        Glyph.Pause -> {
            bar(0.26f, 0.20f, 0.42f, 0.80f)
            bar(0.58f, 0.20f, 0.74f, 0.80f)
        }
        Glyph.Next -> {
            solid(polygon(0.20f, 0.24f, 0.20f, 0.76f, 0.62f, 0.50f))
            bar(0.70f, 0.22f, 0.80f, 0.78f)
        }
        Glyph.Previous -> {
            solid(polygon(0.80f, 0.24f, 0.80f, 0.76f, 0.38f, 0.50f))
            bar(0.20f, 0.22f, 0.30f, 0.78f)
        }
        Glyph.Plus -> {
            polyline(0.20f, 0.50f, 0.80f, 0.50f)
            polyline(0.50f, 0.20f, 0.50f, 0.80f)
        }
        Glyph.Minus -> polyline(0.20f, 0.50f, 0.80f, 0.50f)
        Glyph.Library -> listOf(0.26f, 0.50f, 0.74f).forEach { y ->
            drawCircle(tint, radius = 0.055f * s, center = p(0.17f, y))
            polyline(0.36f, y, 0.86f, y)
        }
        Glyph.Arrow -> solid(polygon(0.50f, 0.12f, 0.80f, 0.86f, 0.50f, 0.70f, 0.20f, 0.86f))
        Glyph.North -> polyline(0.32f, 0.76f, 0.32f, 0.24f, 0.68f, 0.76f, 0.68f, 0.24f)
        Glyph.Sun, Glyph.SunSmall -> {
            // The small sun (dimmer) has a smaller disc and short rays, so the pair reads as less and more.
            val small = glyph == Glyph.SunSmall
            drawCircle(tint, radius = (if (small) 0.13f else 0.17f) * s, center = p(0.5f, 0.5f))
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                val dx = cos(a).toFloat()
                val dy = sin(a).toFloat()
                drawLine(
                    tint,
                    p(0.5f + (if (small) 0.24f else 0.30f) * dx, 0.5f + (if (small) 0.24f else 0.30f) * dy),
                    p(0.5f + (if (small) 0.31f else 0.42f) * dx, 0.5f + (if (small) 0.31f else 0.42f) * dy),
                    strokeWidth = 0.08f * s,
                    cap = StrokeCap.Round,
                )
            }
        }
        Glyph.Moon -> {
            val disc = Path().apply {
                addOval(Rect(center = p(0.48f, 0.52f), radius = 0.34f * s))
            }
            val bite = Path().apply {
                addOval(Rect(center = p(0.64f, 0.38f), radius = 0.30f * s))
            }
            drawPath(Path.combine(PathOperation.Difference, disc, bite), tint)
        }
        Glyph.Back -> polyline(0.60f, 0.22f, 0.34f, 0.50f, 0.60f, 0.78f)
        Glyph.Forward -> polyline(0.40f, 0.22f, 0.66f, 0.50f, 0.40f, 0.78f)
        Glyph.Close -> {
            polyline(0.24f, 0.24f, 0.76f, 0.76f)
            polyline(0.76f, 0.24f, 0.24f, 0.76f)
        }
        Glyph.Note -> {
            drawCircle(tint, radius = 0.13f * s, center = p(0.38f, 0.72f))
            polyline(0.51f, 0.72f, 0.51f, 0.22f, 0.72f, 0.32f)
        }
        Glyph.Gear -> {
            drawCircle(tint, radius = 0.25f * s, center = p(0.5f, 0.5f), style = Stroke(width = 0.11f * s))
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0 + 22.5)
                val dx = cos(a).toFloat()
                val dy = sin(a).toFloat()
                drawLine(
                    tint,
                    p(0.5f + 0.29f * dx, 0.5f + 0.29f * dy),
                    p(0.5f + 0.41f * dx, 0.5f + 0.41f * dy),
                    strokeWidth = 0.13f * s,
                )
            }
        }
        Glyph.Search -> {
            drawCircle(tint, radius = 0.23f * s, center = p(0.44f, 0.44f), style = Stroke(width = 0.1f * s))
            polyline(0.62f, 0.62f, 0.82f, 0.82f)
        }
        Glyph.Check -> polyline(0.20f, 0.52f, 0.41f, 0.73f, 0.80f, 0.28f)
        Glyph.Trash -> {
            polyline(0.22f, 0.28f, 0.78f, 0.28f)
            polyline(0.40f, 0.28f, 0.40f, 0.17f, 0.60f, 0.17f, 0.60f, 0.28f)
            polyline(0.30f, 0.28f, 0.34f, 0.83f, 0.66f, 0.83f, 0.70f, 0.28f)
        }
        Glyph.Pencil ->
            drawPath(polygon(0.22f, 0.78f, 0.27f, 0.58f, 0.64f, 0.21f, 0.79f, 0.36f, 0.42f, 0.73f), tint, style = line)
        Glyph.Stop -> bar(0.27f, 0.27f, 0.73f, 0.73f)
        Glyph.Speaker, Glyph.SpeakerOff -> {
            solid(polygon(0.14f, 0.40f, 0.28f, 0.40f, 0.48f, 0.23f, 0.48f, 0.77f, 0.28f, 0.60f, 0.14f, 0.60f))
            if (glyph == Glyph.Speaker) {
                // Two sound waves: arcs of circles centred on the speaker.
                for (radius in listOf(0.16f, 0.30f)) {
                    drawArc(
                        color = tint,
                        startAngle = -50f,
                        sweepAngle = 100f,
                        useCenter = false,
                        topLeft = p(0.5f - radius, 0.5f - radius),
                        size = Size(2 * radius * s, 2 * radius * s),
                        style = Stroke(width = 0.08f * s, cap = StrokeCap.Round),
                    )
                }
            } else {
                polyline(0.62f, 0.39f, 0.84f, 0.61f)
                polyline(0.84f, 0.39f, 0.62f, 0.61f)
            }
        }
        Glyph.Record -> drawCircle(tint, radius = 0.27f * s, center = p(0.5f, 0.5f))
        Glyph.Pin -> {
            val head = Path().apply { addOval(Rect(center = p(0.5f, 0.38f), radius = 0.24f * s)) }
            val point = polygon(0.29f, 0.50f, 0.71f, 0.50f, 0.50f, 0.88f)
            val hole = Path().apply { addOval(Rect(center = p(0.5f, 0.38f), radius = 0.09f * s)) }
            val body = Path.combine(PathOperation.Union, head, point)
            drawPath(Path.combine(PathOperation.Difference, body, hole), tint)
        }
        Glyph.Flag -> {
            polyline(0.30f, 0.86f, 0.30f, 0.16f)
            solid(polygon(0.30f, 0.18f, 0.78f, 0.31f, 0.30f, 0.48f))
        }
        Glyph.Grid -> {
            bar(0.17f, 0.17f, 0.45f, 0.45f)
            bar(0.55f, 0.17f, 0.83f, 0.45f)
            bar(0.17f, 0.55f, 0.45f, 0.83f)
            bar(0.55f, 0.55f, 0.83f, 0.83f)
        }
        Glyph.Corner -> polyline(0.78f, 0.30f, 0.78f, 0.78f, 0.30f, 0.78f)
        Glyph.VolumeDown, Glyph.VolumeUp -> {
            // The speaker, a little to the left, with a minus or a plus where its sound would be.
            solid(polygon(0.10f, 0.40f, 0.24f, 0.40f, 0.44f, 0.23f, 0.44f, 0.77f, 0.24f, 0.60f, 0.10f, 0.60f))
            polyline(0.58f, 0.50f, 0.88f, 0.50f)
            if (glyph == Glyph.VolumeUp) polyline(0.73f, 0.35f, 0.73f, 0.65f)
        }
        Glyph.Bluetooth -> polyline(0.30f, 0.32f, 0.70f, 0.66f, 0.50f, 0.84f, 0.50f, 0.16f, 0.70f, 0.34f, 0.30f, 0.68f)
        Glyph.Heart -> solid(
            Path().apply {
                moveTo(0.50f * s, 0.84f * s)
                cubicTo(0.12f * s, 0.58f * s, 0.10f * s, 0.32f * s, 0.24f * s, 0.22f * s)
                cubicTo(0.36f * s, 0.13f * s, 0.47f * s, 0.20f * s, 0.50f * s, 0.30f * s)
                cubicTo(0.53f * s, 0.20f * s, 0.64f * s, 0.13f * s, 0.76f * s, 0.22f * s)
                cubicTo(0.90f * s, 0.32f * s, 0.88f * s, 0.58f * s, 0.50f * s, 0.84f * s)
                close()
            },
        )
        Glyph.Lock -> {
            // A padlock: the shackle's arch over a solid body.
            drawArc(
                color = tint,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = p(0.33f, 0.16f),
                size = Size(0.34f * s, 0.34f * s),
                style = line,
            )
            polyline(0.33f, 0.33f, 0.33f, 0.46f)
            polyline(0.67f, 0.33f, 0.67f, 0.46f)
            drawRoundRect(
                color = tint,
                topLeft = p(0.22f, 0.44f),
                size = Size(0.56f * s, 0.40f * s),
                cornerRadius = CornerRadius(0.08f * s),
            )
        }
        Glyph.Fuel -> {
            // A petrol pump: its body with the dial window, and the hose hooked on its side.
            drawPath(polygon(0.18f, 0.84f, 0.18f, 0.22f, 0.24f, 0.16f, 0.52f, 0.16f, 0.58f, 0.22f, 0.58f, 0.84f), tint, style = line)
            bar(0.27f, 0.27f, 0.49f, 0.42f)
            polyline(0.10f, 0.86f, 0.66f, 0.86f)
            polyline(0.58f, 0.50f, 0.70f, 0.50f, 0.70f, 0.70f, 0.77f, 0.75f, 0.84f, 0.70f, 0.84f, 0.34f, 0.73f, 0.22f)
        }
    }
}
