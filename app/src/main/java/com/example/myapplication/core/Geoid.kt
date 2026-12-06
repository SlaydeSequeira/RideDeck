package com.example.myapplication.core

import java.io.InputStream
import kotlin.math.floor

/**
 * How far mean sea level lies above the surface GPS measures height from (the WGS84
 * ellipsoid): about -86 m in Bangalore, +45 m in Munich. GPS height minus this is height
 * above sea level, wherever the rider is and with no network.
 *
 * The heights are the EGM96 geoid model, which defines sea level for GPS, on a 1° grid
 * (res/raw/egm96_1deg.bin, from NGA's 15' grid as published by PROJ), read between grid
 * points. That is within about a metre of the full model almost everywhere, a few
 * metres in the steepest mountain ranges.
 *
 * File layout: 181 rows from 90° N down to 90° S, each of 360 columns from 0° E eastwards,
 * every value a big-endian 16-bit number of centimetres.
 */
internal class GeoidGrid(private val cm: ShortArray) {
    init {
        require(cm.size == ROWS * COLS) { "a geoid grid has ${ROWS * COLS} values, not ${cm.size}" }
    }

    /** Sea level's height above the WGS84 ellipsoid, in metres, at this latitude and longitude in degrees. */
    fun heightM(lat: Double, lon: Double): Double {
        val row = 90.0 - lat.coerceIn(-90.0, 90.0)
        val col = ((lon % 360.0) + 360.0) % 360.0
        val r0 = floor(row).toInt().coerceIn(0, ROWS - 2)
        val c0 = floor(col).toInt().coerceIn(0, COLS - 1)
        val c1 = (c0 + 1) % COLS // past 359° E comes 0° again
        val down = row - r0
        val east = col - c0
        val north = at(r0, c0) + (at(r0, c1) - at(r0, c0)) * east
        val south = at(r0 + 1, c0) + (at(r0 + 1, c1) - at(r0 + 1, c0)) * east
        return north + (south - north) * down
    }

    private fun at(row: Int, col: Int): Double = cm[row * COLS + col] / 100.0

    companion object {
        const val ROWS = 181
        const val COLS = 360

        /** Reads the grid file. Slow enough (130 kB) to keep off the main thread. */
        fun read(input: InputStream): GeoidGrid {
            val bytes = input.readBytes()
            val values = ShortArray(bytes.size / 2) { i ->
                ((bytes[2 * i].toInt() shl 8) or (bytes[2 * i + 1].toInt() and 0xFF)).toShort()
            }
            return GeoidGrid(values)
        }
    }
}
