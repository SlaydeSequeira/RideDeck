package com.example.myapplication.ui

import android.Manifest
import android.content.pm.ActivityInfo
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.myapplication.core.ApplyScreenLight
import com.example.myapplication.core.OverlayHost
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.ScreenLight
import com.example.myapplication.layout.GridDashboard
import com.example.myapplication.layout.LayoutEditor
import com.example.myapplication.layout.LayoutStore
import com.example.myapplication.layout.RideLayout
import com.example.myapplication.layout.RideLayoutSaver
import com.example.myapplication.layout.SETTINGS_BUTTON_MARGIN
import com.example.myapplication.layout.SETTINGS_BUTTON_SIZE
import com.example.myapplication.layout.dashboardInsets

private val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

/**
 * The whole app: the layout the rider chose, the settings button in the
 * top-right corner, and above them whatever is open at the moment (a module's
 * full-screen page, the settings sheet, the layout editor).
 */
@Composable
fun RideRoot(services: RideServices, store: LayoutStore) {
    var settingsOpen by remember { mutableStateOf(false) }

    /**
     * The layout open in the editor, if any. A new layout is not in [store] until it is saved.
     * Kept when Android closes the app in the background, so the editor opens again on return.
     */
    var editing by rememberSaveable(stateSaver = RideLayoutSaver) { mutableStateOf<RideLayout?>(null) }

    val active = store.active
    val draft = editing

    // Set from the quick controls tile; it applies whatever is on screen.
    val light = remember(services) { services.service { ScreenLight() } }
    ApplyScreenLight(light)

    // A layout is built for one way of holding the phone; classic follows the phone.
    LockOrientation(landscape = if (draft != null) draft.landscape else active?.landscape)
    AskForLocationOnce(services)

    Box(Modifier.fillMaxSize().background(RideColors.Background)) {
        // The editor covers everything, so the live tiles (map, cameras) rest while it is open.
        if (draft == null) {
            if (active == null) ClassicLayout(services) else GridDashboard(active, services)

            RoundButton(
                glyph = Glyph.Gear,
                description = "Settings and layouts",
                onClick = { settingsOpen = true },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(dashboardInsets())
                    .padding(SETTINGS_BUTTON_MARGIN)
                    .border(1.dp, RideColors.Outline, CircleShape),
                size = SETTINGS_BUTTON_SIZE,
                container = RideColors.Scrim,
            )
        }

        ModuleOverlay(services.overlay)

        AnimatedVisibility(visible = settingsOpen, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable(interactionSource = null, indication = null) { settingsOpen = false },
            )
        }
        // The sheet slides in from the edge it sits against: the left one in a right-to-left language.
        val fromEnd = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
        AnimatedVisibility(
            visible = settingsOpen,
            enter = slideInHorizontally { it * fromEnd },
            exit = slideOutHorizontally { it * fromEnd },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            SettingsPanel(
                services = services,
                store = store,
                onClose = { settingsOpen = false },
                onEdit = { layout ->
                    settingsOpen = false
                    editing = layout
                },
                modifier = Modifier.widthIn(max = SETTINGS_PANEL_MAX_WIDTH).fillMaxWidth(),
            )
        }

        if (draft != null) {
            LayoutEditor(
                layout = draft,
                isNew = store.layouts.none { it.id == draft.id },
                onCancel = { editing = null },
                onSave = { saved ->
                    store.save(saved)
                    store.activate(saved.id)
                    editing = null
                },
            )
        }

        // The dimmest brightness goes below what the phone's own lowest allows by darkening
        // the picture itself. Drawn over everything, the editor too, it takes no touches.
        val veil = light.veil
        if (veil > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = veil)))
    }
}

/** A module's full-screen page (music browser, destination search), shown above the dashboard. */
@Composable
private fun ModuleOverlay(host: OverlayHost) {
    val current = host.content
    // Keeps drawing the page while it slides away after being dismissed.
    val last = remember { arrayOfNulls<@Composable () -> Unit>(1) }
    if (current != null) last[0] = current
    AnimatedVisibility(
        visible = current != null,
        enter = slideInVertically { it / 6 } + fadeIn(),
        exit = slideOutVertically { it / 6 } + fadeOut(),
    ) {
        Box(Modifier.fillMaxSize()) { last[0]?.invoke() }
    }
}

@Composable
private fun LockOrientation(landscape: Boolean?) {
    val activity = LocalActivity.current ?: return
    LaunchedEffect(landscape) {
        activity.requestedOrientation = when (landscape) {
            // "Sensor" landscape lets the phone sit either way up on its mount.
            true -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            false -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            null -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

/** Asks for location once per launch; after a "no", each tile that needs it offers its own button. */
@Composable
private fun AskForLocationOnce(services: RideServices) {
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { services.location.refreshPermission() }
    LaunchedEffect(Unit) {
        if (!asked && !services.location.permissionGranted.value) {
            asked = true
            launcher.launch(LOCATION_PERMISSIONS)
        }
    }
}
