package com.example.myapplication.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.myapplication.BuildConfig
import com.example.myapplication.core.DemoRide
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.Vehicle
import com.example.myapplication.layout.LayoutStore
import com.example.myapplication.layout.LayoutTemplate
import com.example.myapplication.layout.RideLayout
import com.example.myapplication.layout.dashboardInsets
import com.example.myapplication.modules.instruments.RideUnderwayCard

private const val MAX_NAME_LENGTH = 24
private val ROW_SHAPE = RoundedCornerShape(18.dp)

/** The settings sheet is never wider than this; on a narrower screen it takes the whole width. */
internal val SETTINGS_PANEL_MAX_WIDTH = 440.dp

/**
 * The settings sheet: choose, create, edit, rename and delete layouts, and set
 * the few app-wide choices. [onEdit] is called with the layout to open in the
 * editor, either a saved one or a brand-new one that isn't stored yet.
 */
@Composable
fun SettingsPanel(
    services: RideServices,
    store: LayoutStore,
    onClose: () -> Unit,
    onEdit: (RideLayout) -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = services.settings
    val active = store.active
    val demo by services.location.simulating.collectAsStateWithLifecycle()

    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }

    BackHandler(onBack = onClose)

    // The sheet sits against the screen's end edge. Its start edge only reaches the screen's edge,
    // where a sideways phone has its camera cutout or navigation bar, when it takes the whole width.
    val clearOf = if (LocalWindowInfo.current.containerDpSize.width > SETTINGS_PANEL_MAX_WIDTH) {
        WindowInsetsSides.Vertical + WindowInsetsSides.End
    } else {
        WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal
    }

    Column(
        modifier
            .fillMaxHeight()
            .background(RideColors.Background)
            .pointerInput(Unit) {} // touches must not fall through to the dashboard
            .windowInsetsPadding(dashboardInsets().only(clearOf)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Settings",
                color = RideColors.OnSurface,
                fontSize = 30.sp,
                fontFamily = RideFonts.Display,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            RoundButton(Glyph.Close, "Close settings", onClose, size = 48.dp)
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RideUnderwayCard(services, Modifier.padding(top = 8.dp))
            SectionTitle("Layouts")
            LayoutRow(
                name = "Classic",
                detail = "Map and music, with a bar you drag",
                layout = null,
                selected = active == null,
                onClick = { store.activate(LayoutStore.CLASSIC_ID) },
            )
            for (layout in store.layouts) {
                LayoutRow(
                    name = layout.name,
                    detail = describe(layout),
                    layout = layout,
                    selected = layout.id == store.activeId,
                    onClick = { store.activate(layout.id) },
                )
            }
            if (active != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        "Edit", Glyph.Pencil, { onEdit(active) }, Modifier.weight(1f),
                        container = RideColors.Accent, content = Color.Black, height = 48.dp,
                    )
                    PillButton("Rename", null, { renaming = true }, Modifier.weight(1f), height = 48.dp)
                    PillButton(
                        "Delete", null, { deleting = true }, Modifier.weight(1f),
                        content = RideColors.Danger, height = 48.dp,
                    )
                }
            } else {
                Caption("Classic stays as it is. Make a layout of your own to arrange the modules your way.")
            }
            PillButton(
                "New layout", Glyph.Plus, { creating = true }, Modifier.fillMaxWidth(),
                container = if (active == null) RideColors.Accent else RideColors.SurfaceHigh,
                content = if (active == null) Color.Black else RideColors.OnSurface,
                height = 52.dp,
            )

            SectionTitle("Speed and distance")
            Segmented(
                options = UnitSystem.entries,
                selected = settings.units,
                label = { if (it == UnitSystem.METRIC) "km/h" else "mph" },
                onSelect = { settings.units = it },
            )

            SectionTitle("You ride a")
            Segmented(
                options = Vehicle.entries,
                selected = settings.vehicle,
                label = { it.label },
                onSelect = { settings.vehicle = it },
            )
            Caption("Navigation picks roads that suit it. It applies from the next route.")

            // The map's light and dark look is switched with the sun/moon button on the map itself.

            if (BuildConfig.DEBUG) {
                SectionTitle("Try it at your desk")
                SwitchRow(
                    title = "Demo ride",
                    detail = "Pretends you are riding around a park in Berlin, so every tile has something to show",
                    checked = demo,
                    onChange = { if (it) DemoRide.start(services) else DemoRide.stop(services) },
                )
            }

            SectionTitle("About")
            Caption(
                "No account, no ads, no tracking. To do their job, the map, navigation, place search and " +
                    "weather send the area you are in to the services that provide them.",
            )
            Caption(
                "Map data © OpenStreetMap contributors, drawn with MapLibre from OpenFreeMap tiles. " +
                    "Routes: Valhalla on the FOSSGIS server. Place search: Photon by komoot. " +
                    "Weather: Open-Meteo. Typeface: Barlow.",
            )
        }
    }

    if (creating) {
        NewLayoutDialog(
            suggestedName = store.suggestName(),
            onDismiss = { creating = false },
            onCreate = { name, landscape, template ->
                creating = false
                onEdit(store.draft(name, landscape, template))
            },
        )
    }
    if (renaming && active != null) {
        var name by remember(active.id) { mutableStateOf(active.name) }
        val save = {
            if (name.isNotBlank()) store.rename(active.id, name.trim())
            renaming = false
        }
        RideDialog(
            title = "Rename layout",
            confirm = "Save",
            onConfirm = save,
            onDismiss = { renaming = false },
            confirmEnabled = name.isNotBlank(),
        ) {
            RideTextField(name, { if (it.length <= MAX_NAME_LENGTH) name = it }, "Layout name", onDone = save)
        }
    }
    if (deleting && active != null) {
        RideDialog(
            title = "Delete \"${active.name}\"?",
            confirm = "Delete",
            onConfirm = {
                deleting = false
                store.delete(active.id)
            },
            onDismiss = { deleting = false },
            destructive = true,
        ) {
            Caption("The layout is removed for good. You will be back on Classic.")
        }
    }
}

