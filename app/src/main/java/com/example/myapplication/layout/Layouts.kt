package com.example.myapplication.layout

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.example.myapplication.modules.ModuleKind
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A dashboard grid is this many cells across its short side and [GRID_LONG] along its long side. */
const val GRID_SHORT = 6
const val GRID_LONG = 12

/** One tile on a dashboard: which module, where its top-left cell is, and how many cells it covers. */
data class Placement(val kind: ModuleKind, val col: Int, val row: Int, val cols: Int, val rows: Int) {
    val right: Int get() = col + cols
    val bottom: Int get() = row + rows

    fun overlaps(other: Placement): Boolean =
        col < other.right && other.col < right && row < other.bottom && other.row < bottom
}

/**
 * A dashboard the rider arranged. A layout belongs to one orientation, because
 * a grid made for an upright phone makes no sense on its side; showing it
 * turns the screen to match.
 */
data class RideLayout(
    val id: String,
    val name: String,
    val landscape: Boolean,
    val placements: List<Placement>,
) {
    val columns: Int get() = if (landscape) GRID_LONG else GRID_SHORT
    val rows: Int get() = if (landscape) GRID_SHORT else GRID_LONG

    /** The modules whose tiles lie on top of another tile. A layout with any cannot be saved. */
    fun overlapping(): Set<ModuleKind> = buildSet {
        for (i in placements.indices) {
            for (j in i + 1 until placements.size) {
                if (placements[i].overlaps(placements[j])) {
                    add(placements[i].kind)
                    add(placements[j].kind)
                }
            }
        }
    }

    /** The modules that are not on this layout yet. Each module appears at most once. */
    fun unused(): List<ModuleKind> = ModuleKind.entries.filter { kind -> placements.none { it.kind == kind } }

    /**
     * This layout with [kind] added in the first free space that holds it:
     * at its usual size if possible, otherwise shrunk towards its minimum.
     * Null when even the minimum doesn't fit anywhere.
     */
    fun adding(kind: ModuleKind): RideLayout? {
        val sizes = buildList {
            for (c in minOf(kind.defaultCols, columns) downTo kind.minCols) {
                for (r in minOf(kind.defaultRows, rows) downTo kind.minRows) add(c to r)
            }
        }.sortedByDescending { (c, r) -> c * r }
        for ((c, r) in sizes) {
            for (row in 0..rows - r) {
                for (col in 0..columns - c) {
                    val candidate = Placement(kind, col, row, c, r)
                    if (placements.none { it.overlaps(candidate) }) return copy(placements = placements + candidate)
                }
            }
        }
        return null
    }
}

/** Ready-made starting points offered when the rider creates a layout. */
enum class LayoutTemplate(val title: String, val blurb: String) {
    RIDER("Rider dash", "Navigation, map, speed, ride tracker and music"),
    COCKPIT("Cockpit", "Every instrument at once, no map"),
    TOURING("Touring", "Map and directions, fuel range, daylight left, wind and music"),
    COMMUTE("Commute", "Map, speed, gear advice, quick controls and music"),
    HIGHWAY("Highway", "Big speed and directions, fuel range, side wind, weather and music"),
    ADVENTURE("Adventure", "Map, compass, altitude, daylight left and weather for trails and passes"),
    ROAD_VIEW("Road view", "Live view of the road from the back camera, speed, directions and music"),
    BLANK("Blank", "Start empty and add what you want"),
    ;

