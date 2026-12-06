package com.example.myapplication.modules.instruments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WeatherHoursTest {

    /**
     * Open-Meteo gives the chance of rain of the hour up to each time, so "20:00" is the hour
     * from 19:00. Read as the hour from 20:00, "Now" showed the hour that had just ended.
     */
    @Test
    fun anHourIsTheOneEndingAtItsTime() {
        // 20:00 in India (UTC+5:30) is 14:30 UTC, so the hour began at 13:30 UTC.
        assertEquals(1_796_477_400_000L, weatherHourStart("2026-12-05T20:00", 19_800))
        assertEquals(1_796_497_200_000L, weatherHourStart("2026-12-05T20:00", 0))
        assertEquals(19, weatherHourOfDay("2026-12-05T20:00"))
    }

    @Test
    fun midnightIsTheLastHourOfTheDayBefore() {
        assertEquals(23, weatherHourOfDay("2026-12-06T00:00"))
    }

    /** A null in the service's list of times arrives as the text "null". */
    @Test
    fun unreadableTimesGiveNothing() {
        assertNull(weatherHourStart(null, 0))
        assertNull(weatherHourStart("null", 0))
        assertNull(weatherHourOfDay("null"))
        assertNull(weatherHourOfDay(null))
    }
}
