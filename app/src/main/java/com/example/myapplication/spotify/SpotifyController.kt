package com.example.myapplication.spotify

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.myapplication.BuildConfig
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.ContentApi
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.android.appremote.api.error.AuthenticationFailedException
import com.spotify.android.appremote.api.error.CouldNotFindSpotifyApp
import com.spotify.android.appremote.api.error.NotLoggedInException
import com.spotify.android.appremote.api.error.OfflineModeException
import com.spotify.android.appremote.api.error.SpotifyConnectionTerminatedException
import com.spotify.android.appremote.api.error.SpotifyDisconnectedException
import com.spotify.android.appremote.api.error.UnsupportedFeatureVersionException
import com.spotify.android.appremote.api.error.UserNotAuthorizedException
import com.spotify.protocol.client.CallResult
import com.spotify.protocol.client.Subscription
import com.spotify.protocol.types.Image
import com.spotify.protocol.types.ImageUri
import com.spotify.protocol.types.ListItem
import com.spotify.protocol.types.PlayerState
import org.json.JSONObject

sealed interface SpotifyStatus {
    data object Disconnected : SpotifyStatus
    data object Connecting : SpotifyStatus
    data object Connected : SpotifyStatus
    data object NotInstalled : SpotifyStatus

    /** The rider hasn't yet told Spotify that this app may control it. */
    data object NeedsPermission : SpotifyStatus

    /** Spotify is installed but nobody is logged in to it (or it was never opened). */
    data object NotLoggedIn : SpotifyStatus

    /**
     * [message] is for the rider; [detail] is the raw error, for debugging. [openSpotifyMayHelp]
     * marks a failure to reach Spotify at all: some phones (MIUI, ColorOS and others) won't let
     * another app wake Spotify, and opening it by hand is then the only way through.
     */
    data class Problem(val message: String, val detail: String?, val openSpotifyMayHelp: Boolean = false) : SpotifyStatus
}

/** Part of a list from Spotify: [items], out of [total] in the whole list. */
class LibraryPage(val items: List<ListItem>, val total: Int)

data class NowPlaying(
    val uri: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val isPaused: Boolean,
    val canSkipNext: Boolean,
    val canSkipPrevious: Boolean,
    private val positionMs: Long,
    private val positionTakenAt: Long,
    private val speed: Float,
) {
    /** Spotify only reports position on changes, so extrapolate between reports. */
    fun positionNow(): Long {
        val elapsed = if (isPaused) 0L else ((SystemClock.elapsedRealtime() - positionTakenAt) * speed).toLong()
        return (positionMs + elapsed).coerceIn(0L, durationMs.coerceAtLeast(0L))
    }
}

/**
 * Remote control for the Spotify app installed on this phone (Spotify's
 * "App Remote" SDK). Playback itself happens in the Spotify app; this class
 * only sends commands and mirrors what is playing. All callbacks from the
 * SDK arrive on the main thread, so the Compose state here is written there.
 */
class SpotifyController {

    var status: SpotifyStatus by mutableStateOf(SpotifyStatus.Disconnected)
        private set
    var nowPlaying: NowPlaying? by mutableStateOf(null)
        private set
    var artwork: Bitmap? by mutableStateOf(null)
        private set

    /** Short-lived message when a command fails (for example a free-tier limit). */
    var notice: String? by mutableStateOf(null)
        private set

    /**
     * Goes up by one with every attempt to connect. A new attempt leaves [status] at Connecting,
     * so this is what tells the tile that "Try again" has started one afresh.
     */
    var attempt: Int by mutableIntStateOf(0)
        private set

    private var remote: SpotifyAppRemote? = null
    private var subscription: Subscription<PlayerState>? = null
    private var artworkKey: String? = null

    /** The cover key whose picture [artwork] holds now; it lags [artworkKey] while a new cover loads. */
    private var artworkFor: String? = null
    private var foreground = false

    /** When the attempt now under way began, on the SystemClock.elapsedRealtime clock. */
    private var connectingSince = 0L

    /** How long the current attempt has been waiting for Spotify; 0 when there is none. */
    fun connectingForMs(): Long =
        if (status == SpotifyStatus.Connecting) SystemClock.elapsedRealtime() - connectingSince else 0L

