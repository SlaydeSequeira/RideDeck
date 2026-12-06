package com.example.myapplication.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The position maths and unit text that every tile shares, at the edges where they usually break. */
class LocationPlumbingTest {

    @Test
    fun identicalPointsAreZeroApartWithACleanBearing() {
        val bangalore = GeoPoint(12.9716, 77.5946)
        assertEquals(0.0, distanceMeters(bangalore, bangalore), 0.0)
        val bearing = bearingDegrees(bangalore, bangalore)
        assertTrue("bearing $bearing", bearing.isFinite() && bearing >= 0.0 && bearing < 360.0)
    }

    @Test
    fun theAntimeridianIsAShortHop() {
        // 0.02 degrees of longitude on the equator, either side of 180°: about 2.2 km, heading east.
        val west = GeoPoint(0.0, 179.99)
        val east = GeoPoint(0.0, -179.99)
        assertEquals(2_223.9, distanceMeters(west, east), 1.0)
        assertEquals(90.0, bearingDegrees(west, east), 1e-6)
    }

    @Test
    fun antipodesAndPolesStayFinite() {
        assertEquals(Math.PI * 6_371_008.8, distanceMeters(GeoPoint(0.0, 0.0), GeoPoint(0.0, 180.0)), 1e-3)
        // The same pole written with two different longitudes.
        assertEquals(0.0, distanceMeters(GeoPoint(90.0, 0.0), GeoPoint(90.0, 120.0)), 1e-3)
    }

    @Test
    fun bearingsWrapIntoZeroTo360() {
        val berlin = GeoPoint(52.0, 13.0)
        val justWestOfNorth = bearingDegrees(berlin, GeoPoint(52.01, 12.99999))
        assertTrue("bearing $justWestOfNorth", justWestOfNorth > 359.9 && justWestOfNorth < 360.0)
        assertEquals(270.0, bearingDegrees(berlin, GeoPoint(52.0, 12.9)), 0.1)
    }

    @Test
    fun turnsTakeTheShortWayRoundNorth() {
        assertEquals(20.0, angleDifference(350.0, 10.0), 1e-9)
        assertEquals(-20.0, angleDifference(10.0, 350.0), 1e-9)
        assertEquals(-170.0, angleDifference(0.0, 190.0), 1e-9)
        assertEquals(10.0, angleDifference(720.0, 10.0), 1e-9)
    }

    @Test
    fun polylineDecodesSignsAndStopsAtATruncatedPoint() {
        val points = decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", precision = 5)
        assertEquals(3, points.size)
        assertEquals(38.5, points[0].lat, 1e-9)
        assertEquals(-120.2, points[0].lon, 1e-9)
        assertEquals(43.252, points[2].lat, 1e-9)
        assertEquals(-126.453, points[2].lon, 1e-9)
        assertEquals(2, decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq", precision = 5).size)
    }

    @Test
    fun unitTextIgnoresTheLocalesCommaAndDigits() {
        val before = Locale.getDefault()
        try {
            for (tag in listOf("de-DE", "ar-EG", "hi-IN")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals(Quantity("1.2", "km"), UnitSystem.METRIC.distance(1_234.0))
                assertEquals(Quantity("12.3", "km"), UnitSystem.METRIC.tripDistance(12_340.0))
                assertEquals(Quantity("2.5", "mi"), UnitSystem.IMPERIAL.distance(1_609.344 * 2.5))
                assertEquals(Quantity("54", "km/h"), UnitSystem.METRIC.speed(15f))
                assertEquals("1:02:03", formatDuration(3_723_000L))
            }
        } finally {
            Locale.setDefault(before)
        }
    }
}
