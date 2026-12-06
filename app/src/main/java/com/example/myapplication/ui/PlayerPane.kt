package com.example.myapplication.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.rememberMediaVolume
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.spotify.NowPlaying
import com.example.myapplication.spotify.SpotifyController
import com.example.myapplication.spotify.SpotifyStatus
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val SPOTIFY_PACKAGE = "com.spotify.music"
private const val NOTICE_MS = 5_000L

/** From this height a status message has room for the music badge above it. */
private val MESSAGE_BADGE_FROM = 260.dp

/** A message tile at least this wide and lower than [MESSAGE_ROW_BELOW] sets badge, words and button in a row. */
private val MESSAGE_ROW_FROM = 340.dp
private val MESSAGE_ROW_BELOW = 190.dp

/** The smallest the words of a message in a row may become to fit beside the button. */
private val MESSAGE_ROW_TEXT_MIN = 12.sp

/** A compact [PillButton]'s label and side padding, so a message can measure its button ahead. */
private val PILL_COMPACT_TEXT = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
private val PILL_COMPACT_PADDING = 18.dp

/** The least a compact pill's sides narrow to, and its label's smallest size, where room runs short. */
private val PILL_COMPACT_PADDING_MIN = 12.dp
private val PILL_TEXT_MIN = 12.sp

/** Narrower than this, a message's button takes its short label where it has one. */
private val MESSAGE_SHORT_ACTION_BELOW = 140.dp

/** The second colour of the music badge, after the app's blue. */
private val BADGE_VIOLET = Color(0xFF8B5CFF)

// Which layout the player takes, by the room it has.
/** Lower than this: everything in one row. */
private val STRIP_BELOW = 112.dp

/** Narrower than this: everything in one column. */
private val NARROW_BELOW = 300.dp

private val MEDIUM_FROM = 216.dp
private val TALL_FROM = 480.dp

/** A one-row player this long has room for the volume as well. */
private val STRIP_VOLUME_FROM = 600.dp

/** A one-column player this tall has room for the volume as well. */
private val NARROW_VOLUME_FROM = 200.dp

/** The song's title and the volume's height in a one-column player. */
private val NARROW_TITLE_SIZE = 16.sp
private val NARROW_CAPSULE = 46.dp

/** A one-row player leaves the song's name out rather than squeeze it into less than this. */
private val STRIP_TEXT_MIN = 56.dp

/** A song title's line height, as a share of its size. */
private const val TITLE_LINE = 1.12f

/** Between the "Now playing" label and the title under it. */
private val LABEL_GAP = 4.dp

/** The smallest button a gloved finger hits reliably. */
private val GLOVE_TARGET = 44.dp

/** Skip buttons and the volume: a faint white, so the cover's light shows through. */
private val Ghost = Color.White.copy(alpha = 0.08f)

/** How long the volume shows after it changes, on a tile without a volume control of its own. */
private const val VOLUME_FLASH_MS = 1_600L

/** What the player's buttons do: Spotify's own calls, or the demo's. */
private class PlayerActions(
    val previous: () -> Unit,
    val playPause: () -> Unit,
    val next: () -> Unit,
    val library: () -> Unit,
    val volume: (Boolean) -> Unit,
)

/** The song on show, and the colour its cover lends the player. */
private class TrackInfo(val track: NowPlaying?, val artwork: Bitmap?, private val light: State<Color>) {
    val title = track?.title?.takeIf { it.isNotBlank() } ?: "Nothing playing"
    val artist = track?.artist?.takeIf { it.isNotBlank() } ?: "Pick something from your music"

    /**
     * The cover's colour, gliding from one song's to the next. Read it while drawing rather than
     * while composing, so the glide only repaints the player instead of rebuilding it every frame.
     */
    val glow: Color get() = light.value
}

/**
 * The Spotify controls. They adapt to whatever size the rider gives them, from
 * a small dashboard tile to half the screen, and take their light from the
 * cover of the song playing.
 */
