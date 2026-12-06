package com.example.myapplication.modules.gear

import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/*
 * Which gear suits the road right now, worked out from physics: the power a
 * typical engine of this size makes, the gearbox a bike like it usually has,
 * and the power needed to hold the speed against rolling, air, the slope and
 * the load. The phone can't hear the engine or see the gear lever, so this
 * never says "shift"; it says which gear it would use.
 *
 * Checked against owner's-manual shift points: a 150 cc single with five gears
 * on the flat is in 5th from about 46 km/h, a 390 cc in 6th from about 62.
 */

private const val G = 9.81

/** Air density at sea level, kg/m³. */
private const val RHO0 = 1.225

/** Rolling resistance of road tyres. */
private const val CRR = 0.018

/** Drag area of an upright rider and bike, m², and what a passenger adds. */
private const val CDA_SOLO = 0.55
private const val CDA_PASSENGER = 0.10

/** Chain drive efficiency. */
private const val ETA = 0.90

/** Peak power comes at this share of the redline... */
private const val X_PEAK = 0.88

/** ...and no gear is advised that puts the engine past this share of it. */
private const val X_MAX = 0.90

/** After holding the speed, keep this share of peak power in hand (more when loaded)... */
private const val K_RESERVE = 0.30

/** ...or, near the bike's limit, this share of what the engine could spare at all. */
private const val K_RELATIVE = 0.60

/** When no gear can hold the speed: the highest gear within this share of peak power of the strongest. */
private const val NEAR = 0.04

/** Share of the rider's own acceleration (positive only) that counts as demand. */
private const val ACCEL_WEIGHT = 0.5

/** Gear steps shrink towards the top; fitted to real gearboxes. */
private const val PROGRESSION = 1.4

/** The load a maker gears a bike for: one rider. */
private const val DESIGN_RIDER_KG = 75.0

/** Slower than this counts as stopped; faster than [GO_MPS] as moving again. */
internal const val STOP_MPS = 1.0
internal const val GO_MPS = 2.0

/** Closed-throttle engine braking at the redline, as a share of peak power. */
private const val E_BRAKE = 0.30

/** Engine-braking advice is possible from this slope down, until the road is back above [DESCENT_OFF]. */
private const val DESCENT_ON = -0.04
private const val DESCENT_OFF = -0.025

/** Slopes gentler than this count as level. */
private const val SLOPE_DEADBAND = 0.015

// Hysteresis: to move up, the new gear must pass with these margins; to move down, the shown gear must fail with them.
private const val H_X = 0.03
private const val H_RES = 0.15

/** A new advice must hold this long (two fixes in a row)... */
private const val DEBOUNCE_S = 1.0

/** ...and going back the other way (4, 5, 4) also needs the last change to be this old. */
private const val MIN_HOLD_S = 4.0

/** Except: past this share of the redline in the shown gear, the advice moves at once. */
private const val HARD_OVERREV = 0.95

/** Above this share of the redline a gear is still fine, but not one to cruise in. */
private const val RELAXED_X = 0.75

/** A rider's bike as the gear advice needs it. Weights in kilograms. */
internal data class BikeProfile(
    val cc: Int,
    val gears: Int,
    val bikeKg: Double,
    val riderKg: Double,
    /** The usual passenger's weight; only counts on rides two-up. */
    val passengerKg: Double,
)

internal enum class GearState { STOPPED, DRIVE, ENGINE_BRAKE }

internal data class GearAdvice(val state: GearState, val gear: Int)

/**
 * The engine and gearbox assumed for a bike of [BikeProfile.cc] with
 * [BikeProfile.gears] gears, carrying its rider and, [twoUp], a passenger.
 */
internal class GearModel(profile: BikeProfile, twoUp: Boolean) {
    val gears = profile.gears.coerceIn(2, 8)
    private val mass = profile.bikeKg + profile.riderKg + if (twoUp) profile.passengerKg else 0.0
    private val designMass = profile.bikeKg + DESIGN_RIDER_KG
    private val cda = CDA_SOLO + if (twoUp) CDA_PASSENGER else 0.0
    private val pMax = maxPowerW(profile.cc)
    private val lug = lugFraction(profile.cc)

    /** Road speed at the redline in each gear, in m/s; 1st gear at index 0. */
    private val redline: DoubleArray

    init {
        // Gearing is fixed by the maker for the bike plus one rider, not for today's load.
        val redlineTop = topSpeedMps(pMax, profile.bikeKg + DESIGN_RIDER_KG) / X_PEAK
        val spread = gearSpread(profile.cc)
        redline = DoubleArray(gears) { i ->
            val g = i + 1
            redlineTop / spread.pow(((gears - g).toDouble() / (gears - 1)).pow(PROGRESSION))
        }
    }

