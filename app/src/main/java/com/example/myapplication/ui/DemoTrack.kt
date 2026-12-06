package com.example.myapplication.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.myapplication.spotify.NowPlaying
import kotlinx.coroutines.delay

/**
 * Pretend music for the demo ride, so the player shows what it does on a
 * phone without Spotify. Nothing is played: the songs, their covers and the
 * clock running through them are all made up here.
 *
 * [now] is the clock the songs run on. It must keep counting while the phone
 * sleeps, as SystemClock.elapsedRealtime does, the clock the player's progress
 * bar reads too.
 */
internal class DemoTrack(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var index by mutableIntStateOf(0)
    private var paused by mutableStateOf(false)
    private var positionMs by mutableLongStateOf(FIRST_SONG_STARTS_AT_MS)
    private var since by mutableLongStateOf(now())
    private val covers = HashMap<Int, Bitmap>()

    val track: NowPlaying
        get() {
            val song = SONGS[index]
            return NowPlaying(
                uri = "demo:$index",
                title = song.title,
                artist = DEMO_ARTIST,
                durationMs = song.durationMs,
                isPaused = paused,
                canSkipNext = true,
                canSkipPrevious = true,
                positionMs = positionMs,
                positionTakenAt = since,
                speed = 1f,
            )
        }

    val artwork: Bitmap get() = covers.getOrPut(index) { drawCover(SONGS[index]) }

    /** How far into the song, never past its end. */
    fun positionNow(): Long {
        val elapsed = if (paused) 0L else now() - since
        return (positionMs + elapsed).coerceIn(0L, SONGS[index].durationMs)
    }

    fun playPause() {
        positionMs = positionNow()
        since = now()
        paused = !paused
    }

    fun next() = jump(1)

    /** Like a real player: back to the start of the song, or to the one before when it has only just begun. */
    fun previous() {
        if (positionNow() > RESTART_WITHIN_MS) jump(0) else jump(-1)
    }

    /** How long until the current song ends, while it plays. */
    fun remainingMs(): Long = SONGS[index].durationMs - positionNow()

    private fun jump(by: Int) {
        index = (index + by).mod(SONGS.size)
        positionMs = 0L
        since = now()
    }

    private companion object {
        const val DEMO_ARTIST = "RideDeck demo"
        const val FIRST_SONG_STARTS_AT_MS = 71_000L
        const val RESTART_WITHIN_MS = 3_000L

        val SONGS = listOf(
            DemoSong("Midnight Highway", 228_000L, 0xFF1B0B3A, 0xFFFF3D7F, 0xFFFFE66D, 0xFFFF6B3D, 0xFF12061F, 0xFFFF3D9A),
            DemoSong("Coastline", 201_000L, 0xFF031B3A, 0xFF11C6E8, 0xFFF9F871, 0xFFFF9671, 0xFF021428, 0xFF2EE6FF),
            DemoSong("Mountain Pass", 245_000L, 0xFF04170F, 0xFF2DD881, 0xFFF4FF7A, 0xFF9BFF5A, 0xFF03120B, 0xFF46F28C),
            DemoSong("Golden Hour", 187_000L, 0xFF2A0E05, 0xFFFF9F1C, 0xFFFFF3B0, 0xFFFFB703, 0xFF1A0702, 0xFFFFB238),
        )
    }
}

/** A made-up song and the colours of its cover: a sky, a striped sun on the horizon, a grid road. */
private class DemoSong(
    val title: String,
    val durationMs: Long,
    val skyTop: Long,
    val skyBottom: Long,
    val sunTop: Long,
    val sunBottom: Long,
    val ground: Long,
    val grid: Long,
)

/** The demo's music, with the next song starting by itself when one ends. */
@Composable
internal fun rememberDemoTrack(): DemoTrack {
    val demo = remember { DemoTrack() }
    val track = demo.track
    // Keyed on the whole track, so skipping back to the start of a song restarts the wait too.
    LaunchedEffect(track) {
        if (track.isPaused) return@LaunchedEffect
        // A wait stops counting while the phone sleeps with its screen off; the song's clock doesn't.
        // So the end of the song is waited for in short steps, each checked against that clock:
        // one long wait would leave a finished song standing for minutes after the phone wakes.
        while (demo.remainingMs() > 0L) delay(demo.remainingMs().coerceAtMost(END_CHECK_MS))
        demo.next()
    }
    return demo
}

/** How often a playing demo song checks whether it has ended. */
private const val END_CHECK_MS = 1_000L

private fun drawCover(song: DemoSong): Bitmap {
    val side = COVER_PX.toFloat()
    val horizon = side * 0.62f
    val bitmap = Bitmap.createBitmap(COVER_PX, COVER_PX, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    paint.shader = LinearGradient(0f, 0f, 0f, horizon, song.skyTop.toInt(), song.skyBottom.toInt(), Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, side, horizon, paint)

    // The sun sits on the horizon, cut by bands that thicken towards its foot.
    val sun = Path().apply { addCircle(side / 2f, horizon - side * 0.06f, side * 0.25f, Path.Direction.CW) }
    canvas.save()
    canvas.clipRect(0f, 0f, side, horizon)
    paint.shader = LinearGradient(0f, horizon - side * 0.31f, 0f, horizon, song.sunTop.toInt(), song.sunBottom.toInt(), Shader.TileMode.CLAMP)
    canvas.drawPath(sun, paint)
    canvas.clipPath(sun)
    paint.shader = LinearGradient(0f, 0f, 0f, horizon, song.skyTop.toInt(), song.skyBottom.toInt(), Shader.TileMode.CLAMP)
    for (band in 0 until 5) {
        val top = horizon - side * (0.16f - band * 0.032f)
        canvas.drawRect(0f, top, side, top + side * (0.006f + band * 0.0045f), paint)
    }
    canvas.restore()

    paint.shader = null
    paint.color = song.ground.toInt()
    canvas.drawRect(0f, horizon, side, side, paint)

    // A road grid running away to a point on the horizon.
    paint.color = song.grid.toInt()
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = side * 0.007f
    for (lane in -9..9) {
        canvas.drawLine(side / 2f + lane * side * 0.035f, horizon, side / 2f + lane * side * 0.32f, side, paint)
    }
    var y = horizon
    var gap = side * 0.012f
    while (y < side) {
        canvas.drawLine(0f, y, side, y, paint)
        gap *= 1.42f
        y += gap
    }
    return bitmap
}

private const val COVER_PX = 320