private fun describe(layout: RideLayout): String {
    val count = layout.placements.size
    val modules = if (count == 1) "1 module" else "$count modules"
    return (if (layout.landscape) "Landscape" else "Portrait") + " · " + modules
}

/** One layout in the list: a tiny picture of it, its name, and a tick when it is the one showing. */
@Composable
private fun LayoutRow(name: String, detail: String, layout: RideLayout?, selected: Boolean, onClick: () -> Unit) {
    val edge by animateColorAsState(if (selected) RideColors.Accent else RideColors.Outline, label = "row edge")
    val fill by animateColorAsState(if (selected) RideColors.AccentDim else RideColors.Surface, label = "row fill")
    Row(
        Modifier
            .fillMaxWidth()
            .clip(ROW_SHAPE)
            .background(fill)
            .border(if (selected) 2.dp else 1.dp, edge, ROW_SHAPE)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LayoutThumbnail(layout, selected)
        Column(Modifier.weight(1f)) {
            Text(
                name,
                color = RideColors.OnSurface,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(detail, color = RideColors.Muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(RideColors.Accent), contentAlignment = Alignment.Center) {
                GlyphIcon(Glyph.Check, Color.Black, Modifier.size(16.dp))
            }
        }
    }
}

/** A miniature of a layout's tiles. With no layout it draws the classic split: map above, music below. */
@Composable
private fun LayoutThumbnail(layout: RideLayout?, selected: Boolean) {
    val landscape = layout?.landscape ?: false
    val tile = if (selected) RideColors.Accent else RideColors.Muted.copy(alpha = 0.6f)
    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        Canvas(if (landscape) Modifier.size(56.dp, 28.dp) else Modifier.size(28.dp, 56.dp)) {
            val edge = 2.5.dp.toPx()
            val gap = 1.2.dp.toPx()
            val corner = CornerRadius(1.6.dp.toPx())
            drawRoundRect(RideColors.SurfaceHigh, cornerRadius = CornerRadius(5.dp.toPx()))
            val width = size.width - 2 * edge
            val height = size.height - 2 * edge
            if (layout == null) {
                val split = height * 0.64f
                drawRoundRect(tile, Offset(edge, edge), Size(width, split - gap), corner)
                drawRoundRect(tile, Offset(edge, edge + split + gap), Size(width, height - split - gap), corner, alpha = 0.6f)
            } else {
                val cellWidth = width / layout.columns
                val cellHeight = height / layout.rows
                for (p in layout.placements) {
                    drawRoundRect(
                        color = tile,
                        topLeft = Offset(edge + p.col * cellWidth + gap / 2, edge + p.row * cellHeight + gap / 2),
                        size = Size(p.cols * cellWidth - gap, p.rows * cellHeight - gap),
                        cornerRadius = corner,
                    )
                }
            }
        }
    }
}

