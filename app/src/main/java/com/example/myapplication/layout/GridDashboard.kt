package com.example.myapplication.layout

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.RideServices
import com.example.myapplication.map.MapPane
import com.example.myapplication.modules.CameraLens
import com.example.myapplication.modules.ModuleKind
import com.example.myapplication.modules.camera.CameraModule
import com.example.myapplication.modules.controls.QuickControlsModule
import com.example.myapplication.modules.gear.GearModule
import com.example.myapplication.modules.instruments.AltitudeModule
import com.example.myapplication.modules.instruments.ClockModule
import com.example.myapplication.modules.instruments.CompassModule
import com.example.myapplication.modules.instruments.DaylightModule
import com.example.myapplication.modules.instruments.FuelModule
import com.example.myapplication.modules.instruments.LeanModule
import com.example.myapplication.modules.instruments.SessionModule
import com.example.myapplication.modules.instruments.SpeedometerModule
import com.example.myapplication.modules.instruments.WeatherModule
import com.example.myapplication.modules.instruments.WindModule
import com.example.myapplication.modules.nav.NavigationModule
import com.example.myapplication.ui.PlayerPane
import com.example.myapplication.ui.RideColors
import kotlinx.coroutines.delay

/** Corner rounding shared by every dashboard tile, live or in the editor. */
val TILE_RADIUS = 18.dp
val TILE_SHAPE = RoundedCornerShape(TILE_RADIUS)

/** Space between neighbouring tiles. */
val TILE_GAP = 6.dp

/** The settings button floats in the top-right corner of every layout, this far in from the edges. */
val SETTINGS_BUTTON_SIZE = 48.dp
val SETTINGS_BUTTON_MARGIN = 10.dp

/** How far the settings button reaches into the tile under it, from that tile's top and right edges. */
private val SETTINGS_BUTTON_REACH = SETTINGS_BUTTON_MARGIN - TILE_GAP + SETTINGS_BUTTON_SIZE

// The guidance banner over a map tile: its gap from the tile's edges, and from what tile
// height the banner can have its full size without crowding the map out.
private val MAP_BANNER_MARGIN = 8.dp
private val MAP_BANNER_ROOMY_FROM = 300.dp

/** The narrowest the banner can be beside the settings button; a narrower tile puts it below the button. */
private val MAP_BANNER_BESIDE_MIN = 200.dp

/** From this height a speedometer's dial is round enough for its arc to pass clear of the settings button. */
private val DIAL_CLEARS_BUTTON_FROM = 200.dp

// Turning the screen to suit a layout takes a moment. Drawing the grid before
// it has turned would show it squashed, so wait this long for the turn first.
private const val ROTATION_GRACE_MS = 700L

private const val MOVE_MS = 350
private const val APPEAR_MS = 280
private const val APPEAR_STAGGER_MS = 35

/**
 * The parts of the screen a dashboard must stay out of: status bar,
 * navigation bar and camera cutout. The keyboard is left out on purpose, so
 * that a search page opening above the dashboard doesn't squeeze it.
 */
