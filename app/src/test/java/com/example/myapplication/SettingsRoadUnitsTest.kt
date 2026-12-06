package com.example.myapplication

import com.example.myapplication.core.UnitSystem
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsRoadUnitsTest {

    /** A phone left on English (United States) in India or Canada: the roads there are in kilometres. */
    @Test
    fun networkCountryBeatsTheLanguage() {
        assertEquals(UnitSystem.METRIC, roadUnits("in", "in", "US"))
        assertEquals(UnitSystem.METRIC, roadUnits("ca", "us", "US")) // an American SIM in Canada
        assertEquals(UnitSystem.IMPERIAL, roadUnits("gb", "in", "IN")) // an Indian SIM in Britain
        assertEquals(UnitSystem.IMPERIAL, roadUnits("us", null, "IN"))
    }

    /** Places that sign in miles besides the United States and Britain, on phones left on American English. */
    @Test
    fun territoriesAndNeighboursInMiles() {
        assertEquals(UnitSystem.IMPERIAL, roadUnits("gu", "gu", "US")) // Guam
        assertEquals(UnitSystem.IMPERIAL, roadUnits("pr", null, "US")) // Puerto Rico
        assertEquals(UnitSystem.IMPERIAL, roadUnits("bs", "bs", "US")) // the Bahamas
        assertEquals(UnitSystem.IMPERIAL, roadUnits("im", "gb", "GB")) // the Isle of Man
        assertEquals(UnitSystem.METRIC, roadUnits("gi", "gb", "GB")) // Gibraltar signs in km/h
    }

    /** No signal, or airplane mode: the SIM's country stands in. */
    @Test
    fun simWhenThereIsNoNetwork() {
        assertEquals(UnitSystem.METRIC, roadUnits("", "in", "US"))
        assertEquals(UnitSystem.IMPERIAL, roadUnits(null, "us", "IN"))
    }

    /** A tablet without a SIM: only the language setting is left. */
    @Test
    fun languageWhenThereIsNoMobileNetwork() {
        assertEquals(UnitSystem.IMPERIAL, roadUnits(null, null, "US"))
        assertEquals(UnitSystem.IMPERIAL, roadUnits("", " ", "GB"))
        assertEquals(UnitSystem.METRIC, roadUnits(null, null, "DE"))
        assertEquals(UnitSystem.METRIC, roadUnits(null, null, "")) // "English" with no region
        assertEquals(UnitSystem.METRIC, roadUnits(null, null, null))
    }
}
