package com.example.myapplication.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.rememberMediaVolume
import com.example.myapplication.spotify.NowPlaying
import com.example.myapplication.spotify.SpotifyController
import com.example.myapplication.spotify.SpotifyStatus
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val SPOTIFY_PACKAGE = "com.spotify.music"
private const val NOTICE_MS = 5_000L

// Below these the pane switches to a denser layout.
private val NARROW_BELOW = 330.dp
private val COMPACT_BELOW = 216.dp
private val TALL_FROM = 400.dp
private val WIDE_FROM = 480.dp

/** From this height a status message has room for the music badge above it. */
private val MESSAGE_BADGE_FROM = 260.dp

/** A low tile's row of buttons gets the upright volume pill from this height. */
private val ROCKER_FROM = 96.dp

/** A narrow tile gets a row of volume buttons from this height. */
private val NARROW_VOLUME_FROM = 190.dp

// A row of track controls this wide has room for "previous" as well; from the second, for bigger buttons.
private val TRANSPORT_FULL_FROM = 320.dp
private val TRANSPORT_ROOMY_FROM = 400.dp

/** On a very wide tile the volume buttons stay this close to the track controls. */
private val TRANSPORT_MAX_WIDTH = 520.dp

/** How long the volume shows after it changes. */
private const val VOLUME_FLASH_MS = 1_600L

/**
 * The Spotify controls. They adapt to whatever size the rider gives them, from
 * a small dashboard tile to half the screen.
 */
@Composable
fun PlayerPane(services: RideServices, modifier: Modifier = Modifier) {
    val spotify = services.spotify
    val onOpenLibrary = {
        services.overlay.show {
            LibraryOverlay(spotify, onClose = services.overlay::dismiss, onReconnect = services.connectSpotify)
        }
    }
    val notice = spotify.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_MS)
            spotify.clearNotice()
        }
    }

    val volume = rememberMediaVolume()
    var volumeTaps by remember { mutableIntStateOf(0) }
    val onVolume: (Boolean) -> Unit = { up ->
        if (volume.step(up)) volumeTaps++ else spotify.tell("Couldn't change the volume")
    }
    // The new level shows for a moment after every change, from these buttons or anywhere else.
    var showVolume by remember { mutableStateOf(false) }
    LaunchedEffect(volume.changes, volumeTaps) {
        if (volume.changes == 0 && volumeTaps == 0) return@LaunchedEffect
        showVolume = true
        delay(VOLUME_FLASH_MS)
        showVolume = false
    }

    Box(modifier) {
        when (val status = spotify.status) {
            SpotifyStatus.Connected ->
                NowPlayingLayout(spotify.nowPlaying, spotify.artwork, spotify, onOpenLibrary, volume.level, onVolume)

            SpotifyStatus.Connecting, SpotifyStatus.Disconnected -> {
                // Spotify sometimes never answers (closed half-way through): after a while, offer a way out.
                val stalled by produceState(false, status) {
                    value = false
                    delay((SpotifyController.CONNECT_PATIENCE_MS - spotify.connectingForMs()).coerceAtLeast(0L))
                    value = true
                }
                if (stalled) {
                    Message("Spotify isn't answering.", action = "Try again", onAction = services.connectSpotify)
                } else {
                    Message("Connecting to Spotify…")
                }
            }

            SpotifyStatus.NotInstalled -> {
                val context = LocalContext.current
                Message(
                    text = "Spotify isn't installed on this phone.",
                    action = "Get Spotify",
                    onAction = {
                        // Installed since the tile last looked (it is only checked on return to the
                        // app): connect instead of sending the rider back to the store.
                        services.connectSpotify()
                        if (spotify.status == SpotifyStatus.NotInstalled) context.openSpotifyStorePage()
                    },
                )
            }

            SpotifyStatus.NotLoggedIn -> {
                val context = LocalContext.current
                // Coming back from Spotify connects by itself, once the rider has logged in there.
                Message(
                    text = "Log in to Spotify to control your music from here.",
                    action = "Open Spotify",
                    onAction = { context.openSpotifyApp() },
                )
            }

            SpotifyStatus.NeedsPermission ->
                Message(
                    text = "Spotify needs your OK before this app can control it.",
                    action = "Allow in Spotify",
                    onAction = services.askSpotifyPermission,
                )

            is SpotifyStatus.Problem ->
                Message(status.message, status.detail, action = "Try again", onAction = services.connectSpotify)
        }

        if (notice != null) {
            Text(
                text = notice,
                color = RideColors.OnSurface,
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(RideColors.SurfaceHigh)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        } else if (showVolume && spotify.status == SpotifyStatus.Connected) {
            VolumeFlash(volume.level, Modifier.align(Alignment.TopCenter).padding(top = 6.dp))
        }
    }
}

