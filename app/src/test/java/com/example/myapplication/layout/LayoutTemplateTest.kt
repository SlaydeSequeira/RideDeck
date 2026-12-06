package com.example.myapplication.layout

import com.example.myapplication.modules.ModuleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every ready-made layout fits its grid, has no tiles on top of each other, and respects each tile's minimum size. */
class LayoutTemplateTest {

    @Test
    fun everyTemplateFits() {
        for (template in LayoutTemplate.entries) {
            for (landscape in listOf(false, true)) {
                val layout = RideLayout("test", template.title, landscape, template.placements(landscape))
                val where = "${template.name} ${if (landscape) "landscape" else "portrait"}"
                assertTrue("$where overlaps: ${layout.overlapping()}", layout.overlapping().isEmpty())
                for (p in layout.placements) {
                    assertTrue("$where: ${p.kind} leaves the grid", p.col >= 0 && p.row >= 0 && p.right <= layout.columns && p.bottom <= layout.rows)
                    assertTrue("$where: ${p.kind} is below its minimum size", p.cols >= p.kind.minCols && p.rows >= p.kind.minRows)
                }
                assertEquals("$where repeats a module", layout.placements.size, layout.placements.map { it.kind }.toSet().size)
            }
        }
    }

    @Test
    fun riderDashIsUnchanged() {
        // New installs open on this one; new modules go into new layouts, never into it.
        assertEquals(
            listOf(
                Placement(ModuleKind.NAVIGATION, 0, 0, 6, 2),
                Placement(ModuleKind.MAP, 0, 2, 6, 5),
                Placement(ModuleKind.SPEEDOMETER, 0, 7, 3, 2),
                Placement(ModuleKind.SESSION, 3, 7, 3, 3),
                Placement(ModuleKind.CLOCK, 0, 9, 3, 1),
                Placement(ModuleKind.PLAYER, 0, 10, 6, 2),
            ),
            LayoutTemplate.RIDER.placements(landscape = false),
        )
    }
}
