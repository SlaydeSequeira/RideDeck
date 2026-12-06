package com.example.myapplication.modules.instruments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The daylight tile far north, where the sun behaves unlike further south, and its low-sun warning. */
class DaylightTest {

    private fun utc(text: String) = Instant.parse(text).toEpochMilli()

    /** Clock times as UTC text, so the result doesn't depend on the computer's time zone. */
    private val time: (Long) -> String = { Instant.ofEpochMilli(it).toString() }

    /**
     * Trondheim in June: the sun sets just before midnight but never gets 6° under the
     * horizon, so there is no dark to count down to. It said "Dark in 0 min" till midnight.
     */
    @Test
    fun whiteNightCountsDownToSunrise() {
        // Midnight summer time on 21 June; the sun is back at about 03:02.
        val view = daylightView(utc("2026-06-20T22:00:00Z"), 63.43, 10.39, time)
        assertEquals("Sunrise in", view.caption)
        assertEquals("3h 03m", view.value)
        assertTrue(view.spoken, view.spoken.startsWith("It won't get dark tonight."))
    }

    /**
     * Tromsø in December: around noon the sun climbs into twilight and sinks again without
     * rising. It said "Sunrise in 0 min", with the time now as the sunrise.
     */
    @Test
    fun polarNightTwilightCountsDownToDark() {
        // 10:00 on 15 December (UTC+1), the sun about 4.6° under the horizon and climbing.
        val view = daylightView(utc("2026-12-15T09:00:00Z"), 69.65, 18.96, time)
        assertEquals("Dark in", view.caption)
        assertEquals("3h 54m", view.value)
        assertEquals(listOf("Lights on"), view.details)
    }

    /**
     * Trondheim on 19 July: tonight the sun sets at about 22:54 summer time but stays above 6°
     * under the horizon. The next dark is the night after, a day away, and the afternoon said
     * "Dark 01:08" as if it were tonight's.
     */
    @Test
    fun noDarkWhenTheNextDarkIsTomorrowNight() {
        // 13:30 summer time on 19 July.
        val view = daylightView(utc("2026-07-19T11:30:00Z"), 63.43, 10.39, time)
        assertEquals("Sunset in", view.caption)
        assertEquals(1, view.details.size)
        assertTrue(view.details.toString(), view.details.none { it.startsWith("Dark") })
        assertTrue(view.spoken, "Dark" !in view.spoken)
        // A day later dark does come tonight, a little after 01:00.
        val next = daylightView(utc("2026-07-20T11:30:00Z"), 63.43, 10.39, time)
        assertTrue(next.details.toString(), next.details.any { it.startsWith("Dark 2026-07-20T23:0") })
    }

    /** Where it does get dark, dusk and dawn are as before. */
    @Test
    fun ordinaryDuskAndDawn() {
        // Mumbai on 6 December (UTC+5:30): 18:10, after sunset; then 06:45, before sunrise.
        assertEquals("Dark in", daylightView(utc("2026-12-06T12:40:00Z"), 19.08, 72.88, time).caption)
        val dawn = daylightView(utc("2026-12-06T01:15:00Z"), 19.08, 72.88, time)
        assertEquals("Sunrise in", dawn.caption)
        assertTrue(dawn.spoken, dawn.spoken.startsWith("Dawn."))
    }

    /**
     * After one short bend the warning must still hold through the next: the start time of
     * the first bend was kept, and the warning went out the moment the next bend began.
     */
    @Test
    fun glareWarningHoldsThroughEveryBend() {
        val filter = GlareFilter()
        var t = 1_000_000L
        repeat(7) {
            filter.update(Glare.AHEAD, t)
            t += 1_000L
        }
        assertEquals(Glare.AHEAD, filter.update(Glare.AHEAD, t))
        // A first bend: three seconds without, then back.
        repeat(3) {
            filter.update(null, t)
            t += 1_000L
        }
        assertEquals(Glare.AHEAD, filter.update(Glare.AHEAD, t))
        // A minute later, another bend: still shown a few seconds in, gone after ten.
        t += 60_000L
        assertEquals(Glare.AHEAD, filter.update(null, t))
        assertEquals(Glare.AHEAD, filter.update(null, t + 3_000L))
        assertNull(filter.update(null, t + 10_000L))
    }
}
