package com.example.myapplication.map

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.LocationHub
import com.example.myapplication.core.RideServices
import com.example.myapplication.modules.openLocationSettings
import com.example.myapplication.modules.rememberLocationRequest
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.GlyphIcon
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RoundButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.location.LocationComponent
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.LocationComponentOptions
import org.maplibre.android.location.OnCameraTrackingChangedListener
import org.maplibre.android.location.engine.LocationEngineRequest
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

// OpenFreeMap serves OpenStreetMap vector tiles without an API key.
private const val STYLE_LIGHT = "https://tiles.openfreemap.org/styles/liberty"
private const val STYLE_DARK = "https://tiles.openfreemap.org/styles/dark"

private const val FIRST_FIX_ZOOM = 16.0
private const val HEADING_UP_TILT = 45.0
private const val CAMERA_MS = 750L
private const val ZOOM_MS = 300
private const val FIX_POLL_MS = 250L

// Things this file adds to the map's style, by name.
private const val ROUTE_SOURCE = "ride-route"
private const val ROUTE_CASING_LAYER = "ride-route-casing"
private const val ROUTE_LAYER = "ride-route-line"
private const val DESTINATION_SOURCE = "ride-destination"
private const val DESTINATION_LAYER = "ride-destination-dot"
private const val PIN_SOURCE = "ride-pin"
private const val PIN_LAYER = "ride-pin-dot"

// The layers MapLibre draws the position marker with, lowest first. The route
// goes underneath whichever of them exists, so the marker rides on top of the line.
private val MARKER_LAYERS = listOf(
    "mapbox-location-pulsing-circle-layer",
    "mapbox-location-accuracy-layer",
    "mapbox-location-shadow-layer",
    "mapbox-location-background-layer",
    "mapbox-location-foreground-layer",
    "mapbox-location-bearing-layer",
)

private val ROUTE_COLOR = AndroidColor.rgb(0x2E, 0x9B, 0xFF)
private val ROUTE_CASING_COLOR = AndroidColor.rgb(0x0A, 0x3D, 0x7A)
private val DESTINATION_COLOR = AndroidColor.rgb(0xFF, 0x4D, 0x42)

// The map's credit button sits in the bottom-left corner and needs this much room.
private val ATTRIBUTION_ROOM = 44.dp

// Narrower than this beside the buttons, the map's load error drops its second sentence.
private val MESSAGE_FULL_FROM = 220.dp

/** The map's buttons, in the order they are shown from top (or left) to bottom (or right). */
private enum class MapControl { Search, Theme, ZoomIn, ZoomOut, Follow }

/** Which buttons to keep when the map is too small for all of them, most important first. */
private val CONTROL_PRIORITY = listOf(
    MapControl.Follow, MapControl.ZoomIn, MapControl.ZoomOut, MapControl.Search, MapControl.Theme,
)

/**
 * The map, the rider's position on it, the route being followed and the map
 * controls. It works at any size, from a small dashboard tile to the full screen.
 *
 * @param controlInsets keeps the buttons clear of the status bar, cutout and
 *   navigation bar on whichever edges this pane touches.
 * @param statusBarScrim darkens the top edge so the status-bar icons stay
 *   readable; only wanted when the map runs under the status bar.
 * @param searchButton adds a button that opens the destination search. Leave
 *   it off when a navigation tile on the same screen already offers that.
 *
 * Ending a route is left to the navigation tile, or to the guidance banner a
 * map without one shows: their End button asks for a second tap, so a glove
 * panning the map can't throw a route away.
 */
@Composable
fun MapPane(
    services: RideServices,
    controlInsets: WindowInsets,
    modifier: Modifier = Modifier,
    statusBarScrim: Boolean = true,
    searchButton: Boolean = true,
) {
    // MapLibre fixes the map's pixel scale when the view is built and never looks again, while
    // the activity lives through a change of display size or screen density. Such a change
    // builds the whole pane anew, so the map, marker and route are drawn at the new scale like
    // the rest of the screen. Only the whole pane will do: a new view alone would never be put
    // on screen, and the old one would be shut down while still showing.
    key(LocalDensity.current.density) {
        MapPaneContent(services, controlInsets, modifier, statusBarScrim, searchButton)
    }
}

