package com.example.myapplication.modules.camera

import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.myapplication.core.RideServices
import com.example.myapplication.modules.CameraLens
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.ModuleMessage
import com.example.myapplication.modules.NO_PROMPT_MS
import com.example.myapplication.modules.openAppSettings
import com.example.myapplication.ui.RideColors
import kotlinx.coroutines.delay

// Below this width a tile holds about two short lines of text, so every message has a short form.
private val NARROW_BELOW = 170.dp

// The corner label is left off a tile too small to spare the room. Only the width clear of the
// settings button counts: on a narrow top-right tile the label would run under the button.
private val LABEL_FROM_WIDTH = 110.dp
private val LABEL_FROM_HEIGHT = 90.dp

/** A camera usually opens faster than this. Saying "starting" any sooner would only flicker. */
private const val STARTING_NOTE_AFTER_MS = 500L

/** How long to wait for the first picture before showing the view regardless. */
private const val FIRST_PICTURE_PATIENCE_MS = 2_500L

private const val FADE_IN_MS = 150
private const val FADE_OUT_MS = 400

/**
 * A dashboard tile with the live picture from one of the phone's cameras. On
 * a handlebar mount the back camera looks at the road ahead and the front
 * camera at the rider. It only shows the picture: nothing is recorded or saved.
 *
 * @param messageInset keeps messages and their buttons this far from the right-hand
 *   edge, clear of the settings button over a top-right tile. The picture itself
 *   still fills the tile.
 */