/** A row of mutually exclusive choices, the chosen one filled in. */
@Composable
private fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(26.dp))
            .background(RideColors.SurfaceHigh)
            .padding(4.dp),
    ) {
        for (option in options) {
            val on = option == selected
            val fill by animateColorAsState(if (on) RideColors.Accent else Color.Transparent, label = "segment")
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(22.dp))
                    .background(fill)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(option) }),
                contentAlignment = Alignment.Center,
            ) {
                // Each choice is one word. With large text on a narrow phone, "Motorcycle" in a third
                // of the row would break in the middle of the word; it shrinks to fit instead.
                Text(
                    label(option),
                    color = if (on) Color.Black else RideColors.OnSurface,
                    autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 16.sp),
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(ROW_SHAPE)
            .background(RideColors.Surface)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = RideColors.OnSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = RideColors.Muted, fontSize = 14.sp, lineHeight = 18.sp)
        }
        // The whole row is the switch; this one only draws it.
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = RideColors.Accent,
                uncheckedThumbColor = RideColors.Muted,
                uncheckedTrackColor = RideColors.SurfaceHigh,
                uncheckedBorderColor = RideColors.Outline,
            ),
        )
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, color = RideColors.Muted, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 4.dp))
}

@Composable
private fun NewLayoutDialog(
    suggestedName: String,
    onDismiss: () -> Unit,
    onCreate: (name: String, landscape: Boolean, template: LayoutTemplate) -> Unit,
) {
    val window = LocalWindowInfo.current.containerSize
    var name by remember { mutableStateOf(suggestedName) }
    // Start with the way the phone is being held: that is most likely how it is mounted.
    var landscape by remember { mutableStateOf(window.width > window.height) }
    var template by remember { mutableStateOf(LayoutTemplate.RIDER) }

    RideDialog(
        title = "New layout",
        confirm = "Create",
        onConfirm = { onCreate(name, landscape, template) },
        onDismiss = onDismiss,
    ) {
        RideTextField(name, { if (it.length <= MAX_NAME_LENGTH) name = it }, suggestedName)
        SectionTitle("Phone is mounted")
        Segmented(
            options = listOf(false, true),
            selected = landscape,
            label = { if (it) "Sideways" else "Upright" },
            onSelect = { landscape = it },
        )
        SectionTitle("Start from")
        for (option in LayoutTemplate.entries) {
            val on = option == template
            val edge by animateColorAsState(if (on) RideColors.Accent else RideColors.Outline, label = "template edge")
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (on) RideColors.AccentDim else RideColors.SurfaceHigh)
                    .border(if (on) 2.dp else 1.dp, edge, RoundedCornerShape(16.dp))
                    .selectable(selected = on, role = Role.RadioButton, onClick = { template = option })
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                Text(option.title, color = RideColors.OnSurface, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(option.blurb, color = RideColors.Muted, fontSize = 14.sp, lineHeight = 18.sp)
            }
        }
    }
}