    /**
     * Connects to the Spotify app. Pass the activity, so Spotify can show its own screens.
     *
     * [interactive] is for a tap by the rider: only then may Spotify put its permission
     * screen over the dashboard, and a stalled attempt is always started over. The
     * automatic call from Activity.onStart passes false, so coming back to the app
     * never throws that screen up again after the rider has turned it down.
     */
    fun connect(context: Context, interactive: Boolean = false) {
        foreground = true
        if (status == SpotifyStatus.Connected) return
        // Spotify can fail to answer at all (closed half-way through, say): an attempt that has
        // waited this long is given up on and a new one made, which drops the old one's answers.
        if (status == SpotifyStatus.Connecting && !interactive && connectingForMs() < CONNECT_PATIENCE_MS) return
        if (!interactive && status == SpotifyStatus.NeedsPermission) return
        if (!SpotifyAppRemote.isSpotifyInstalled(context)) {
            status = SpotifyStatus.NotInstalled
            return
        }
        status = SpotifyStatus.Connecting
        connectingSince = SystemClock.elapsedRealtime()
        val thisAttempt = ++attempt
        val params = ConnectionParams.Builder(BuildConfig.SPOTIFY_CLIENT_ID)
            .setRedirectUri(BuildConfig.SPOTIFY_REDIRECT_URI)
            .showAuthView(interactive)
            .build()
        SpotifyAppRemote.connect(context, params, object : Connector.ConnectionListener {
            override fun onConnected(appRemote: SpotifyAppRemote) {
                // The SDK calls this again on every account status Spotify reports over the same
                // connection. It is set up already; subscribing again would deliver every update twice.
                if (appRemote === remote) return
                if (thisAttempt != attempt || !foreground) {
                    // Finished while we were in the background (typically behind
                    // Spotify's consent screen). Drop it; onStart reconnects.
                    SpotifyAppRemote.disconnect(appRemote)
                    if (thisAttempt == attempt) status = SpotifyStatus.Disconnected
                    return
                }
                remote = appRemote
                status = SpotifyStatus.Connected
                subscription = appRemote.playerApi.subscribeToPlayerState().setEventCallback(::onPlayerState)
            }

            // Also called later if an established connection is lost.
            override fun onFailure(error: Throwable) {
                if (thisAttempt != attempt) return
                release()
                status = describe(error)
            }
        })
    }

    /**
     * Call from Activity.onStop. An attempt that is still connecting is left
     * to finish, because Spotify's consent screen stops our activity while the
     * rider is answering it.
     */
    fun disconnect() {
        foreground = false
        if (status != SpotifyStatus.Connected) return
        release()
        status = SpotifyStatus.Disconnected
    }

    private fun release() {
        subscription?.cancel()
        subscription = null
        remote?.let(SpotifyAppRemote::disconnect)
        remote = null
        // A cover asked for over this connection may never arrive: ask again over the next one.
        artworkKey = null
    }

    private fun onPlayerState(state: PlayerState) {
        val track = state.track
        val uri = track?.uri
        if (track == null || uri == null) {
            nowPlaying = null
            artwork = null
            artworkFor = null
            artworkKey = null
            return
        }
        nowPlaying = NowPlaying(
            uri = uri,
            title = track.name.orEmpty(),
            artist = track.artist?.name.orEmpty(),
            durationMs = track.duration,
            isPaused = state.isPaused,
            canSkipNext = state.playbackRestrictions?.canSkipNext ?: true,
            canSkipPrevious = state.playbackRestrictions?.canSkipPrev ?: true,
            positionMs = state.playbackPosition,
            positionTakenAt = SystemClock.elapsedRealtime(),
            speed = state.playbackSpeed,
        )
        val imageUri = track.imageUri
        val key = imageUri?.raw
        if (key == artworkKey) return
        artworkKey = key
        if (imageUri == null || key.isNullOrEmpty()) {
            artwork = null
            artworkFor = null
            return
        }
        // The previous song's cover stays up while this one loads, which on a good connection is a
        // moment: clearing it at once would flash the placeholder and send the tile's colour to blue
        // and back on every track. A cover that is slow to come is given up on after a while.
        mainHandler.postDelayed({
            if (artworkKey == key && artworkFor != key) {
                artwork = null
                artworkFor = null
            }
        }, ARTWORK_PATIENCE_MS)
        remote?.imagesApi?.getImage(imageUri, Image.Dimension.LARGE)
            ?.setResultCallback { bitmap ->
                if (artworkKey == key) {
                    artwork = bitmap
                    artworkFor = key
                }
            }
            ?.setErrorCallback {
                if (artworkKey == key) {
                    // Better no cover than the previous song's. Forgetting the key has the next
                    // update for this song (pause, seek) ask again, so a bad moment of coverage
                    // doesn't cost the cover for the rest of the song.
                    artwork = null
                    artworkFor = null
                    artworkKey = null
                }
            }
    }

