package com.example.myapplication.modules.instruments

import com.example.myapplication.core.Fix
import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.offsetPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fuel tile's distance count and its typed numbers, where real roads and keyboards trip them up. */
class FuelRangeTest {

    private val start = GeoPoint(12.9716, 77.5946)

    /** A reading [meters] east of the start, taken [seconds] into the ride. */
    private fun at(
        meters: Double,
        seconds: Int,
        speedMps: Float? = 15f,
        accuracyM: Float? = 5f,
        simulated: Boolean = false,
    ) = Fix(
        point = offsetPoint(start, 90.0, meters),
        speedMps = speedMps,
        bearingDeg = null,
        altitudeM = null,
        accuracyM = accuracyM,
        elapsedRealtimeMs = 1_000_000L + seconds * 1_000L,
        simulated = simulated,
    )

    /** Text made of these Unicode characters, written as numbers so the test reads the same in any editor. */
    private fun chars(vararg codes: Int) = String(CharArray(codes.size) { Char(codes[it]) })

    @Test
    fun steadyRidingCountsEveryStep() {
        val odometer = FuelOdometer()
        var total = 0.0
        for (s in 0..60) total += odometer.step(at(15.0 * s, s), ageMs = 0L)
        assertEquals(900.0, total, 0.5)
    }

    /** A minute in a tunnel with nothing usable from GPS: the kilometre ridden through it still comes off the range. */
    @Test
    fun aTunnelCountsTheStraightLineAcrossIt() {
        val odometer = FuelOdometer()
        odometer.step(at(0.0, 0), ageMs = 0L)
        // In the tunnel: a position far too rough to count.
        assertEquals(0.0, odometer.step(at(300.0, 20, accuracyM = 150f), ageMs = 0L), 0.0)
        assertEquals(1_000.0, odometer.step(at(1_000.0, 60), ageMs = 0L), 0.5)
    }

    /** Two minutes at a light with GPS wandering a few metres: nothing is ridden. */
    @Test
    fun standingStillCountsNothing() {
        val odometer = FuelOdometer()
        var total = 0.0
        for (s in 0..120) {
            val wander = offsetPoint(start, (s * 137.0) % 360.0, 4.0)
            total += odometer.step(Fix(wander, 0.3f, null, null, 8f, 1_000_000L + s * 1_000L), ageMs = 0L)
        }
        assertEquals(0.0, total, 0.0)
    }

    /** An hour with the app out of sight and GPS off: where the phone went meanwhile isn't counted, then counting goes on. */
    @Test
    fun aLongSilenceIsNotCounted() {
        val odometer = FuelOdometer()
        odometer.step(at(0.0, 0), ageMs = 0L)
        assertEquals(0.0, odometer.step(at(20_000.0, 3_600), ageMs = 0L), 0.0)
        assertEquals(15.0, odometer.step(at(20_015.0, 3_601), ageMs = 0L), 0.5)
    }

    /** A leap no bike makes, the demo ride and a reading left over from before: none of them count. */
    @Test
    fun glitchesTheDemoAndOldReadingsDontCount() {
        val odometer = FuelOdometer()
        odometer.step(at(0.0, 0), ageMs = 0L)
        assertEquals(0.0, odometer.step(at(500.0, 1), ageMs = 0L), 0.0)
        assertEquals(0.0, odometer.step(at(30.0, 2, simulated = true), ageMs = 0L), 0.0)
        assertEquals(0.0, odometer.step(at(45.0, 3), ageMs = 5_000L), 0.0)
    }

    /** "37,4" or "37.4" off a trip meter is thirty-seven and a bit, not 374. */
    @Test
    fun aTypedDecimalMarkIsKept() {
        assertEquals("37,4", fuelTyped("37,4"))
        assertEquals("37.4", fuelTyped("37.4"))
        assertEquals("37.45", fuelTyped("37.4,5")) // only the first mark counts
        assertEquals("250", fuelTyped(" 2 5-0 "))
        assertEquals("123456", fuelTyped("1234567"))
    }

    /** Arabic, Persian and Devanagari keyboards type their own digits; they must still read as a number. */
    @Test
    fun digitsFromOtherScriptsBecomePlainDigits() {
        assertEquals("250", fuelTyped(chars(0x0662, 0x0665, 0x0660))) // Arabic-Indic
        assertEquals("250", fuelTyped(chars(0x06F2, 0x06F5, 0x06F0))) // Persian
        assertEquals("250", fuelTyped(chars(0x0968, 0x096B, 0x0966))) // Devanagari
        assertEquals("37.4", fuelTyped(chars(0x0663, 0x0667, 0x066B, 0x0664))) // with the Arabic decimal mark
    }

    /** The setup shows a range of 212.5 as typed, and a whole 250 as its quick choice, not "250.0". */
    @Test
    fun setupFieldsKeepOneDecimal() {
        assertEquals("212.5", fuelShown(212.5))
        assertEquals("250", fuelShown(250.0))
        assertEquals("0.4", fuelShown(0.447))
        assertEquals("0", fuelShown(0.02))
    }

    /** Approximate positions come every ten minutes, so one that old still searches; one left from hours ago doesn't. */
    @Test
    fun fuelSearchWantsARecentPosition() {
        assertTrue(fuelSearchFixIsCurrent(ageMs = 60_000L, precise = true))
        assertFalse(fuelSearchFixIsCurrent(ageMs = 5 * 60_000L, precise = true))
        assertTrue(fuelSearchFixIsCurrent(ageMs = 11 * 60_000L, precise = false))
        assertFalse(fuelSearchFixIsCurrent(ageMs = 3 * 3_600_000L, precise = false))
    }
}
