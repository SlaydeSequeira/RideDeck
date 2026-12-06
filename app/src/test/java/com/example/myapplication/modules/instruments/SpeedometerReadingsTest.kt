package com.example.myapplication.modules.instruments

import com.example.myapplication.core.Fix
import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.Vehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The speedometer's readings at the edges where phones differ: missing, coarse and wild speeds. */
class SpeedometerReadingsTest {

    private val home = GeoPoint(12.9716, 77.5946)

    /** A point [metres] due north of [home]. */
    private fun north(metres: Double) = GeoPoint(home.lat + metres / 111_195.0, home.lon)

    private fun fix(point: GeoPoint, atMs: Long, speedMps: Float? = null, accuracyM: Float? = 5f, simulated: Boolean = false) =
        Fix(
            point = point,
            speedMps = speedMps,
            bearingDeg = null,
            altitudeM = null,
            accuracyM = accuracyM,
            elapsedRealtimeMs = atMs,
            simulated = simulated,
        )

    /** Rounding NaN for the display throws, so a speed that isn't a number must arrive as none. */
    @Test
    fun speedsThatAreNotNumbersCountAsNone() {
        val readings = SpeedometerReadings()
        assertNull(readings.speedOf(fix(home, 1_000L, speedMps = Float.NaN)))
        // The next one is worked out from the two positions instead: here, standing still.
        assertEquals(0f, readings.speedOf(fix(home, 2_000L, speedMps = Float.POSITIVE_INFINITY))!!, 0f)
    }

    @Test
    fun sharpPositionsWithoutASpeedStillGiveOne() {
        val readings = SpeedometerReadings()
        readings.speedOf(fix(home, 1_000L))
        assertEquals(20f, readings.speedOf(fix(north(20.0), 2_000L))!!, 0.05f)
        // Standing still, GPS wanders by a metre or so: that is no movement.
        assertEquals(0f, readings.speedOf(fix(north(21.0), 3_000L))!!, 0f)
    }

    /** Wi-Fi and network positions, while GPS can't see the sky, come without a speed and tens of metres out. */
    @Test
    fun coarsePositionsGiveNoSpeedRatherThanAWildOne() {
        val readings = SpeedometerReadings()
        readings.speedOf(fix(home, 1_000L, speedMps = 0f))
        assertNull(readings.speedOf(fix(north(80.0), 2_000L, accuracyM = 40f)))
        // Nor is a sharp position measured from a coarse one.
        assertNull(readings.speedOf(fix(home, 3_000L)))
        // Nor from the demo ride, which laps a park in Berlin.
        val demo = SpeedometerReadings()
        demo.speedOf(fix(GeoPoint(52.5145, 13.3501), 1_000L, speedMps = 12f, accuracyM = 4f, simulated = true))
        assertNull(demo.speedOf(fix(home, 1_500L)))
    }

    @Test
    fun aSingleWildReadingDoesNotStretchTheDial() {
        val readings = SpeedometerReadings()
        val bike = Vehicle.MOTORCYCLE
        val kmh = UnitSystem.METRIC
        assertEquals(160f, readings.fullScale(bike, kmh, 50f), 0f)
        assertEquals(160f, readings.fullScale(bike, kmh, 900f), 0f)
        assertEquals(160f, readings.fullScale(bike, kmh, 52f), 0f)
        assertEquals(160f, readings.fullScale(bike, kmh, 55f), 0f)
    }

    @Test
    fun aSpeedHeldPastTheDialMovesItUpForGood() {
        val readings = SpeedometerReadings()
        val bike = Vehicle.MOTORCYCLE
        val kmh = UnitSystem.METRIC
        readings.fullScale(bike, kmh, 150f)
        assertEquals(160f, readings.fullScale(bike, kmh, 170f), 0f)
        assertEquals(200f, readings.fullScale(bike, kmh, 172f), 0f)
        assertEquals(200f, readings.fullScale(bike, kmh, 60f), 0f)
        // Another unit starts from that unit's own dial.
        assertEquals(100f, readings.fullScale(bike, UnitSystem.IMPERIAL, 37f), 0f)
    }

    @Test
    fun usesThePhonesOwnSpeed() {
        val readings = SpeedometerReadings()
        assertEquals(13.5f, readings.speedOf(fix(home, 1_000L, speedMps = 13.5f))!!, 0.001f)
    }

    @Test
    fun aSpeedThatIsNotANumberIsWorkedOutFromThePositionsInstead() {
        val readings = SpeedometerReadings()
        readings.speedOf(fix(home, 1_000L, speedMps = Float.NaN))
        // A second later and 22 m further on.
        val worked = readings.speedOf(fix(north(22.0), 2_000L, speedMps = Float.POSITIVE_INFINITY))
        assertTrue("worked out $worked", worked != null && worked > 20f && worked < 25f)
    }

    @Test
    fun changingUnitsStartsTheTopSpeedAgain() {
        val readings = SpeedometerReadings()
        val bike = Vehicle.MOTORCYCLE
        readings.fullScale(bike, UnitSystem.METRIC, 150f)
        readings.fullScale(bike, UnitSystem.METRIC, 150f)
        assertEquals(150f, readings.peak, 0f)
        assertEquals(100f, readings.fullScale(bike, UnitSystem.IMPERIAL, 30f), 0f)
        assertEquals(0f, readings.peak, 0f)
        readings.fullScale(bike, UnitSystem.IMPERIAL, 31f)
        assertEquals(30f, readings.peak, 0f)
    }
}
