package com.example.myapplication.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.RideServices
import com.example.myapplication.layout.SETTINGS_BUTTON_MARGIN
import com.example.myapplication.layout.SETTINGS_BUTTON_SIZE
import com.example.myapplication.layout.TILE_SHAPE
import com.example.myapplication.layout.dashboardInsets
import com.example.myapplication.map.MapPane
import com.example.myapplication.modules.ModuleLabel
import com.example.myapplication.modules.nav.NavigationModule

private val HANDLE_THICKNESS = 32.dp
private const val MIN_MAP_FRACTION = 0.3f
private val MIN_PLAYER_PORTRAIT = 96.dp
private val MIN_PLAYER_LANDSCAPE = 280.dp

// The turn-by-turn strip shown over the map while a route is active.
private val BANNER_HEIGHT = 96.dp
private val BANNER_MAX_WIDTH = 460.dp
private val BANNER_MARGIN = 10.dp

// The settings button floats in the screen's top-right corner. In portrait that is over the
// map: the banner stops short of it and the map's own buttons start below it. In landscape it
// is over the player, which starts below a strip of this height so that none of its buttons or
// cover art end up underneath.
private val SETTINGS_BUTTON_ROOM = SETTINGS_BUTTON_SIZE + SETTINGS_BUTTON_MARGIN

/**
 * The built-in layout: map and player side by side with a bar between them
 * that the rider drags to choose how much room each gets. Portrait stacks them
 * (map on top); landscape puts the player on the right. The split is remembered.
 */
@Composable
fun ClassicLayout(services: RideServices, modifier: Modifier = Modifier) {
    val settings = services.settings
    var mapFraction by remember { mutableFloatStateOf(settings.mapFraction) }

    // Read by the long-lived resize gesture below, which must see current values.
    val latestFraction = remember { mutableFloatStateOf(mapFraction) }
    val latestMaxFraction = remember { mutableFloatStateOf(1f) }

    val destination by services.navigation.destination.collectAsStateWithLifecycle()
    val guiding = destination != null

    BoxWithConstraints(modifier.fillMaxSize().background(RideColors.Background)) {
        val fullWidth = maxWidth
        val fullHeight = maxHeight
        val landscape = fullWidth > fullHeight
        val insets = dashboardInsets()
        val safe = insets.asPaddingValues()

        // Everything along the split axis that isn't the handle is shared out by mapFraction.
        val shared = (if (landscape) fullWidth else fullHeight) - HANDLE_THICKNESS
        val minPlayer = if (landscape) MIN_PLAYER_LANDSCAPE else MIN_PLAYER_PORTRAIT + safe.calculateBottomPadding()
        val maxMapFraction = (1f - minPlayer / shared).coerceAtLeast(MIN_MAP_FRACTION)
        val fraction = mapFraction.coerceIn(MIN_MAP_FRACTION, maxMapFraction)
        val mapExtent = shared * fraction
        val playerExtent = shared - mapExtent

        latestFraction.floatValue = fraction
        latestMaxFraction.floatValue = maxMapFraction

        val sharedPx = with(LocalDensity.current) { shared.toPx() }
        val handlePx = with(LocalDensity.current) { HANDLE_THICKNESS.toPx() }
        // In a right-to-left language the layout is mirrored: side by side, the map is on the right.
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

        // The resize gesture lives on this fixed parent, not on the handle. The
        // handle moves as it is dragged, and a gesture measured on a moving
        // element under-reports the drag; measured here, the bar stays under the finger.
        val resizeGesture = Modifier.pointerInput(landscape, sharedPx, rtl) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Measured from the map's edge. Touch positions always count from the left.
                fun along(position: Offset) = when {
                    !landscape -> position.y
                    rtl -> size.width - position.x
                    else -> position.x
                }
                val grab = along(down.position) - sharedPx * latestFraction.floatValue
                if (grab < 0f || grab > handlePx) return@awaitEachGesture
                down.consume()
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes
                        .firstOrNull { it.id == down.id } ?: break
                    // Applied for the lift-off event too: on a busy device the last
                    // few moves are skipped and only the release carries the final position.
                    mapFraction = ((along(change.position) - grab) / sharedPx)
                        .coerceIn(MIN_MAP_FRACTION, latestMaxFraction.floatValue)
                    change.consume()
                    if (!change.pressed) break
                }
                settings.mapFraction = mapFraction
            }
        }

        Box(Modifier.fillMaxSize().then(resizeGesture)) {
            val mapInsets = insets.only(
                if (landscape) WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.Start
                else WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
            )
            // The map's own messages and buttons start below what floats over its top: the banner
            // while guiding, and otherwise, upright, the settings button in its top corner.
            val overMap = when {
                guiding -> BANNER_HEIGHT + BANNER_MARGIN
                landscape -> 0.dp
                else -> SETTINGS_BUTTON_ROOM
            }
            // One call site for both orientations, so rotating the phone resizes
            // the map instead of rebuilding it.
            MapPane(
                services = services,
                controlInsets = mapInsets.add(WindowInsets(top = overMap)),
                modifier = if (landscape) Modifier.size(mapExtent, fullHeight) else Modifier.size(fullWidth, mapExtent),
                searchButton = true,
            )

            // This layout has no navigation tile, so directions ride on top of the map.
            val mapWidth = (if (landscape) mapExtent else fullWidth) -
                safe.calculateStartPadding(LocalLayoutDirection.current)
            val bannerWidth = (mapWidth - BANNER_MARGIN * 2 - if (landscape) 0.dp else SETTINGS_BUTTON_ROOM)
                .coerceAtMost(BANNER_MAX_WIDTH)
            AnimatedVisibility(
                visible = guiding,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier.windowInsetsPadding(mapInsets).padding(start = BANNER_MARGIN, top = BANNER_MARGIN),
            ) {
                NavigationModule(
                    services,
                    Modifier
                        .size(bannerWidth, BANNER_HEIGHT)
                        .clip(TILE_SHAPE)
                        .background(RideColors.Surface)
                        .border(1.dp, RideColors.Outline, TILE_SHAPE),
                )
            }

            Box(
                Modifier
                    .then(
                        if (landscape) Modifier.offset(x = mapExtent).size(HANDLE_THICKNESS, fullHeight)
                        else Modifier.offset(y = mapExtent).size(fullWidth, HANDLE_THICKNESS),
                    )
                    .semantics { contentDescription = "Drag to resize the map and the player" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .then(if (landscape) Modifier.size(5.dp, 48.dp) else Modifier.size(48.dp, 5.dp))
                        .clip(RoundedCornerShape(3.dp))
                        .background(RideColors.Muted),
                )
            }

            Column(
                Modifier
                    .align(Alignment.BottomEnd)
                    .then(if (landscape) Modifier.size(playerExtent, fullHeight) else Modifier.size(fullWidth, playerExtent))
                    .windowInsetsPadding(
                        insets.only(
                            if (landscape) WindowInsetsSides.Vertical + WindowInsetsSides.End
                            else WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                        ),
                    ),
            ) {
                if (landscape) {
                    // The strip the settings button sits in, named so it doesn't look like a gap.
                    Box(
                        Modifier.fillMaxWidth().height(SETTINGS_BUTTON_ROOM).padding(start = 16.dp, top = SETTINGS_BUTTON_MARGIN),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        ModuleLabel("Music")
                    }
                }
                PlayerPane(services = services, modifier = Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}
