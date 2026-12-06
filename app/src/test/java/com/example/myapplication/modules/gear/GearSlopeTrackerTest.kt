package com.example.myapplication.modules.gear

import com.example.myapplication.core.Fix
import com.example.myapplication.core.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The slope from GPS height, through readings some phones get wrong. */
class GearSlopeTrackerTest {

    private fun fix(atMs: Long, speedMps: Float, heightM: Double, accuracyM: Float = 4f) = Fix(
        point = GeoPoint(12.9716, 77.5946),
        speedMps = speedMps,
        bearingDeg = null,
        altitudeM = heightM,
        accuracyM = accuracyM,
        elapsedRealtimeMs = atMs,
    )

    /** 7 % down for 200 m, one position a second at 36 km/h; returns the time of the last position. */
    private fun descend(slopes: SlopeTracker, fromMs: Long): Long {
        var height = 100.0
        var t = fromMs
        slopes.onFix(fix(t, 10f, height), useBarometer = false)
        repeat(20) {
            t += 1_000L
            height -= 0.7
            slopes.onFix(fix(t, 10f, height), useBarometer = false)
        }
        assertEquals(-0.07, slopes.slope!!, 0.01)
        return t
    }

    /** At the foot of a hill GPS height turns too rough to use: the hill must not stay on the tile for the rest of the ride. */
    @Test
    fun aSlopeNotWorkedOutAgainIsForgottenAfterAFewHundredMetres() {
        val slopes = SlopeTracker()
        var t = descend(slopes, 1_000L)
        // 200 m with fixes too rough for height: still the last slope, as on a short patch.
        repeat(20) {
            t += 1_000L
            slopes.onFix(fix(t, 10f, 0.0, accuracyM = 30f), useBarometer = false)
        }
        assertNotNull("forgotten too soon", slopes.slope)
        // Another 200 m: by now the hill is behind.
        repeat(20) {
            t += 1_000L
            slopes.onFix(fix(t, 10f, 0.0, accuracyM = 30f), useBarometer = false)
        }
        assertNull("the old hill is still shown", slopes.slope)
        assertNull(slopes.source)
    }

    /** Back from the background, the hill from before is not the road now. */
    @Test
    fun aLongGapForgetsTheSlope() {
        val slopes = SlopeTracker()
        var t = descend(slopes, 1_000L)
        t += 10_000L
        slopes.onFix(fix(t, 10f, 50.0), useBarometer = false)
        assertNotNull("a short gap should keep the slope", slopes.slope)
        t += 5 * 60_000L
        slopes.onFix(fix(t, 10f, 50.0), useBarometer = false)
        assertNull("the slope from before the gap is still shown", slopes.slope)
    }

    /** A speed that isn't a number is skipped, rather than freezing the slope for the rest of the ride. */
    @Test
    fun aSpeedThatIsNotANumberDoesNotFreezeTheSlope() {
        val slopes = SlopeTracker()
        var height = 100.0
        var t = 1_000L
        // 8 % up for 200 m, one position a second at 36 km/h.
        slopes.onFix(fix(t, 10f, height), useBarometer = false)
        repeat(20) {
            t += 1_000L
            height += 0.8
            slopes.onFix(fix(t, 10f, height), useBarometer = false)
        }
        val climbing = slopes.slope
        assertNotNull("no slope on the climb", climbing)
        assertEquals(0.08, climbing!!, 0.01)

        t += 1_000L
        slopes.onFix(fix(t, Float.NaN, height), useBarometer = false)

        // Then 300 m on the level: the slope must follow.
        repeat(30) {
            t += 1_000L
            slopes.onFix(fix(t, 10f, height), useBarometer = false)
        }
        val level = slopes.slope
        assertNotNull("no slope on the level", level)
        assertEquals(0.0, level!!, 0.0)
    }
}
