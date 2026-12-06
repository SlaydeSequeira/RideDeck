package com.example.myapplication.modules.instruments

import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedometerDialShapeTest {

    /** Every size a dial's box can have, from tiny to a tablet, gives a dial that can be drawn. */
    @Test
    fun everySizeGivesADrawableDial() {
        var width = 1f
        while (width <= 900f) {
            var height = 1f
            while (height <= 900f) {
                val shape = SpeedometerDialShape.fit(width, height)
                val numbers = listOf(
                    shape.centerX, shape.centerY, shape.outer, shape.shortBar, shape.longBar, shape.barWidth,
                    shape.startDeg, shape.sweepDeg, shape.labelRadius, shape.labelSp, shape.peakMark,
                    shape.blockLeft, shape.blockTop, shape.blockWidth, shape.blockHeight, shape.unitSp, shape.topSp,
                )
                assertTrue("${width}x$height: $numbers", numbers.all { it.isFinite() })
                assertTrue("${width}x$height: ${shape.bars} bars", shape.bars in 18..44)
                assertTrue("${width}x$height: block ${shape.blockWidth}x${shape.blockHeight}", shape.blockWidth > 0f && shape.blockHeight >= 1f)
                height += 7f
            }
            width += 7f
        }
    }

    /**
     * "TOP 87" sits under the number's unit, never across it, and ends inside the dial's box.
     * Round dials around 180 x 140 dp (a 4 x 3 tile on a small phone, a 3 x 3 one in landscape)
     * used to put it over the unit.
     */
    @Test
    fun topSpeedLineKeepsClearOfTheUnit() {
        var shown = 0
        var width = 60f
        while (width <= 700f) {
            var height = 60f
            while (height <= 700f) {
                val shape = SpeedometerDialShape.fit(width, height)
                if (!shape.topY.isNaN()) {
                    shown++
                    val lineTop = shape.topY - shape.topSp * 0.75f
                    val baseline = shape.topY + shape.topSp * 0.25f
                    val blockBottom = shape.blockTop + shape.blockHeight
                    assertTrue("${width}x$height: line at $lineTop, unit down to $blockBottom", lineTop >= blockBottom - 0.01f)
                    assertTrue("${width}x$height: baseline $baseline below the box", baseline <= height + 0.01f)
                }
                height += 3f
            }
            width += 3f
        }
        assertTrue("the top speed should still show on most round dials ($shown)", shown > 10_000)
    }
}
