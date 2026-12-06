package com.example.myapplication.modules.gear

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.example.myapplication.core.Fix
import com.example.myapplication.core.RideServices
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/** A stop at least this long starts a new ride, which asks "solo or two-up?" again. */
private const val NEW_RIDE_AFTER_MS = 30 * 60_000L

/**
 * Faster than this the bike is being ridden (about 10 km/h, where the question gives way to
 * the advice). Crawling traffic counts: half an hour in a jam is not a stop before a new ride.
 */
internal const val RIDING_MPS = 2.8

/** Slower than this the rider can safely look at a question (about 10 km/h). */
internal const val ASKING_BELOW_MPS = 2.8

/** How often, at most, "last seen moving" is written to storage while riding. */
private const val MOVING_SAVE_GAP_MS = 30_000L

/** Positions without a speed leave the advice from the last speed up for this long, through short gaps. */
private const val SPEED_HOLD_MS = 5_000L

private const val BIKE_PREFS = "ride_bike"
private const val KEY_CC = "cc"
private const val KEY_GEARS = "gears"
private const val KEY_BIKE_KG = "bike_kg"
private const val KEY_RIDER_KG = "rider_kg"
private const val KEY_PASSENGER_KG = "passenger_kg"
private const val KEY_TWO_UP = "two_up"
private const val KEY_CONFIRMED_AT = "confirmed_at"
private const val KEY_MOVING_AT = "moving_at"

/**
 * The rider's bike, and whether today's ride is solo or two-up. Stays on the
 * phone. Times are on the wall clock, so "a long stop" survives the app being
 * closed in between. Compose state; use from the main thread.
 */
internal class BikeStore(context: Context) {
    private val prefs = context.getSharedPreferences(BIKE_PREFS, Context.MODE_PRIVATE)

    var profile: BikeProfile? by mutableStateOf(load())
        private set

    var twoUp: Boolean by mutableStateOf(prefs.getBoolean(KEY_TWO_UP, false))
        private set

    private var confirmedAtMs by mutableLongStateOf(savedTime(KEY_CONFIRMED_AT))
    private var movingAtMs by mutableLongStateOf(savedTime(KEY_MOVING_AT))
    private var savedMovingAtMs = movingAtMs

    fun save(profile: BikeProfile, twoUp: Boolean) {
        this.profile = profile
        prefs.edit {
            putInt(KEY_CC, profile.cc)
            putInt(KEY_GEARS, profile.gears)
            putFloat(KEY_BIKE_KG, profile.bikeKg.toFloat())
            putFloat(KEY_RIDER_KG, profile.riderKg.toFloat())
            putFloat(KEY_PASSENGER_KG, profile.passengerKg.toFloat())
        }
        // Setting the bike up answers the question before the ride as well.
        confirm(twoUp)
    }

    /** The rider answered "solo or two-up?" for this ride. */
    fun confirm(twoUp: Boolean) {
        this.twoUp = twoUp
        confirmedAtMs = System.currentTimeMillis()
        prefs.edit {
            putBoolean(KEY_TWO_UP, twoUp)
            putLong(KEY_CONFIRMED_AT, confirmedAtMs)
        }
    }

    /** The bike was seen going at riding speed at [nowMs]. */
    fun sawRiding(nowMs: Long) {
        movingAtMs = nowMs
        // An answer ahead of the clock was given before the clock was put back, so for this ride.
        // Left ahead, it would keep the question away after the ride until the clock caught up.
        if (confirmedAtMs > nowMs) confirmedAtMs = nowMs
        if (nowMs - savedMovingAtMs >= MOVING_SAVE_GAP_MS || nowMs < savedMovingAtMs) {
            savedMovingAtMs = nowMs
            prefs.edit { putLong(KEY_MOVING_AT, nowMs) }
        }
    }

    /**
     * True when the bike has stood for half an hour or more since it was last
     * ridden and since the rider last answered: a new ride, so ask again. A
     * fuel stop doesn't bring the question back; lunch does.
     */
    fun needsCheck(nowMs: Long): Boolean =
        profile != null && nowMs - max(movingAtMs, confirmedAtMs) >= NEW_RIDE_AFTER_MS

    /**
     * A time saved before the phone's clock was put back lies ahead of it, and would keep the
     * question away until the clock caught up, days later perhaps. Further ahead than a small
     * correction, how long ago it really was is unknown, so it counts as long ago.
     */
    private fun savedTime(key: String): Long =
        prefs.getLong(key, 0L).takeIf { it <= System.currentTimeMillis() + NEW_RIDE_AFTER_MS } ?: 0L

