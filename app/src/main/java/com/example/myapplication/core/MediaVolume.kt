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
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The phone's media volume: what Spotify plays at, in a helmet headset or out
 * of the speaker. Each tap moves it to the next tenth, the same on every phone:
 * phones count volume in anything from 15 to 150 notches, and some move several
 * notches per key press, so pressing the phone's own keys for us can't promise that.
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
     * Turns the music up or down to the next tenth: 30, 40, 50 per cent. Returns
     * false when the phone refused, which it does on fixed-volume devices.
     */
    fun step(up: Boolean): Boolean {
        val audio = audio ?: return false
        if (audio.isVolumeFixed) return false
        // Each tap cancels the last raise's check: after a quick up and then down the volume is back
        // where that raise began, which the check would take for a raise held back and press up again.
        handler.removeCallbacksAndMessages(null)
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = nextVolumeIndex(before, minVolume(audio), max, up)
        if (target == before) return true // already at the top or the bottom
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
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
        /** How long a raise gets to show before it counts as held back at the safe level. */
        const val SAFE_VOLUME_CHECK_MS = 300L
    }
}

/** One tap moves the volume this many per cent... */
private const val TAP_PERCENT = 10.0

/** ...and never less than this, so a tap always makes a difference you can hear. */
private const val MIN_TAP_PERCENT = 5.0

/**
 * The notch one tap moves the volume to, on a scale from [min] to [max]: the
 * next round tenth up or down (40, 50, 60 per cent), skipping one that is
 * barely a step away. On a coarse scale with no notch at that tenth, the
 * nearest notch, and always at least one notch, unless already at the end.
 */
internal fun nextVolumeIndex(current: Int, min: Int, max: Int, up: Boolean): Int {
    val span = max - min
    if (span <= 0) return current
    val percent = (current - min) * 100.0 / span
    var mark = if (up) (floor(percent / TAP_PERCENT) + 1) * TAP_PERCENT else (ceil(percent / TAP_PERCENT) - 1) * TAP_PERCENT
    if (abs(mark - percent) < MIN_TAP_PERCENT) mark += if (up) TAP_PERCENT else -TAP_PERCENT
    var target = min + (mark.coerceIn(0.0, 100.0) / 100.0 * span).roundToInt()
    if (up && target <= current) target = current + 1
    if (!up && target >= current) target = current - 1
    return target.coerceIn(min, max)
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