    fun togglePlayback() {
        val api = remote?.playerApi ?: return
        val playing = nowPlaying?.isPaused == false
        (if (playing) api.pause() else api.resume()).orNotice("Couldn't change playback")
    }

    fun skipNext() {
        remote?.playerApi?.skipNext()?.orNotice("Couldn't skip")
    }

    fun skipPrevious() {
        remote?.playerApi?.skipPrevious()?.orNotice("Couldn't go back")
    }

    /**
     * Lists what Spotify offers to browse: the top level when [parent] is null,
     * otherwise the contents of [parent]. This is the same catalogue Spotify
     * gives car displays, and it needs no Web API access.
     */
    fun loadLibrary(parent: ListItem?, offset: Int = 0, onResult: (Result<LibraryPage>) -> Unit) {
        val api = remote?.contentApi
        if (api == null) {
            onResult(Result.failure(IllegalStateException("Spotify isn't connected.")))
            return
        }
        if (parent == null) {
            loadTopLevel(api, onResult)
            return
        }
        api.getChildrenOfItem(parent, LIBRARY_PAGE_SIZE, offset).setResultCallback { page ->
            val items = page.items?.toList().orEmpty()
            if (parent.id == YOUR_LIBRARY_ID) items.firstOrNull(::isLikedSongs)?.let { likedSongs = it }
            // A folder says how much more there is.
            onResult(Result.success(LibraryPage(items, maxOf(page.total, offset + items.size))))
        }.setErrorCallback { error -> onResult(Result.failure(error)) }
    }

    /** The rider's Liked Songs, once Spotify has listed them inside [YOUR_LIBRARY_ID]. */
    private var likedSongs: ListItem? = null

    /**
     * Spotify's top level is all suggestions ("Jump back in", "Made for you"): it
     * leaves out the rider's own library, Liked Songs included. Spotify still
     * answers for the library by its id, so it is added here by hand, with Liked
     * Songs pinned above it as soon as Spotify has named them. Both lists are
     * asked for at once; the library gets a short while to answer, so a slow
     * answer never holds up the rest.
     */
    private fun loadTopLevel(api: ContentApi, onResult: (Result<LibraryPage>) -> Unit) {
        var home: Result<List<ListItem>>? = null
        var libraryAnswered = false
        var libraryFound = false
        var waitedEnough = false
        var delivered = false

        fun deliver() {
            val homeResult = home ?: return
            if (delivered || !(libraryAnswered || waitedEnough)) return
            val homeItems = homeResult.getOrNull()
            // Without suggestions, the library alone is still worth showing, but only once it has answered.
            if (homeItems == null && !libraryFound) {
                delivered = true
                onResult(Result.failure(homeResult.exceptionOrNull() ?: IllegalStateException()))
                return
            }
            delivered = true
            val items = buildList {
                likedSongs?.let(::add)
                if (homeItems.orEmpty().none { it.id == YOUR_LIBRARY_ID || it.id == OLD_LIBRARY_ID }) add(yourLibrary)
                addAll(homeItems.orEmpty().filterNot(::isLikedSongs))
            }
            onResult(Result.success(LibraryPage(items, items.size)))
        }

        api.getRecommendedContentItems(ContentApi.ContentType.DEFAULT)
            .setResultCallback { page ->
                home = Result.success(page.items?.toList().orEmpty())
                deliver()
            }
            .setErrorCallback { error ->
                home = Result.failure(error)
                deliver()
            }
        api.getChildrenOfItem(yourLibrary, LIBRARY_PAGE_SIZE, 0)
            .setResultCallback { page ->
                libraryAnswered = true
                libraryFound = true
                page.items?.firstOrNull(::isLikedSongs)?.let { likedSongs = it }
                deliver()
            }
            .setErrorCallback {
                libraryAnswered = true
                deliver()
            }
        mainHandler.postDelayed({
            waitedEnough = true
            deliver()
        }, LIBRARY_PATIENCE_MS)
    }

    /** True for the rider's Liked Songs, which Spotify lists inside the library as a collection. */
    fun isLikedSongs(item: ListItem): Boolean {
        val uri = item.uri.orEmpty()
        return uri.endsWith(":collection") || ":collection:" in uri ||
            item.title.orEmpty().equals("Liked Songs", ignoreCase = true)
    }

