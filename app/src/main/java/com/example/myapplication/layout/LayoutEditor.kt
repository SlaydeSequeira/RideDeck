package com.example.myapplication.layout

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.myapplication.modules.ModuleKind
import com.example.myapplication.ui.Glyph
import com.example.myapplication.ui.GlyphIcon
import com.example.myapplication.ui.PillButton
import com.example.myapplication.ui.RideColors
import com.example.myapplication.ui.RideDialog
import com.example.myapplication.ui.RideFonts
import com.example.myapplication.ui.RoundButton
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// How far in from a tile's bottom end corner (bottom right, or bottom left in right-to-left
// languages) a touch still counts as grabbing the resize handle. Less on a small tile.
private val HANDLE_REACH = 40.dp
private const val NOTICE_MS = 3_500L

/** A tile being dragged: where it started and how far the finger has moved since. */
private data class TileDrag(val kind: ModuleKind, val resizing: Boolean, val origin: Placement, val offset: Offset)

/** The editor grid's size on screen, in pixels, and where a tile carried a given distance lands. */
private class GridMetrics(
    val cellWidthPx: Float,
    val cellHeightPx: Float,
    val handlePx: Float,
    val columns: Int,
    val rows: Int,
) {
    fun droppedColumn(drag: TileDrag) =
        ((drag.origin.col * cellWidthPx + drag.offset.x) / cellWidthPx).roundToInt().coerceIn(0, columns - drag.origin.cols)

    fun droppedRow(drag: TileDrag) =
        ((drag.origin.row * cellHeightPx + drag.offset.y) / cellHeightPx).roundToInt().coerceIn(0, rows - drag.origin.rows)
}

/** Everything the editor is working on. Kept in one object so the drag gesture always sees current values. */
private class EditorState(initial: RideLayout) {
    var working by mutableStateOf(initial)
    var selected by mutableStateOf<ModuleKind?>(null)
    var drag by mutableStateOf<TileDrag?>(null)
    var notice by mutableStateOf<String?>(null)

    fun update(kind: ModuleKind, change: (Placement) -> Placement) {
        working = working.copy(placements = working.placements.map { if (it.kind == kind) change(it) else it })
    }

    fun add(kind: ModuleKind) {
        val next = working.adding(kind)
        if (next == null) {
            notice = "No room for ${kind.title}. Shrink or remove a tile first."
        } else {
            working = next
            selected = kind
        }
    }

    fun removeSelected() {
        val kind = selected ?: return
        working = working.copy(placements = working.placements.filterNot { it.kind == kind })
        selected = null
    }
}

/**
 * Keeps the arrangement in progress when Android closes the app in the background. What
 * was saved waits until an editor opens again, which may be on another layout (when the
 * app came back on the dashboard instead), so it is only given back to the same layout.
 */
private fun editorStateSaver(layoutId: String) = Saver<EditorState, String>(
    save = { LayoutStore.encode(it.working) },
    restore = { text -> LayoutStore.decode(text)?.takeIf { it.id == layoutId }?.let(::EditorState) },
)

/**
 * Where a rider arranges a layout: drag tiles around a grid, pull a tile's
 * corner to resize it, add modules and take them away. The grid is a scaled
 * picture of the real screen and the tiles are stand-ins, not live modules.
 * Nothing is stored until Save; [onSave] receives the result.
 */
