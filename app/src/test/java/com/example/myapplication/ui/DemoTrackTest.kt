package com.example.myapplication.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoTrackTest {

    private var clock = 5_000_000L
    private val demo = DemoTrack { clock }

    @Test
    fun theFirstSongStartsPartWayInAndRuns() {
        val start = demo.positionNow()
        assertTrue(start > 0L)
        clock += 10_000L
        assertEquals(start + 10_000L, demo.positionNow())
        assertEquals(demo.track.durationMs - start - 10_000L, demo.remainingMs())
    }

    /** The player's wait for the end of the song is keyed on the track: time passing alone must not change it. */
    @Test
    fun timeAloneLeavesTheTrackAsItIs() {
        val before = demo.track
        clock += 30_000L
        assertEquals(before, demo.track)
        demo.playPause()
        assertNotEquals(before, demo.track)
    }

    @Test
    fun pauseHoldsThePlaceAndPlayCarriesOnFromIt() {
        clock += 5_000L
        demo.playPause()
        val held = demo.positionNow()
        assertTrue(demo.track.isPaused)
        clock += 60_000L
        assertEquals(held, demo.positionNow())
        demo.playPause()
        assertFalse(demo.track.isPaused)
        clock += 2_000L
        assertEquals(held + 2_000L, demo.positionNow())
    }

    @Test
    fun previousRestartsASongUnderWayAndGoesBackFromItsStart() {
        val first = demo.track.title
        demo.previous() // over a minute in: back to its start
        assertEquals(first, demo.track.title)
        assertEquals(0L, demo.positionNow())
        clock += 1_000L
        demo.previous() // only just begun: the song before, which is the last one
        assertNotEquals(first, demo.track.title)
        assertEquals(0L, demo.positionNow())
        demo.next()
        assertEquals(first, demo.track.title)
    }

    @Test
    fun nextGoesRoundEverySongOnceAndStartsEachFromTheTop() {
        val first = demo.track.uri
        val seen = mutableListOf(first)
        while (true) {
            clock += 7_000L
            demo.next()
            assertEquals(0L, demo.positionNow())
            if (demo.track.uri == first) break
            seen += demo.track.uri
            assertTrue("never came back to the first song", seen.size < 50)
        }
        assertTrue(seen.size >= 2)
        assertEquals(seen.size, seen.toSet().size)
    }

    /** The phone slept with its screen off for an hour: the song has ended, and the next one starts afresh. */
    @Test
    fun aSongThatEndedWhileThePhoneSleptHasNothingLeft() {
        clock += 60 * 60 * 1_000L
        assertEquals(0L, demo.remainingMs())
        assertEquals(demo.track.durationMs, demo.positionNow())
        demo.next()
        assertEquals(0L, demo.positionNow())
        assertEquals(demo.track.durationMs, demo.remainingMs())
    }
}