    /** True for the library entry this app adds to Spotify's top level. */
    fun isYourLibrary(item: ListItem): Boolean = item.id == YOUR_LIBRARY_ID || item.id == OLD_LIBRARY_ID

    private val mainHandler = Handler(Looper.getMainLooper())

    private val yourLibrary = ListItem(YOUR_LIBRARY_ID, YOUR_LIBRARY_ID, null, "Your Library", "Liked Songs, playlists, artists", false, true)

    /** Plays [item]. Returns false, with a notice for the rider, when Spotify isn't connected. */
    fun play(item: ListItem): Boolean {
        val api = remote?.contentApi
        if (api == null) {
            notice = "Spotify isn't connected right now."
            return false
        }
        api.playContentItem(item).orNotice("Couldn't play \"${item.title}\"")
        return true
    }

    fun loadThumbnail(imageUri: ImageUri?, onResult: (Bitmap) -> Unit) {
        if (imageUri == null || imageUri.raw.isNullOrEmpty()) return
        remote?.imagesApi?.getImage(imageUri, Image.Dimension.THUMBNAIL)?.setResultCallback(onResult)
    }

    /** For failures found outside this class, such as a refused permission request. */
    fun reportProblem(message: String, detail: String?) {
        // An attempt under way will say for itself how it went.
        if (status != SpotifyStatus.Connected && status != SpotifyStatus.Connecting) {
            status = SpotifyStatus.Problem(message, detail)
        }
    }

    fun clearNotice() {
        notice = null
    }

    /** Shows [message] in the music tile for a few seconds, for a problem found outside this class. */
    fun tell(message: String) {
        notice = message
    }

    private fun <T> CallResult<T>.orNotice(what: String) {
        setErrorCallback { error ->
            notice = readable(error)?.let { "$what: $it" } ?: what
        }
    }

    /**
     * The error's own words when they are fit to show. Spotify sometimes hands over
     * the raw JSON of its answer: then only its "message", if it has one.
     */
    private fun readable(error: Throwable): String? {
        val raw = error.message?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val text = if (raw.startsWith("{")) {
            runCatching { JSONObject(raw).optString("message") }.getOrNull()
        } else {
            raw
        }
        return text?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_ERROR_TEXT)
    }

    private fun describe(error: Throwable): SpotifyStatus = when (error) {
        is CouldNotFindSpotifyApp -> SpotifyStatus.NotInstalled
        is NotLoggedInException -> SpotifyStatus.NotLoggedIn
        is UserNotAuthorizedException -> SpotifyStatus.NeedsPermission
        is AuthenticationFailedException ->
            problem("Spotify sign-in failed. Check the Client ID and redirect URI in the dashboard.", error)
        is OfflineModeException ->
            problem("Spotify is in offline mode. Turn it off in Spotify's settings.", error)
        is UnsupportedFeatureVersionException ->
            problem("This Spotify version is too old. Update the Spotify app.", error)
        is SpotifyConnectionTerminatedException, is SpotifyDisconnectedException ->
            problem("Lost the connection to Spotify.", error, openSpotifyMayHelp = true)
        else -> problem("Couldn't connect to Spotify.", error, openSpotifyMayHelp = true)
    }

    private fun problem(message: String, error: Throwable, openSpotifyMayHelp: Boolean = false) =
        SpotifyStatus.Problem(message, readable(error), openSpotifyMayHelp)

    /** Why a list from Spotify failed to load, in words fit to show; null when there are none. */
    fun describeLoadError(error: Throwable): String? = readable(error)

    companion object {
        /** How long to wait for Spotify to answer before offering to try again. */
        const val CONNECT_PATIENCE_MS = 15_000L

        private const val LIBRARY_PAGE_SIZE = 50
        private const val MAX_ERROR_TEXT = 120

        /**
         * The id Spotify gives the rider's library in the catalogue it offers car displays.
         * Its top level stopped listing it, but still opens it when asked by this id.
         */
        private const val YOUR_LIBRARY_ID = "com.spotify.your-library"

        /** The same library under the name older Spotify versions use. */
        private const val OLD_LIBRARY_ID = "com.spotify.your-music"

        /** How long the top level waits for the library to answer before showing without it. */
        private const val LIBRARY_PATIENCE_MS = 2_500L

        /** How long the previous song's cover may stand in for a new one that is slow to load. */
        private const val ARTWORK_PATIENCE_MS = 1_500L
    }
}