    fun placements(landscape: Boolean): List<Placement> = when (this) {
        BLANK -> emptyList()
        // No map: the speedometer is the hero and the directions sit above it.
        HIGHWAY -> if (landscape) {
            listOf(
                Placement(ModuleKind.SPEEDOMETER, 0, 0, 6, 4),
                Placement(ModuleKind.NAVIGATION, 6, 0, 6, 2),
                Placement(ModuleKind.WEATHER, 6, 2, 3, 2),
                Placement(ModuleKind.SESSION, 9, 2, 3, 2),
                Placement(ModuleKind.FUEL, 0, 4, 3, 2),
                Placement(ModuleKind.WIND, 3, 4, 3, 2),
                Placement(ModuleKind.PLAYER, 6, 4, 6, 2),
            )
        } else {
            listOf(
                Placement(ModuleKind.NAVIGATION, 0, 0, 6, 2),
                Placement(ModuleKind.SPEEDOMETER, 0, 2, 6, 4),
                Placement(ModuleKind.FUEL, 0, 6, 3, 2),
                Placement(ModuleKind.WIND, 3, 6, 3, 2),
                Placement(ModuleKind.WEATHER, 0, 8, 3, 2),
                Placement(ModuleKind.SESSION, 3, 8, 3, 2),
                Placement(ModuleKind.PLAYER, 0, 10, 6, 2),
            )
        }
        // The map searches and guides by itself here; two round dials sit side by side under it.
        ADVENTURE -> if (landscape) {
            listOf(
                Placement(ModuleKind.MAP, 0, 0, 6, 6),
                Placement(ModuleKind.SPEEDOMETER, 6, 0, 3, 2),
                Placement(ModuleKind.COMPASS, 9, 0, 3, 2),
                Placement(ModuleKind.ALTITUDE, 6, 2, 3, 2),
                Placement(ModuleKind.DAYLIGHT, 9, 2, 3, 2),
                Placement(ModuleKind.WEATHER, 6, 4, 3, 2),
                Placement(ModuleKind.SESSION, 9, 4, 3, 2),
            )
        } else {
            listOf(
                Placement(ModuleKind.MAP, 0, 0, 6, 5),
                Placement(ModuleKind.SPEEDOMETER, 0, 5, 3, 3),
                Placement(ModuleKind.COMPASS, 3, 5, 3, 3),
                Placement(ModuleKind.ALTITUDE, 0, 8, 3, 2),
                Placement(ModuleKind.DAYLIGHT, 3, 8, 3, 2),
                Placement(ModuleKind.WEATHER, 0, 10, 3, 2),
                Placement(ModuleKind.SESSION, 3, 10, 3, 2),
            )
        }
        // The rider dash with the back camera, facing the road from the bars, where the map was.
        ROAD_VIEW -> if (landscape) {
            listOf(
                Placement(ModuleKind.CAMERA_BACK, 0, 0, 6, 6),
                Placement(ModuleKind.NAVIGATION, 6, 0, 6, 2),
                Placement(ModuleKind.SPEEDOMETER, 6, 2, 3, 2),
                Placement(ModuleKind.SESSION, 9, 2, 3, 2),
                Placement(ModuleKind.PLAYER, 6, 4, 6, 2),
            )
        } else {
            listOf(
                Placement(ModuleKind.NAVIGATION, 0, 0, 6, 2),
                Placement(ModuleKind.CAMERA_BACK, 0, 2, 6, 5),
                Placement(ModuleKind.SPEEDOMETER, 0, 7, 3, 3),
                Placement(ModuleKind.SESSION, 3, 7, 3, 3),
                Placement(ModuleKind.PLAYER, 0, 10, 6, 2),
            )
        }
        TOURING -> if (landscape) {
            listOf(
                Placement(ModuleKind.MAP, 0, 0, 6, 6),
                Placement(ModuleKind.NAVIGATION, 6, 0, 6, 2),
                Placement(ModuleKind.FUEL, 6, 2, 3, 2),
                Placement(ModuleKind.DAYLIGHT, 9, 2, 3, 2),
                Placement(ModuleKind.WIND, 6, 4, 3, 2),
                Placement(ModuleKind.PLAYER, 9, 4, 3, 2),
            )
        } else {
            listOf(
                Placement(ModuleKind.NAVIGATION, 0, 0, 6, 2),
                Placement(ModuleKind.MAP, 0, 2, 6, 4),
                Placement(ModuleKind.FUEL, 0, 6, 3, 2),
                Placement(ModuleKind.DAYLIGHT, 3, 6, 3, 2),
                Placement(ModuleKind.WIND, 0, 8, 3, 2),
                Placement(ModuleKind.SPEEDOMETER, 3, 8, 3, 2),
                Placement(ModuleKind.PLAYER, 0, 10, 6, 2),
            )
        }
        COMMUTE -> if (landscape) {
            listOf(
                Placement(ModuleKind.MAP, 0, 0, 6, 6),
                Placement(ModuleKind.CONTROLS, 6, 0, 6, 2),
                Placement(ModuleKind.SPEEDOMETER, 6, 2, 3, 2),
                Placement(ModuleKind.GEAR, 9, 2, 3, 2),
                Placement(ModuleKind.PLAYER, 6, 4, 6, 2),
            )
        } else {
            listOf(
                Placement(ModuleKind.MAP, 0, 0, 6, 5),
                Placement(ModuleKind.SPEEDOMETER, 0, 5, 3, 2),
                Placement(ModuleKind.GEAR, 3, 5, 3, 2),
                Placement(ModuleKind.CONTROLS, 0, 7, 6, 2),
                Placement(ModuleKind.CLOCK, 0, 9, 3, 1),
                Placement(ModuleKind.WEATHER, 3, 9, 3, 1),
                Placement(ModuleKind.PLAYER, 0, 10, 6, 2),
            )
        }
        RIDER -> if (landscape) {
            listOf(
                Placement(ModuleKind.MAP, 0, 0, 6, 6),
                Placement(ModuleKind.NAVIGATION, 6, 0, 6, 2),
                Placement(ModuleKind.SPEEDOMETER, 6, 2, 3, 2),
                Placement(ModuleKind.SESSION, 9, 2, 3, 2),
                Placement(ModuleKind.PLAYER, 6, 4, 6, 2),
            )
        } else {
            listOf(
                Placement(ModuleKind.NAVIGATION, 0, 0, 6, 2),
                Placement(ModuleKind.MAP, 0, 2, 6, 5),
                Placement(ModuleKind.SPEEDOMETER, 0, 7, 3, 2),
                Placement(ModuleKind.SESSION, 3, 7, 3, 3),
                Placement(ModuleKind.CLOCK, 0, 9, 3, 1),
                Placement(ModuleKind.PLAYER, 0, 10, 6, 2),
            )
        }
        COCKPIT -> if (landscape) {
            listOf(
                Placement(ModuleKind.SPEEDOMETER, 0, 0, 5, 4),
                Placement(ModuleKind.SESSION, 5, 0, 4, 4),
                Placement(ModuleKind.LEAN, 9, 0, 3, 2),
                Placement(ModuleKind.COMPASS, 9, 2, 3, 2),
                Placement(ModuleKind.ALTITUDE, 0, 4, 3, 1),
                Placement(ModuleKind.CLOCK, 0, 5, 3, 1),
                Placement(ModuleKind.PLAYER, 3, 4, 6, 2),
                Placement(ModuleKind.WEATHER, 9, 4, 3, 2),
            )
        } else {
            listOf(
                Placement(ModuleKind.SPEEDOMETER, 0, 0, 6, 4),
                Placement(ModuleKind.LEAN, 0, 4, 3, 2),
                Placement(ModuleKind.COMPASS, 3, 4, 3, 2),
                Placement(ModuleKind.SESSION, 0, 6, 6, 3),
                Placement(ModuleKind.ALTITUDE, 0, 9, 3, 1),
                Placement(ModuleKind.CLOCK, 3, 9, 3, 1),
                Placement(ModuleKind.WEATHER, 0, 10, 3, 2),
                Placement(ModuleKind.PLAYER, 3, 10, 3, 2),
            )
        }
    }
}

