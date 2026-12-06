package com.example.myapplication.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

/** Sea level's height over the GPS ellipsoid, from the grid bundled with the app. */
class GeoidGridTest {

    /** The bundled file; unit tests run from the app module's folder, or from the project's. */
    private val bundled: GeoidGrid by lazy {
        val file = listOf("src/main/res/raw/egm96_1deg.bin", "app/src/main/res/raw/egm96_1deg.bin")
            .map { File(it) }
            .first { it.isFile }
        file.inputStream().use { GeoidGrid.read(it) }
    }

    @Test
    fun matchesTheModelAtKnownPlaces() {
        assertEquals(17.16, bundled.heightM(0.0, 0.0), 0.01) // a grid point
        // GeographicLib's own example, Timbuktu, from the full 5' EGM96 grid: 28.7068 m.
        assertEquals(28.71, bundled.heightM(16.775833, -3.009444), 0.5)
        assertEquals(-86.4, bundled.heightM(12.9716, 77.5946), 1.0) // Bangalore
        assertEquals(45.7, bundled.heightM(48.137, 11.575), 1.0) // Munich
        assertEquals(-106.1, bundled.heightM(4.7, 78.8), 1.0) // the lowest sea level, south of Sri Lanka
    }

    @Test
    fun polesAndTheDateLineHaveNoSeams() {
        assertEquals(13.61, bundled.heightM(90.0, 0.0), 0.01)
        assertEquals(13.61, bundled.heightM(90.0, 123.0), 0.01)
        assertEquals(-29.53, bundled.heightM(-90.0, -45.0), 0.01)
        // West of Greenwich reads the same as 359.5° E.
        assertEquals(bundled.heightM(0.5, 359.5), bundled.heightM(0.5, -0.5), 1e-9)
        assertEquals(bundled.heightM(10.0, 180.0), bundled.heightM(10.0, -180.0), 1e-9)
    }

    @Test
    fun readsBetweenGridPoints() {
        // A grid that is 0 everywhere except 1 m at 0° N 0° E.
        val values = ShortArray(GeoidGrid.ROWS * GeoidGrid.COLS)
        values[90 * GeoidGrid.COLS] = 100
        val grid = GeoidGrid(values)
        assertEquals(1.0, grid.heightM(0.0, 0.0), 1e-9)
        assertEquals(0.5, grid.heightM(0.0, 0.5), 1e-9)
        assertEquals(0.5, grid.heightM(0.0, -0.5), 1e-9) // across 0° from the other side
        assertEquals(0.25, grid.heightM(0.5, 0.5), 1e-9)
        assertEquals(0.0, grid.heightM(1.0, 1.0), 1e-9)
    }

    @Test
    fun readsBigEndianCentimetres() {
        val bytes = ByteArray(GeoidGrid.ROWS * GeoidGrid.COLS * 2)
        // -8650 cm at 90° N 0° E: 0xDE36.
        bytes[0] = 0xDE.toByte()
        bytes[1] = 0x36
        val grid = GeoidGrid.read(ByteArrayInputStream(bytes))
        assertEquals(-86.5, grid.heightM(90.0, 0.0), 1e-9)
    }
}
