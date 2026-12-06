package com.example.myapplication.modules.instruments

import com.example.myapplication.ui.RideColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WindSplitTest {

    private val close = 1e-6

    /** The forecast gives where the wind comes from: riding into it is a headwind, with nothing across. */
    @Test
    fun windFromAheadIsInTheFace() {
        val view = windView(10.0, null, fromDeg = 0.0, headingDeg = 0.0)
        assertEquals(0.0, view.relativeDeg!!, close)
        assertEquals(10.0, view.headMps!!, close)
        assertEquals(0.0, view.sideMps!!, close)
    }

    @Test
    fun windFromBehindIsATailwind() {
        assertEquals(-10.0, windView(10.0, null, fromDeg = 180.0, headingDeg = 0.0).headMps!!, close)
    }

    /** Riding north, an east wind comes from the rider's right and a west wind from the left. */
    @Test
    fun sidesAreTheRidersOwn() {
        val east = windView(10.0, 20.0, fromDeg = 90.0, headingDeg = 0.0)
        assertEquals("right", east.sideFrom)
        assertEquals(10.0, east.sideMps!!, close)
        assertEquals(20.0, east.sideGustMps!!, close)
        assertEquals(0.0, east.headMps!!, close)

        val west = windView(10.0, null, fromDeg = 270.0, headingDeg = 0.0)
        assertEquals("left", west.sideFrom)
        assertEquals(-90.0, west.relativeDeg!!, close)
    }

    /** Either side of north the angle wraps round instead of jumping by 360. */
    @Test
    fun anglesWrapAtNorth() {
        val right = windView(10.0, null, fromDeg = 10.0, headingDeg = 350.0)
        assertEquals(20.0, right.relativeDeg!!, close)
        assertEquals("right", right.sideFrom)

        val left = windView(10.0, null, fromDeg = 350.0, headingDeg = 10.0)
        assertEquals(-20.0, left.relativeDeg!!, close)
        assertEquals("left", left.sideFrom)
    }

    /** Standing still there is no heading, so nothing is split. */
    @Test
    fun noHeadingNoSplit() {
        val view = windView(10.0, 15.0, fromDeg = 45.0, headingDeg = null)
        assertNull(view.relativeDeg)
        assertNull(view.headMps)
        assertNull(view.sideMps)
    }

    /** Riding in a calm the heading is still known, so the tile doesn't ask the rider to ride; nothing is split. */
    @Test
    fun calmKeepsTheHeadingWithoutSplitting() {
        val view = windView(0.5, null, fromDeg = 90.0, headingDeg = 0.0)
        assertEquals(90.0, view.relativeDeg!!, close)
        assertNull(view.sideMps)
    }

    /**
     * A forecast gust below the mean is no gust: the warning is judged on the steady side wind,
     * which here is already enough to push a bike across a lane.
     */
    @Test
    fun gustBelowTheMeanIsDropped() {
        val view = windView(14.5, 13.0, fromDeg = 90.0, headingDeg = 0.0)
        assertNull(view.gustMps)
        assertNull(view.sideGustMps)
        assertEquals(14.5, view.sideMps!!, close)
        assertEquals(RideColors.Danger, view.sideColor)

        assertNull(windView(10.0, 8.0, fromDeg = 45.0, headingDeg = null).gustMps)
    }

    @Test
    fun ageInTheWeatherTilesWords() {
        assertEquals("1 min", windAgeText(0L))
        assertEquals("45 min", windAgeText(45 * 60_000L))
        assertEquals("59 min", windAgeText(59 * 60_000L + 59_000L))
        assertEquals("1 h", windAgeText(60 * 60_000L))
        assertEquals("2 h", windAgeText(150 * 60_000L))
    }
}
