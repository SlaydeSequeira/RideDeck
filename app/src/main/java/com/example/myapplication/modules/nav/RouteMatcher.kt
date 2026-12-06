package com.example.myapplication.modules.nav

import com.example.myapplication.core.GeoPoint
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Where a position falls on a route.
 *
 * @property alongM metres from the start of the route to the nearest point on it.
 * @property offM metres between the position and that point.
 */
internal class RouteMatch(val alongM: Double, val offM: Double)

/**
 * Works out how far along a route the rider is, one position at a time.
 *
 * A route can pass close to itself: hairpins, a loop ramp over the road it
 * just left, the same street ridden twice. Simply taking the nearest point of
 * the whole line would then leap forward (or back) to the wrong pass. So each
 * new position is first looked for only in a short stretch around where the
 * rider should be by now, and a candidate far from that expectation has to be
 * clearly closer to win. Only when that stretch has nothing nearby (after a
 * tunnel, or time spent in the background) is the rest of the route searched,
 * forwards only.
 *
 * Progress never goes backwards: GPS wobble while standing still must not
 * make the distance to the next turn creep up.
 */
internal class RouteMatcher(private val route: Route) {

    private var alongM = 0.0

    /**
     * @param speedMps the rider's speed, used to predict how far they have moved.
     * @param secondsSinceLast time since the previous call.
     * @param offLimitM how far from the line still counts as being on it.
     */
    fun match(point: GeoPoint, speedMps: Double, secondsSinceLast: Double, offLimitM: Double): RouteMatch {
        val cumulative = route.cumulative
        val lastSegment = route.points.size - 2
        if (lastSegment < 0) return RouteMatch(0.0, Double.MAX_VALUE)

        val expected = min(alongM + speedMps * secondsSinceLast, route.lengthM)
        val windowStart = alongM - BACK_M
        val windowEnd = expected + AHEAD_M + speedMps * AHEAD_SECONDS

        var segment = segmentAt(windowStart)
        var bestAlong = alongM
        var bestOff = Double.MAX_VALUE
        var bestScore = Double.MAX_VALUE
        while (segment <= lastSegment && cumulative[segment] <= windowEnd) {
            val fraction = project(point, segment)
            var along = cumulative[segment] + fraction * (cumulative[segment + 1] - cumulative[segment])
            var off = lastOff
            if (along < windowStart) {
                // On a long straight stretch the nearest point can be far behind the
                // rider's last known spot. That is someone riding the route the wrong
                // way, so measure to the edge of the window instead: the gap then
                // grows with every metre and soon counts as having left the route.
                val behind = windowStart - along
                off = sqrt(off * off + behind * behind)
                along = windowStart
            }
            val drift = (along - expected) * DRIFT_WEIGHT
            val score = off * off + drift * drift
            if (score < bestScore) {
                bestScore = score
                bestAlong = along
                bestOff = off
            }
            segment++
        }

        if (bestOff > offLimitM) {
            // Nothing close where the rider should be. Maybe they are further on.
            var farAlong = 0.0
            var farOff = Double.MAX_VALUE
            while (segment <= lastSegment) {
                val fraction = project(point, segment)
                if (lastOff < farOff) {
                    farOff = lastOff
                    farAlong = cumulative[segment] + fraction * (cumulative[segment + 1] - cumulative[segment])
                }
                segment++
            }
            // Asked to be well inside the limit, so a road that merely runs alongside doesn't qualify.
            if (farOff <= offLimitM * REJOIN_SHARE) {
                bestAlong = farAlong
                bestOff = farOff
            }
        }

        if (bestOff <= offLimitM) alongM = max(alongM, bestAlong)
        return RouteMatch(alongM, bestOff)
    }

    /** The segment that contains the point [distance] metres into the route. */
    private fun segmentAt(distance: Double): Int {
        val cumulative = route.cumulative
        if (distance <= 0.0) return 0
        var index = cumulative.binarySearch(distance)
        if (index < 0) index = -index - 2 // the point just before
        return index.coerceIn(0, route.points.size - 2)
    }

    /** Distance from the position to the segment, set by [project]. Avoids allocating per segment. */
    private var lastOff = 0.0

    /**
     * Drops [point] onto segment [segment] and returns how far along the
     * segment it lands, 0..1. Treats the ground as flat, which is accurate to
     * centimetres over the length of one segment.
     */
    private fun project(point: GeoPoint, segment: Int): Double {
        val a = route.points[segment]
        val b = route.points[segment + 1]
        val metersPerLon = METERS_PER_DEGREE * cos(Math.toRadians(a.lat))
        val bx = (b.lon - a.lon) * metersPerLon
        val by = (b.lat - a.lat) * METERS_PER_DEGREE
        val px = (point.lon - a.lon) * metersPerLon
        val py = (point.lat - a.lat) * METERS_PER_DEGREE
        val lengthSquared = bx * bx + by * by
        val fraction = if (lengthSquared > 0.0) ((px * bx + py * by) / lengthSquared).coerceIn(0.0, 1.0) else 0.0
        val dx = px - fraction * bx
        val dy = py - fraction * by
        lastOff = sqrt(dx * dx + dy * dy)
        return fraction
    }

    private companion object {
        const val METERS_PER_DEGREE = 111_194.93

        /** How far behind the last known spot to look: enough for GPS wobble, no more. */
        const val BACK_M = 30.0

        /** How far beyond the predicted spot to look, plus [AHEAD_SECONDS] of travel. */
        const val AHEAD_M = 120.0
        const val AHEAD_SECONDS = 6.0

        /** A candidate 100 m from the predicted spot is treated as if it were 25 m further off the line. */
        const val DRIFT_WEIGHT = 0.25

        const val REJOIN_SHARE = 0.6
    }
}
