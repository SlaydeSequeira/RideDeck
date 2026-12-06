package com.example.myapplication.core

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.example.myapplication.Settings
import com.example.myapplication.modules.nav.createNavigation
import com.example.myapplication.spotify.SpotifyController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Lets a module put something over the whole screen, such as a search page.
 * A dashboard tile is too small for that kind of thing. One overlay at a time.
 */
class OverlayHost {
    var content: (@Composable () -> Unit)? by mutableStateOf(null)
        private set

    /** Shows [content] full screen, replacing any overlay already up. It must draw its own background. */
    fun show(content: @Composable () -> Unit) {
        this.content = content
    }

    fun dismiss() {
        content = null
    }
}

/**
 * Everything a dashboard module may need, handed to each module as one value.
 * Created once by the activity and alive for as long as it is, so anything
 * kept here survives switching between layouts.
 *
 * Use from the main thread.
 */
class RideServices(
    val appContext: Context,
    val lifecycleOwner: LifecycleOwner,
    val settings: Settings,
    val location: LocationHub,
    val spotify: SpotifyController,
    /** Tries to connect to the Spotify app again. */
    val connectSpotify: () -> Unit,
    /** Opens Spotify's "allow this app" screen. */
    val askSpotifyPermission: () -> Unit,
) {
    /** For work that should outlive a tile being removed from the screen. Runs on the main thread. */
    val scope: CoroutineScope get() = lifecycleOwner.lifecycleScope

    val overlay = OverlayHost()

    private val _backgroundWork = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * What the app is doing that has to carry on with the screen off, such as a
     * ride being recorded or a route being followed, keyed by whoever asked. Each
     * value is a short line for the notification Android shows meanwhile. While
     * this is not empty the activity keeps GPS running and [RideKeeper] going.
     */
    val backgroundWork: StateFlow<Map<String, String>> = _backgroundWork.asStateFlow()

    /** Says that [key]'s work must go on out of sight, described by [text]; null once it needn't. */
    fun needsBackground(key: String, text: String?) {
        _backgroundWork.update { if (text == null) it - key else it + (key to text) }
    }

    /** Turn-by-turn navigation. Created on first use. */
    val navigation: RouteSource by lazy {
        createNavigation(this).also { DemoRide.follow(this, it) }
    }

    private val registry = HashMap<Class<*>, Any>()

    /**
     * The one shared instance of [T], built by [factory] the first time it is
     * asked for. Lets a module keep state (a running ride, an open camera)
     * while its tile comes and goes. Instances that are [AutoCloseable] are
     * closed when the activity is destroyed.
     */
    inline fun <reified T : Any> service(noinline factory: () -> T): T = service(T::class.java, factory)

    fun <T : Any> service(type: Class<T>, factory: () -> T): T {
        @Suppress("UNCHECKED_CAST")
        (registry[type] as T?)?.let { return it }
        return factory().also { registry[type] = it }
    }

    /** The shared instance of [type] if something has already asked for it, without making one. */
    fun <T : Any> existing(type: Class<T>): T? {
        @Suppress("UNCHECKED_CAST")
        return registry[type] as T?
    }

    /** Call from Activity.onDestroy. */
    fun close() {
        val services = registry.values.toList()
        registry.clear()
        services.filterIsInstance<AutoCloseable>().forEach { runCatching { it.close() } }
    }
}