/** The volume for a moment after it changes: a bar and a percentage, over the top of the tile. */
@Composable
private fun VolumeFlash(level: Float?, modifier: Modifier = Modifier) {
    val percent = level?.let { (it * 100).roundToInt() }
    Row(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(RideColors.SurfaceHigh)
            .border(1.dp, RideColors.Outline, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
                contentDescription = if (percent != null) "Volume $percent percent" else "Volume changed"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlyphIcon(if (percent == 0) Glyph.SpeakerOff else Glyph.Speaker, RideColors.OnSurface, Modifier.size(20.dp))
        if (level != null) {
            LevelBar(level, Modifier.width(96.dp), track = RideColors.Outline)
            Text(
                "$percent%",
                color = RideColors.OnSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = RideFonts.Display,
                modifier = Modifier.widthIn(min = 38.dp),
            )
        } else {
            // Playing on another device: the phone can pass the change on but can't read that level.
            Text("Volume", color = RideColors.OnSurface, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** A thin bar filled to [fraction] in the accent colour. */
@Composable
internal fun LevelBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    track: Color = RideColors.SurfaceHigh,
    fill: Color = RideColors.Accent,
    thickness: Dp = 6.dp,
) {
    val shape = RoundedCornerShape(thickness / 2)
    Box(modifier.height(thickness).clip(shape).background(track)) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(thickness)
                .clip(shape)
                .background(fill),
        )
    }
}

@Composable
private fun VolumeButton(up: Boolean, size: Dp, onVolume: (Boolean) -> Unit) {
    RoundButton(
        glyph = if (up) Glyph.VolumeUp else Glyph.VolumeDown,
        description = if (up) "Volume up" else "Volume down",
        onClick = { onVolume(up) },
        size = size,
    )
}

/**
 * Volume up over volume down in one upright pill, for a low tile whose row of
 * buttons has no room for two more round ones side by side.
 */
@Composable
private fun VolumeRocker(onVolume: (Boolean) -> Unit, width: Dp, height: Dp) {
    Column(
        Modifier
            .size(width, height)
            .clip(RoundedCornerShape(width / 2))
            .background(RideColors.SurfaceHigh),
    ) {
        for (up in listOf(true, false)) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { onVolume(up) }
                    .semantics { contentDescription = if (up) "Volume up" else "Volume down" },
                contentAlignment = Alignment.Center,
            ) {
                GlyphIcon(if (up) Glyph.VolumeUp else Glyph.VolumeDown, RideColors.OnSurface, Modifier.size(width * 0.5f))
            }
            if (up) Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(RideColors.Outline))
        }
    }
}

@Composable
private fun NowPlayingLayout(
    track: NowPlaying?,
    artwork: Bitmap?,
    spotify: SpotifyController,
    onOpenLibrary: () -> Unit,
    volumeLevel: Float?,
    onVolume: (Boolean) -> Unit,
) {
    val title = track?.title?.takeIf { it.isNotBlank() } ?: "Nothing playing"
    val artist = track?.artist?.takeIf { it.isNotBlank() } ?: "Pick something from your music"

    BoxWithConstraints(Modifier.fillMaxSize()) {
        when {
            maxWidth < NARROW_BELOW ->
                NarrowLayout(title, artist, track, artwork, spotify, onOpenLibrary, volumeLevel, onVolume, maxWidth, maxHeight)

            maxHeight < COMPACT_BELOW -> Row(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val wide = this@BoxWithConstraints.maxWidth >= WIDE_FROM
                if (wide) Artwork(artwork, 56.dp)
                TrackText(title, artist, Modifier.weight(1f), titleSize = 18, artistSize = 15)
                if (wide) Transport(track, spotify, Transport.Previous, 52.dp)
                Transport(track, spotify, Transport.PlayPause, 60.dp)
                Transport(track, spotify, Transport.Next, 52.dp)
                if (this@BoxWithConstraints.maxHeight >= ROCKER_FROM) {
                    VolumeRocker(onVolume, width = 44.dp, height = minOf(this@BoxWithConstraints.maxHeight - 16.dp, 104.dp))
                }
                RoundButton(Glyph.Library, "Browse your music", onOpenLibrary, size = 52.dp)
            }

            maxHeight < TALL_FROM -> Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Artwork(artwork, 60.dp)
                    TrackText(title, artist, Modifier.weight(1f), titleSize = 20, artistSize = 16)
                    RoundButton(Glyph.Library, "Browse your music", onOpenLibrary)
                }
                Progress(track)
                TransportRow(track, spotify, onVolume, this@BoxWithConstraints.maxWidth - 32.dp)
            }

            else -> Column(
                Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val side = minOf(
                    this@BoxWithConstraints.maxWidth - 40.dp,
                    this@BoxWithConstraints.maxHeight * 0.38f,
                    280.dp,
                )
                Artwork(artwork, side)
                TrackText(title, artist, Modifier.fillMaxWidth(), titleSize = 22, artistSize = 17, centered = true)
                Progress(track)
                TransportRow(track, spotify, onVolume, this@BoxWithConstraints.maxWidth - 40.dp)
                PillButton("Your music", Glyph.Library, onOpenLibrary, Modifier.fillMaxWidth())
            }
        }
    }
}