/**
 * The rider's saved layouts and which one is showing. The built-in classic
 * layout (map and music with a draggable bar) is not stored here: it is what
 * shows when [active] is null, and it can't be edited or deleted.
 *
 * [layouts] and [activeId] are Compose state. Use from the main thread.
 */
class LayoutStore(context: Context) {
    private val prefs = context.getSharedPreferences("ride_layouts", Context.MODE_PRIVATE)

    var layouts: List<RideLayout> by mutableStateOf(load())
        private set

    var activeId: String by mutableStateOf(prefs.getString(KEY_ACTIVE, CLASSIC_ID) ?: CLASSIC_ID)
        private set

    init {
        // A fresh install opens on the rider dash instead of classic. This runs once:
        // afterwards both keys are stored, so a rider who deletes the dash or picks
        // classic keeps that choice, and riders who already had layouts are left alone.
        if (!prefs.contains(KEY_LAYOUTS) && !prefs.contains(KEY_ACTIVE)) {
            val dash = draft(LayoutTemplate.RIDER.title, landscape = false, LayoutTemplate.RIDER)
            save(dash)
            activate(dash.id)
        }
    }

    /** The layout on screen, or null for the classic one. */
    val active: RideLayout? get() = layouts.firstOrNull { it.id == activeId }

    /** Shows the layout with this id from now on, including after a restart. Pass [CLASSIC_ID] for classic. */
    fun activate(id: String) {
        activeId = id
        prefs.edit { putString(KEY_ACTIVE, id) }
    }

    /** Adds [layout], or replaces the saved layout with the same id. */
    fun save(layout: RideLayout) {
        layouts = if (layouts.any { it.id == layout.id }) {
            layouts.map { if (it.id == layout.id) layout else it }
        } else {
            layouts + layout
        }
        persist()
    }

