package com.example.myapplication.modules.instruments

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/*
 * Small pieces shared by the compass, weather and lean-angle tiles.
 */

/**
 * Runs [onStart] while this part of the screen is showing and the app is in
 * front, and [onStop] as soon as either stops being true. The phone's sensors
 * are switched on through this, so they never run for a tile nobody can see.
 */
@Composable
internal fun SenseWhileStarted(key: Any?, onStart: () -> Unit, onStop: () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val start by rememberUpdatedState(onStart)
    val stop by rememberUpdatedState(onStop)
    DisposableEffect(lifecycle, key) {
        var running = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (!running) {
                    running = true
                    start()
                }
                Lifecycle.Event.ON_STOP -> if (running) {
                    running = false
                    stop()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer) // replays ON_START at once when the app is already in front
        onDispose {
            lifecycle.removeObserver(observer)
            if (running) {
                running = false
                stop()
            }
        }
    }
}

/**
 * The time on the [SystemClock.elapsedRealtime] clock, refreshed every
 * [periodMs] while the app is in front. Reading it makes a tile look again at
 * things that go out of date without anything else changing, such as a GPS
 * reading that has stopped arriving.
 */
@Composable
internal fun senseClock(periodMs: Long): State<Long> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(SystemClock.elapsedRealtime(), lifecycle, periodMs) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = SystemClock.elapsedRealtime()
                delay(periodMs)
            }
        }
    }
}

/**
 * A text size that comes out [dp] tall whatever the phone's font-size setting
 * is. For text whose size is worked out from the room a tile has, where a
 * larger system font would only make it overflow.
 */
@Composable
internal fun senseSp(dp: Dp): TextUnit = with(LocalDensity.current) { dp.toSp() }

/** Short names of the eight compass points, clockwise from north. */
internal val SenseWinds = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")

/** The same eight compass points, spelled out for screen readers. */
internal val SenseWindNames = arrayOf(
    "north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west",
)

/** Which of the eight compass points [degrees] is nearest to: 0 is north, 1 north-east, and so on round. */
internal fun senseWindIndex(degrees: Double): Int =
    ((((degrees % 360.0) + 360.0) % 360.0 + 22.5) / 45.0).toInt() % 8
