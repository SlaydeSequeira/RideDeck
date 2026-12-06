package com.example.myapplication.modules.gear

import com.example.myapplication.core.Fix
import com.example.myapplication.core.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The slope from GPS height, through readings some phones get wrong. */
class GearSlopeTrackerTest {

    private fun fix(atMs: Long, speedMps: Float, heightM: Double) = Fix(
        point = GeoPoint(12.9716, 77.5946),
        speedMps = speedMps,
        bearingDeg = null,
        altitudeM = heightM,
        accuracyM = 4f,
        elapsedRealtimeMs = atMs,
    )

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
