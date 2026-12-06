package com.example.myapplication.modules.camera

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraClaimsTest {

    /** A dashcam already recording when the tile comes up: its camera is left alone until it lets go. */
    @Test
    fun cameraInUseBeforeTheTileAskedIsAnotherApps() {
        val claims = CameraClaims()
        assertTrue(claims.unavailable("0", inForeground = true))
        assertTrue(claims.heldElsewhere("0"))
        assertFalse(claims.heldElsewhere("1"))

        assertTrue(claims.available("0"))
        assertFalse(claims.heldElsewhere("0"))
    }

    @Test
    fun ownCameraOpeningIsNotAnotherApps() {
        val claims = CameraClaims()
        claims.opened(listOf("0"))
        assertFalse(claims.unavailable("0", inForeground = true))
        assertFalse(claims.heldElsewhere("0"))
    }

    /** Moving a tile lets go of the camera and asks for it again before it has finished closing. */
    @Test
    fun movedTileDoesNotLookLikeAnotherApp() {
        val claims = CameraClaims()
        claims.opened(listOf("0"))
        claims.unavailable("0", inForeground = true)
        claims.released()
        claims.opened(listOf("0"))
        // Android reports the old close and the new open only now.
        claims.available("0")
        claims.unavailable("0", inForeground = true)
        assertFalse(claims.heldElsewhere("0"))
    }

    /** Let go of, but still closing, when Android reports it in use once more. */
    @Test
    fun cameraStillClosingIsOwn() {
        val claims = CameraClaims()
        claims.opened(listOf("0"))
        claims.unavailable("0", inForeground = true)
        claims.released()
        assertFalse(claims.unavailable("0", inForeground = true))
        assertFalse(claims.heldElsewhere("0"))
    }

    /** CameraX closes the camera when the app leaves the screen; a dashcam may pick it up meanwhile. */
    @Test
    fun cameraTakenWhileOutOfSightIsAnotherApps() {
        val claims = CameraClaims()
        claims.opened(listOf("0"))
        claims.unavailable("0", inForeground = true)
        claims.available("0") // closed as the app left the screen
        assertTrue(claims.unavailable("0", inForeground = false))
        assertTrue(claims.heldElsewhere("0"))
    }

    /** A camera bound but never opened has nothing left to close, so it isn't waited for. */
    @Test
    fun releasedCameraThatNeverOpenedIsNotKeptAsOwn() {
        val claims = CameraClaims()
        claims.opened(listOf("0"))
        claims.released()
        assertTrue(claims.unavailable("0", inForeground = true))
        assertTrue(claims.heldElsewhere("0"))
    }

    @Test
    fun unknownCameraIsNeverHeldElsewhere() {
        val claims = CameraClaims()
        claims.unavailable("0", inForeground = true)
        assertFalse(claims.heldElsewhere(null))
    }
}