@Composable
fun PlayerPane(services: RideServices, modifier: Modifier = Modifier) {
    val spotify = services.spotify
    val demoRide by services.location.simulating.collectAsStateWithLifecycle()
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

    // Both sit at the top of the tile: while a notice is up, the volume doesn't show under it.
    val flashVolume = showVolume && notice == null

    val status = spotify.status
    // Without Spotify, the demo ride brings music of its own so the whole dashboard comes alive.
    val demo = if (demoRide && status != SpotifyStatus.Connected) rememberDemoTrack() else null

    Box(modifier) {
        if (demo != null) {
            NowPlayingLayout(
                demo.track, demo.artwork, volume.level, flashVolume,
                PlayerActions(
                    previous = demo::previous,
                    playPause = demo::playPause,
                    next = demo::next,
                    library = { spotify.tell("The demo has no music library. Connect Spotify to browse yours.") },
                    volume = onVolume,
                ),
            )
        } else {
            when (status) {
                SpotifyStatus.Connected -> NowPlayingLayout(
                    spotify.nowPlaying, spotify.artwork, volume.level, flashVolume,
                    PlayerActions(
                        previous = spotify::skipPrevious,
                        playPause = spotify::togglePlayback,
                        next = spotify::skipNext,
                        library = onOpenLibrary,
                        volume = onVolume,
                    ),
                )

                SpotifyStatus.Connecting, SpotifyStatus.Disconnected -> {
                    // Spotify sometimes never answers (closed half-way through): after a while, offer a way out.
                    // Each new attempt starts the wait over, so "Try again" shows it is connecting again.
                    val stalled by produceState(false, status, spotify.attempt) {
                        value = false
                        delay((SpotifyController.CONNECT_PATIENCE_MS - spotify.connectingForMs()).coerceAtLeast(0L))
                        value = true
                    }
                    if (stalled) {
                        val context = LocalContext.current
                        // Trying again repeats a call that some phones (MIUI, ColorOS and others) refuse
                        // while Spotify isn't running. The rider opening it gets past that everywhere,
                        // and coming back here connects by itself.
                        Message("Spotify isn't answering.", action = "Open Spotify", onAction = { context.openSpotifyApp() })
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
                        shortAction = "Allow",
                        onAction = services.askSpotifyPermission,
                    )

                is SpotifyStatus.Problem ->
                    if (status.openSpotifyMayHelp) {
                        // Spotify couldn't be reached at all: as for a stalled attempt, opening it is
                        // what gets through, and coming back here tries again by itself.
                        val context = LocalContext.current
                        Message(status.message, status.detail, action = "Open Spotify", onAction = { context.openSpotifyApp() })
                    } else {
                        Message(status.message, status.detail, action = "Try again", onAction = services.connectSpotify)
                    }
            }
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
        }
    }
}

@Composable
private fun NowPlayingLayout(
    track: NowPlaying?,
    artwork: Bitmap?,
    volumeLevel: Float?,
    volumeChanged: Boolean,
    actions: PlayerActions,
) {
    val vivid = remember(artwork) { artwork?.let(::vividColorOf) } ?: RideColors.Accent
    val glow = animateColorAsState(vivid, tween(durationMillis = 900), label = "cover colour")
    val info = TrackInfo(track, artwork, glow)

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .drawBehind {
                // The cover's colour washes down from the top of the tile: every song brings its own light.
                drawRect(Brush.verticalGradient(listOf(info.glow.copy(alpha = 0.22f), Color.Transparent)))
            },
    ) {
        val width = maxWidth
        val height = maxHeight
        val volumeShown = when {
            height < STRIP_BELOW -> width >= STRIP_VOLUME_FROM
            width < NARROW_BELOW -> height >= NARROW_VOLUME_FROM
            else -> true
        }
        when {
            height < STRIP_BELOW -> StripPlayer(info, actions, volumeLevel, width, height)
            width < NARROW_BELOW -> NarrowPlayer(info, actions, volumeLevel, width, height, volumeShown)
            height < MEDIUM_FROM -> CompactPlayer(info, actions, volumeLevel, width, height)
            height < TALL_FROM -> MediumPlayer(info, actions, volumeLevel, width, height)
            else -> TallPlayer(info, actions, volumeLevel, width, height)
        }
        // A tile without a volume control of its own shows the new level for a moment after every change.
        if (volumeChanged && !volumeShown) {
            VolumeFlash(volumeLevel, Modifier.align(Alignment.TopCenter).padding(top = 6.dp))
        }
    }
}

/** One row: the song, then its buttons, and the volume when the row is long enough. */
@Composable
private fun StripPlayer(info: TrackInfo, actions: PlayerActions, volumeLevel: Float?, width: Dp, height: Dp) {
    val inner = width - 24.dp
    val gap = 10.dp
    val (play, skip) = stripButtons(inner, height, gap)
    // The narrowest rows drop "previous".
    val withPrevious = width >= 340.dp
    val withCover = width >= 420.dp
    val cover = (height - 20.dp).coerceIn(36.dp, 64.dp)
    val withVolume = width >= STRIP_VOLUME_FROM
    val capsule = 176.dp
    // The song's name goes before any button: on the smallest tiles (a minimum music tile, or a
    // corner on a small phone) it would be a sliver, and the buttons stand alone.
    val textRoom = inner - play - gap - skip - gap -
        (if (withPrevious) skip + gap else 0.dp) -
        (if (withCover) cover + gap else 0.dp) - (if (withVolume) capsule + gap else 0.dp)
    val withText = textRoom >= STRIP_TEXT_MIN
    Row(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (withText) Arrangement.spacedBy(gap) else Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
    ) {
        if (withCover) Cover(info, cover)
        if (withText) {
            TrackText(
                info, Modifier.weight(1f),
                titleSize = if (height >= 80.dp) 17.sp else 15.sp, artistSize = 13.sp,
                onClick = actions.library, hint = true,
            )
        }
        Transport(info, actions, play, skip, gap, withPrevious = withPrevious)
        if (withVolume) {
            VolumeCapsule(volumeLevel, actions.volume, info::glow, Modifier.width(capsule), height = (height - 24.dp).coerceIn(GLOVE_TARGET, 48.dp))
        }
    }
}