@Composable
fun CameraModule(services: RideServices, lens: CameraLens, modifier: Modifier = Modifier, messageInset: Dp = 0.dp) {
    val hub = remember(services) { services.service { CameraHub(services) } }
    val context = LocalContext.current
    val activity = LocalActivity.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // The rider may have changed the permission in the phone's settings while away.
    DisposableEffect(hub, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hub.refreshPermission()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val askedAt = remember { mutableLongStateOf(0L) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Once the rider has refused twice, Android stops showing its prompt and
        // just answers "no", instantly. Android also stops suggesting we explain
        // and ask again, which is how the second refusal itself shows.
        val instant = SystemClock.elapsedRealtime() - askedAt.longValue < NO_PROMPT_MS
        val mayAskAgain = activity != null &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
        // The rider tapped and saw nothing happen: take them where the camera can be allowed.
        if (hub.onPermissionAnswer(granted, instant, mayAskAgain)) context.openAppSettings()
    }

    BoxWithConstraints(modifier) {
        val narrow = maxWidth - messageInset < NARROW_BELOW
        val messages = Modifier.padding(end = messageInset)
        when {
            hub.permissionGranted -> LiveView(
                hub = hub,
                lens = lens,
                narrow = narrow,
                showLabel = maxWidth - messageInset >= LABEL_FROM_WIDTH && maxHeight >= LABEL_FROM_HEIGHT,
                messageInset = messageInset,
            )

            hub.promptBlocked -> ModuleMessage(
                text = if (narrow) "Allow the camera in Settings." else "Camera access is off. Allow it in the phone's settings.",
                modifier = messages,
                action = "Settings",
                onAction = { context.openAppSettings() },
            )

            else -> ModuleMessage(
                text = if (narrow) "Camera access is off." else "Camera access is off for this app.",
                modifier = messages,
                action = "Allow",
                onAction = {
                    askedAt.longValue = SystemClock.elapsedRealtime()
                    askPermission.launch(Manifest.permission.CAMERA)
                },
            )
        }
    }
}

/** The picture, with a cover over it whenever there is no picture to show. */
@Composable
private fun LiveView(hub: CameraHub, lens: CameraLens, narrow: Boolean, showLabel: Boolean, messageInset: Dp) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val view = remember(context) {
        PreviewView(context).apply {
            // COMPATIBLE draws through a TextureView, which is part of the normal view
            // tree: the tile's rounded corners clip it and other things can be drawn
            // over it. The faster mode punches a hole in the window that neither can touch.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    // On screen: ask for the camera. Gone: give it back, so it can be closed.
    DisposableEffect(hub, lens, view) {
        hub.attach(lens, view)
        onDispose { hub.detach(lens, view) }
    }

    // An open camera takes another moment to deliver its first picture.
    var streaming by remember(view) { mutableStateOf(false) }
    DisposableEffect(view, lifecycleOwner) {
        val observer = Observer<PreviewView.StreamState> { streaming = it == PreviewView.StreamState.STREAMING }
        view.previewStreamState.observe(lifecycleOwner, observer)
        onDispose { view.previewStreamState.removeObserver(observer) }
    }

    val state = hub.state(lens)
    val open = state == LensState.Live

    // Should a phone never report that first picture, show the view anyway
    // rather than leave "Starting camera…" over a camera that is working.
    var waitedLongEnough by remember(view) { mutableStateOf(false) }
    LaunchedEffect(open, view) {
        waitedLongEnough = false
        if (open) {
            delay(FIRST_PICTURE_PATIENCE_MS)
            waitedLongEnough = true
        }
    }
    val showing = open && (streaming || waitedLongEnough)

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { view },
            modifier = Modifier
                .fillMaxSize()
                // Only while the picture is up: otherwise the cover's message says what is wrong,
                // and a screen reader shouldn't also announce a live picture that isn't there.
                .semantics { if (showing) contentDescription = "${lens.spoken} camera, live picture" },
        )

        AnimatedVisibility(
            visible = !showing,
            enter = fadeIn(tween(FADE_IN_MS)),
            exit = fadeOut(tween(FADE_OUT_MS)),
        ) {
            Box(Modifier.fillMaxSize().background(RideColors.Surface).padding(end = messageInset)) {
                when (state) {
                    LensState.Off, LensState.Starting, LensState.Live -> StartingNote()

                    LensState.Waiting -> ModuleMessage(
                        text = if (narrow) "One camera at a time." else "This phone can't show both cameras at once.",
                        action = if (narrow) "Switch" else "Show this one",
                        onAction = { hub.prefer(lens) },
                    )

                    LensState.Missing -> ModuleMessage(
                        if (narrow) "No ${lens.spoken.lowercase()} camera." else "This phone has no ${lens.spoken.lowercase()} camera.",
                    )

                    // Taking the camera would stop the other app using it, so the button says
                    // what it does rather than offering a harmless-sounding "Retry".
                    LensState.HeldElsewhere -> ModuleMessage(
                        text = if (narrow) CameraProblem.IN_USE.short else CameraProblem.IN_USE.message,
                        action = if (narrow) "Use it" else "Use it anyway",
                        onAction = { hub.takeOver(lens) },
                    )

                    is LensState.Failed -> ModuleMessage(
                        text = if (narrow) state.problem.short else state.problem.message,
                        action = when {
                            !state.problem.canRetry -> null
                            narrow -> "Retry"
                            else -> "Try again"
                        },
                        onAction = hub::retry,
                    )
                }
            }
        }

        if (showing && showLabel) {
            LensLabel(lens, Modifier.align(Alignment.TopStart).padding(8.dp))
        }
    }
}

@Composable
private fun StartingNote() {
    val slow by produceState(initialValue = false) {
        delay(STARTING_NOTE_AFTER_MS)
        value = true
    }
    if (slow) ModuleMessage("Starting camera…")
}

/**
 * Says which camera this is, with a green dot for "live". It sits on its own
 * dark patch so it reads over any picture, bright sky included, and in the
 * top-left corner because the top-right one belongs to the settings button.
 */
@Composable
private fun LensLabel(lens: CameraLens, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(RideColors.Scrim)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(RideColors.Good))
        ModuleLabel(lens.spoken, color = RideColors.OnSurface)
    }
}

/** "Back" or "Front": the camera's name as the rider would say it. */
private val CameraLens.spoken: String
    get() = if (this == CameraLens.BACK) "Back" else "Front"