/**
 * For a tile too narrow to put the track and the buttons side by side: the
 * track on top, the buttons in a row under it, and the cover when there is height for it.
 */
@Composable
private fun NarrowLayout(
    title: String,
    artist: String,
    track: NowPlaying?,
    artwork: Bitmap?,
    spotify: SpotifyController,
    onOpenLibrary: () -> Unit,
    volumeLevel: Float?,
    onVolume: (Boolean) -> Unit,
    width: Dp,
    height: Dp,
) {
    // Volume gets a row of its own once the tile is tall enough; the cover only with room beyond that.
    val volumeRow = height >= NARROW_VOLUME_FROM
    val cover = minOf(width - 20.dp, height - if (volumeRow) 210.dp else 150.dp, 220.dp)
    Column(
        Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceEvenly,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (cover >= 72.dp) Artwork(artwork, cover)
        TrackText(title, artist, Modifier.fillMaxWidth(), titleSize = 16, artistSize = 13, centered = cover >= 72.dp)
        if (height >= 330.dp) Progress(track)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The narrowest tiles drop "previous": skipping forward is what a rider reaches for.
            if (width >= 250.dp) Transport(track, spotify, Transport.Previous, 44.dp)
            Transport(track, spotify, Transport.PlayPause, 52.dp)
            Transport(track, spotify, Transport.Next, 44.dp)
            RoundButton(Glyph.Library, "Browse your music", onOpenLibrary, size = 44.dp)
        }
        if (volumeRow) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VolumeButton(up = false, size = 44.dp, onVolume = onVolume)
                if (volumeLevel != null) LevelBar(volumeLevel, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                VolumeButton(up = true, size = 44.dp, onVolume = onVolume)
            }
        }
    }
}

private enum class Transport { Previous, PlayPause, Next }

@Composable
private fun Transport(track: NowPlaying?, spotify: SpotifyController, which: Transport, size: Dp) {
    when (which) {
        Transport.Previous -> RoundButton(
            Glyph.Previous, "Previous track", spotify::skipPrevious,
            size = size, enabled = track?.canSkipPrevious == true,
        )
        Transport.Next -> RoundButton(
            Glyph.Next, "Next track", spotify::skipNext,
            size = size, enabled = track?.canSkipNext == true,
        )
        Transport.PlayPause -> {
            val playing = track?.isPaused == false
            RoundButton(
                glyph = if (playing) Glyph.Pause else Glyph.Play,
                description = if (playing) "Pause" else "Play",
                onClick = spotify::togglePlayback,
                size = size,
                container = RideColors.OnSurface,
                content = Color.Black,
            )
        }
    }
}

/**
 * Volume down and up at the two ends, the track controls grouped in the middle.
 * [width] is the room the row has. A narrow row keeps its buttons big enough
 * for gloves and leaves out "previous", the one a rider needs least.
 */
@Composable
private fun TransportRow(track: NowPlaying?, spotify: SpotifyController, onVolume: (Boolean) -> Unit, width: Dp) {
    val roomy = width >= TRANSPORT_ROOMY_FROM
    val full = width >= TRANSPORT_FULL_FROM
    val volume = if (roomy) 52.dp else 48.dp
    val skip = when {
        roomy -> 64.dp
        full -> 56.dp
        else -> 60.dp
    }
    val play = when {
        roomy -> 80.dp
        full -> 68.dp
        else -> 72.dp
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = TRANSPORT_MAX_WIDTH).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VolumeButton(up = false, size = volume, onVolume = onVolume)
            Row(
                horizontalArrangement = Arrangement.spacedBy(if (roomy) 20.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (full) Transport(track, spotify, Transport.Previous, skip)
                Transport(track, spotify, Transport.PlayPause, play)
                Transport(track, spotify, Transport.Next, skip)
            }
            VolumeButton(up = true, size = volume, onVolume = onVolume)
        }
    }
}

