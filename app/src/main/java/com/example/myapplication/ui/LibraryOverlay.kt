package com.example.myapplication.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.spotify.SpotifyController
import com.example.myapplication.spotify.SpotifyStatus
import com.spotify.protocol.types.ListItem
import kotlinx.coroutines.delay

private sealed interface Listing {
    data object Loading : Listing

    /** [items] so far out of [total]; [more] is how fetching the next page is going. */
    data class Loaded(val items: List<ListItem>, val total: Int, val more: More = More.IDLE) : Listing
    data class Failed(val reason: String?) : Listing
}

private enum class More { IDLE, LOADING, FAILED }

/** Spotify sometimes never answers a request (it was closed, or the connection dropped). */
private const val LOAD_PATIENCE_MS = 15_000L

/**
 * Full-screen browser for the rider's Spotify music: playlists, recents and
 * whatever else Spotify offers. It covers the map on purpose, so rows can be
 * big enough to hit with a gloved thumb, and closes itself once something plays.
 */
@Composable
fun LibraryOverlay(
    spotify: SpotifyController,
    onClose: () -> Unit,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Folders opened so far; empty means the top level.
    val path = remember { mutableStateListOf<ListItem>() }
    val parent = path.lastOrNull()
    var listing by remember { mutableStateOf<Listing>(Listing.Loading) }
    var reload by remember { mutableIntStateOf(0) }
    // Every request goes through the connection to Spotify, which drops whenever the app
    // leaves the screen (a call, a message, the power button). A list not yet loaded loads
    // once it is back; one already loaded is kept, with the pages shown so far and the place
    // in them, since its entries still play and open over the next connection.
    val connected = spotify.status == SpotifyStatus.Connected
    // Each folder starts at its top; the same folder keeps its place through a dropped connection.
    val listState = remember(parent) { LazyListState() }

    fun goUp() {
        if (path.isEmpty()) onClose() else path.removeAt(path.lastIndex)
    }
    BackHandler(onBack = ::goUp)

    // Bumped whenever a list starts loading afresh, so answers for an older one are dropped.
    val generation = remember { intArrayOf(0) }
    // A new folder, or "Try again", starts the list over.
    DisposableEffect(parent, reload) {
        generation[0]++
        listing = Listing.Loading
        onDispose { generation[0]++ }
    }
    // Runs after the one above, so it sees the list it has just started over.
    DisposableEffect(parent, reload, connected) {
        if (connected && listing !is Listing.Loaded) {
            val mine = ++generation[0]
            listing = Listing.Loading
            spotify.loadLibrary(parent) { result ->
                if (generation[0] == mine) {
                    listing = result.fold(
                        { Listing.Loaded(it.items, it.total) },
                        { Listing.Failed(spotify.describeLoadError(it)) },
                    )
                }
            }
        }
        onDispose { }
    }
    LaunchedEffect(listing, connected) {
        val waiting = listing
        // The next page waits as long as a whole list, and then can be asked for again.
        val waitingForMore = waiting is Listing.Loaded && waiting.more == More.LOADING
        if (connected && (waiting == Listing.Loading || waitingForMore)) {
            delay(LOAD_PATIENCE_MS)
            if (listing === waiting) {
                listing = if (waiting is Listing.Loaded) {
                    waiting.copy(more = More.FAILED)
                } else {
                    Listing.Failed("Spotify didn't answer.")
                }
            }
        }
    }

    fun loadMore() {
        // The list as it is now: a second tap that comes before the screen has caught up must
        // not ask for the same page again, which would list it twice and skip the one after.
        val loaded = listing as? Listing.Loaded ?: return
        if (loaded.more == More.LOADING) return
        // Each try gets its own number, so an earlier one that gave up waiting can't add its page too.
        val mine = ++generation[0]
        listing = loaded.copy(more = More.LOADING)
        spotify.loadLibrary(parent, offset = loaded.items.size) { result ->
            if (generation[0] != mine) return@loadLibrary
            val now = listing as? Listing.Loaded ?: return@loadLibrary
            listing = result.fold(
                { page -> now.copy(items = now.items + page.items, total = page.total, more = More.IDLE) },
                { now.copy(more = More.FAILED) },
            )
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(RideColors.Background)
            // Swallow every touch, so nothing reaches the map hidden underneath.
            .pointerInput(Unit) {}
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (path.isNotEmpty()) RoundButton(Glyph.Back, "Back", ::goUp)
            Text(
                parent?.title?.takeIf { it.isNotBlank() } ?: "Your music",
                color = RideColors.OnSurface,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = if (path.isEmpty()) 8.dp else 0.dp),
            )
            RoundButton(Glyph.Close, "Close", onClose)
        }

        val state = listing
        val connecting = spotify.status == SpotifyStatus.Connecting
        when {
            // Kept on show while the connection is away, faded and still until it is back.
            state is Listing.Loaded -> {
                if (!connected) ReconnectBanner(connecting, onReconnect)
                if (state.items.isEmpty()) {
                    Centered("Nothing here.")
                } else {
                    LazyColumn(Modifier.fillMaxSize().alpha(if (connected) 1f else 0.45f), state = listState) {
                        items(state.items) { item ->
                            LibraryRow(
                                item = item,
                                spotify = spotify,
                                enabled = connected,
                                onOpen = { path.add(item) },
                                onPlay = { if (spotify.play(item)) onClose() },
                            )
                        }
                        // Spotify hands out long lists a page at a time.
                        if (state.items.size < state.total) {
                            item {
                                MoreRow(state.more, shown = state.items.size, total = state.total, enabled = connected) { loadMore() }
                            }
                        }
                    }
                }
            }
            !connected -> Centered(
                text = if (connecting) "Connecting to Spotify…" else "Spotify isn't connected.",
                action = if (connecting) null else "Reconnect",
                onAction = onReconnect,
            )
            state == Listing.Loading -> Centered("Loading…")
            state is Listing.Failed -> Centered(
                text = "Couldn't load this list.",
                detail = state.reason,
                action = "Try again",
                onAction = { reload++ },
            )
        }
    }
}

