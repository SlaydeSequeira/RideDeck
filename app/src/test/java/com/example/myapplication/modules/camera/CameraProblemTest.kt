package com.example.myapplication.modules.camera

import org.junit.Assert.assertTrue
import org.junit.Test

class CameraProblemTest {

    /**
     * Phones whose camera can't send a blank picture refuse to open it while the rider has
     * "Camera access" switched off. Once it is back on, Android doesn't reopen the camera by
     * itself, so without a button the tile would stay stuck until the app left the screen.
     */
    @Test
    fun switchedOffCameraCanBeTriedAgain() {
        assertTrue(CameraProblem.SWITCHED_OFF.canRetry)
    }
}