@Composable
private fun TrackText(
    title: String,
    artist: String,
    modifier: Modifier,
    titleSize: Int,
    artistSize: Int,
    centered: Boolean = false,
) {
    val align = if (centered) TextAlign.Center else TextAlign.Start
    Column(modifier) {
        Text(
            title,
            color = RideColors.OnSurface,
            fontSize = titleSize.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = align,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            artist,
            color = RideColors.Muted,
            fontSize = artistSize.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = align,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun Artwork(bitmap: Bitmap?, side: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(side)
            .clip(RoundedCornerShape(if (side > 100.dp) 16.dp else 10.dp))
            .background(RideColors.SurfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            GlyphIcon(Glyph.Note, RideColors.Muted, Modifier.size(side * 0.5f))
        }
    }
}

@Composable
private fun Progress(track: NowPlaying?) {
    val position by produceState(track?.positionNow() ?: 0L, track) {
        while (track != null) {
            value = track.positionNow()
            delay(500)
        }
    }
    val duration = track?.durationMs ?: 0L
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(RideColors.SurfaceHigh),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(RideColors.Accent),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(position), color = RideColors.Muted, fontSize = 13.sp)
            Text(formatTime(duration), color = RideColors.Muted, fontSize = 13.sp)
        }
    }
}

private fun formatTime(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
fun PillButton(
    label: String,
    glyph: Glyph?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    container: Color = RideColors.SurfaceHigh,
    content: Color = RideColors.OnSurface,
    height: Dp = 56.dp,
    enabled: Boolean = true,
) {
    val compact = height < 52.dp
    Row(
        modifier
            .height(height)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(height / 2))
            .background(container)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 18.dp else 24.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) {
            GlyphIcon(glyph, content, Modifier.size(if (compact) 18.dp else 22.dp))
            Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
        }
        Text(
            label,
            color = content,
            fontSize = if (compact) 15.sp else 18.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Centred status text with an optional action, for every state that isn't "connected". */
@Composable
private fun Message(
    text: String,
    detail: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tight = maxHeight < 190.dp || maxWidth < 260.dp
        val badge = maxHeight >= MESSAGE_BADGE_FROM && maxWidth >= 260.dp
        Column(
            Modifier.fillMaxSize().padding(horizontal = if (tight) 10.dp else 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (tight) 8.dp else 10.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // With room to spare, a badge says at a glance what this space is for.
            if (badge) {
                Box(
                    Modifier.size(64.dp).clip(CircleShape).background(RideColors.SurfaceHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphIcon(Glyph.Note, RideColors.Accent, Modifier.size(30.dp))
                }
                Spacer(Modifier.height(4.dp))
            }
            Text(
                text,
                color = RideColors.OnSurface,
                fontSize = if (tight) 14.sp else 17.sp,
                lineHeight = if (tight) 18.sp else 22.sp,
                textAlign = TextAlign.Center,
                maxLines = if (tight) 2 else 4,
                overflow = TextOverflow.Ellipsis,
            )
            // The raw error is for debugging; a small tile has no room for it.
            if (detail != null && !tight) {
                Text(
                    detail,
                    color = RideColors.Muted,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (action != null) {
                PillButton(
                    action, null, onAction,
                    container = RideColors.Accent, content = Color.Black, height = if (tight) 44.dp else 56.dp,
                )
            }
        }
    }
}

private fun Context.openSpotifyApp() {
    val launch = packageManager.getLaunchIntentForPackage(SPOTIFY_PACKAGE)
    if (launch == null) {
        openSpotifyStorePage()
        return
    }
    try {
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        openSpotifyStorePage()
    }
}

private fun Context.openSpotifyStorePage() {
    val market = Intent(Intent.ACTION_VIEW, "market://details?id=$SPOTIFY_PACKAGE".toUri())
    val web = Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$SPOTIFY_PACKAGE".toUri())
    try {
        startActivity(market)
    } catch (_: ActivityNotFoundException) {
        try {
            startActivity(web)
        } catch (_: ActivityNotFoundException) {
            // No store and no browser: nothing useful to open.
        }
    }
}