    /** Force needed to hold [v]: rolling, climbing and air. Negative downhill when gravity wins. */
    private fun resistN(v: Double, slope: Double, air: Double): Double {
        val theta = atan(slope)
        return mass * G * (CRR * cos(theta) + sin(theta)) + 0.5 * RHO0 * air * cda * v * v
    }

    /** Engine power to hold [v], plus part of the rider's own acceleration. */
    private fun demandW(v: Double, slope: Double, accel: Double, air: Double): Double {
        val force = resistN(v, slope, air) + mass * ACCEL_WEIGHT * accel.coerceIn(0.0, 2.0)
        return max(force, 0.0) * v / ETA
    }

    /** Gears whose engine speed at [v] lies in the comfortable band, with that speed as a share of the redline. */
    private fun band(v: Double, lugMargin: Double, xMaxMargin: Double): Map<Int, Double> {
        val out = LinkedHashMap<Int, Double>()
        for (g in 1..gears) {
            val x = v / redline[g - 1]
            if (x >= lug + lugMargin && x <= X_MAX + xMaxMargin) out[g] = x
        }
        return out
    }

    /** The highest gear in the band that still leaves power in hand; else the one with (nearly) the most power. */
    private fun pick(v: Double, slope: Double, accel: Double, air: Double, lugMargin: Double, xMaxMargin: Double, resMargin: Double): Int {
        val inBand = band(v, lugMargin, xMaxMargin)
        // Too slow for any gear (the clutch's job) or faster than top gear's band.
        if (inBand.isEmpty()) return if (v < redline[0] * X_MAX) 1 else gears
        val need = demandW(v, slope, accel, air)
        val power = pMax * air
        val spare = inBand.mapValues { (_, x) -> power * powerShare(x) - need }
        if (power - need <= 0) {
            // Nothing can hold this speed: the gear with (nearly) the most power.
            val best = spare.values.max()
            return spare.filter { it.value >= best - NEAR * power }.keys.max()
        }
        // Both limits fall smoothly with speed, so the advice doesn't flip between two gears.
        val reserve = minOf(K_RESERVE * power * (mass / designMass), K_RELATIVE * (power - need)) * (1.0 + resMargin)
        val roomy = spare.filter { it.value >= reserve }.keys
        return roomy.maxOrNull() ?: spare.maxBy { it.value }.key
    }

    /** The highest gear whose closed-throttle drag holds [v] on this descent; null if the bike doesn't run away. */
    private fun engineBrakeGear(v: Double, slope: Double, air: Double, lugMargin: Double, xMaxMargin: Double): Int? {
        val pull = -resistN(v, slope, air) * v // what gravity adds beyond rolling and air drag
        if (pull <= 0) return null
        val inBand = band(v, lugMargin, xMaxMargin)
        if (inBand.isEmpty()) return null
        val holding = inBand.filter { (_, x) -> E_BRAKE * pMax * air * x.pow(1.5) >= pull }.keys
        return holding.maxOrNull() ?: inBand.keys.min()
    }

    /** The advice for one moment, without memory. */
    fun advise(
        v: Double,
        slope: Double,
        accel: Double,
        altitudeM: Double,
        descending: Boolean,
        lugMargin: Double = 0.0,
        xMaxMargin: Double = 0.0,
        resMargin: Double = 0.0,
    ): GearAdvice {
        if (v < STOP_MPS) return GearAdvice(GearState.STOPPED, 1)
        val level = if (kotlin.math.abs(slope) < SLOPE_DEADBAND) 0.0 else slope
        val air = exp(-altitudeM.coerceIn(0.0, 6000.0) / 8500.0) // thinner air: less power, less drag
        val drive = pick(v, level, accel, air, lugMargin, xMaxMargin, resMargin)
        if (descending) {
            val brake = engineBrakeGear(v, level, air, lugMargin, xMaxMargin)
            if (brake != null && brake < drive) return GearAdvice(GearState.ENGINE_BRAKE, brake)
        }
        return GearAdvice(GearState.DRIVE, drive)
    }

    /**
     * The gears that would also do at [v]: in the band, with power in hand, and
     * not revving hard. "Anywhere lit is fine, the bright one is best."
     */
    fun fineGears(v: Double, slope: Double, accel: Double, altitudeM: Double): Set<Int> {
        if (v < STOP_MPS) return setOf(1)
        val level = if (kotlin.math.abs(slope) < SLOPE_DEADBAND) 0.0 else slope
        val air = exp(-altitudeM.coerceIn(0.0, 6000.0) / 8500.0)
        val power = pMax * air
        val need = demandW(v, level, accel, air)
        val reserve = if (power > need) minOf(K_RESERVE * power * (mass / designMass), K_RELATIVE * (power - need)) else 0.0
        return band(v, 0.0, 0.0)
            .filter { (_, x) -> x <= RELAXED_X && power * powerShare(x) - need >= reserve }
            .keys
    }

    /** Engine speed in [gear] at [v], as a share of the redline. */
    fun revShare(gear: Int, v: Double): Double = v / redline[(gear - 1).coerceIn(0, gears - 1)]

