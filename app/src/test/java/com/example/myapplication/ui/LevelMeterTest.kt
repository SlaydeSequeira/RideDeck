package com.example.myapplication.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LevelMeterTest {

    @Test
    fun nothingOrUnknownLightsNoBars() {
        assertEquals(0, litBars(null, 10))
        assertEquals(0, litBars(0f, 10))
        assertEquals(0, litBars(-0.2f, 10))
        assertEquals(0, litBars(Float.NaN, 10))
    }

    /** The volume buttons move to round tenths: one more bar per tap. */
    @Test
    fun eachTenthLightsOneMoreBar() {
        for (step in 1..10) assertEquals(step, litBars(step / 10f, 10))
    }

    @Test
    fun anySoundAtAllLightsABar() {
        assertEquals(1, litBars(1 / 150f, 10)) // the lowest notch on a 150-notch phone
        assertEquals(1, litBars(0.04f, 10))
    }

    /** A phone with 16 notches can't land on every tenth: it shows the nearest one. */
    @Test
    fun aCoarseScaleShowsTheNearestTenth() {
        assertEquals(3, litBars(5 / 16f, 10))
        assertEquals(4, litBars(6 / 16f, 10))
        assertEquals(3, litBars(5 / 15f, 10))
    }

    @Test
    fun neverMoreThanEveryBar() {
        assertEquals(10, litBars(1.4f, 10))
        assertEquals(10, litBars(Float.POSITIVE_INFINITY, 10))
    }
}
