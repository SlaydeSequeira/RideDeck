package com.example.myapplication.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenLightStepTest {

    /** Every tap on Brighter or Dimmer changes the backlight, not just the label, all the way up to Sun and back down. */
    @Test
    fun everyStepChangesTheScreen() {
        val light = ScreenLight()
        light.brighter()
        var last = light.windowLevel
        while (light.canBrighten) {
            light.brighter()
            assertTrue("brighter to ${light.label}", light.windowLevel > last)
            last = light.windowLevel
        }
        assertEquals(ScreenLight.Mode.SUN, light.mode)
        while (light.canDim) {
            light.dimmer()
            assertTrue("dimmer to ${light.label}", light.windowLevel < last)
            last = light.windowLevel
        }
        assertEquals("Night", light.label)
    }

    /** Full brightness is Sun's alone, and the level bar still has a step left for it. */
    @Test
    fun sunIsTheOnlyFullLevel() {
        val light = ScreenLight()
        light.toggle()
        assertEquals(ScreenLight.Mode.SUN, light.mode)
        assertEquals(1f, light.fraction!!, 0f)
        light.dimmer()
        assertEquals(ScreenLight.Mode.LEVEL, light.mode)
        assertTrue(light.windowLevel < 1f)
        assertTrue(light.fraction!! < 1f)
    }
}