@Composable
fun LayoutEditor(
    layout: RideLayout,
    onCancel: () -> Unit,
    onSave: (RideLayout) -> Unit,
    modifier: Modifier = Modifier,
    /** True for a layout just made in "New layout": nothing of it is stored until Save. */
    isNew: Boolean = false,
) {
    val state = rememberSaveable(layout.id, saver = editorStateSaver(layout.id)) { EditorState(layout) }
    var paletteOpen by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val overlapping = state.working.overlapping()
    val canSave = overlapping.isEmpty()
    val unused = state.working.unused()
    val leave = { if (isNew || state.working != layout) confirmDiscard = true else onCancel() }

    val notice = state.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_MS)
            state.notice = null
        }
    }
    BackHandler { if (paletteOpen) paletteOpen = false else leave() }

    val blocked = overlapping.isNotEmpty()
    val status = when {
        blocked -> "Tiles overlap. Move or shrink the red ones, then save."
        notice != null -> notice
        state.working.placements.isEmpty() -> "Add a module to get started."
        else -> "Drag a tile to move it. Drag its corner to resize."
    }

    // The outer box is the whole screen, system bars included, so that the
    // module sheet can reach the bottom edge. The editor itself keeps clear of the bars.
    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(RideColors.Background)
            .pointerInput(Unit) {}, // nothing underneath should react
    ) {
        val sheetHeight = maxHeight * 0.82f
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(dashboardInsets())) {
            // This box is exactly the space a live dashboard gets, so the grid
            // below can keep its proportions. If the screen hasn't turned to suit
            // the layout (or can't), use the proportions it will have once it has.
            val wide = maxWidth > maxHeight
            val turned = wide == state.working.landscape
            val liveWidth = if (turned) maxWidth else maxHeight
            val liveHeight = if (turned) maxHeight else maxWidth

            val selectedTitle = state.selected?.title
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.fillMaxHeight().width(76.dp).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        RoundButton(Glyph.Close, "Leave the editor", leave, size = 48.dp)
                        RoundButton(
                            Glyph.Plus, "Add a module", { paletteOpen = true },
                            size = 52.dp, enabled = unused.isNotEmpty(),
                        )
                        RoundButton(
                            Glyph.Trash, if (selectedTitle != null) "Remove $selectedTitle" else "Remove the selected tile",
                            state::removeSelected, size = 52.dp, content = RideColors.Danger, enabled = selectedTitle != null,
                        )
                        RoundButton(
                            Glyph.Check, "Save this layout", { onSave(state.working) },
                            size = 56.dp, container = RideColors.Accent, content = Color.Black, enabled = canSave,
                        )
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        // Clear of the back-swipe zone along the screen's side. Only the grid's far side comes
                        // near one: the buttons keep the other side clear.
                        EditorGrid(
                            state, overlapping, liveWidth, liveHeight,
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .windowInsetsPadding(WindowInsets.systemGestures.only(WindowInsetsSides.End)),
                        )
                        StatusLine(status, blocked)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        RoundButton(Glyph.Close, "Leave the editor", leave, size = 48.dp)
                        Column(Modifier.weight(1f)) {
                            Text(
                                state.working.name,
                                color = RideColors.OnSurface,
                                fontSize = 22.sp,
                                fontFamily = RideFonts.Display,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (state.working.landscape) "Editing · sideways" else "Editing · upright",
                                color = RideColors.Muted,
                                fontSize = 13.sp,
                                maxLines = 1,
                            )
                        }
                        PillButton(
                            "Save", Glyph.Check, { onSave(state.working) },
                            container = RideColors.Accent, content = Color.Black, height = 48.dp, enabled = canSave,
                        )
                    }
                    EditorGrid(
                        state, overlapping, liveWidth, liveHeight,
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.systemGestures.only(WindowInsetsSides.Horizontal)),
                    )
                    StatusLine(status, blocked)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PillButton(
                            "Add module", Glyph.Plus, { paletteOpen = true }, Modifier.weight(1f),
                            height = 54.dp, enabled = unused.isNotEmpty(),
                        )
                        PillButton(
                            "Remove", Glyph.Trash, state::removeSelected, Modifier.weight(1f),
                            content = RideColors.Danger, height = 54.dp, enabled = selectedTitle != null,
                        )
                    }
                }
            }
        }

        // The list of modules that can still be added, as a sheet from the bottom.
        AnimatedVisibility(visible = paletteOpen, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable(interactionSource = null, indication = null) { paletteOpen = false },
            )
        }
        AnimatedVisibility(
            visible = paletteOpen,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(dashboardInsets().only(WindowInsetsSides.Horizontal)),
        ) {
            val sheet = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .heightIn(max = sheetHeight)
                    .clip(sheet)
                    .background(RideColors.Surface)
                    .border(1.dp, RideColors.Outline, sheet)
                    .pointerInput(Unit) {}
                    // The sheet runs on under the navigation bar; its list stops above it.
                    .windowInsetsPadding(dashboardInsets().only(WindowInsetsSides.Bottom))
                    .padding(horizontal = 16.dp)
                    .padding(top = 18.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "Add a module",
                    color = RideColors.OnSurface,
                    fontSize = 24.sp,
                    fontFamily = RideFonts.Display,
                    fontWeight = FontWeight.SemiBold,
                )
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (kind in unused) {
                        PaletteRow(kind) {
                            state.add(kind)
                            paletteOpen = false
                        }
                    }
                }
            }
        }
    }

    if (confirmDiscard) {
        RideDialog(
            title = if (isNew) "Discard this new layout?" else "Discard your changes?",
            confirm = "Discard",
            onConfirm = onCancel,
            onDismiss = { confirmDiscard = false },
            destructive = true,
            dismiss = "Keep editing",
        )
    }
}

