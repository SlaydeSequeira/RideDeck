package com.example.myapplication.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TemperatureUnitTest {

    /** A phone left on English (United States) in India or the Philippines: weather there is in °C. */
    @Test
    fun simCountryBeatsTheLanguage() {
        assertFalse(prefersFahrenheit(null, "in", "in", "US"))
        assertFalse(prefersFahrenheit(null, "ph", "ph", "US"))
        assertFalse(prefersFahrenheit(null, "ca", null, "US"))
        assertTrue(prefersFahrenheit(null, "us", "us", "IN"))
    }

    /** The habit comes from home: an American SIM in Canada keeps °F, a Canadian one in the US keeps °C. */
    @Test
    fun simBeatsTheNetwork() {
        assertTrue(prefersFahrenheit(null, "us", "ca", "US"))
        assertFalse(prefersFahrenheit(null, "ca", "us", "US"))
    }

    /** The unit picked in the phone's settings wins over every country. */
    @Test
    fun chosenUnitComesFirst() {
        assertTrue(prefersFahrenheit("fahrenhe", "in", "in", "IN"))
        assertFalse(prefersFahrenheit("celsius", "us", "us", "US"))
        assertFalse(prefersFahrenheit("kelvin", "us", "us", "US"))
        // An empty or unknown setting is no choice.
        assertTrue(prefersFahrenheit("", "us", null, null))
        assertTrue(prefersFahrenheit("other", "us", null, null))
    }

    /** No SIM, then no network: the language's region is all that's left. */
    @Test
    fun fallsBackInOrder() {
        assertTrue(prefersFahrenheit(null, "", "pr", "DE")) // Puerto Rico
        assertTrue(prefersFahrenheit(null, null, " ", "US"))
        assertFalse(prefersFahrenheit(null, null, null, "GB")) // Britain reads mph, but °C
        assertFalse(prefersFahrenheit(null, null, null, ""))
        assertFalse(prefersFahrenheit(null, null, null, null))
    }

    @Test
    fun neighboursInFahrenheit() {
        for (country in listOf("gu", "vi", "as", "mp", "bs", "bz", "ky", "pw", "lr", "fm", "mh")) {
            assertTrue(country, prefersFahrenheit(null, country, null, null))
        }
        assertFalse(prefersFahrenheit(null, "mx", null, "US"))
    }
}