/**
 * The play and next buttons' sizes in a one-row player [inner] wide and [height] high, [gap]
 * apart. Play and next always show: skipping forward is what a rider reaches for. Where the two
 * don't fit whole (a minimum tile beside the settings button) they give way down to a gloved
 * finger's size, and below that shrink alike rather than one being squashed.
 */
internal fun stripButtons(inner: Dp, height: Dp, gap: Dp): Pair<Dp, Dp> {
    val wantedPlay = (height - 16.dp).coerceIn(GLOVE_TARGET, 56.dp)
    val wantedSkip = (wantedPlay * 0.86f).coerceAtLeast(GLOVE_TARGET)
    val room = inner - gap
    val play = when {
        room >= wantedPlay + wantedSkip -> wantedPlay
        room >= GLOVE_TARGET * 2 -> (room - GLOVE_TARGET).coerceAtMost(wantedPlay)
        else -> (room / 2).coerceAtLeast(0.dp)
    }
    return play to (room - play).coerceIn(0.dp, wantedSkip)
}

/** Two rows, the song over its controls: for a wide, low tile like the one on the Rider dash. */
@Composable
private fun CompactPlayer(info: TrackInfo, actions: PlayerActions, volumeLevel: Float?, width: Dp, height: Dp) {
    val room = height - 20.dp
    val cover = (room * 0.38f).coerceIn(34.dp, 60.dp)
    val songRow = maxOf(cover, GLOVE_TARGET)
    val play = (room - songRow - 12.dp).coerceIn(GLOVE_TARGET, 64.dp)
    val skip = (play * 0.84f).coerceAtLeast(GLOVE_TARGET)
    val gap = 8.dp
    val withPrevious = width >= 340.dp
    val transport = if (withPrevious) skip * 2 + play + gap * 2 else skip + play + gap
    val capsule = (width - 28.dp - transport - 12.dp).coerceAtMost(220.dp)
    Column(
        Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Laid out last, in the room the buttons leave: a large system font can then cost the
        // artist's line, but never squash the buttons.
        Row(
            Modifier.fillMaxWidth().heightIn(min = songRow).weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(info, cover)
            Spacer(Modifier.width(12.dp))
            TrackText(info, Modifier.weight(1f), titleSize = 17.sp, artistSize = 14.sp, onClick = actions.library)
            Spacer(Modifier.width(8.dp))
            LibraryButton(actions, GLOVE_TARGET)
        }
        ProgressBar(info, Modifier.fillMaxWidth(), times = false)
        Row(Modifier.fillMaxWidth().height(play), verticalAlignment = Alignment.CenterVertically) {
            Transport(info, actions, play, skip, gap, withPrevious)
            Spacer(Modifier.weight(1f))
            VolumeCapsule(volumeLevel, actions.volume, info::glow, Modifier.width(capsule), height = (play * 0.84f).coerceIn(GLOVE_TARGET, 52.dp))
        }
    }
}

/** The cover beside the song, then the progress and the controls. */
@Composable
private fun MediumPlayer(info: TrackInfo, actions: PlayerActions, volumeLevel: Float?, width: Dp, height: Dp) {
    val cover = ((height - 32.dp) * 0.36f).coerceIn(64.dp, 160.dp)
    // From this height the volume gets a row of its own, under the track buttons.
    val stacked = height >= 300.dp
    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Laid out last, in the room the buttons and the volume leave: a large system font then
        // costs the label and the artist's line, but never squashes the controls under them.
        Row(Modifier.fillMaxWidth().weight(1f, fill = false), verticalAlignment = Alignment.CenterVertically) {
            Cover(info, cover)
            Spacer(Modifier.width(16.dp))
            TrackText(
                info, Modifier.weight(1f),
                titleSize = 22.sp, artistSize = 16.sp,
                titleLines = if (height >= 260.dp) 2 else 1,
                onClick = actions.library,
                label = "Now playing",
            )
            Spacer(Modifier.width(8.dp))
            LibraryButton(actions, 48.dp, Modifier.align(Alignment.Top))
        }
        ProgressBar(info, Modifier.fillMaxWidth())
        if (stacked) {
            Transport(info, actions, play = 72.dp, skip = 56.dp, gap = 22.dp, withPrevious = true, modifier = Modifier.align(Alignment.CenterHorizontally))
            VolumeCapsule(
                volumeLevel, actions.volume, info::glow,
                Modifier.widthIn(max = 420.dp).fillMaxWidth().align(Alignment.CenterHorizontally),
                height = 52.dp,
            )
        } else {
            val withPrevious = width >= 360.dp
            val transport = if (withPrevious) 48.dp * 2 + 60.dp + 20.dp else 48.dp + 60.dp + 10.dp
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Transport(info, actions, play = 60.dp, skip = 48.dp, gap = 10.dp, withPrevious = withPrevious)
                Spacer(Modifier.weight(1f))
                VolumeCapsule(
                    volumeLevel, actions.volume, info::glow,
                    Modifier.width((width - 32.dp - transport - 12.dp).coerceAtMost(240.dp)),
                    height = 48.dp,
                )
            }
        }
    }
}