@Composable
private fun StatusLine(text: String, problem: Boolean) {
    val color by animateColorAsState(if (problem) RideColors.Danger else RideColors.Muted, label = "status")
    Text(
        text,
        color = color,
        fontSize = 14.sp,
        lineHeight = 18.sp,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
}

@Composable
private fun PaletteRow(kind: ModuleKind, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(RideColors.SurfaceHigh)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(kind.title, color = RideColors.OnSurface, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(kind.blurb, color = RideColors.Muted, fontSize = 14.sp, lineHeight = 18.sp)
        }
        GlyphIcon(Glyph.Plus, RideColors.Accent, Modifier.size(22.dp))
    }
}

/** The grid itself: a scaled picture of the dashboard, with a stand-in for each tile. */
@Composable
private fun EditorGrid(
    state: EditorState,
    overlapping: Set<ModuleKind>,
    liveWidth: Dp,
    liveHeight: Dp,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.padding(horizontal = 10.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        val layout = state.working
        val scale = minOf(maxWidth / liveWidth, maxHeight / liveHeight, 1f)
        val width = liveWidth * scale
        val height = liveHeight * scale
        val cellWidth = width / layout.columns
        val cellHeight = height / layout.rows
        val density = LocalDensity.current
        val cellWidthPx = with(density) { cellWidth.toPx() }
        val cellHeightPx = with(density) { cellHeight.toPx() }
        val handlePx = with(density) { HANDLE_REACH.toPx() }
        val columns = layout.columns
        val rows = layout.rows
        val grid = GridMetrics(cellWidthPx, cellHeightPx, handlePx, columns, rows)
        // The grid can change size in the middle of a drag (the line under it growing to two
        // lines, say). The gesture keeps going and reads the size from here as it is now.
        val currentGrid by rememberUpdatedState(grid)
        // In right-to-left languages the tiles are laid out from the grid's right-hand edge.
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

        Box(
            Modifier
                .size(width, height)
                // With gesture navigation, pulling a tile from near the screen's edge towards the middle
                // would be taken as Back. The callers keep the grid out of the back-swipe zones, because
                // Android honours this exclusion for only 200 dp of each edge; it is a second guard.
                .systemGestureExclusion()
                .drawBehind {
                    // A dot at every grid crossing shows where tiles will snap.
                    val dot = 1.5.dp.toPx()
                    for (c in 0..columns) {
                        for (r in 0..rows) {
                            drawCircle(RideColors.Outline, dot, Offset(c * cellWidthPx, r * cellHeightPx))
                        }
                    }
                }
                // The gesture is read here, on the grid, which never moves. Read on
                // a tile, the tile's own motion would distort the drag distance.
                .pointerInput(state, rtl) {
                    val slop = viewConfiguration.touchSlop
                    // Touches are measured from the left edge, tiles placed from the start edge (the
                    // right-hand one in right-to-left languages). Turned round, a touch lands on the
                    // tile under the finger, and a drag goes the way the finger goes.
                    fun fromStart(position: Offset) = if (rtl) Offset(size.width - position.x, position.y) else position
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val start = fromStart(down.position)
                        val at = currentGrid
                        fun under(p: Placement) =
                            start.x >= p.col * at.cellWidthPx && start.x < p.right * at.cellWidthPx &&
                                start.y >= p.row * at.cellHeightPx && start.y < p.bottom * at.cellHeightPx
                        // When tiles overlap, the selected one is drawn on top, so it gets the touch.
                        val tiles = state.working.placements
                        val hit = tiles.lastOrNull { it.kind == state.selected && under(it) } ?: tiles.lastOrNull(::under)
                        state.selected = hit?.kind
                        if (hit == null) return@awaitEachGesture
                        down.consume()
                        // The corner reaches at most 40% of the way across a tile, so that even a small
                        // tile on a small screen can still be carried by its middle.
                        val reach = minOf(at.handlePx, maxOf(hit.cols * at.cellWidthPx, hit.rows * at.cellHeightPx) * 0.4f)
                        val resizing = start.x >= hit.right * at.cellWidthPx - reach &&
                            start.y >= hit.bottom * at.cellHeightPx - reach
                        var moved = false
                        var latest: TileDrag? = null
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                val offset = fromStart(change.position) - start
                                if (!moved && offset.getDistance() > slop) moved = true
                                if (moved) {
                                    val drag = TileDrag(hit.kind, resizing, hit, offset)
                                    latest = drag
                                    state.drag = drag
                                    if (resizing) {
                                        // Resizing snaps as the finger moves, so the result is always visible.
                                        val now = currentGrid
                                        val maxCols = now.columns - hit.col
                                        val maxRows = now.rows - hit.row
                                        val cols = ((hit.cols * now.cellWidthPx + offset.x) / now.cellWidthPx).roundToInt()
                                            .coerceIn(minOf(hit.kind.minCols, maxCols), maxCols)
                                        val rowSpan = ((hit.rows * now.cellHeightPx + offset.y) / now.cellHeightPx).roundToInt()
                                            .coerceIn(minOf(hit.kind.minRows, maxRows), maxRows)
                                        state.update(hit.kind) { it.copy(cols = cols, rows = rowSpan) }
                                    }
                                }
                                change.consume()
                                if (!change.pressed) break
                            }
                            val dropped = latest
                            if (dropped != null && !resizing) {
                                val now = currentGrid
                                state.update(hit.kind) { it.copy(col = now.droppedColumn(dropped), row = now.droppedRow(dropped)) }
                            }
                        } finally {
                            // Also when the gesture is cut short, so no tile is left looking picked up.
                            state.drag = null
                        }
                    }
                },
        ) {
            // Where the tile being moved will land if it is let go now.
            val moving = state.drag?.takeIf { !it.resizing }
            if (moving != null) {
                val landing = moving.origin.copy(col = grid.droppedColumn(moving), row = grid.droppedRow(moving))
                val clash = layout.placements.any { it.kind != moving.kind && it.overlaps(landing) }
                val color = if (clash) RideColors.Danger else RideColors.Accent
                Box(
                    Modifier
                        .offset(cellWidth * landing.col, cellHeight * landing.row)
                        .size(cellWidth * landing.cols, cellHeight * landing.rows)
                        .padding(TILE_GAP / 2)
                        .clip(TILE_SHAPE)
                        .background(color.copy(alpha = 0.16f))
                        .border(2.dp, color, TILE_SHAPE),
                )
            }

            for (placement in layout.placements) {
                key(placement.kind) {
                    EditorTile(
                        placement = placement,
                        drag = state.drag?.takeIf { it.kind == placement.kind },
                        selected = state.selected == placement.kind,
                        clashing = placement.kind in overlapping,
                        cellWidth = cellWidth,
                        cellHeight = cellHeight,
                        gridWidth = width,
                        gridHeight = height,
                    )
                }
            }
        }
    }
}