@Composable
fun dashboardInsets(): WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/** A layout the rider arranged, with every tile live. */
@Composable
fun GridDashboard(layout: RideLayout, services: RideServices, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .windowInsetsPadding(dashboardInsets())
            .padding(TILE_GAP / 2),
    ) {
        val turned = (maxWidth > maxHeight) == layout.landscape
        var waitedForTurn by remember(layout.id) { mutableStateOf(false) }
        LaunchedEffect(layout.id) {
            delay(ROTATION_GRACE_MS)
            waitedForTurn = true // a screen that can't turn (a tablet, a split window) still gets its tiles
        }
        if (!turned && !waitedForTurn) return@BoxWithConstraints

        if (layout.placements.isEmpty()) {
            // The settings button sits at the top end, which is the left in right-to-left languages.
            val corner = if (LocalLayoutDirection.current == LayoutDirection.Rtl) "top left" else "top right"
            Text(
                "This layout is empty.\nOpen settings ($corner) and choose Edit to add modules.",
                color = RideColors.Muted,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
            )
        }

        // The layout's shape is this screen's, held the other way round. A screen that can't turn
        // (a tablet, a split window) shows it in that shape, centred, rather than stretched.
        val gridWidth: Dp
        val gridHeight: Dp
        if (turned || maxWidth <= 0.dp || maxHeight <= 0.dp) {
            gridWidth = maxWidth
            gridHeight = maxHeight
        } else {
            val shape = maxHeight / maxWidth // width over height
            if (maxWidth / maxHeight > shape) {
                gridHeight = maxHeight
                gridWidth = maxHeight * shape
            } else {
                gridWidth = maxWidth
                gridHeight = maxWidth / shape
            }
        }
        val left = (maxWidth - gridWidth) / 2
        val top = (maxHeight - gridHeight) / 2
        val cellWidth = gridWidth / layout.columns
        val cellHeight = gridHeight / layout.rows
        // With a navigation tile on screen, the map leaves search and "end route" to it.
        val hasNavigation = layout.placements.any { it.kind == ModuleKind.NAVIGATION }

        layout.placements.forEachIndexed { index, placement ->
            // Keyed by module, so switching to another layout slides and resizes
            // the tiles both layouts share instead of rebuilding them.
            key(placement.kind) {
                val motion = tween<Dp>(MOVE_MS)
                val x by animateDpAsState(cellWidth * placement.col, motion, label = "tile x")
                val y by animateDpAsState(cellHeight * placement.row, motion, label = "tile y")
                val width by animateDpAsState(cellWidth * placement.cols, motion, label = "tile width")
                val height by animateDpAsState(cellHeight * placement.rows, motion, label = "tile height")

                // New tiles fade and rise into place, one after another. The map
                // draws on its own surface, which can't be faded, so it just appears.
                val appear = remember { Animatable(if (placement.kind == ModuleKind.MAP) 1f else 0f) }
                LaunchedEffect(Unit) {
                    appear.animateTo(1f, tween(APPEAR_MS, delayMillis = index * APPEAR_STAGGER_MS))
                }

                ModuleTile(
                    kind = placement.kind,
                    services = services,
                    mapOffersNavigation = !hasNavigation,
                    // The settings button floats over the top-right corner of the screen.
                    underSettingsButton = placement.row == 0 && placement.right == layout.columns,
                    tileHeight = cellHeight * placement.rows - TILE_GAP,
                    modifier = Modifier
                        .offset { IntOffset((left + x).roundToPx(), (top + y).roundToPx()) }
                        .size(width, height)
                        .padding(TILE_GAP / 2)
                        .graphicsLayer {
                            alpha = appear.value
                            translationY = (1f - appear.value) * 14.dp.toPx()
                        },
                )
            }
        }
    }
}

/**
 * The map as a tile. In a layout with no navigation tile the map offers search
 * itself, and while a route is on it shows the directions in a banner along its
 * top, as the classic layout does: the next turn, the arrival time and the
 * buttons to mute or end the route.
 */
@Composable
private fun MapTile(services: RideServices, offersNavigation: Boolean, reach: Dp) {
    val destination by services.navigation.destination.collectAsStateWithLifecycle()
    val guiding = offersNavigation && destination != null
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bannerHeight = if (maxHeight >= MAP_BANNER_ROOMY_FROM) 96.dp else 80.dp
        // The banner sits beside the settings button, unless that would leave it too
        // narrow to read; then it goes below the button, across the whole tile.
        val bannerBelow = reach > 0.dp && maxWidth - reach < MAP_BANNER_BESIDE_MIN
        val bannerTop = if (bannerBelow) reach + MAP_BANNER_MARGIN else MAP_BANNER_MARGIN
        MapPane(
            services = services,
            // The map's own buttons and messages start below the settings button and the banner.
            controlInsets = WindowInsets(top = if (guiding) maxOf(reach, bannerTop + bannerHeight) else reach),
            modifier = Modifier.fillMaxSize(),
            statusBarScrim = false,
            searchButton = offersNavigation,
        )
        AnimatedVisibility(
            visible = guiding,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.padding(
                start = MAP_BANNER_MARGIN,
                top = bannerTop,
                end = MAP_BANNER_MARGIN + if (bannerBelow) 0.dp else reach,
            ),
        ) {
            NavigationModule(
                services,
                Modifier
                    .fillMaxWidth()
                    .height(bannerHeight)
                    .clip(TILE_SHAPE)
                    .background(RideColors.Surface)
                    .border(1.dp, RideColors.Outline, TILE_SHAPE),
            )
        }
    }
}

