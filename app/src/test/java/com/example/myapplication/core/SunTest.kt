package com.example.myapplication.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The sun calculator against published sunrise and sunset times. */
class SunTest {

    private fun utc(text: String) = Instant.parse(text).toEpochMilli()

    private fun assertNear(expected: String, actual: Long?, minutes: Long = 3) {
        assertNotNull(actual)
        val off = (actual!! - utc(expected)) / 60_000.0
        assertTrue("expected about $expected, got ${Instant.ofEpochMilli(actual)} ($off min off)", kotlin.math.abs(off) <= minutes)
    }

    @Test
    fun berlinMidsummer() {
        // Berlin, 21 June 2026: sunrise 04:43 and sunset 21:33 summer time.
        val from = utc("2026-06-21T00:00:00Z")
        assertNear("2026-06-21T02:43:00Z", Sun.nextCrossing(from, 52.52, 13.405, Sun.SUNRISE_DEG, rising = true))
        assertNear("2026-06-21T19:33:00Z", Sun.nextCrossing(from, 52.52, 13.405, Sun.SUNRISE_DEG, rising = false))
    }

    @Test
    fun quitoEquinoxIsTwelveHours() {
        // On the equator at the equinox the sun is up for about twelve hours.
        val from = utc("2026-03-20T00:00:00Z")
        val rise = Sun.nextCrossing(from, -0.18, -78.47, Sun.SUNRISE_DEG, rising = true)!!
        val set = Sun.nextCrossing(rise, -0.18, -78.47, Sun.SUNRISE_DEG, rising = false)!!
        assertEquals(12.1, (set - rise) / 3_600_000.0, 0.1)
    }

    @Test
    fun noonSunIsInTheSouthInEurope() {
        // Solar noon in Berlin in June is about 13:08 summer time; the sun stands due south, about 61° up.
        val noon = Sun.position(utc("2026-06-21T11:08:00Z"), 52.52, 13.405)
        assertEquals(180.0, noon.azimuthDeg, 3.0)
        assertEquals(60.9, noon.elevationDeg, 0.5)
    }

    @Test
    fun polarSummerHasNoSunset() {
        // Tromsø at midsummer: the sun doesn't set.
        val from = utc("2026-06-21T00:00:00Z")
        assertNull(Sun.nextCrossing(from, 69.65, 18.96, Sun.SUNRISE_DEG, rising = false))
    }
}