@Composable
private fun LibraryRow(
    item: ListItem,
    spotify: SpotifyController,
    enabled: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    val thumbnail by produceState<Bitmap?>(null, item.imageUri?.raw) {
        spotify.loadThumbnail(item.imageUri) { value = it }
    }
    // Something that can neither play nor open (a song not available here) is shown, but faded.
    val usable = item.playable || item.hasChildren
    Row(
        Modifier
            .fillMaxWidth()
            // Tapping plays when Spotify says it can; otherwise it opens the folder. Without a
            // connection neither would work, and opening a folder would lose the list behind it.
            .clickable(enabled = usable && enabled, onClick = if (item.playable) onPlay else onOpen)
            .alpha(if (usable) 1f else 0.4f)
            .heightIn(min = 80.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when {
            // The two entries this app adds have no cover of their own: give them a badge each.
            spotify.isLikedSongs(item) && thumbnail == null -> Badge(Glyph.Heart, RideColors.Accent, Color.White)
            spotify.isYourLibrary(item) -> Badge(Glyph.Library, RideColors.SurfaceHigh, RideColors.Accent)
            else -> Artwork(thumbnail, 60.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(
                item.title.orEmpty(),
                color = RideColors.OnSurface,
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = item.subtitle
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    color = RideColors.Muted,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when {
            // Playable folders (a playlist, an album) get a separate way in.
            item.playable && item.hasChildren ->
                RoundButton(Glyph.Forward, "Open ${item.title.orEmpty()}", onOpen, size = 52.dp, enabled = enabled)
            item.hasChildren ->
                GlyphIcon(Glyph.Forward, RideColors.Muted, Modifier.size(24.dp))
        }
    }
}

/** A cover-sized square with one symbol on it, for an entry that has no picture. */
@Composable
private fun Badge(glyph: Glyph, container: Color, tint: Color) {
    Box(
        Modifier.size(60.dp).clip(RoundedCornerShape(10.dp)).background(container),
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, tint, Modifier.size(28.dp))
    }
}

/**
 * A slim strip over a list kept on show while the connection to Spotify is away: it says so,
 * and when Spotify isn't already on its way back, the whole strip asks it again.
 */
@Composable
private fun ReconnectBanner(connecting: Boolean, onReconnect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(RideColors.SurfaceHigh)
            .clickable(enabled = !connecting, onClick = onReconnect)
            .heightIn(min = 52.dp)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (connecting) "Reconnecting to Spotify…" else "Spotify isn't connected.",
            color = RideColors.Muted,
            fontSize = 15.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!connecting) {
            Text("Reconnect", color = RideColors.Accent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** The row at the end of a long list that fetches its next page. */
@Composable
private fun MoreRow(more: More, shown: Int, total: Int, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled && more != More.LOADING, onClick = onClick)
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            when (more) {
                More.LOADING -> "Loading…"
                More.FAILED -> "Couldn't load more. Tap to try again"
                More.IDLE -> "Show more ($shown of $total)"
            },
            color = if (more == More.FAILED) RideColors.Warn else RideColors.Accent,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun Centered(text: String, detail: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text, color = RideColors.OnSurface, fontSize = 18.sp, textAlign = TextAlign.Center)
            if (!detail.isNullOrBlank()) {
                Text(detail, color = RideColors.Muted, fontSize = 14.sp, textAlign = TextAlign.Center, maxLines = 3)
            }
            if (action != null) {
                PillButton(action, null, onAction, container = RideColors.Accent, content = Color.Black)
            }
        }
    }
}
