package com.example.myapplication

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import com.example.myapplication.core.LocationHub
import com.example.myapplication.core.RideKeeper
import com.example.myapplication.core.RideServices
import com.example.myapplication.layout.LayoutStore
import com.example.myapplication.modules.instruments.pauseRunningRide
import com.example.myapplication.modules.instruments.resumeFuelCount
import com.example.myapplication.modules.instruments.resumeRunningRide
import com.example.myapplication.modules.nav.openSharedPlace
import com.example.myapplication.spotify.SpotifyController
import com.example.myapplication.ui.RideRoot
import com.example.myapplication.ui.RideTheme
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre

class MainActivity : ComponentActivity() {

    private val spotify = SpotifyController()
    private lateinit var services: RideServices

    /** Between onStart and onStop: the only time Android lets the app start [RideKeeper]. */
    private var visible = false

    /** Back on the dashboard itself: sends the app behind, as Home does (see onCreate). */
    private lateinit var leaveRunning: OnBackPressedCallback

    // Spotify's own "allow this app" screen. Remote control only works once the
    // rider has agreed there; afterwards Spotify remembers the answer.
    private val spotifyPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val response = AuthorizationClient.getResponse(result.resultCode, result.data)
            when (response.type) {
                AuthorizationResponse.Type.CODE, AuthorizationResponse.Type.TOKEN -> spotify.connect(this, interactive = true)
                // The rider said no: the tile keeps its button, to change their mind later.
                AuthorizationResponse.Type.ERROR -> if (response.error != ACCESS_DENIED) {
                    spotify.reportProblem("Spotify couldn't give this app permission.", response.error)
                }
                else -> Unit // closed without answering: the button stays, to try again
            }
        }

    // Android 13 and later hide the "recording your ride" or "navigating" notification until
    // the rider allows notifications. Either answer stands: the ride and route carry on regardless.
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /**
     * Asks once, at the moment it makes sense: the first time a ride or route starts that
     * will carry on out of sight. A rider who says no is not asked again.
     */
    private fun askForNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val prefs = getSharedPreferences(PROMPT_PREFS, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_ASKED_NOTIFICATIONS, false)) return
        prefs.edit { putBoolean(KEY_ASKED_NOTIFICATIONS, true) }
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun askSpotifyPermission() {
        val request = AuthorizationRequest.Builder(
            BuildConfig.SPOTIFY_CLIENT_ID,
            AuthorizationResponse.Type.CODE,
            BuildConfig.SPOTIFY_REDIRECT_URI,
        ).setScopes(arrayOf(SCOPE_REMOTE_CONTROL)).build()
        spotifyPermission.launch(AuthorizationClient.createLoginActivityIntent(this, request))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        // The phone is mounted and glanced at, not held: never let it sleep.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // The phone's volume keys change the music while the dashboard is up, even between songs.
        volumeControlStream = AudioManager.STREAM_MUSIC

        // Must run before any MapView is created.
        MapLibre.getInstance(applicationContext)

        services = RideServices(
            appContext = applicationContext,
            lifecycleOwner = this,
            settings = Settings(applicationContext),
            location = LocationHub(applicationContext),
            spotify = spotify,
            connectSpotify = { spotify.connect(this, interactive = true) },
            askSpotifyPermission = ::askSpotifyPermission,
        )
        val layouts = LayoutStore(applicationContext)

        // A ride left running when the app last closed carries on recording, whatever is on screen.
        resumeRunningRide(services)
        resumeFuelCount(services)

        // Back on the dashboard itself leaves the app running behind, as Home does, rather than
        // closing it mid-ride; Back inside the app (panels, pages, the editor) still goes back.
        // Android 12 and later do this by themselves only for an app opened from the home screen
        // or Recents. Opened any other way (the Play Store's Open button, another app, an
        // automation), Back there closes it, ending the route and pausing the ride. So while
        // either is under way the app sees to it itself; otherwise Android's own animation plays.
        leaveRunning = onBackPressedDispatcher.addCallback(this, enabled = Build.VERSION.SDK_INT < 31) {
            moveTaskToBack(true)
        }
        lifecycleScope.launch {
            services.backgroundWork.collect { work -> onBackgroundWork(work) }
        }

        setContent {
            RideTheme {
                RideRoot(services, layouts)
            }
        }

        // Opened by a share or a map link. Not again when Android rebuilds the activity.
        if (savedInstanceState == null) openShared(intent)
    }

    // The activity is single-task: with RideDeck already open, a share arrives here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openShared(intent)
    }

    /**
     * A place shared from another app (Google Maps' Share button, a WhatsApp location) or a
     * map link opened with RideDeck (geo:, Google Maps): see the intent filters in the manifest.
     */
    private fun openShared(intent: Intent?) {
        intent ?: return
        // Reopened from Recents, Android hands back the intent the app was first started with.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val text = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
                intent.getStringExtra(Intent.EXTRA_SUBJECT),
            ).joinToString("\n")
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        }
        if (text.isNullOrBlank()) return
        openSharedPlace(services, text.take(MAX_SHARED_LENGTH))
    }

    override fun onStart() {
        super.onStart()
        visible = true
        spotify.connect(this)
        services.location.start()
    }

    override fun onResume() {
        super.onResume()
        services.location.refreshPermission() // may have changed in system settings
        // Also after a permission prompt: a ride started before location was allowed couldn't
        // start RideKeeper then, and can now.
        onBackgroundWork(services.backgroundWork.value)
    }

    override fun onStop() {
        super.onStop()
        visible = false
        spotify.disconnect()
        // A ride being recorded or a route being followed keeps GPS on; anything else lets it rest.
        if (services.backgroundWork.value.isEmpty()) services.location.stop()
    }

    override fun onDestroy() {
        // Closing for good (swiped away from Recents): nothing will record what happens next, so a
        // running ride is paused rather than left to count hours it never saw.
        if (!isChangingConfigurations) pauseRunningRide(services)
        RideKeeper.stop(this)
        // GPS may have been kept on for background work; this activity's hub must not outlive it.
        services.location.stop()
        services.close()
        super.onDestroy()
    }

    /**
     * Keeps [RideKeeper] in step with what has to carry on out of sight. Android only lets it
     * start while the app is on screen, which is where every ride and route begins; out of
     * sight its notification can still change, and it can stop.
     */
    private fun onBackgroundWork(work: Map<String, String>) {
        if (Build.VERSION.SDK_INT >= 31) leaveRunning.isEnabled = work.isNotEmpty()
        if (work.isEmpty()) {
            RideKeeper.stop(this)
            if (!visible) services.location.stop()
            return
        }
        val text = work.values.joinToString(" · ")
        if (visible) {
            RideKeeper.start(this, text)
            askForNotificationsOnce()
        } else {
            RideKeeper.update(this, text)
        }
    }

    private companion object {
        /** The one Spotify permission this app asks for: controlling playback on this phone. */
        const val SCOPE_REMOTE_CONTROL = "app-remote-control"

        /** The error Spotify's sign-in returns when the rider declines. */
        const val ACCESS_DENIED = "access_denied"

        /** More than any place share needs; a whole shared page of text is cut to this. */
        const val MAX_SHARED_LENGTH = 2_000

        const val PROMPT_PREFS = "ride_prompts"
        const val KEY_ASKED_NOTIFICATIONS = "asked_notifications"
    }
}