/** The cover large and centred, like a phone's own player: for half the screen or more. */
@Composable
private fun TallPlayer(info: TrackInfo, actions: PlayerActions, volumeLevel: Float?, width: Dp, height: Dp) {
    val play = (height * 0.16f).coerceIn(68.dp, if (width >= 360.dp) 88.dp else 76.dp)
    Column(
        Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ModuleLabel("Now playing", Modifier.weight(1f))
            PillButton("Your music", Glyph.Library, actions.library, container = Ghost, height = GLOVE_TARGET)
        }
        // The cover takes whatever height the rest leaves.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight, 340.dp)
            if (side >= 64.dp) Cover(info, side)
        }
        TrackText(
            info, Modifier.fillMaxWidth(),
            titleSize = 24.sp, artistSize = 17.sp, centered = true,
            titleLines = if (height >= 560.dp) 2 else 1,
            onClick = actions.library,
        )
        ProgressBar(info, Modifier.widthIn(max = 460.dp).fillMaxWidth())
        Transport(info, actions, play, skip = play * 0.76f, gap = 26.dp, withPrevious = true)
        VolumeCapsule(volumeLevel, actions.volume, info::glow, Modifier.widthIn(max = 380.dp).fillMaxWidth(), height = 54.dp)
    }
}

/** One column, for a tile narrower than a row of controls: the song over its buttons. */
@Composable
private fun NarrowPlayer(
    info: TrackInfo,
    actions: PlayerActions,
    volumeLevel: Float?,
    width: Dp,
    height: Dp,
    withVolume: Boolean,
) {
    val gap = 8.dp
    val room = width - 24.dp
    val withCover = height >= 260.dp
    val withProgress = height >= 330.dp
    // The buttons also fit the height: they leave a line of the title above them, at the phone's own
    // text size, and room for the volume and the progress below. A low tile (two cells on a 20:9
    // phone, or in landscape) would otherwise squash them out of round.
    val titleLine = with(LocalDensity.current) { NARROW_TITLE_SIZE.toDp() } * TITLE_LINE
    val below = (if (withVolume) NARROW_CAPSULE + 10.dp else 0.dp) + (if (withProgress) 3.dp + 10.dp else 0.dp)
    val tallest = height - 20.dp - titleLine - 10.dp - below
    val wanted = (width * 0.34f).coerceIn(GLOVE_TARGET + 4.dp, 60.dp).coerceAtMost(tallest).coerceAtLeast(GLOVE_TARGET)
    val wantedSkip = (wanted * 0.84f).coerceAtLeast(GLOVE_TARGET)
    // Play and next always show. On the narrowest tile (three cells on a small phone, or one
    // beside the settings button) both shrink alike rather than the second being squashed.
    val fit = (room / (wanted + wantedSkip + gap)).coerceIn(0f, 1f)
    val play = wanted * fit
    val skip = wantedSkip * fit
    val withPrevious = room >= play + skip * 2 + gap * 2
    Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        if (withCover) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val side = minOf(maxWidth, maxHeight, 220.dp)
                if (side >= 56.dp) Cover(info, side)
            }
        }
        TrackText(
            info,
            // Without a cover to give way, the words take the room the buttons leave, the artist's line going first.
            if (withCover) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().weight(1f, fill = false),
            titleSize = NARROW_TITLE_SIZE, artistSize = 13.sp, centered = true,
            onClick = actions.library, hint = true,
        )
        if (withProgress) ProgressBar(info, Modifier.fillMaxWidth(), times = false)
        Transport(info, actions, play, skip, gap, withPrevious)
        if (withVolume) VolumeCapsule(volumeLevel, actions.volume, info::glow, Modifier.fillMaxWidth(), height = NARROW_CAPSULE)
    }
}

