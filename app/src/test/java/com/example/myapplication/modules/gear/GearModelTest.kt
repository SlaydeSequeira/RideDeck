package com.example.myapplication.modules.gear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The gear model against the tables it was designed with: advised gear every
 * 5 km/h from 0 to 140, for four typical bikes, flat, 6 % up and 6 % down,
 * solo and two-up. "." marks a speed the bike can't hold there (not checked);
 * "*" marks engine-braking advice.
 */
class GearModelTest {

    private val bikes = mapOf(
        "110" to BikeProfile(110, 4, 100.0, 75.0, 65.0),
        "150" to BikeProfile(150, 5, 140.0, 75.0, 65.0),
        "390" to BikeProfile(390, 6, 170.0, 75.0, 65.0),
        "1000" to BikeProfile(1000, 6, 210.0, 75.0, 65.0),
    )

    private val table = listOf(
        Row("110", 0.0, false, "1 1 1 1 1 2 2 3 4 4 4 4 4 4 4 4 4 4 . . . . . . . . . . ."),
        Row("110", 0.0, true, "1 1 1 1 1 2 2 3 3 3 4 4 4 4 4 4 4 . . . . . . . . . . . ."),
        Row("110", 0.06, false, "1 1 1 1 1 2 2 3 3 3 3 3 3 3 4 . . . . . . . . . . . . . ."),
        Row("110", 0.06, true, "1 1 1 1 1 2 2 2 2 2 3 3 3 . . . . . . . . . . . . . . . ."),
        Row("110", -0.06, false, "1 1 1 1 1 2 2 3 4 4 4 4 4 4 4 4 4 4 . . . . . . . . . . ."),
        Row("110", -0.06, true, "1 1 1 1 1 2 2 2*3*4 4 4 4 4 4 4 4 4 . . . . . . . . . . ."),
        Row("150", 0.0, false, "1 1 1 1 1 2 3 3 4 4 5 5 5 5 5 5 5 5 5 5 5 . . . . . . . ."),
        Row("150", 0.0, true, "1 1 1 1 1 2 3 3 4 4 5 5 5 5 5 5 5 5 5 . . . . . . . . . ."),
        Row("150", 0.06, false, "1 1 1 1 1 2 3 3 4 4 4 4 4 4 4 4 4 4 . . . . . . . . . . ."),
        Row("150", 0.06, true, "1 1 1 1 1 2 2 2 3 3 3 3 3 4 4 4 . . . . . . . . . . . . ."),
        Row("150", -0.06, false, "1 1 1 1 1 2 3 3 4 4 5 5 5 5 5 5 5 5 5 5 5 . . . . . . . ."),
        Row("150", -0.06, true, "1 1 1 1 1 2 3 3 4 4 5 5 5 5 5 5 5 5 5 5 5 . . . . . . . ."),
        Row("390", 0.0, false, "1 1 1 1 1 1 2 2 3 3 4 4 5 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6"),
        Row("390", 0.06, false, "1 1 1 1 1 1 2 2 3 3 4 4 5 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6"),
        Row("390", 0.06, true, "1 1 1 1 1 1 2 2 3 3 4 4 4 4 4 5 5 5 5 5 5 5 5 5 5 5 5 . ."),
        Row("390", -0.06, true, "1 1 1 1 1 1 2 2 3 3 4 4 5 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6 6"),
        Row("1000", 0.0, false, "1 1 1 1 1 1 1 1 1 2 2 3 3 4 4 5 5 6 6 6 6 6 6 6 6 6 6 6 6"),
        Row("1000", 0.06, true, "1 1 1 1 1 1 1 1 1 2 2 3 3 4 4 4 4 5 5 5 5 6 6 6 6 6 6 6 6"),
    )

    private class Row(val bike: String, val slope: Double, val twoUp: Boolean, val cells: String)

    @Test
    fun matchesTheDesignTables() {
        val wrong = ArrayList<String>()
        for (row in table) {
            val model = GearModel(bikes.getValue(row.bike), row.twoUp)
            // Each cell is two characters: the gear, then "*" for engine braking or a space.
            val cells = row.cells.padEnd(29 * 2).chunked(2)
            cells.forEachIndexed { i, cell ->
                if (cell.startsWith(".")) return@forEachIndexed
                val kmh = i * 5
                val advice = model.advise(kmh / 3.6, row.slope, 0.0, 0.0, descending = row.slope <= -0.04)
                val expectedGear = cell[0].digitToInt()
                val expectedBrake = cell[1] == '*'
                val gotBrake = advice.state == GearState.ENGINE_BRAKE
                if (advice.gear != expectedGear || gotBrake != expectedBrake) {
                    wrong += "${row.bike} cc slope ${row.slope} ${if (row.twoUp) "2-up" else "solo"} at $kmh km/h: " +
                        "expected $cell, got ${advice.gear}${if (gotBrake) "*" else ""}"
                }
            }
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test
    fun steadyRideDoesNotFlipBetweenGears() {
        // 150 cc solo hovering around 46 km/h, where 4th and 5th meet, with GPS noise of ±1.5 km/h.
        val advisor = GearAdvisorState(GearModel(bikes.getValue("150"), twoUp = false))
        val random = java.util.Random(7)
        var changes = 0
        var last = -1
        // Pull away first.
        for (t in 0 until 20) advisor.update(t.toDouble(), t * 0.7, 0.0, 0.7, 0.0)
        for (t in 20 until 320) {
            val kmh = 46.0 + 1.5 * random.nextGaussian()
            val gear = advisor.update(t.toDouble(), kmh / 3.6, 0.0, 0.0, 0.0).gear
            if (last != -1 && gear != last) changes++
            last = gear
        }
        assertTrue("changed gear $changes times in 5 minutes of steady riding", changes <= 6)
    }

    @Test
    fun stoppedMeansFirst() {
        val advisor = GearAdvisorState(GearModel(bikes.getValue("390"), twoUp = false))
        val advice = advisor.update(0.0, 0.3, 0.0, 0.0, 0.0)
        assertEquals(GearState.STOPPED, advice.state)
        assertEquals(1, advice.gear)
    }
}
