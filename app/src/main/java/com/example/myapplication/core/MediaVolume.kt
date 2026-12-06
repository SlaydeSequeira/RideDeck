package com.example.myapplication.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import kotlin.math.ceil

/**
 * The phone's media volume: what Spotify plays at, in a helmet headset or out
 * of the speaker. The buttons act as the phone's own volume keys do, so while
 * Spotify plays on another device through Spotify Connect, Android hands them
 * to Spotify, which turns that speaker up or down instead.
 *
 * Get one with [rememberMediaVolume]. Use from the main thread.
 */
@Stable
class MediaVolume internal constructor(private val audio: AudioManager?) {

    /** The media volume from 0 to 1, or null when this phone doesn't let apps change it. */
    var level: Float? by mutableStateOf(read())
        private set

    /**
     * Goes up by one whenever [level] changes after the first reading, whoever changed
     * it (these buttons, the phone's keys, a helmet's own buttons), so a tile can
     * show the new level for a moment.
     */
    var changes: Int by mutableIntStateOf(0)
        private set

    private val handler = Handler(Looper.getMainLooper())

    internal fun refresh() {
        val now = read()
        if (now != level) {
            level = now
            changes++
        }
    }

    /**
     * Turns the music up or down by about one fifteenth. Returns false when the
     * phone refused, which it does in Do Not Disturb and on fixed-volume devices.
     */
    fun step(up: Boolean): Boolean {
        val audio = audio ?: return false
        if (audio.isVolumeFixed) return false
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        // Phones with a fine scale (some have 30 or more steps) take several steps per tap.
        val span = max - minVolume(audio)
        val steps = if (span > FINE_SCALE_FROM) ceil(span / TAP_STEPS.toDouble()).toInt() else 1
        val direction = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        try {
            repeat(steps) { audio.adjustSuggestedStreamVolume(direction, AudioManager.STREAM_MUSIC, 0) }
        } catch (_: SecurityException) {
            return false
        }
        refresh()
        if (up && before < max) {
            // Above the "safe" listening level Android holds a raise back until the rider has
            // agreed to its warning, which only appears with the phone's own volume panel.
            handler.postDelayed({
                if (audio.isMusicActive && audio.getStreamVolume(AudioManager.STREAM_MUSIC) == before) {
                    runCatching {
                        audio.adjustSuggestedStreamVolume(
                            AudioManager.ADJUST_RAISE,
                            AudioManager.STREAM_MUSIC,
                            AudioManager.FLAG_SHOW_UI,
                        )
                    }
                }
                refresh()
            }, SAFE_VOLUME_CHECK_MS)
        }
        return true
    }

    private fun read(): Float? {
        val audio = audio ?: return null
        if (audio.isVolumeFixed) return null
        val min = minVolume(audio)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= min) return null
        return ((audio.getStreamVolume(AudioManager.STREAM_MUSIC) - min).toFloat() / (max - min)).coerceIn(0f, 1f)
    }

    private fun minVolume(audio: AudioManager): Int =
        if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0

    internal fun dispose() {
        handler.removeCallbacksAndMessages(null)
    }

    private companion object {
        /** About this many taps go from silent to full. */
        const val TAP_STEPS = 15

        /** Scales with more steps than this move several steps per tap. */
        const val FINE_SCALE_FROM = 25

        /** How long a raise gets to show before it counts as held back at the safe level. */
        const val SAFE_VOLUME_CHECK_MS = 300L
    }
}

/**
 * The phone's media volume, kept up to date while this part of the screen
 * exists: after the volume keys, a helmet's own buttons, or a headset
 * connecting (Android keeps a separate volume for each).
 */
@Composable
fun rememberMediaVolume(): MediaVolume {
    val context = LocalContext.current.applicationContext
    val audio = remember(context) { context.getSystemService(AudioManager::class.java) }
    val volume = remember(audio) { MediaVolume(audio) }
    DisposableEffect(volume) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val stream = intent?.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1) ?: -1
                if (stream == -1 || stream == AudioManager.STREAM_MUSIC) volume.refresh()
            }
        }
        // Not part of the public API, but sent by every Android version this app runs on.
        val registered = runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(VOLUME_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }.isSuccess
        val devices = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = volume.refresh()
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = volume.refresh()
        }
        audio?.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper()))
        volume.refresh()
        onDispose {
            if (registered) runCatching { context.unregisterReceiver(receiver) }
            audio?.unregisterAudioDeviceCallback(devices)
            volume.dispose()
        }
    }
    return volume
}

private const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
private const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