@Composable
private fun Transport(
    info: TrackInfo,
    actions: PlayerActions,
    play: Dp,
    skip: Dp,
    gap: Dp,
    withPrevious: Boolean,
    modifier: Modifier = Modifier,
) {
    // Previous, play, next run left to right in every language, as on any music player: they
    // follow the music, not the writing, and their arrows point that way.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
            if (withPrevious) SkipButton(info, actions, skip, forward = false)
            PlayButton(info, actions, play)
            SkipButton(info, actions, skip, forward = true)
        }
    }
}

/** The one solid button on the player, set apart by a halo in the cover's colour. */
@Composable
private fun PlayButton(info: TrackInfo, actions: PlayerActions, diameter: Dp) {
    val playing = info.track?.isPaused == false
    RoundButton(
        glyph = if (playing) Glyph.Pause else Glyph.Play,
        description = if (playing) "Pause" else "Play",
        onClick = actions.playPause,
        modifier = Modifier.drawBehind {
            val radius = size.minDimension * 0.82f
            drawCircle(
                Brush.radialGradient(listOf(info.glow.copy(alpha = 0.5f), Color.Transparent), center = center, radius = radius),
                radius = radius,
                center = center,
            )
        },
        size = diameter,
        container = RideColors.OnSurface,
        content = Color.Black,
    )
}

@Composable
private fun SkipButton(info: TrackInfo, actions: PlayerActions, diameter: Dp, forward: Boolean) {
    val track = info.track
    RoundButton(
        glyph = if (forward) Glyph.Next else Glyph.Previous,
        description = if (forward) "Next track" else "Previous track",
        onClick = if (forward) actions.next else actions.previous,
        size = diameter,
        container = Ghost,
        enabled = if (forward) track?.canSkipNext == true else track?.canSkipPrevious == true,
    )
}

@Composable
private fun LibraryButton(actions: PlayerActions, diameter: Dp, modifier: Modifier = Modifier) {
    RoundButton(Glyph.Library, "Browse your music", actions.library, modifier, size = diameter, container = Ghost)
}

/** The cover, with a soft light of its own colour around it. */
@Composable
private fun Cover(info: TrackInfo, side: Dp) {
    Box(
        Modifier
            .layout { measurable, constraints ->
                // Always square: smaller, not squashed, where a large system font leaves less height than planned.
                val edge = minOf(side.roundToPx(), constraints.maxWidth, constraints.maxHeight)
                val placeable = measurable.measure(Constraints.fixed(edge, edge))
                layout(edge, edge) { placeable.place(0, 0) }
            }
            .drawBehind {
                val radius = size.minDimension * 0.9f
                drawCircle(
                    Brush.radialGradient(listOf(info.glow.copy(alpha = 0.38f), Color.Transparent), center = center, radius = radius),
                    radius = radius,
                    center = center,
                )
            },
    ) {
        Artwork(info.artwork, side)
    }
}

/**
 * The volume as one control: a capsule whose left half turns it down and right
 * half up, with ten bars between them for the level, one bar for each tap.
 * In a right-to-left language the halves and the bars swap sides together.
 * [glow] gives the cover's colour for the bars.
 */
@Composable
private fun VolumeCapsule(
    level: Float?,
    onVolume: (Boolean) -> Unit,
    glow: () -> Color,
    modifier: Modifier = Modifier,
    height: Dp = 48.dp,
) {
    BoxWithConstraints(modifier.height(height).clip(CircleShape).background(Ghost)) {
        // Each end holds its sign; the bars need room of their own between the two.
        val signRoom = height * 0.64f
        val withMeter = maxWidth >= signRoom * 2 + 52.dp
        Row(Modifier.fillMaxSize()) {
            for (up in listOf(false, true)) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(role = Role.Button) { onVolume(up) }
                        .semantics { contentDescription = if (up) "Volume up" else "Volume down" }
                        .padding(horizontal = height * 0.3f),
                    contentAlignment = if (up) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    GlyphIcon(if (up) Glyph.Plus else Glyph.Minus, RideColors.OnSurface, Modifier.size(height * 0.34f))
                }
            }
        }
        if (withMeter) {
            VolumeMeter(level, glow, Modifier.fillMaxSize().padding(horizontal = signRoom + 6.dp, vertical = height * 0.28f))
        } else {
            // Too short for the bars: a hairline keeps the two halves apart.
            Box(Modifier.align(Alignment.Center).width(1.dp).fillMaxHeight(0.46f).background(RideColors.Outline))
        }
    }
}