    private fun load(): BikeProfile? {
        val cc = prefs.getInt(KEY_CC, 0)
        if (cc <= 0) return null
        return BikeProfile(
            cc = cc,
            gears = prefs.getInt(KEY_GEARS, defaultGears(cc)),
            bikeKg = prefs.getFloat(KEY_BIKE_KG, defaultBikeKg(cc).toFloat()).toDouble(),
            riderKg = prefs.getFloat(KEY_RIDER_KG, DEFAULT_RIDER_KG.toFloat()).toDouble(),
            passengerKg = prefs.getFloat(KEY_PASSENGER_KG, DEFAULT_PASSENGER_KG.toFloat()).toDouble(),
        )
    }
}

internal const val DEFAULT_RIDER_KG = 75.0
internal const val DEFAULT_PASSENGER_KG = 65.0

/** The usual number of gears for an engine this size. */
internal fun defaultGears(cc: Int): Int = when {
    cc <= 110 -> 4
    cc <= 250 -> 5
    else -> 6
}

/** A typical ready-to-ride weight for a bike this size, in kg. */
internal fun defaultBikeKg(cc: Int): Double {
    val points = listOf(
        100 to 105.0, 110 to 110.0, 125 to 120.0, 150 to 140.0, 200 to 150.0, 250 to 160.0,
        400 to 170.0, 650 to 195.0, 1000 to 215.0, 1300 to 240.0, 1800 to 300.0,
    )
    if (cc <= points.first().first) return points.first().second
    if (cc >= points.last().first) return points.last().second
    val upper = points.indexOfFirst { it.first >= cc }
    val (c0, w0) = points[upper - 1]
    val (c1, w1) = points[upper]
    return w0 + (w1 - w0) * (cc - c0) / (c1 - c0)
}

internal enum class SlopeSource { BAROMETER, GPS }

/** Past these, the readings are surely wrong rather than the road this steep. */
private const val MAX_SLOPE = 0.25

/** The barometer's slope is worked out over this much road... */
private const val BARO_SPAN_M = 80.0

/** ...GPS height, much rougher, over this much... */
private const val GPS_SPAN_M = 150.0

/** ...and GPS is only believed for slopes steeper than this. */
private const val GPS_TRUST_FROM = 0.05

/** GPS height is only used from fixes at least this good. */
private const val GPS_WORST_ACCURACY_M = 15f

/** A change in GPS height faster than this is a jump in the readings, not the road... */
private const val GPS_JUMP_MPS = 10.0

/** ...after which GPS height is left alone for this long, while it settles. */
private const val GPS_SETTLE_MS = 20_000L

/** Harder speeding up or braking than this changes the wind on the phone, and so the pressure it feels. */
private const val BARO_STEADY_ACCEL = 1.0

/** Barometer readings are smoothed over about this long. */
private const val BARO_SMOOTH_S = 1.0

/** A barometer reading older than this is not used. */
private const val BARO_FRESH_MS = 2_000L

/** Acceleration is smoothed over about this long. */
private const val ACCEL_SMOOTH_S = 2.0

/** Positions further apart than this are a gap, after which everything starts over. */
private const val GAP_S = 5.0

/** Below this speed the road under the bike isn't changing: slopes are only sampled above it. */
private const val SAMPLE_FROM_MPS = 2.0

/** Stood still this long, the next stretch of road starts afresh. */
private const val STOPPED_RESET_MS = 60_000L

/**
 * A slope not worked out again over this much road is not the road under the bike any more:
 * the hill ended in a town where GPS height is too rough to use. Kept, it would show the hill
 * and advise engine braking on the flat.
 */
private const val SLOPE_STALE_AFTER_M = 2 * GPS_SPAN_M

/** Without positions for this long (the app in the background, a long tunnel) the last slope is forgotten. */
private const val SLOPE_STALE_GAP_MS = 60_000L

/**
 * The slope of the road, from how fast the height changes with distance. The
 * barometer is much the better judge, when the phone has one; GPS height is
 * the fallback and only trusted for proper hills.
 */
internal class SlopeTracker {
    /** Rise over run: 0.06 is 6 % uphill. Null while unknown. */
    var slope: Double? = null
        private set

    var source: SlopeSource? = null
        private set

    /** The rider's own acceleration in m/s², smoothed. */
    var accel: Double = 0.0
        private set

    private val baroWindow = SlopeWindow(BARO_SPAN_M)
    private val gpsWindow = SlopeWindow(GPS_SPAN_M)
    private var distanceM = 0.0
    /** Where along the road the newest reading behind [slope] was taken. */
    private var slopeAtM = 0.0
    private var lastFixMs = 0L
    private var lastSpeed = 0.0
    private var lastGpsHeight: Double? = null
    private var gpsSettleUntilMs = 0L
    private var stoppedSinceMs = 0L

