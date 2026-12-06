package com.example.myapplication.modules.nav

import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.distanceMeters

/** The shape of the arrow drawn for an instruction. */
internal enum class TurnKind {
    STRAIGHT,
    SLIGHT_LEFT, LEFT, SHARP_LEFT,
    SLIGHT_RIGHT, RIGHT, SHARP_RIGHT,
    UTURN_LEFT, UTURN_RIGHT,
    KEEP_LEFT, KEEP_RIGHT,
    MERGE_LEFT, MERGE_RIGHT,
    ROUNDABOUT,
    DESTINATION,
}

/**
 * One instruction along a route: what to do and where on the line it happens.
 *
 * @property index position in [Route.maneuvers].
 * @property instruction the written instruction, e.g. "Turn left onto Spreeweg."
 * @property street the road this instruction leads onto, when it has a name.
 * @property spokenEarly what to say well ahead ("Turn left onto Spreeweg.").
 * @property spokenNow what to say just before the turn; may include the turn after it.
 * @property spokenAfter what to say once the turn is done ("Continue for 2 kilometers.").
 * @property beginIndex index into [Route.points] of the spot where this instruction is carried out.
 * @property seconds the routing service's estimate for riding from here to the next instruction.
 * @property roundaboutExit which exit to take, for roundabouts.
 * @property exitAngle for roundabouts, the direction of the exit compared with the way in:
 *   0 = straight across, 90 = to the right, -90 = to the left.
 * @property clockwise for roundabouts, true where traffic goes round clockwise (countries that drive on the left).
 */
internal class Maneuver(
    val index: Int,
    val kind: TurnKind,
    val instruction: String,
    val street: String?,
    val spokenEarly: String?,
    val spokenNow: String?,
    val spokenAfter: String?,
    val beginIndex: Int,
    val seconds: Double,
    val roundaboutExit: Int? = null,
    val exitAngle: Float = 0f,
    val clockwise: Boolean = false,
)

/** A calculated route: the line to ride and the instructions along it, in order. */
internal class Route(val points: List<GeoPoint>, val maneuvers: List<Maneuver>) {

    /** Metres from the start of the line to each of its points. */
    val cumulative: DoubleArray = DoubleArray(points.size).also { sums ->
        for (i in 1 until sums.size) sums[i] = sums[i - 1] + distanceMeters(points[i - 1], points[i])
    }

    val lengthM: Double = cumulative.lastOrNull() ?: 0.0

    /** Estimated seconds from the start of instruction i to the end of the route. */
    private val secondsFrom: DoubleArray = DoubleArray(maneuvers.size + 1).also { sums ->
        for (i in maneuvers.indices.reversed()) sums[i] = sums[i + 1] + maneuvers[i].seconds
    }

    /** Metres from the start of the route to the spot where [maneuver] is carried out. */
    fun distanceTo(maneuver: Maneuver): Double = cumulative[maneuver.beginIndex.coerceIn(0, cumulative.lastIndex)]

    /**
     * Estimated seconds still to ride for someone [alongM] metres into the
     * route whose next instruction is [next].
     */
    fun secondsLeft(alongM: Double, next: Maneuver): Double {
        val after = secondsFrom[next.index]
        val current = maneuvers.getOrNull(next.index - 1) ?: return after
        val from = distanceTo(current)
        val to = distanceTo(next)
        val share = if (to > from) ((to - alongM) / (to - from)).coerceIn(0.0, 1.0) else 0.0
        return after + current.seconds * share
    }
}

/** Somewhere the rider can be taken: a search result, a recent destination or a dropped pin. */
internal data class Place(val name: String, val detail: String?, val point: GeoPoint)

/** Where navigation stands. The route and the live numbers are published separately. */
internal sealed interface NavState {
    /** No destination. */
    data object Idle : NavState

    /** A destination is set but the phone doesn't know where it is yet. */
    data object WaitingForFix : NavState

    /** Asking the routing service for the first route. */
    data object Routing : NavState

    data object Guiding : NavState

    /** The rider left the route; a new one is being fetched while the old guidance stays up. */
    data object Rerouting : NavState

    data object Arrived : NavState

    /** No route could be had. [message] is written for the rider. */
    data class Failed(val message: String) : NavState
}

/** An instruction further along, with how far away it is. */
internal class Upcoming(val maneuver: Maneuver, val distanceM: Double)

/**
 * The live numbers while riding a route.
 *
 * @property next the instruction coming up.
 * @property distanceToNextM metres until [next] is carried out.
 * @property later up to three instructions after [next], nearest first.
 * @property arrivalAtMs estimated arrival, as wall-clock milliseconds.
 * @property progress share of the route already ridden, 0..1.
 */
internal class Guidance(
    val next: Maneuver,
    val distanceToNextM: Double,
    val later: List<Upcoming>,
    val remainingM: Double,
    val remainingS: Double,
    val arrivalAtMs: Long,
    val progress: Float,
)