/** A stand-in for one module while editing: its name, its size in cells and a corner to pull. */
@Composable
private fun EditorTile(
    placement: Placement,
    drag: TileDrag?,
    selected: Boolean,
    clashing: Boolean,
    cellWidth: Dp,
    cellHeight: Dp,
    gridWidth: Dp,
    gridHeight: Dp,
) {
    val density = LocalDensity.current
    val tileWidth = cellWidth * placement.cols
    val tileHeight = cellHeight * placement.rows
    val carried = drag != null && !drag.resizing

    // While carried the tile follows the finger exactly; let go, it springs to its cell.
    val targetX: Dp
    val targetY: Dp
    if (drag != null && carried) {
        val reachX = (gridWidth - tileWidth).coerceAtLeast(0.dp)
        val reachY = (gridHeight - tileHeight).coerceAtLeast(0.dp)
        targetX = (cellWidth * drag.origin.col + with(density) { drag.offset.x.toDp() }).coerceIn(0.dp, reachX)
        targetY = (cellHeight * drag.origin.row + with(density) { drag.offset.y.toDp() }).coerceIn(0.dp, reachY)
    } else {
        targetX = cellWidth * placement.col
        targetY = cellHeight * placement.row
    }
    val settle = spring<Dp>(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow)
    val x by animateDpAsState(targetX, if (carried) snap() else settle, label = "x")
    val y by animateDpAsState(targetY, if (carried) snap() else settle, label = "y")
    val width by animateDpAsState(tileWidth, settle, label = "width")
    val height by animateDpAsState(tileHeight, settle, label = "height")
    val lift by animateFloatAsState(if (carried) 1f else 0f, label = "lift")

    val edge by animateColorAsState(
        when {
            clashing -> RideColors.Danger
            selected -> RideColors.Accent
            else -> RideColors.Outline
        },
        label = "edge",
    )
    val fill by animateColorAsState(
        when {
            clashing -> Color(0xFF3A1614)
            selected -> RideColors.SurfaceHigh
            else -> RideColors.Surface
        },
        label = "fill",
    )

    Box(
        Modifier
            .zIndex(if (drag != null) 2f else if (selected) 1f else 0f)
            .offset { IntOffset(x.roundToPx(), y.roundToPx()) }
            .size(width, height)
            .padding(TILE_GAP / 2)
            .graphicsLayer {
                val grow = 1f + 0.04f * lift
                scaleX = grow
                scaleY = grow
                alpha = 1f - 0.1f * lift
                shadowElevation = 16.dp.toPx() * lift
                shape = TILE_SHAPE
                clip = true
            }
            .background(fill)
            .border(if (selected || clashing) 2.dp else 1.dp, edge, TILE_SHAPE)
            .semantics {
                contentDescription = "${placement.kind.title}, ${placement.cols} by ${placement.rows} cells" +
                    if (selected) ", selected" else ""
            },
    ) {
        Column(
            Modifier.align(Alignment.Center).padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                placement.kind.title,
                color = RideColors.OnSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${placement.cols} × ${placement.rows}",
                color = RideColors.Muted,
                fontSize = 13.sp,
                fontFamily = RideFonts.Display,
                maxLines = 1,
            )
        }
        // The corner to pull is the bottom end one, which is bottom left in right-to-left languages.
        val mirror = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        GlyphIcon(
            Glyph.Corner,
            if (selected) RideColors.Accent else RideColors.Muted,
            Modifier.align(Alignment.BottomEnd).padding(5.dp).size(18.dp).graphicsLayer { scaleX = mirror },
        )
    }
}