/**
 * One live module on its rounded, dark tile.
 *
 * @param underSettingsButton true for the tile in the top-right corner of the
 *   dashboard, which shares that corner with the settings button. Such a tile
 *   keeps its contents out from under the button, so nothing is ever hidden
 *   by it and no control ends up beneath it.
 * @param tileHeight how tall the tile is; only looked at for that corner tile.
 */
@Composable
fun ModuleTile(
    kind: ModuleKind,
    services: RideServices,
    mapOffersNavigation: Boolean,
    modifier: Modifier = Modifier,
    underSettingsButton: Boolean = false,
    tileHeight: Dp = Dp.Unspecified,
) {
    // The map renders on a separate surface that ignores rounded clipping, so
    // its square corners are painted over with the background colour instead.
    val maskCorners = kind == ModuleKind.MAP
    Box(
        modifier
            .drawWithContent {
                drawContent()
                val radius = CornerRadius(TILE_RADIUS.toPx())
                if (maskCorners) {
                    val corners = Path().apply {
                        fillType = PathFillType.EvenOdd
                        addRect(Rect(0f, 0f, size.width, size.height))
                        addRoundRect(RoundRect(0f, 0f, size.width, size.height, radius))
                    }
                    drawPath(corners, RideColors.Background)
                }
                // A hairline edge gives every tile the same crisp outline.
                drawRoundRect(RideColors.Outline, cornerRadius = radius, style = Stroke(width = 1.dp.toPx()), alpha = 0.7f)
            }
            .clip(TILE_SHAPE)
            .background(RideColors.Surface),
    ) {
        val whole = Modifier.fillMaxSize()
        // Most modules simply stop short of the button, which then sits in a strip of its
        // own at the tile's right-hand end. Pictures (map, cameras) carry on beneath it.
        val reach = if (underSettingsButton) SETTINGS_BUTTON_REACH else 0.dp
        val fill = whole.padding(end = reach)
        when (kind) {
            ModuleKind.MAP -> MapTile(services, mapOffersNavigation, reach)
            ModuleKind.PLAYER -> PlayerPane(services, fill)
            ModuleKind.NAVIGATION -> NavigationModule(services, fill)
            ModuleKind.SPEEDOMETER -> {
                // A tall dial doesn't come near the corner, and looks better centred on its tile.
                val clears = tileHeight != Dp.Unspecified && tileHeight >= DIAL_CLEARS_BUTTON_FROM
                SpeedometerModule(services, if (clears) whole else fill)
            }
            ModuleKind.SESSION -> SessionModule(services, fill)
            ModuleKind.CAMERA_BACK -> CameraModule(services, CameraLens.BACK, whole, messageInset = reach)
            ModuleKind.CAMERA_FRONT -> CameraModule(services, CameraLens.FRONT, whole, messageInset = reach)
            ModuleKind.CLOCK -> ClockModule(services, fill)
            ModuleKind.COMPASS -> CompassModule(services, fill)
            ModuleKind.WEATHER -> WeatherModule(services, fill)
            ModuleKind.ALTITUDE -> AltitudeModule(services, fill)
            ModuleKind.LEAN -> LeanModule(services, fill)
            ModuleKind.CONTROLS -> QuickControlsModule(services, fill)
            ModuleKind.GEAR -> GearModule(services, fill)
            ModuleKind.DAYLIGHT -> DaylightModule(services, fill)
            ModuleKind.WIND -> WindModule(services, fill)
            ModuleKind.FUEL -> FuelModule(services, fill)
        }
    }
}