    private var baroHeight: Double? = null
    private var baroAtMs = 0L

    /** A barometer reading, in hPa, taken at [atMs] on the elapsedRealtime clock. */
    fun onPressure(hPa: Float, atMs: Long) {
        val height = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, hPa).toDouble()
        val previous = baroHeight
        val seconds = (atMs - baroAtMs) / 1000.0
        baroHeight = if (previous == null || seconds !in 0.0..2.0) height
        else previous + (height - previous) * (1.0 - exp(-seconds / BARO_SMOOTH_S))
        baroAtMs = atMs
    }

    fun barometerStopped() {
        baroHeight = null
        baroWindow.clear()
    }

    fun onFix(fix: Fix, useBarometer: Boolean) {
        val now = fix.elapsedRealtimeMs
        // A speed that isn't a number (a mock-location app or a faulty phone can send one) would
        // make the distance NaN for good, and the slope with it.
        val v = fix.speedMps?.toDouble()?.takeIf { it.isFinite() } ?: return
        val seconds = (now - lastFixMs) / 1000.0
        if (lastFixMs == 0L || seconds <= 0.0 || seconds > GAP_S) {
            // The first position, or the first after a gap: what happened in between wasn't seen.
            baroWindow.clear()
            gpsWindow.clear()
            lastGpsHeight = null
            // A short gap keeps the slope until the road says otherwise; after a long one the bike
            // may be anywhere, and an old hill would show as the road now.
            if (lastFixMs != 0L && now - lastFixMs > SLOPE_STALE_GAP_MS) {
                slope = null
                source = null
            }
            accel = 0.0
            lastFixMs = now
            lastSpeed = v
            return
        }
        lastFixMs = now
        accel += ((v - lastSpeed) / seconds - accel) * (1.0 - exp(-seconds / ACCEL_SMOOTH_S))
        distanceM += (v + lastSpeed) / 2.0 * seconds
        lastSpeed = v

        if (v < SAMPLE_FROM_MPS) {
            if (stoppedSinceMs == 0L) stoppedSinceMs = now
            if (now - stoppedSinceMs > STOPPED_RESET_MS) {
                baroWindow.clear()
                gpsWindow.clear()
                slope = null
                source = null
            }
            return // stopped: the last slope holds
        }
        stoppedSinceMs = 0L

        val baro = baroHeight
        if (useBarometer && baro != null && now - baroAtMs in -BARO_FRESH_MS..BARO_FRESH_MS && abs(accel) <= BARO_STEADY_ACCEL) {
            baroWindow.add(distanceM, baro)
        }

        val height = fix.altitudeM
        if (height != null && (fix.accuracyM ?: Float.MAX_VALUE) <= GPS_WORST_ACCURACY_M) {
            val previous = lastGpsHeight
            if (previous != null && abs(height - previous) / seconds > GPS_JUMP_MPS) {
                gpsSettleUntilMs = now + GPS_SETTLE_MS
                gpsWindow.clear()
            }
            lastGpsHeight = height
            if (now >= gpsSettleUntilMs) gpsWindow.add(distanceM, height)
        }

        val fromBaro = if (useBarometer) baroWindow.slope(distanceM) else null
        val fromGps = gpsWindow.slope(distanceM)
        when {
            fromBaro != null -> {
                slope = fromBaro.coerceIn(-MAX_SLOPE, MAX_SLOPE)
                source = SlopeSource.BAROMETER
                slopeAtM = baroWindow.newestM
            }
            fromGps != null -> {
                slope = if (abs(fromGps) < GPS_TRUST_FROM) 0.0 else fromGps.coerceIn(-MAX_SLOPE, MAX_SLOPE)
                source = SlopeSource.GPS
                slopeAtM = gpsWindow.newestM
            }
            // Too long without a new one (GPS height too rough to use, or missing): unknown, which
            // the advice takes as level, rather than the hill left behind.
            slope != null && distanceM - slopeAtM > SLOPE_STALE_AFTER_M -> {
                slope = null
                source = null
            }
            // Not enough road yet since a gap or a start: the last answer holds until there is.
        }
    }
}

/** Heights against distance along the road, over the last [spanM] metres. */
private class SlopeWindow(private val spanM: Double) {
    private val distances = ArrayDeque<Double>()
    private val heights = ArrayDeque<Double>()

    fun clear() {
        distances.clear()
        heights.clear()
    }

    fun add(distanceM: Double, heightM: Double) {
        distances.addLast(distanceM)
        heights.addLast(heightM)
        while (distances.size > 2 && distanceM - distances.first() > spanM) {
            distances.removeFirst()
            heights.removeFirst()
        }
    }

