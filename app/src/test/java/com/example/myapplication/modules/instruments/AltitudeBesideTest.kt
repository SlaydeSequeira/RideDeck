package com.example.myapplication.modules.instruments

import org.junit.Assert.assertEquals
import org.junit.Test

class AltitudeBesideTest {

    /** A roomy tile keeps the unit, its arrow and any warning beside the height. */
    @Test
    fun roomyTileKeepsEverything() {
        assertEquals(AltitudeBeside.ALL, altitudeBeside(room = 200f, number = 17f, all = 60f, unit = 10f))
    }

    /** Exactly enough room still counts as fitting. */
    @Test
    fun exactFitKeepsEverything() {
        assertEquals(AltitudeBeside.ALL, altitudeBeside(room = 17f + 6f + 24f, number = 17f, all = 24f, unit = 10f))
    }

    /**
     * A two-column tile under the settings button on a 360 dp phone leaves 36 dp. With the unit and
     * arrow too the height would be cut off at its smallest size, so only the unit stays.
     */
    @Test
    fun narrowTileDropsTheArrowAndWarning() {
        assertEquals(AltitudeBeside.UNIT, altitudeBeside(room = 36f, number = 17f, all = 24f, unit = 10f))
    }

    /** Narrower still, the height gets the whole tile: a height without its unit beats a cut-off one. */
    @Test
    fun tooNarrowForTheUnitShowsTheHeightAlone() {
        assertEquals(AltitudeBeside.NOTHING, altitudeBeside(room = 28f, number = 17f, all = 24f, unit = 10f))
    }
}
