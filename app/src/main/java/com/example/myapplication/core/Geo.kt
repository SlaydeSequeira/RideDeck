package com.example.myapplication.core

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A position on the earth, in degrees. */
data class GeoPoint(val lat: Double, val lon: Double)

private const val EARTH_RADIUS_M = 6_371_008.8

/** Great-circle distance in metres. */
fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
    val lat1 = Math.toRadians(a.lat)
    val lat2 = Math.toRadians(b.lat)
    val dLat = lat2 - lat1
    val dLon = Math.toRadians(b.lon - a.lon)
    val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
    return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
}

/** Compass bearing when setting off from [from] towards [to]: 0..360, 0 = north, 90 = east. */
fun bearingDegrees(from: GeoPoint, to: GeoPoint): Double {
    val lat1 = Math.toRadians(from.lat)
    val lat2 = Math.toRadians(to.lat)
    val dLon = Math.toRadians(to.lon - from.lon)
    val y = sin(dLon) * cos(lat2)
    val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
    return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
}

/** The point [meters] away from [from] in compass direction [bearingDeg]. */
fun offsetPoint(from: GeoPoint, bearingDeg: Double, meters: Double): GeoPoint {
    val angular = meters / EARTH_RADIUS_M
    val bearing = Math.toRadians(bearingDeg)
    val lat1 = Math.toRadians(from.lat)
    val lon1 = Math.toRadians(from.lon)
    val lat2 = asin(sin(lat1) * cos(angular) + cos(lat1) * sin(angular) * cos(bearing))
    val lon2 = lon1 + atan2(sin(bearing) * sin(angular) * cos(lat1), cos(angular) - sin(lat1) * sin(lat2))
    return GeoPoint(Math.toDegrees(lat2), ((Math.toDegrees(lon2) + 540.0) % 360.0) - 180.0)
}

/** The point [fraction] (0..1) of the way from [a] to [b]. Straight-line, so only for short hops. */
fun interpolate(a: GeoPoint, b: GeoPoint, fraction: Double): GeoPoint =
    GeoPoint(a.lat + (b.lat - a.lat) * fraction, a.lon + (b.lon - a.lon) * fraction)

/**
 * The smallest turn that takes compass direction [fromDeg] to [toDeg], in
 * -180..180. Positive means clockwise (a right turn).
 */
fun angleDifference(fromDeg: Double, toDeg: Double): Double {
    val raw = (toDeg - fromDeg) % 360.0
    return when {
        raw > 180.0 -> raw - 360.0
        raw < -180.0 -> raw + 360.0
        else -> raw
    }
}

/**
 * Decodes the "encoded polyline" text that routing services use for a line.
 * [precision] is the number of decimal places: 6 for Valhalla, 5 for most others.
 * Malformed input gives the points decoded up to the problem.
 */
fun decodePolyline(encoded: String, precision: Int = 6): List<GeoPoint> {
    val factor = 10.0.pow(precision)
    val points = ArrayList<GeoPoint>(encoded.length / 4)
    var index = 0
    var lat = 0L
    var lon = 0L
    while (index < encoded.length) {
        val deltas = LongArray(2)
        for (which in 0..1) {
            var shift = 0
            var result = 0L
            while (true) {
                if (index >= encoded.length) return points
                val chunk = encoded[index++].code - 63
                result = result or ((chunk and 0x1f).toLong() shl shift)
                shift += 5
                if (chunk < 0x20) break
            }
            deltas[which] = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        }
        lat += deltas[0]
        lon += deltas[1]
        points += GeoPoint(lat / factor, lon / factor)
    }
    return points
}