@Composable
private fun MapPaneContent(
    services: RideServices,
    controlInsets: WindowInsets,
    modifier: Modifier,
    statusBarScrim: Boolean,
    searchButton: Boolean,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val settings = services.settings
    val darkMap = settings.darkMap
    val northUp = settings.northUp

    val hasPermission by services.location.permissionGranted.collectAsStateWithLifecycle()
    val locationOn by services.location.locationOn.collectAsStateWithLifecycle()
    val precise by services.location.precise.collectAsStateWithLifecycle()
    val simulating by services.location.simulating.collectAsStateWithLifecycle()
    // Only "is there a position at all", so the map isn't redrawn by Compose for every reading.
    // Starts from the position already known, so the map doesn't flash "no position" for a frame.
    val fixes = remember(services) {
        val fix = services.location.fix
        fix.map { it != null }.distinctUntilChanged() to (fix.value != null)
    }
    val hasFix by fixes.first.collectAsStateWithLifecycle(fixes.second)
    val routeLine by services.navigation.routeLine.collectAsStateWithLifecycle()
    val destination by services.navigation.destination.collectAsStateWithLifecycle()

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var following by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var markerOn by remember { mutableStateOf(false) }

    /** Where the rider long-pressed, waiting for "Navigate here". */
    var droppedPin by remember { mutableStateOf<GeoPoint?>(null) }

    /** How much room the messages along the top take, so the buttons can keep clear of them. */
    var topSize by remember { mutableStateOf(IntSize.Zero) }

    // Until its first frames are drawn the map is covered in a flat colour, a pale one by
    // default: on the dark map that flashes at every start, and stays while the map can't load.
    val mapView = remember {
        val options = MapLibreMapOptions.createFromAttributes(context)
        if (darkMap) options.foregroundLoadColor(RideColors.Background.toArgb())
        MapView(context, options)
    }

    // MapView is a classic View that must be told about every lifecycle step.
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_CREATE -> mapView.onCreate(null)
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer) // replays create/start/resume up to the current state
        // The map keeps retrying by itself; this only tells the rider why it is blank.
        val onFailure = MapView.OnDidFailLoadingMapListener { loadFailed = true }
        mapView.addOnDidFailLoadingMapListener(onFailure)
        // The map must also hear when memory runs short or the app goes out of sight, to drop
        // the tiles it keeps cached. Android 14 and later only say so through onTrimMemory.
        val memory = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) mapView.onLowMemory()
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = mapView.onLowMemory()

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        context.applicationContext.registerComponentCallbacks(memory)
        onDispose {
            context.applicationContext.unregisterComponentCallbacks(memory)
            mapView.removeOnDidFailLoadingMapListener(onFailure)
            lifecycle.removeObserver(observer)
            // Leaving the screen while the activity lives on: wind the view down ourselves.
            val state = lifecycle.currentState
            if (state.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (state.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            if (state.isAtLeast(Lifecycle.State.CREATED)) mapView.onDestroy()
        }
    }

    val density = LocalDensity.current
    LaunchedEffect(mapView) {
        mapView.getMapAsync { ready ->
            ready.uiSettings.apply {
                isCompassEnabled = false
                isLogoEnabled = false
                // The (i) button carries the OpenStreetMap credit, which the licence requires.
                isAttributionEnabled = true
                attributionGravity = Gravity.BOTTOM or Gravity.START
            }
            ready.addOnMapLongClickListener { spot ->
                droppedPin = GeoPoint(spot.latitude, spot.longitude)
                true
            }
            // A tap elsewhere takes the pin away again.
            ready.addOnMapClickListener {
                val hadPin = droppedPin != null
                droppedPin = null
                hadPin
            }
            map = ready
        }
    }

    // The credit button keeps clear of the navigation bar and cutout, as the other buttons do:
    // in landscape the three-button bar can sit along the map's left edge. MapLibre takes the
    // first margin as the start side.
    val creditInsets = controlInsets.asPaddingValues()
    val creditStart = with(density) {
        (creditInsets.calculateStartPadding(LocalLayoutDirection.current) + 10.dp).roundToPx()
    }
    val creditBottom = with(density) { (creditInsets.calculateBottomPadding() + 10.dp).roundToPx() }
    LaunchedEffect(map, creditStart, creditBottom) {
        val ready = map ?: return@LaunchedEffect
        ready.uiSettings.setAttributionMargins(creditStart, 0, 0, creditBottom)
    }

    LaunchedEffect(map, darkMap) {
        val ready = map ?: return@LaunchedEffect
        style = null
        ready.setStyle(if (darkMap) STYLE_DARK else STYLE_LIGHT)
        // Not setStyle's own callback: MapLibre forgets that one when a load fails, yet keeps
        // retrying, so a map opened without signal would load later with no marker or route.
        ready.getStyle { loaded ->
            style = loaded
            loadFailed = false
        }
    }

    // Turn on the position marker once there is a map and a loaded style. This
    // re-runs after a style switch, where there is nothing left to do.
    LaunchedEffect(map, style, hasPermission) {
        val ready = map ?: return@LaunchedEffect
        val loaded = style ?: return@LaunchedEffect
        val component = ready.locationComponent
        if (!component.isLocationComponentActivated) {
            // If the marker can't start now, this runs again when permission changes.
            runCatching {
                component.start(context, loaded, services.location, onFollowingChanged = { following = it })
            }.onFailure { return@LaunchedEffect }
        }
        markerOn = true
    }

    // Start following only when the first position arrives: asked any earlier,
    // the map has nowhere to zoom to and stays on the whole-world view.
    LaunchedEffect(map, markerOn) {
        val component = map?.locationComponent ?: return@LaunchedEffect
        if (!markerOn) return@LaunchedEffect
        while (!component.hasLocation()) delay(FIX_POLL_MS)
        component.follow(settings.northUp, zoom = FIRST_FIX_ZOOM)
    }

    // The route, its destination and the dropped pin. A style switch throws
    // these away along with everything else, so they are redrawn for each style.
    LaunchedEffect(style, routeLine, destination, droppedPin) {
        val loaded = style ?: return@LaunchedEffect
        runCatching { loaded.showRoute(routeLine, destination, droppedPin) }
    }

    val askPermission = rememberLocationRequest(services)

    fun zoomBy(delta: Double) {
        val ready = map ?: return
        val component = ready.locationComponent
        if (following && component.isLocationComponentActivated) {
            // A plain camera move would knock the map out of follow mode.
            component.zoomWhileTracking(ready.cameraPosition.zoom + delta, ZOOM_MS.toLong())
        } else {
            ready.animateCamera(CameraUpdateFactory.zoomBy(delta), ZOOM_MS)
        }
    }

    BoxWithConstraints(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        if (statusBarScrim) {
            // Keeps the white status-bar icons readable over a light map.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 48.dp)
                    .background(
                        Brush.verticalGradient(
                            0f to Color(0xBF000000),
                            0.6f to Color(0x73000000),
                            1f to Color.Transparent,
                        ),
                    ),
            )
        }

        val small = maxWidth < 300.dp || maxHeight < 300.dp
        val buttonSize = if (small) 44.dp else 56.dp
        val gap = if (small) 8.dp else 10.dp
        val edge = if (small) 8.dp else 12.dp
        // Near-black buttons vanish on the dark map, so lift them a shade there.
        val controlColor = if (darkMap) RideColors.SurfaceHigh else RideColors.Scrim
        val insets = controlInsets.asPaddingValues()
        val direction = LocalLayoutDirection.current
        val insetStart = insets.calculateStartPadding(direction)
        val insetEnd = insets.calculateEndPadding(direction)
        val topRoom = maxWidth - insetStart - insetEnd - edge * 2
        val measurer = rememberTextMeasurer()
        fun widthOf(text: String, textStyle: TextStyle): Dp =
            with(density) { measurer.measure(text, textStyle, maxLines = 1, softWrap = false).size.width.toDp() }

        // Messages and route actions, stacked along the top. On a small map they
        // keep to the left, clear of the buttons down the right-hand side.
        Column(
            Modifier
                .align(if (small) Alignment.TopStart else Alignment.TopCenter)
                .windowInsetsPadding(controlInsets)
                .padding(top = edge, start = edge, end = edge)
                .onSizeChanged { topSize = it },
            horizontalAlignment = if (small) Alignment.Start else Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (hasPermission && !hasFix && style != null) {
                if (locationOn) {
                    // Cut off, the long message reads just "Finding your", so where it won't fit the short one shows.
                    val findingStyle = LocalTextStyle.current.merge(TextStyle(fontSize = if (small) 14.sp else 16.sp))
                    val findingPadding = if (small) 14.dp else 18.dp
                    val full = "Finding your location…"
                    Text(
                        text = if (widthOf(full, findingStyle) + findingPadding * 2 <= topRoom) full else "Locating…",
                        color = RideColors.OnSurface,
                        style = findingStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(RideColors.Scrim)
                            .padding(horizontal = findingPadding, vertical = if (small) 8.dp else 10.dp),
                    )
                } else {
                    MapPill(
                        labels = if (small) {
                            listOf("Turn on location", "Turn on GPS")
                        } else {
                            listOf("Location is off · Turn on", "Turn on location", "Turn on GPS")
                        },
                        glyph = Glyph.Pin,
                        container = RideColors.Accent,
                        content = Color.Black,
                        small = small,
                        room = topRoom,
                        onClick = { context.openLocationSettings() },
                    )
                }
            }
            // Allowed only an approximate location (Android 12 and later), the map follows a spot
            // a kilometre or more off under a ring that covers the whole tile. Say so, and ask for
            // the precise one: Android's own prompt, or the app's settings once it stops asking.
            if (hasPermission && locationOn && !precise && !simulating) {
                MapPill(
                    labels = listOf("Use precise location", "Precise location", "Precise GPS"),
                    glyph = Glyph.Pin,
                    container = RideColors.Accent,
                    content = Color.Black,
                    small = small,
                    room = topRoom,
                    onClick = askPermission,
                )
            }
            val pin = droppedPin
            if (pin != null) {
                val closeSize = if (small) 44.dp else 52.dp
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    MapPill(
                        labels = if (small) listOf("Go here") else listOf("Navigate here", "Go here"),
                        glyph = Glyph.Flag,
                        container = RideColors.Accent,
                        content = Color.Black,
                        small = small,
                        room = topRoom - closeSize - 8.dp,
                        onClick = {
                            services.navigation.navigateTo(pin)
                            droppedPin = null
                        },
                    )
                    RoundButton(
                        Glyph.Close, "Remove the pin", { droppedPin = null },
                        size = closeSize, container = controlColor,
                    )
                }
            }
        }

        // Work out how many buttons fit, stacked or side by side, and keep the
        // most useful ones when there is not room for all.
        val wanted = buildList {
            if (searchButton) add(MapControl.Search)
            add(MapControl.Theme)
            add(MapControl.ZoomIn)
            add(MapControl.ZoomOut)
            if (hasFix) add(MapControl.Follow)
        }
        val freeHeight = maxHeight - insets.calculateTopPadding() - insets.calculateBottomPadding() - edge * 2
        val freeWidth = maxWidth - insetStart - insetEnd - edge * 2 - ATTRIBUTION_ROOM
        // A stack that would run into the messages along the top stops below them instead.
        val topWidth = with(density) { topSize.width.toDp() }
        val topHeight = with(density) { topSize.height.toDp() }
        val topEnd = if (small) insetStart + edge + topWidth else (maxWidth + insetStart - insetEnd + topWidth) / 2
        val meetsTop = topHeight > 0.dp && topEnd > maxWidth - insetEnd - edge - buttonSize
        val fitStacked = slots(if (meetsTop) freeHeight - topHeight - gap else freeHeight, buttonSize, gap)
        // A row too low for the buttons would squash them into slivers a glove can't hit: none then.
        val fitInRow = if (freeHeight >= buttonSize) slots(freeWidth, buttonSize, gap) else 0
        val stacked = fitStacked >= wanted.size || fitStacked >= fitInRow
        val room = if (stacked) fitStacked else fitInRow
        val keep = CONTROL_PRIORITY.filter { it in wanted }.take(room).toSet()

        val buttonRoom = edge + buttonSize + gap
        val side = if (small) 12.dp else 32.dp
        val pillStyle = LocalTextStyle.current.merge(
            TextStyle(fontSize = if (small) 15.sp else 18.sp, fontWeight = FontWeight.SemiBold),
        )
        val pillPadding = if (small) 18.dp else 28.dp
        // Without location the button that asks for it matters most. Where even "Find me" can't
        // fit beside the stacked buttons, they step aside rather than cut it down to "Find".
        val askCrowded = !hasPermission && !hasFix && stacked &&
            widthOf("Find me", pillStyle) + pillPadding * 2 > maxWidth - side - maxOf(side, buttonRoom)
        // On a small map a dropped pin's two buttons need the full width, so the others step aside.
        val shown = if ((small && droppedPin != null) || askCrowded) emptyList() else wanted.filter { it in keep }

        val controls: @Composable () -> Unit = {
            for (control in shown) {
                when (control) {
                    MapControl.Search -> RoundButton(
                        Glyph.Search, "Search for a place to ride to",
                        onClick = { services.navigation.openSearch() },
                        size = buttonSize, container = controlColor,
                    )
                    MapControl.Theme -> RoundButton(
                        glyph = if (darkMap) Glyph.Sun else Glyph.Moon,
                        description = if (darkMap) "Switch to light map" else "Switch to dark map",
                        onClick = { settings.darkMap = !darkMap },
                        size = buttonSize, container = controlColor,
                    )
                    MapControl.ZoomIn -> RoundButton(
                        Glyph.Plus, "Zoom in", onClick = { zoomBy(1.0) }, size = buttonSize, container = controlColor,
                    )
                    MapControl.ZoomOut -> RoundButton(
                        Glyph.Minus, "Zoom out", onClick = { zoomBy(-1.0) }, size = buttonSize, container = controlColor,
                    )
                    // First tap re-centres on the rider; further taps switch between
                    // heading-up and north-up.
                    MapControl.Follow -> RoundButton(
                        glyph = if (following && northUp) Glyph.North else Glyph.Arrow,
                        description = when {
                            !following -> "Centre on my location"
                            northUp -> "North up. Switch to heading up"
                            else -> "Heading up. Switch to north up"
                        },
                        size = buttonSize,
                        container = if (following) RideColors.Accent else controlColor,
                        content = if (following) Color.Black else RideColors.OnSurface,
                        onClick = {
                            val next = if (following) !northUp else northUp
                            settings.northUp = next
                            map?.locationComponent
                                ?.takeIf { it.isLocationComponentActivated }
                                ?.follow(next, zoom = null)
                        },
                    )
                }
            }
        }
        val controlsModifier = Modifier
            .align(Alignment.BottomEnd)
            .windowInsetsPadding(controlInsets)
            .padding(edge)
        if (stacked) {
            Column(
                controlsModifier,
                verticalArrangement = Arrangement.spacedBy(gap),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { controls() }
        } else {
            Row(controlsModifier, horizontalArrangement = Arrangement.spacedBy(gap)) { controls() }
        }

        // Messages in the middle of the map: stacked, and centred in the room the buttons leave.
        val end = if (stacked && shown.isNotEmpty()) maxOf(side, buttonRoom) else side
        val messageWidth = maxWidth - side - end
        Column(
            Modifier
                .align(Alignment.Center)
                .padding(start = side, end = end, bottom = if (!stacked && shown.isNotEmpty()) buttonRoom else 0.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (loadFailed && style == null) {
                Text(
                    text = if (messageWidth < MESSAGE_FULL_FROM) "Can't load the map." else "Can't load the map. Check your internet connection.",
                    color = RideColors.OnSurface,
                    fontSize = if (small) 14.sp else 16.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(RideColors.Scrim)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                )
            }
            if (!hasPermission && !hasFix) {
                val full = "Show my location"
                Text(
                    text = if (widthOf(full, pillStyle) + pillPadding * 2 <= messageWidth) full else "Find me",
                    color = Color.Black,
                    style = pillStyle,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(28.dp))
                        .background(RideColors.Accent)
                        .clickable(role = Role.Button, onClick = askPermission)
                        .padding(horizontal = pillPadding, vertical = if (small) 12.dp else 18.dp),
                )
            }
        }
    }
}

