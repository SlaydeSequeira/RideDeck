package com.example.myapplication.modules.nav

import com.example.myapplication.core.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Test

/** What a shared text or link is read as: a spot to ride to straight away, or words to search for. */
class SharedPlaceTest {

    @Test
    fun anAddressStartingWithAHouseNumberIsSearched() {
        assertEquals(
            SharedPlace.Named("12, 3rd Cross Road, Indiranagar"),
            readSharedPlace("geo:0,0?q=12%2C+3rd+Cross+Road%2C+Indiranagar"),
        )
        assertEquals(SharedPlace.Named("45 100 Feet Road"), readSharedPlace("https://maps.google.com/?q=45+100+Feet+Road"))
        assertEquals(SharedPlace.Named("1 5th Ave"), readSharedPlace("https://maps.google.com/?q=1+5th+Ave"))
    }

    @Test
    fun positionsAreStillRead() {
        val spot = GeoPoint(12.97, 77.59)
        assertEquals(SharedPlace.At(spot, null), readSharedPlace("https://maps.google.com/?q=12.97,77.59"))
        assertEquals(SharedPlace.At(spot, "Cafe"), readSharedPlace("geo:0,0?q=12.97,77.59(Cafe)"))
        assertEquals(SharedPlace.At(spot, null), readSharedPlace("geo:12.97,77.59"))
        // An altitude after the position.
        assertEquals(SharedPlace.At(spot, null), readSharedPlace("geo:12.97,77.59,920"))
        assertEquals(SharedPlace.At(GeoPoint(12.0, 77.0), null), readSharedPlace("geo:12,77"))
    }

    @Test
    fun directionsLeadToTheirLastStop() {
        val link = "https://www.google.com/maps/dir/Home/Cafe+X/@12.95,77.62,13z/data=!4m14!4m13!1m5!1m1" +
            "!1s0x1:0x2!2m2!1d77.60!2d12.97!1m5!1m1!1s0x3:0x4!2m2!1d77.64!2d12.93!3e0"
        assertEquals(SharedPlace.At(GeoPoint(12.93, 77.64), "Cafe X"), readSharedPlace(link))
        assertEquals(
            SharedPlace.At(GeoPoint(12.93, 77.64), null),
            readSharedPlace("https://www.google.com/maps/dir/Home/12.93,+77.64/@12.95,77.62,13z"),
        )
    }

    @Test
    fun directionsThatDontSayWhereTheyEndAreSearchedByName() {
        assertEquals(
            SharedPlace.Named("Cafe X"),
            readSharedPlace("https://www.google.com/maps/dir/Home/Cafe+X/@12.95,77.62,13z"),
        )
        // Only one of the two stops has its position: it can't be told which.
        assertEquals(
            SharedPlace.Named("Cafe X"),
            readSharedPlace("https://www.google.com/maps/dir/Home/Cafe+X/@12.95,77.62,13z/data=!2m2!1d77.60!2d12.97"),
        )
    }

    @Test
    fun aSearchLinkIsNotTheMiddleOfItsMap() {
        assertEquals(SharedPlace.Named("cafe"), readSharedPlace("https://www.google.com/maps/search/cafe/@12.95,77.62,14z"))
        assertEquals(
            SharedPlace.At(GeoPoint(12.97, 77.59), null),
            readSharedPlace("https://www.google.com/maps/search/12.97,+77.59/@12.97,77.59,17z"),
        )
    }

    @Test
    fun placesAndMapViews() {
        assertEquals(
            SharedPlace.At(GeoPoint(12.93, 77.64), "Cafe X"),
            readSharedPlace("https://www.google.com/maps/place/Cafe+X/@12.95,77.62,17z/data=!3m1!4b1!3d12.93!4d77.64"),
        )
        assertEquals(SharedPlace.At(GeoPoint(12.95, 77.62), null), readSharedPlace("https://www.google.com/maps/@12.95,77.62,15z"))
    }
}