    fun rename(id: String, name: String) {
        layouts = layouts.map { if (it.id == id) it.copy(name = name) else it }
        persist()
    }

    /** Removes a layout. If it was showing, the classic layout takes over. */
    fun delete(id: String) {
        layouts = layouts.filterNot { it.id == id }
        persist()
        if (activeId == id) activate(CLASSIC_ID)
    }

    /** A new, unsaved layout. Nothing is stored until [save] is called with it. */
    fun draft(name: String, landscape: Boolean, template: LayoutTemplate) = RideLayout(
        id = "layout-" + UUID.randomUUID(),
        name = name.trim().ifEmpty { suggestName() },
        landscape = landscape,
        placements = template.placements(landscape),
    )

    /** "My layout", then "My layout 2" and so on, skipping names already taken. */
    fun suggestName(): String {
        val taken = layouts.map { it.name }.toSet()
        if (DEFAULT_NAME !in taken) return DEFAULT_NAME
        var n = 2
        while ("$DEFAULT_NAME $n" in taken) n++
        return "$DEFAULT_NAME $n"
    }

    private fun persist() {
        val array = JSONArray()
        for (layout in layouts) array.put(toJson(layout))
        prefs.edit { putString(KEY_LAYOUTS, array.toString()) }
    }

    private fun load(): List<RideLayout> = runCatching {
        val array = JSONArray(prefs.getString(KEY_LAYOUTS, null) ?: "[]")
        (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let { parse(it) } }
    }.getOrDefault(emptyList())

    companion object {
        const val CLASSIC_ID = "classic"
        private const val DEFAULT_NAME = "My layout"
        private const val KEY_LAYOUTS = "layouts"
        private const val KEY_ACTIVE = "active"

        /** [layout] written out the way the store keeps it. */
        internal fun encode(layout: RideLayout): String = toJson(layout).toString()

        /** A layout read back from what [encode] wrote, or null when it can't be read. */
        internal fun decode(text: String): RideLayout? = runCatching { parse(JSONObject(text)) }.getOrNull()

        private fun toJson(layout: RideLayout): JSONObject {
            val tiles = JSONArray()
            for (p in layout.placements) {
                tiles.put(
                    JSONObject()
                        .put("kind", p.kind.name)
                        .put("col", p.col)
                        .put("row", p.row)
                        .put("cols", p.cols)
                        .put("rows", p.rows),
                )
            }
            return JSONObject()
                .put("id", layout.id)
                .put("name", layout.name)
                .put("landscape", layout.landscape)
                .put("tiles", tiles)
        }

        private fun parse(json: JSONObject): RideLayout? {
            val id = json.optString("id").ifEmpty { return null }
            val landscape = json.optBoolean("landscape")
            val columns = if (landscape) GRID_LONG else GRID_SHORT
            val rows = if (landscape) GRID_SHORT else GRID_LONG
            val tiles = json.optJSONArray("tiles") ?: JSONArray()
            val seen = HashSet<ModuleKind>()
            val placements = (0 until tiles.length()).mapNotNull { index ->
                val tile = tiles.optJSONObject(index) ?: return@mapNotNull null
                // A module this version doesn't know (saved by a newer one) is skipped, not fatal.
                val kind = ModuleKind.entries.firstOrNull { it.name == tile.optString("kind") } ?: return@mapNotNull null
                if (!seen.add(kind)) return@mapNotNull null
                val cols = tile.optInt("cols", kind.defaultCols).coerceIn(kind.minCols, columns)
                val rowSpan = tile.optInt("rows", kind.defaultRows).coerceIn(kind.minRows, rows)
                Placement(
                    kind = kind,
                    col = tile.optInt("col").coerceIn(0, columns - cols),
                    row = tile.optInt("row").coerceIn(0, rows - rowSpan),
                    cols = cols,
                    rows = rowSpan,
                )
            }
            return RideLayout(id, json.optString("name").ifEmpty { DEFAULT_NAME }, landscape, placements)
        }
    }
}

/**
 * Keeps a layout that is open in the editor, or none, when Android closes the
 * app in the background: on the way back the editor opens again on it, instead
 * of the rider's unsaved arranging being lost. Use with rememberSaveable.
 */
val RideLayoutSaver: Saver<RideLayout?, String> = Saver(
    save = { layout -> layout?.let { LayoutStore.encode(it) } },
    restore = { text -> LayoutStore.decode(text) },
)