/** How many buttons of [size] fit into [space] with [gap] between them. */
private fun slots(space: Dp, size: Dp, gap: Dp): Int =
    if (space < size) 0 else ((space + gap) / (size + gap)).toInt()

/**
 * A rounded button with an icon and a word or two, for actions shown over the map.
 * [labels] run from fullest to shortest: the first that fits in [room] shows. Left to
 * wrap, a label that didn't fit would lose its last words without a trace ("Turn on"),
 * so if even the shortest doesn't fit it is cut off with "…" instead.
 */
@Composable
private fun MapPill(
    labels: List<String>,
    glyph: Glyph,
    container: Color,
    content: Color,
    small: Boolean,
    room: Dp,
    onClick: () -> Unit,
) {
    val height = if (small) 44.dp else 52.dp
    val padding = if (small) 14.dp else 20.dp
    val iconSize = if (small) 18.dp else 20.dp
    val spacing = if (small) 8.dp else 10.dp
    val style = LocalTextStyle.current.merge(
        TextStyle(fontSize = if (small) 15.sp else 17.sp, fontWeight = FontWeight.SemiBold),
    )
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val textRoom = room - padding * 2 - iconSize - spacing
    val label = labels.firstOrNull { text ->
        val width = measurer.measure(text, style, maxLines = 1, softWrap = false).size.width
        with(density) { width.toDp() } <= textRoom
    } ?: labels.last()
    Row(
        Modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(container)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = padding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(glyph, content, Modifier.size(iconSize))
        Spacer(Modifier.width(spacing))
        Text(
            label,
            color = content,
            style = style,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Turns on the position marker, fed from the app's shared location source. */
@SuppressLint("MissingPermission") // the marker reads the hub, not Android's location service
private fun LocationComponent.start(
    context: Context,
    style: Style,
    hub: LocationHub,
    onFollowingChanged: (Boolean) -> Unit,
) {
    val options = LocationComponentOptions.builder(context)
        .trackingGesturesManagement(true) // a deliberate drag, not a brush of the screen, stops following
        .accuracyAlpha(0.15f)
        .build()
    val request = LocationEngineRequest.Builder(1_000L)
        .setFastestInterval(500L)
        .setPriority(LocationEngineRequest.PRIORITY_HIGH_ACCURACY)
        .build()
    activateLocationComponent(
        LocationComponentActivationOptions.builder(context, style)
            .locationComponentOptions(options)
            .locationEngine(HubLocationEngine(hub))
            .locationEngineRequest(request)
            .useDefaultLocationEngine(false)
            .build(),
    )
    isLocationComponentEnabled = true
    renderMode = RenderMode.GPS
    addOnCameraTrackingChangedListener(object : OnCameraTrackingChangedListener {
        override fun onCameraTrackingDismissed() = onFollowingChanged(false)
        override fun onCameraTrackingChanged(currentMode: Int) =
            onFollowingChanged(currentMode == CameraMode.TRACKING_GPS || currentMode == CameraMode.TRACKING_GPS_NORTH)
    })
}

@SuppressLint("MissingPermission")
private fun LocationComponent.hasLocation() = lastKnownLocation != null

/** Keeps the camera on the rider. A null [zoom] leaves the current zoom alone. */
private fun LocationComponent.follow(northUp: Boolean, zoom: Double?) {
    val tilt = if (northUp) 0.0 else HEADING_UP_TILT
    // Switched while already following, MapLibre changes the mode but not the camera, which would
    // leave north-up tilted and heading-up flat. The tilt is then moved here.
    val wasFollowing = cameraMode == CameraMode.TRACKING_GPS || cameraMode == CameraMode.TRACKING_GPS_NORTH
    setCameraMode(
        if (northUp) CameraMode.TRACKING_GPS_NORTH else CameraMode.TRACKING_GPS,
        CAMERA_MS,
        zoom,
        null,
        tilt,
        null,
    )
    if (wasFollowing) tiltWhileTracking(tilt, CAMERA_MS)
}

/** Draws [route], its [destination] and a [pin] the rider dropped; empty or null clears each. */
private fun Style.showRoute(route: List<GeoPoint>, destination: GeoPoint?, pin: GeoPoint?) {
    if (getSource(ROUTE_SOURCE) == null) addRouteLayers()
    getSourceAs<GeoJsonSource>(ROUTE_SOURCE)?.setGeoJson(
        if (route.size >= 2) {
            features(Feature.fromGeometry(LineString.fromLngLats(route.map { Point.fromLngLat(it.lon, it.lat) })))
        } else {
            features()
        },
    )
    getSourceAs<GeoJsonSource>(DESTINATION_SOURCE)?.setGeoJson(spot(destination))
    getSourceAs<GeoJsonSource>(PIN_SOURCE)?.setGeoJson(spot(pin))
}

private fun Style.addRouteLayers() {
    addSource(GeoJsonSource(ROUTE_SOURCE))
    addSource(GeoJsonSource(DESTINATION_SOURCE))
    addSource(GeoJsonSource(PIN_SOURCE))
    val layers: List<Layer> = listOf(
        // A darker, wider line underneath gives the route an edge on any map colour.
        LineLayer(ROUTE_CASING_LAYER, ROUTE_SOURCE).withProperties(
            lineColor(ROUTE_CASING_COLOR),
            lineWidth(10f),
            lineCap(Property.LINE_CAP_ROUND),
            lineJoin(Property.LINE_JOIN_ROUND),
        ),
        LineLayer(ROUTE_LAYER, ROUTE_SOURCE).withProperties(
            lineColor(ROUTE_COLOR),
            lineWidth(6.5f),
            lineCap(Property.LINE_CAP_ROUND),
            lineJoin(Property.LINE_JOIN_ROUND),
        ),
        CircleLayer(DESTINATION_LAYER, DESTINATION_SOURCE).withProperties(
            circleRadius(9f),
            circleColor(DESTINATION_COLOR),
            circleStrokeColor(AndroidColor.WHITE),
            circleStrokeWidth(3f),
        ),
        CircleLayer(PIN_LAYER, PIN_SOURCE).withProperties(
            circleRadius(8f),
            circleColor(AndroidColor.WHITE),
            circleStrokeColor(ROUTE_COLOR),
            circleStrokeWidth(4f),
        ),
    )
    val marker = MARKER_LAYERS.firstOrNull { getLayer(it) != null }
    for (layer in layers) {
        if (marker != null) addLayerBelow(layer, marker) else addLayer(layer)
    }
}

private fun features(vararg feature: Feature): FeatureCollection = FeatureCollection.fromFeatures(feature.toList())

private fun spot(point: GeoPoint?): FeatureCollection =
    if (point == null) features() else features(Feature.fromGeometry(Point.fromLngLat(point.lon, point.lat)))
