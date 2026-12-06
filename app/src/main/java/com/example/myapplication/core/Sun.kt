package com.example.myapplication.core

import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Where the sun is in the sky: its height above the horizon and its compass direction, both in degrees. */
data class SunPosition(val elevationDeg: Double, val azimuthDeg: Double)

/**
 * The sun's position and its rise and set, worked out on the phone with the
 * NOAA solar equations: no network and no service. Good to about a minute,
 * which is plenty for a rider deciding whether to head home.
 */
object Sun {
    /** The sun's centre is this far below the horizon at sunrise and sunset (refraction and its radius). */
    const val SUNRISE_DEG = -0.833

    /** Civil dusk: too dark to ride without lights. */
    const val CIVIL_DEG = -6.0

    private const val DAY_MS = 86_400_000.0
    private const val STEP_MS = 10 * 60_000L

    fun position(timeMs: Long, lat: Double, lon: Double): SunPosition {
        val jd = timeMs / DAY_MS + 2_440_587.5
        val t = (jd - 2_451_545.0) / 36_525.0

        val l0 = normalise(280.46646 + t * (36_000.76983 + t * 0.0003032))
        val m = Math.toRadians(357.52911 + t * (35_999.05029 - 0.0001537 * t))
        val e = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val centre = sin(m) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(2 * m) * (0.019993 - 0.000101 * t) +
            sin(3 * m) * 0.000289
        val omega = Math.toRadians(125.04 - 1_934.136 * t)
        val lambda = Math.toRadians(l0 + centre - 0.00569 - 0.00478 * sin(omega))
        val eps0 = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0
        val eps = Math.toRadians(eps0 + 0.00256 * cos(omega))
        val declination = asin(sin(eps) * sin(lambda))

        val y = tan(eps / 2).let { it * it }
        val l0r = Math.toRadians(l0)
        val equationOfTimeMin = 4.0 * Math.toDegrees(
            y * sin(2 * l0r) - 2 * e * sin(m) + 4 * e * y * sin(m) * cos(2 * l0r) -
                0.5 * y * y * sin(4 * l0r) - 1.25 * e * e * sin(2 * m),
        )

        val minutesUtc = Math.floorMod(timeMs, DAY_MS.toLong()) / 60_000.0
        val solarMinutes = minutesUtc + equationOfTimeMin + 4.0 * lon
        val hourAngle = Math.toRadians(solarMinutes / 4.0 - 180.0)
        val phi = Math.toRadians(lat)

        val cosZenith = (sin(phi) * sin(declination) + cos(phi) * cos(declination) * cos(hourAngle)).coerceIn(-1.0, 1.0)
        val elevation = 90.0 - Math.toDegrees(acos(cosZenith))
        val azimuth = Math.toDegrees(
            atan2(sin(hourAngle), cos(hourAngle) * sin(phi) - tan(declination) * cos(phi)),
        ) + 180.0
        return SunPosition(elevation, normalise(azimuth))
    }

    /**
     * The first moment after [fromMs], within [withinMs], when the sun passes
     * [elevationDeg] going up ([rising]) or down; null if it doesn't, as in a
     * polar summer or winter.
     */
    fun nextCrossing(
        fromMs: Long,
        lat: Double,
        lon: Double,
        elevationDeg: Double,
        rising: Boolean,
        withinMs: Long = 36 * 3_600_000L,
    ): Long? {
        fun above(time: Long) = position(time, lat, lon).elevationDeg - elevationDeg
        var t0 = fromMs
        var e0 = above(t0)
        while (t0 - fromMs < withinMs) {
            val t1 = t0 + STEP_MS
            val e1 = above(t1)
            val crossed = if (rising) e0 < 0 && e1 >= 0 else e0 > 0 && e1 <= 0
            if (crossed) {
                var lo = t0
                var hi = t1
                repeat(14) {
                    val mid = (lo + hi) / 2
                    val em = above(mid)
                    val past = if (rising) em >= 0 else em <= 0
                    if (past) hi = mid else lo = mid
                }
                return hi
            }
            t0 = t1
            e0 = e1
        }
        return null
    }

    /** Degrees folded into 0 until 360. */
    fun normalise(degrees: Double): Double = ((degrees % 360.0) + 360.0) % 360.0
}
