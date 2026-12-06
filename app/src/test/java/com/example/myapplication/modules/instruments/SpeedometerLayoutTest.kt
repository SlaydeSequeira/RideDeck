package com.example.myapplication.modules.instruments

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedometerLayoutTest {

    /** Tile sizes on a 411 dp wide phone in portrait: cells of about 67.5 x 70 dp. */
    @Test
    fun eachTileGetsTheFormThatSuitsIt() {
        assertEquals(SpeedometerForm.STRIP, speedometerForm(129.dp, 64.dp)) // 2 x 1
        assertEquals(SpeedometerForm.WIDE, speedometerForm(196.dp, 64.dp)) // 3 x 1
        assertEquals(SpeedometerForm.WIDE, speedometerForm(399.dp, 64.dp)) // 6 x 1
        assertEquals(SpeedometerForm.DIAL, speedometerForm(129.dp, 134.dp)) // 2 x 2
        assertEquals(SpeedometerForm.DIAL, speedometerForm(196.dp, 134.dp)) // 3 x 2
        assertEquals(SpeedometerForm.WIDE, speedometerForm(399.dp, 134.dp)) // 6 x 2
        assertEquals(SpeedometerForm.DIAL, speedometerForm(399.dp, 274.dp)) // 6 x 4
    }

    /**
     * Two columns under the settings button leave 77 dp: a dial that narrow has room only for a
     * number too small to read, so the number goes over its bars instead.
     */
    @Test
    fun narrowTilesGetTheNumberOverItsBars() {
        assertEquals(SpeedometerForm.STRIP, speedometerForm(77.dp, 134.dp))
        assertEquals(SpeedometerForm.STRIP, speedometerForm(88.dp, 127.dp))
        assertEquals(SpeedometerForm.DIAL, speedometerForm(99.dp, 103.dp)) // 2 x 2 on a 320 dp phone
    }

    /** Beside the number, the unit left the speed about 17 dp of a strip under the settings button. */
    @Test
    fun narrowStripsSetTheUnitBesideTheBars() {
        assertTrue(speedometerStripStacked(77.dp)) // 2 columns under the settings button
        assertTrue(speedometerStripStacked(90.dp)) // the same in landscape
        assertFalse(speedometerStripStacked(129.dp)) // 2 x 1 elsewhere keeps the unit by the number
    }

    @Test
    fun scaleNumbersKeepTheSpacingTheyWereDrawnWith() {
        // 0 to 100 in tens: every second number, 0, 20 ... 100.
        assertEquals(2, speedometerLabelEvery(marks = 10, width = 540f, widest = 38f, gap = 10f, short = false))
        // 0 to 160 in twenties on a 6 x 2 tile: all nine fit.
        assertEquals(1, speedometerLabelEvery(marks = 8, width = 540f, widest = 37f, gap = 10f, short = false))
        // A short graph starts with every second number.
        assertEquals(2, speedometerLabelEvery(marks = 6, width = 400f, widest = 37f, gap = 10f, short = true))
    }

    /** 0 to 160 km/h on a graph of 181 dp (a 6 x 3 tile in landscape) put "140" and "160" on top of each other. */
    @Test
    fun scaleNumbersSpreadOutUntilTheyHaveRoom() {
        val density = 2.625f
        val widest = 1.29f * 11f * density // "160" at 11 sp
        assertEquals(2, speedometerLabelEvery(marks = 8, width = 181f * density, widest = widest, gap = 4f * density, short = false))
        // Larger text: fewer numbers still.
        assertEquals(4, speedometerLabelEvery(marks = 8, width = 181f * density, widest = widest * 2f, gap = 4f * density, short = false))
    }

    /** Whatever the room, the numbers that are drawn end on the top of the scale and never touch. */
    @Test
    fun scaleNumbersNeverTouch() {
        for (marks in listOf(6, 8, 10)) {
            var width = 60f
            while (width <= 1200f) {
                for (widest in listOf(20f, 37f, 60f)) {
                    val every = speedometerLabelEvery(marks, width, widest, gap = 10f, short = width < 470f)
                    assertEquals("marks $marks every $every", 0, marks % every)
                    if (every < marks) {
                        assertTrue("marks $marks width $width widest $widest", width * every / marks >= widest * 1.5f + 10f)
                    }
                }
                width += 10f
            }
        }
    }
}