/** The volume as ten bars, read out as a percentage whenever it changes. */
@Composable
private fun VolumeMeter(level: Float?, glow: () -> Color, modifier: Modifier) {
    val percent = level?.let { (it * 100).roundToInt() }
    LevelMeter(
        level,
        lerp(glow(), Color.White, 0.3f),
        modifier.semantics {
            liveRegion = LiveRegionMode.Polite
            // Playing on another device: the phone can pass changes on but can't read that level.
            contentDescription = if (percent != null) "Volume $percent percent" else "Volume"
        },
    )
}

/**
 * Ten thin bars rising left to right, lit up to [level] (0..1, or null for
 * none), like the signal bars of a phone. They keep their slim shape on any
 * width and sit in the middle of the room they are given. In a right-to-left
 * language they rise right to left, towards the "up" end of a mirrored row.
 */
@Composable
internal fun LevelMeter(level: Float?, lit: Color, modifier: Modifier = Modifier, unlit: Color = Color.White.copy(alpha = 0.16f)) {
    Canvas(modifier) {
        val bars = METER_BARS
        // Never wider than about a quarter of the shortest bar's height, so even that one reads as a bar.
        val barWidth = (size.width / (bars + (bars - 1) * 0.8f)).coerceIn(2.5.dp.toPx(), 4.5.dp.toPx())
        val gap = min(barWidth * 0.8f, (size.width - barWidth * bars) / (bars - 1)).coerceAtLeast(1f)
        val left = (size.width - barWidth * bars - gap * (bars - 1)) / 2f
        val round = CornerRadius(min(barWidth / 2f, 1.dp.toPx()))
        val litBars = litBars(level, bars)
        val mirrored = layoutDirection == LayoutDirection.Rtl
        for (i in 0 until bars) {
            val barHeight = size.height * (0.45f + 0.55f * i / (bars - 1))
            val x = left + i * (barWidth + gap)
            drawRoundRect(
                color = if (i < litBars) lit else unlit,
                topLeft = Offset(if (mirrored) size.width - x - barWidth else x, size.height - barHeight),
                size = Size(barWidth, barHeight),
                cornerRadius = round,
            )
        }
    }
}

private const val METER_BARS = 10

/**
 * How many of a meter's [bars] [level] lights (0 to 1, or null when unknown):
 * the nearest count, but at least one for any level above nothing, so a
 * quiet volume never looks like a muted one.
 */
internal fun litBars(level: Float?, bars: Int): Int =
    if (level == null || !(level > 0f)) 0 else (level * bars).roundToInt().coerceIn(1, bars)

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
            // On a narrow tile (three cells, or beside the settings button) the bar gives way to the percentage.
            LevelBar(level, Modifier.weight(1f, fill = false).width(96.dp), track = RideColors.Outline)
            Text(
                "$percent%",
                color = RideColors.OnSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = RideFonts.Display,
                maxLines = 1,
                softWrap = false,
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

/**
 * Title over artist, and [label] over both when given. With [onClick] the lot opens the
 * library; [hint] adds a small sign saying so. Where the height runs short (a low tile, or a
 * large system font) the label goes first and then the artist's line, each left out whole
 * rather than cut in half; the title keeps at least one line.
 */
@Composable
private fun TrackText(
    info: TrackInfo,
    modifier: Modifier,
    titleSize: TextUnit,
    artistSize: TextUnit,
    centered: Boolean = false,
    titleLines: Int = 1,
    onClick: (() -> Unit)? = null,
    hint: Boolean = false,
    label: String? = null,
) {
    val align = if (centered) TextAlign.Center else TextAlign.Start
    val tappable = if (onClick != null) {
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Browse your music", role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    Layout(
        content = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    info.title,
                    modifier = Modifier.weight(1f, fill = false),
                    color = RideColors.OnSurface,
                    fontSize = titleSize,
                    lineHeight = titleSize * TITLE_LINE,
                    fontFamily = RideFonts.Display,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = titleLines,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = align,
                )
                if (hint) {
                    Spacer(Modifier.width(6.dp))
                    GlyphIcon(Glyph.Library, RideColors.Muted, Modifier.size(14.dp))
                }
            }
            Text(
                info.artist,
                color = RideColors.Muted,
                fontSize = artistSize,
                fontFamily = RideFonts.Display,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = align,
            )
            if (label != null) ModuleLabel(label)
        },
        modifier = modifier.then(tappable),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val natural = loose.copy(maxHeight = Constraints.Infinity)
        val artist = measurables[1].measure(natural)
        val tag = measurables.getOrNull(2)?.measure(natural)
        // The artist shows only where the title still has a whole line above it. A two-line
        // title given less room than it wants keeps one line and ends it with an ellipsis.
        val titleLine = ceil(titleSize.toPx() * TITLE_LINE).toInt()
        val bounded = constraints.hasBoundedHeight
        val withArtist = !bounded || constraints.maxHeight - artist.height >= titleLine
        val title = measurables[0].measure(
            if (withArtist && bounded) loose.copy(maxHeight = constraints.maxHeight - artist.height) else loose,
        )
        var used = title.height + if (withArtist) artist.height else 0
        val tagGap = LABEL_GAP.roundToPx()
        val shownTag = tag?.takeIf { used + tagGap + it.height <= constraints.maxHeight }
        if (shownTag != null) used += tagGap + shownTag.height
        val shownArtist = artist.takeIf { withArtist }
        val boxWidth = constraints.constrainWidth(maxOf(title.width, shownArtist?.width ?: 0, shownTag?.width ?: 0))
        layout(boxWidth, constraints.constrainHeight(used)) {
            var y = 0
            for (part in listOfNotNull(shownTag, title, shownArtist)) {
                part.placeRelative(if (centered) (boxWidth - part.width) / 2 else 0, y)
                y += part.height + if (part === shownTag) tagGap else 0
            }
        }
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

