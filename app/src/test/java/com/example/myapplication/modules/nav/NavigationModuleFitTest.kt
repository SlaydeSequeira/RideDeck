package com.example.myapplication.modules.nav

import org.junit.Assert.assertEquals
import org.junit.Test

/** The trip figures along the bottom of a tall navigation tile: as many as fit whole, none cut. */
class NavigationModuleFitTest {

    // Widths of an arrival time, the distance left and the time left, and the gap between them.
    private val figures = listOf(59, 50, 37)
    private val gap = 18

    @Test
    fun allShowWhenThereIsRoom() {
        assertEquals(3, wholeItemsThatFit(figures, gap, room = 182))
        assertEquals(3, wholeItemsThatFit(figures, gap, room = 400))
    }

    @Test
    fun aFigureThatWouldBeCutIsLeftOut() {
        assertEquals(2, wholeItemsThatFit(figures, gap, room = 181))
        assertEquals(2, wholeItemsThatFit(figures, gap, room = 127))
        assertEquals(1, wholeItemsThatFit(figures, gap, room = 126))
    }

    @Test
    fun theFirstAlwaysShows() {
        assertEquals(1, wholeItemsThatFit(figures, gap, room = 10))
        assertEquals(1, wholeItemsThatFit(figures, gap, room = 0))
    }

    @Test
    fun nothingToShow() {
        assertEquals(0, wholeItemsThatFit(emptyList(), gap, room = 100))
    }
}
