package com.example.myapplication.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenLightHandBackTest {

    /** Most light sensors count far past direct sunlight: the usual level applies. */
    @Test
    fun wideRangedSensorUsesTheSunLevel() {
        assertEquals(20_000f, handBackFromLux(100_000f), 0f)
        assertEquals(20_000f, handBackFromLux(65_535f), 0f)
        assertEquals(20_000f, handBackFromLux(30_000f), 0f)
    }

    /** A sensor that stops near 10,000 lux can never read 20,000: near the top of its scale counts. */
    @Test
    fun shortRangedSensorHandsBackNearItsTop() {
        assertEquals(9_000f, handBackFromLux(10_000f), 1f)
        assertEquals(18_000f, handBackFromLux(20_000f), 1f)
        assertEquals(4_500f, handBackFromLux(5_000f), 1f)
    }

    /** A range no sensor that can see the sun would have, or none at all, changes nothing. */
    @Test
    fun implausibleRangeKeepsTheSunLevel() {
        assertEquals(20_000f, handBackFromLux(4_000f), 0f)
        assertEquals(20_000f, handBackFromLux(1f), 0f)
        assertEquals(20_000f, handBackFromLux(0f), 0f)
        assertEquals(20_000f, handBackFromLux(-1f), 0f)
        assertEquals(20_000f, handBackFromLux(Float.NaN), 0f)
        assertEquals(20_000f, handBackFromLux(Float.POSITIVE_INFINITY), 0f)
    }
}