/** How far into the song, as a line in the cover's colour, with the times under it when [times]. */
@Composable
private fun ProgressBar(info: TrackInfo, modifier: Modifier = Modifier, times: Boolean = true) {
    val track = info.track
    val position by produceState(track?.positionNow() ?: 0L, track) {
        while (track != null) {
            value = track.positionNow()
            if (track.isPaused) break
            delay(500)
        }
    }
    val duration = track?.durationMs ?: 0L
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    // Fills left to right in every language, like the track buttons, with the time played under
    // the start of the line and the time left under its end.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.fillMaxWidth().height(if (times) 5.dp else 3.dp)) {
                val round = CornerRadius(size.height / 2f)
                drawRoundRect(Color.White.copy(alpha = 0.14f), cornerRadius = round)
                if (fraction > 0f) {
                    drawRoundRect(info.glow, size = Size(max(size.width * fraction, size.height), size.height), cornerRadius = round)
                }
            }
            if (times && duration > 0) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TimeText(formatTime(position))
                    TimeText("−" + formatTime(duration - position))
                }
            }
        }
    }
}

@Composable
private fun TimeText(text: String) {
    Text(
        text,
        color = RideColors.Muted,
        fontSize = 12.sp,
        fontFamily = RideFonts.Display,
        fontWeight = FontWeight.Medium,
        style = TextStyle(fontFeatureSettings = "tnum"),
    )
}

