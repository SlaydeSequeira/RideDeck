package com.example.myapplication.modules.instruments

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompassCalibrationTest {

    // SensorManager's SENSOR_STATUS_ values, written out so the test needs no Android classes.
    private val unreliable = 0
    private val low = 1
    private val medium = 2
    private val high = 3

    /** Most phones give no estimate of their own (-1), and Android's own sensor fusion leaves a 0. */
    @Test
    fun magnetometerThatNeedsCalibratingIsShown() {
        for (status in listOf(unreliable, low)) {
            assertTrue(compassNeedsCalibrating(status, -1f))
            assertTrue(compassNeedsCalibrating(status, 0f))
            assertTrue(compassNeedsCalibrating(status, Float.NaN))
        }
    }

    @Test
    fun calibratedMagnetometerIsTrusted() {
        for (spread in listOf(-1f, 0f, 0.2f, 1.5f)) {
            assertFalse(compassNeedsCalibrating(medium, spread))
            assertFalse(compassNeedsCalibrating(high, spread))
        }
    }

    /** A phone that works out how far off its heading may be overrules the flag only while that is small. */
    @Test
    fun phoneEstimateOverrulesTheFlagOnlyWhenClose() {
        assertFalse(compassNeedsCalibrating(low, 0.2f))
        assertFalse(compassNeedsCalibrating(unreliable, 0.5f))
        assertTrue(compassNeedsCalibrating(low, 0.8f))
        assertTrue(compassNeedsCalibrating(unreliable, 3.14f))
    }
}
