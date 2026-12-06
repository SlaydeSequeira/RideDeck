package com.example.myapplication.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaVolumeStepTest {

    /** A Xiaomi with 150 notches, where the phone's own key moves 10 of them. */
    @Test
    fun fineScaleMovesExactlyATenth() {
        assertEquals(60, nextVolumeIndex(50, 0, 150, up = true)) // 33% -> 40%
        assertEquals(75, nextVolumeIndex(60, 0, 150, up = true)) // 40% -> 50%
        assertEquals(45, nextVolumeIndex(60, 0, 150, up = false)) // 40% -> 30%
        assertEquals(15, nextVolumeIndex(0, 0, 150, up = true)) // 0% -> 10%
        // 46.7%, where the phone's keys leave it: 50% is too small a step, so 60%.
        assertEquals(90, nextVolumeIndex(70, 0, 150, up = true))
    }

    @Test
    fun stopsAtTheEnds() {
        for (max in listOf(15, 25, 150)) {
            assertEquals(max, nextVolumeIndex(max, 0, max, up = true))
            assertEquals(0, nextVolumeIndex(0, 0, max, up = false))
        }
        assertEquals(1, nextVolumeIndex(1, 1, 15, up = false)) // a phone whose lowest notch is 1
    }

    /** Every phone: about ten taps from silent to full and back, each one a real step. */
    @Test
    fun tenTapsEndToEndOnAnyScale() {
        for (max in listOf(15, 16, 25, 30, 100, 150)) {
            for (up in listOf(true, false)) {
                var level = if (up) 0 else max
                var taps = 0
                while (level != (if (up) max else 0)) {
                    val next = nextVolumeIndex(level, 0, max, up)
                    val moved = if (up) next - level else level - next
                    assertTrue("scale $max moved $moved from $level", moved >= 1)
                    assertTrue("scale $max moved ${moved * 100.0 / max}% from $level", moved * 100.0 / max <= 16.0)
                    level = next
                    taps++
                }
                assertTrue("scale $max took $taps taps", taps in 8..11)
            }
        }
    }
}
