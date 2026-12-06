package com.example.myapplication.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StripButtonsTest {

    private val gap = 10.dp

    /** Room to spare: the buttons take their full size, whatever the row's length. */
    @Test
    fun aLongRowGetsFullSizeButtons() {
        val (play, skip) = stripButtons(inner = 500.dp, height = 98.dp, gap = gap)
        assertEquals(56f, play.value, 0.01f)
        assertEquals(56f * 0.86f, skip.value, 0.01f)
    }

    /** A minimum 3x2 music tile in landscape (about 180 dp wide) still has next, at full size. */
    @Test
    fun aMinimumTileKeepsNext() {
        val (play, skip) = stripButtons(inner = 180.dp - 24.dp, height = 98.dp, gap = gap)
        assertEquals(56f, play.value, 0.01f)
        assertTrue(skip.value >= 44f)
    }

    /** Beside the settings button (about 119 dp): both stay glove-sized while they can, and fit. */
    @Test
    fun aCoveredTileShrinksBothToFit() {
        val inner = 119.dp - 24.dp
        val (play, skip) = stripButtons(inner = inner, height = 98.dp, gap = gap)
        assertTrue(play.value + gap.value + skip.value <= inner.value + 0.01f)
        assertEquals(play.value, skip.value, 0.01f)
    }

    @Test
    fun justRoomForTwoGloveTargetsGivesTheRestToPlay() {
        val (play, skip) = stripButtons(inner = 44.dp + 50.dp + gap, height = 98.dp, gap = gap)
        assertEquals(50f, play.value, 0.01f)
        assertEquals(44f, skip.value, 0.01f)
    }

    @Test
    fun neverNegative() {
        val (play, skip) = stripButtons(inner = 4.dp, height = 60.dp, gap = gap)
        assertEquals(0f, play.value, 0.01f)
        assertEquals(0f, skip.value, 0.01f)
    }
}