    val lugShare: Double get() = lug

    internal companion object {
        fun descentStarts(slope: Double) = slope <= DESCENT_ON
        fun descentEnds(slope: Double) = slope >= DESCENT_OFF
    }
}

/** Typical peak power: from about 75 PS a litre for a 100 cc commuter to about 140 for a 1000 cc. */
private fun maxPowerW(cc: Int): Double {
    val psPerLitre = (75.0 + 28.85 * ln(cc / 100.0)).coerceIn(60.0, 160.0)
    return 735.5 * cc / 1000.0 * psPerLitre
}

/** Overall ratio of 1st to top gear: about 3.3 on commuters, 2.5 on litre bikes. */
private fun gearSpread(cc: Int): Double = (3.3 - 0.25 * log2(cc / 125.0)).coerceIn(2.4, 3.3)

/** The lowest smooth engine speed as a share of the redline: small singles need more, big engines less. */
private fun lugFraction(cc: Int): Double = (0.42 - 0.035 * log2(cc / 100.0)).coerceIn(0.30, 0.40)

/** Speed on the flat where the power at the wheel equals rolling and air resistance. */
private fun topSpeedMps(powerW: Double, massKg: Double): Double {
    var lo = 1.0
    var hi = 150.0
    repeat(60) {
        val v = (lo + hi) / 2
        val need = (massKg * G * CRR + 0.5 * RHO0 * CDA_SOLO * v * v) * v / ETA
        if (need > powerW) hi = v else lo = v
    }
    return lo
}

/** Full-throttle power at [x] (engine speed over redline), as a share of peak power. */
private fun powerShare(x: Double): Double {
    val r = x / X_PEAK
    return max(0.0, r + r * r - r * r * r)
}

/**
 * The advice over time: holds it steady against GPS noise, so it only moves
 * when the road really asks for another gear. Feed it one position at a time.
 */
internal class GearAdvisorState(private val model: GearModel) {
    var shown: GearAdvice = GearAdvice(GearState.STOPPED, 1)
        private set

    /** Which way the last change went: +1 up, -1 down, 0 none since pulling away. */
    var lastDirection: Int = 0
        private set

    private var moving = false
    private var descending = false
    private var changedAtS = Double.NEGATIVE_INFINITY
    private var pending: Int? = null
    private var pendingSinceS = 0.0

    /** [timeS] in seconds on any steady clock; [v] in m/s; [slope] as a fraction (0.06 is 6 % uphill). */
    fun update(timeS: Double, v: Double, slope: Double, accel: Double, altitudeM: Double): GearAdvice {
        // Stopped and moving, with their own hysteresis.
        if (moving && v < STOP_MPS) moving = false else if (!moving && v > GO_MPS) moving = true
        if (!moving) {
            shown = GearAdvice(GearState.STOPPED, 1)
            pending = null
            changedAtS = timeS
            lastDirection = 0
            return shown
        }
        if (descending && GearModel.descentEnds(slope)) descending = false
        else if (!descending && GearModel.descentStarts(slope)) descending = true

        val speed = max(v, GO_MPS)
        val up = model.advise(speed, slope, accel, altitudeM, descending, lugMargin = H_X, xMaxMargin = -H_X, resMargin = H_RES)
        val down = model.advise(speed, slope, accel, altitudeM, descending, lugMargin = -H_X, xMaxMargin = H_X, resMargin = -H_RES)

        if (shown.state == GearState.STOPPED) {
            // Just pulled away: take the advice as it is.
            shown = up
            changedAtS = timeS
            pending = null
            lastDirection = 1
            return shown
        }
        val current = shown.gear
        val want = when {
            up.gear > current -> up.gear
            down.gear < current -> down.gear
            else -> current
        }
        val state = if (want == up.gear) up.state else down.state
        if (want == current) {
            pending = null
            shown = GearAdvice(if (state == GearState.STOPPED) GearState.DRIVE else state, current)
            return shown
        }
        if (pending != want) {
            pending = want
            pendingSinceS = timeS
        }
        // Far outside the band in the shown gear, screaming or juddering: move now.
        val x = model.revShare(current, v)
        val urgent = x > HARD_OVERREV || x < model.lugShare - 0.10
        // The minimum hold only stops flip-flops; 1, 2, 3 while pulling away is not slowed down.
        val direction = if (want > current) 1 else -1
        val reversal = direction != lastDirection
        val settled = timeS - pendingSinceS >= DEBOUNCE_S && (!reversal || timeS - changedAtS >= MIN_HOLD_S)
        shown = if (urgent || settled) {
            changedAtS = timeS
            pending = null
            lastDirection = direction
            GearAdvice(state, want)
        } else {
            shown.copy(state = if (shown.state == GearState.STOPPED) GearState.DRIVE else shown.state)
        }
        return shown
    }
}