private fun formatTime(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

/**
 * The cover's most vivid colour, brightened to glow on the dark tile; null for
 * a cover with hardly any colour, which then gets the app's own blue.
 */
private fun vividColorOf(bitmap: Bitmap): Color? = runCatching {
    // A cover held in graphics memory can't be read pixel by pixel.
    val readable = if (Build.VERSION.SDK_INT >= 26 && bitmap.config == Bitmap.Config.HARDWARE) {
        bitmap.copy(Bitmap.Config.ARGB_8888, false)
    } else {
        bitmap
    }
    val small = Bitmap.createScaledBitmap(readable, COLOUR_SAMPLE, COLOUR_SAMPLE, true)
    val pixels = IntArray(COLOUR_SAMPLE * COLOUR_SAMPLE)
    small.getPixels(pixels, 0, COLOUR_SAMPLE, 0, 0, COLOUR_SAMPLE, COLOUR_SAMPLE)
    // Every pixel votes for its band of hue, as strongly as it is colourful and bright.
    val weight = FloatArray(HUE_BANDS)
    val hueSum = FloatArray(HUE_BANDS)
    val hsv = FloatArray(3)
    for (pixel in pixels) {
        android.graphics.Color.colorToHSV(pixel, hsv)
        val score = hsv[1] * hsv[2]
        if (score < 0.15f) continue
        val band = (hsv[0] / (360f / HUE_BANDS)).toInt().coerceIn(0, HUE_BANDS - 1)
        weight[band] += score * score
        hueSum[band] += hsv[0] * score * score
    }
    val best = weight.indices.maxBy { weight[it] }
    if (weight[best] < MIN_COLOUR_VOTES) null else Color.hsv(hueSum[best] / weight[best], 0.70f, 1f)
}.getOrNull()

private const val COLOUR_SAMPLE = 16
private const val HUE_BANDS = 12
private const val MIN_COLOUR_VOTES = 2f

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
            .then(if (compact) Modifier.pillSides(PILL_COMPACT_PADDING, PILL_COMPACT_PADDING_MIN) else Modifier.padding(horizontal = 24.dp)),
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
            // Smaller rather than cut off where the pill is short of room (a small tile, a large system font).
            autoSize = TextAutoSize.StepBased(
                minFontSize = PILL_TEXT_MIN,
                maxFontSize = if (compact) PILL_COMPACT_TEXT.fontSize else 18.sp,
            ),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Side padding of [full], narrowed towards [least] on a pill given little width (a minimum
 * tile, or one beside the settings button), so the label keeps the room.
 */
private fun Modifier.pillSides(full: Dp, least: Dp): Modifier = layout { measurable, constraints ->
    val side = if (constraints.hasBoundedWidth) {
        (constraints.maxWidth / 8).coerceIn(least.roundToPx(), full.roundToPx())
    } else {
        full.roundToPx()
    }
    val placeable = measurable.measure(constraints.offset(horizontal = -side * 2))
    layout(constraints.constrainWidth(placeable.width + side * 2), placeable.height) {
        placeable.placeRelative(side, 0)
    }
}

/**
 * Every state that isn't "connected": what is wrong and the one thing to do
 * about it, beside a lit music badge. A wide, low tile sets the three side by
 * side; any other stacks them.
 */
@Composable
private fun Message(
    text: String,
    detail: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
    shortAction: String? = null,
) {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = maxHeight
        val badgeSide = (height * 0.42f).coerceIn(44.dp, 60.dp)
        // In a row only where the words still fit whole beside the button at their smallest:
        // a long label or a large system font would leave them a sliver, or nothing at all.
        val inRow = maxWidth >= MESSAGE_ROW_FROM && height < MESSAGE_ROW_BELOW && with(density) {
            val button = if (action == null) 0 else {
                val label = measurer.measure(action, style.merge(PILL_COMPACT_TEXT), maxLines = 1, softWrap = false)
                label.size.width + (PILL_COMPACT_PADDING * 2 + 16.dp).roundToPx()
            }
            val words = (maxWidth - 36.dp - badgeSide - 16.dp).roundToPx() - button
            words > 0 && !measurer.measure(
                text,
                style.merge(TextStyle(fontSize = MESSAGE_ROW_TEXT_MIN, lineHeight = 1.25.em, fontWeight = FontWeight.Medium)),
                maxLines = 3,
                constraints = Constraints(maxWidth = words),
            ).hasVisualOverflow
        }
        if (inRow) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                MusicBadge(badgeSide)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text,
                        color = RideColors.OnSurface,
                        // Up to three lines, smaller rather than cut off beside a long button.
                        autoSize = TextAutoSize.StepBased(minFontSize = MESSAGE_ROW_TEXT_MIN, maxFontSize = 16.sp, stepSize = 1.sp),
                        lineHeight = 1.25.em,
                        fontWeight = FontWeight.Medium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (detail != null && height >= 110.dp) {
                        Text(
                            detail,
                            Modifier.wholeOrNothing(),
                            color = RideColors.Muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (action != null) {
                    PillButton(action, null, onAction, container = RideColors.Accent, content = Color.Black, height = 48.dp)
                }
            }
            return@BoxWithConstraints
        }
        val tight = maxHeight < 190.dp || maxWidth < 260.dp
        val badge = maxHeight >= MESSAGE_BADGE_FROM && maxWidth >= 260.dp
        // A minimum tile (beside the settings button, say) has no room for a long label even shrunk.
        val actionLabel = if (shortAction != null && maxWidth < MESSAGE_SHORT_ACTION_BELOW) shortAction else action
        Column(
            Modifier.fillMaxSize().padding(horizontal = if (tight) 10.dp else 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (tight) 8.dp else 10.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // With room to spare, the badge says at a glance what this space is for.
            if (badge) {
                MusicBadge(68.dp)
                Spacer(Modifier.height(6.dp))
            }
            // The words take the room the button leaves, so a large system font shortens them
            // instead of squashing the button.
            Column(Modifier.weight(1f, fill = false), horizontalAlignment = Alignment.CenterHorizontally) {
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
                        Modifier.wholeOrNothing().padding(top = 10.dp),
                        color = RideColors.Muted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (action != null) {
                PillButton(
                    actionLabel ?: action, null, onAction,
                    container = RideColors.Accent, content = Color.Black, height = if (tight) 44.dp else 56.dp,
                )
            }
        }
    }
}

/** Shows the element only where the room it is given holds it whole; otherwise it takes no room at all. */
private fun Modifier.wholeOrNothing(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
    if (placeable.height > constraints.maxHeight) {
        layout(0, 0) {}
    } else {
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }
}

/** A music note on a disc that runs from the app's blue to violet, glowing softly. */
@Composable
private fun MusicBadge(side: Dp) {
    Box(
        Modifier
            .size(side)
            .drawBehind {
                val radius = size.minDimension * 0.95f
                drawCircle(
                    Brush.radialGradient(listOf(BADGE_VIOLET.copy(alpha = 0.35f), Color.Transparent), center = center, radius = radius),
                    radius = radius,
                    center = center,
                )
            }
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(RideColors.Accent, BADGE_VIOLET))),
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(Glyph.Note, Color.White, Modifier.size(side * 0.46f))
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