    /** How far along the road the newest height was taken. Only while there is one. */
    val newestM: Double get() = distances.last()

    /**
     * The best straight line through the heights, as rise over run; null until it covers enough
     * road, and null once the newest height is [SLOPE_STALE_AFTER_M] behind [nowM]: heights that
     * stopped coming (fixes too rough, the bike accelerating hard) describe road long gone.
     */
    fun slope(nowM: Double): Double? {
        if (distances.size < 3) return null
        if (nowM - distances.last() > SLOPE_STALE_AFTER_M) return null
        if (distances.last() - distances.first() < spanM * 0.75) return null
        val meanD = distances.average()
        val meanH = heights.average()
        var num = 0.0
        var den = 0.0
        for (i in distances.indices) {
            val dd = distances[i] - meanD
            num += dd * (heights[i] - meanH)
            den += dd * dd
        }
        return if (den > 0.0) num / den else null
    }
}

/**
 * Works out the gear advice from every new position, for as long as the app
 * is open. One lives in RideServices, so the advice and the slope survive the
 * tile leaving the screen. The barometer only runs while the tile shows.
 * Compose state; use from the main thread.
 */
internal class GearService(services: RideServices) : AutoCloseable {
    val bikes = BikeStore(services.appContext)

    var advice: GearAdvice? by mutableStateOf(null)
        private set

    /** Gears that would also do right now, the advised one among them. */
    var fine: Set<Int> by mutableStateOf(emptySet())
        private set

    var slope: Double? by mutableStateOf(null)
        private set

    var slopeSource: SlopeSource? by mutableStateOf(null)
        private set

    /** The newest speed in m/s; null while the positions come without one. */
    var speedMps: Double? by mutableStateOf(null)
        private set

    private val slopes = SlopeTracker()
    private var speedAtMs = 0L
    private var model: GearModel? = null
    private var advisor: GearAdvisorState? = null
    private var modelFor: Pair<BikeProfile, Boolean>? = null

    private val sensors = services.appContext.getSystemService(SensorManager::class.java)
    private val barometer: Sensor? = sensors?.getDefaultSensor(Sensor.TYPE_PRESSURE)
    private var listening = false

    val hasBarometer: Boolean get() = barometer != null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val hPa = event.values.firstOrNull() ?: return
            if (hPa > 0f) slopes.onPressure(hPa, SystemClock.elapsedRealtime())
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    init {
        services.scope.launch {
            services.location.fix.collect { fix -> if (fix != null) runCatching { onFix(fix) } }
        }
    }

    fun startBarometer() {
        val sensor = barometer ?: return
        if (listening) return
        listening = sensors?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL) == true
    }

    fun stopBarometer() {
        if (!listening) return
        sensors?.unregisterListener(listener)
        listening = false
        slopes.barometerStopped()
    }

    override fun close() = stopBarometer()

    private fun onFix(fix: Fix) {
        // The demo ride's phone lies still on a table: its barometer says nothing about the made-up road.
        slopes.onFix(fix, useBarometer = !fix.simulated)
        slope = slopes.slope
        slopeSource = slopes.source
        val v = fix.speedMps?.toDouble()?.takeIf { it.isFinite() }
        if (v == null) {
            // While GPS has no fix (indoors, in a tunnel) positions come from Wi-Fi or the mobile network,
            // without a speed. The last speed and its advice ride out a short gap, then go: kept, they
            // would stay up as if current, and a speed frozen above walking pace would hold the question off.
            if (fix.elapsedRealtimeMs - speedAtMs > SPEED_HOLD_MS) {
                speedMps = null
                advice = null
                fine = emptySet()
            }
            return
        }
        speedAtMs = fix.elapsedRealtimeMs
        speedMps = v
        if (v > RIDING_MPS && !fix.simulated) bikes.sawRiding(System.currentTimeMillis())

        val profile = bikes.profile
        if (profile == null) {
            advice = null
            return
        }
        val key = profile to bikes.twoUp
        var model = model
        var advisor = advisor
        if (modelFor != key || model == null || advisor == null) {
            model = GearModel(profile, bikes.twoUp)
            advisor = GearAdvisorState(model)
            this.model = model
            this.advisor = advisor
            modelFor = key
        }
        val grade = slopes.slope ?: 0.0
        val altitude = fix.altitudeM ?: 0.0
        val now = advisor.update(fix.elapsedRealtimeMs / 1000.0, v, grade, slopes.accel, altitude)
        advice = now
        fine = if (now.state == GearState.STOPPED) setOf(1)
        else model.fineGears(v, grade, slopes.accel, altitude) + now.gear
    }
}
