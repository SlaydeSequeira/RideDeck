package com.example.myapplication.modules.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Test

class PlacePreviewTest {

    private val placeHead = """<meta content="RAI · București" property="og:title">
        <meta content="https://maps.google.com/maps/api/staticmap?center=44.4490541%2C26.0888398&amp;zoom=16&amp;size=900x900&amp;language=en&amp;markers=44.4490541%2C26.0888398&amp;sensor=false" property="og:image">"""

    /** A page that isn't about one place: its centre is where the connection seems to be. */
    private val genericHead = """<meta content="https://maps.google.com/maps/api/staticmap?center=12.9236992%2C77.6404992&amp;zoom=12&amp;size=900x900&amp;sensor=false" property="og:image">"""

    @Test
    fun readsThePlacesPin() {
        val p = NavApi.previewMarker(placeHead)
        assertNotNull(p)
        assertEquals(44.4490541, p!!.lat, 1e-9)
        assertEquals(26.0888398, p.lon, 1e-9)
    }

    @Test
    fun neverTakesTheMapCentreForThePlace() {
        assertNull(NavApi.previewMarker(genericHead))
    }

    @Test
    fun aMapPreviewGivesThePinAndTheName() {
        val page = """<meta content="RAI - Romantic &amp; Intimate · Calea Victoriei 202, 010098 București, Romania" property="og:title">""" + placeHead
        val p = NavApi.readPreview(page)!!
        assertEquals(44.4490541, p.point!!.lat, 1e-9)
        assertEquals("RAI - Romantic & Intimate", p.name)
        assertEquals("Calea Victoriei 202, 010098 București, Romania", p.address)
    }

    @Test
    fun aPhotoPreviewStillGivesTheAddress() {
        val page = """<meta content="RAI - Romantic &amp; Intimate · Calea Victoriei 202, 010098 București, Romania" property="og:title">
            <meta content="https://lh3.googleusercontent.com/grass-cs/abc=w900-h900" property="og:image">"""
        val p = NavApi.readPreview(page)!!
        assertNull(p.point)
        assertEquals("Calea Victoriei 202, 010098 București, Romania", p.address)
    }

    @Test
    fun aPageAboutNoPlaceGivesNothing() {
        assertNull(NavApi.readPreview("""<meta content="Google Maps" property="og:title">""" + genericHead))
    }

    @Test
    fun placePagesAreRecognised() {
        assertTrue(isPlacePage("https://www.google.com/maps/place/RAI/data=!4m2!3m1!1s0x40b1ffed911b9fcf:0x7394a7e7855d3929?entry=gps"))
        assertTrue(isPlacePage("https://maps.google.com/?q=RAI&ftid=0x40b1ffed911b9fcf:0x7394a7e7855d3929"))
        assertTrue(isPlacePage("https://www.google.co.in/maps/place/Some+Cafe/"))
        assertFalse(isPlacePage("https://www.google.com/maps/dir/Home/Cafe/"))
        assertFalse(isPlacePage("https://www.google.com/maps/search/cafe/"))
        assertFalse(isPlacePage("https://evil.example.com/maps/place/x"))
        assertFalse(isPlacePage("http://www.google.com/maps/place/x"))
    }

    @Test
    fun aPlaceLinkWithoutAPositionIsFollowed() {
        val shared = readSharedPlace("RAI\nhttps://www.google.com/maps/place/RAI/data=!4m2!3m1!1s0x40b1ffed911b9fcf:0x7394a7e7855d3929")
        assertTrue(shared is SharedPlace.ShortLink)
        assertEquals("RAI", (shared as SharedPlace.ShortLink).name)
    }
}
