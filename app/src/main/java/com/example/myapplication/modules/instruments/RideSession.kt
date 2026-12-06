package com.example.myapplication.modules.instruments

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import com.example.myapplication.core.Fix
import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.distanceMeters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

internal enum class RideSessionPhase {
    /** Nothing recorded. */
    IDLE,
    RUNNING,
    PAUSED,

    /** Ended; the totals stay to be read until the rider clears them. */
    FINISHED,
}

/**
 * The ride being timed and measured. There is one for the whole app (ask for
 * it with `services.service { RideSession(services) }`), so it keeps counting
 * when its tile is off screen or the layout changes, and it saves itself often
 * enough to carry on after the app has been closed or killed.
 *
 * The public values are Compose state: a tile that reads them redraws when
 * they change. Use from the main thread.
 */
internal class RideSession(private val services: RideServices) : AutoCloseable {

    private val prefs = services.appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val historyStore = RideHistoryStore(services.appContext)

    /** The shared height tracker; the ride's climb is what it counts while the ride is running. */
    private val altitude = services.service { AltitudeTracker(services) }

    var phase by mutableStateOf(RideSessionPhase.IDLE)
        private set

    /** Metres ridden. */
    var distanceM by mutableDoubleStateOf(0.0)
        private set

    /** Time spent actually moving, which is what average speed is measured over. */
    var movingMs by mutableLongStateOf(0L)
        private set

    /** The fastest speed held for two readings in a row, so one wild reading can't set it. */
    var topSpeedMps by mutableFloatStateOf(0f)
        private set

    /** Metres climbed while the ride was running (pauses don't count). */
    var climbM by mutableDoubleStateOf(0.0)
        private set

    /** True once the phone has given a usable height during this ride, so [climbM] means something. */
    var climbKnown by mutableStateOf(false)
        private set

    /** When this ride was started, as time of day; 0 when not known. */
    var startedAtMs by mutableLongStateOf(0L)
        private set

    /** Finished rides, newest first, at most [RideHistoryStore.MAX_RIDES]. */
    var pastRides by mutableStateOf(historyStore.load())
        private set

    /** Distance over moving time. Zero until there is enough of both to mean something. */
    val averageSpeedMps: Float
        get() = if (movingMs >= MIN_MOVING_FOR_AVERAGE_MS) (distanceM / (movingMs / 1000.0)).toFloat() else 0f

    // Riding time is counted in stretches between pauses. Finished stretches are
    // banked; the one in progress is measured from when it began.
    private var bankedMs by mutableLongStateOf(0L)
    private var stretchStartedAt = 0L // on the SystemClock.elapsedRealtime clock

    /** The last position that distance was counted up to. */
    private var anchor: Sample? = null

    /** The height tracker's climb total when it was last looked at; null until the next reading. */
    private var climbSeen: Double? = null

    /** The last usable reading, counted or not. */
    private var lastSeen: Sample? = null
    private var previousSpeed: Float? = null
    private var previousSpeedReported = false
    private var rejected = 0

    /**
     * Set when a running ride was picked up after the app had been gone a while
     * without pausing it. Some phones (Xiaomi, Oppo, Vivo) kill an app swiped from
     * Recents without telling it, so the ride may have sat at home the whole time
     * rather than being ridden. The first good position settles which it was.
     */
    private var pendingGap: PendingGap? = null

    private val job: Job

    init {
        restore()
        // Posted rather than run at once: this object is first asked for while a tile is
        // being composed, and readings must not start changing state in the middle of that.
        job = services.scope.launch(Dispatchers.Main) {
            if (pendingGap != null) {
                launch {
                    // No position to go by (GPS off, indoors): don't count hours that may
                    // never have been ridden. The rider can resume if they were riding.
                    delay(GAP_CHECK_TIMEOUT_MS)
                    if (pendingGap != null) treatGapAsStopped()
                }
            }
            launch {
                services.location.fix.collect { fix ->
                    if (fix != null) {
                        runCatching { onFix(fix) }
                        runCatching { countClimb() }
                    }
                }
            }
            launch {
                // A running ride keeps counting with the screen off or another app in front.
                snapshotFlow { phase }.collect { now ->
                    services.needsBackground(BACKGROUND_KEY, if (now == RideSessionPhase.RUNNING) "Recording your ride" else null)
                }
            }
            while (isActive) {
                delay(SAVE_EVERY_MS)
                // Not while the gap is unsettled: saving would stamp it over, and a second
                // kill before it is settled would then count the whole gap after all.
                if (phase == RideSessionPhase.RUNNING && pendingGap == null) save()
            }
        }
    }

    /** Riding time so far, not counting pauses. Grows by itself while running. */
    fun elapsedMs(): Long {
        val current = if (phase == RideSessionPhase.RUNNING) SystemClock.elapsedRealtime() - stretchStartedAt else 0L
        return bankedMs + current.coerceAtLeast(0L)
    }

    /** Begins a new ride from zero, whatever was there before. */
    fun start() {
        distanceM = 0.0
        movingMs = 0L
        topSpeedMps = 0f
        climbM = 0.0
        climbKnown = false
        startedAtMs = System.currentTimeMillis()
        bankedMs = 0L
        stretchStartedAt = SystemClock.elapsedRealtime()
        pendingGap = null
        forgetPosition()
        phase = RideSessionPhase.RUNNING
        save()
    }

    fun pause() {
        if (phase != RideSessionPhase.RUNNING) return
        // Paused before a position could tell whether the time away was ridden: the clock
        // stops where the app last saw the ride, as it does when no position comes at all.
        if (pendingGap != null) {
            treatGapAsStopped()
            return
        }
        bankedMs += (SystemClock.elapsedRealtime() - stretchStartedAt).coerceAtLeast(0L)
        forgetPosition() // whatever happens during the pause is not part of the ride
        phase = RideSessionPhase.PAUSED
        save()
    }

    fun resume() {
        if (phase != RideSessionPhase.PAUSED) return
        stretchStartedAt = SystemClock.elapsedRealtime()
        forgetPosition()
        phase = RideSessionPhase.RUNNING
        save()
    }

    /** Ends the ride, keeps its totals on show and adds it to the list of past rides. */
    fun finish() {
        // Ended before a position settled the time away: leave out what may not have been ridden.
        if (phase == RideSessionPhase.RUNNING && pendingGap != null) treatGapAsStopped()
        when (phase) {
            RideSessionPhase.RUNNING -> {
                countClimb() // pick up the last bit of climbing before the clock stops
                bankedMs += (SystemClock.elapsedRealtime() - stretchStartedAt).coerceAtLeast(0L)
            }
            RideSessionPhase.PAUSED -> Unit
            else -> return
        }
        forgetPosition()
        phase = RideSessionPhase.FINISHED
        save()
        addToHistory()
    }

    /**
     * Puts the ride just finished at the top of [pastRides]. A ride that went
     * nowhere and lasted under a minute (Start tapped by mistake) isn't kept.
     */
    private fun addToHistory() {
        val rideMs = bankedMs
        if (distanceM < MIN_KEPT_DISTANCE_M && rideMs < MIN_KEPT_MS) return
        val record = RideRecord(
            // A ride saved by an older version has no start time: work it out from the riding time.
            startedAtMs = startedAtMs.takeIf { it > 0L } ?: (System.currentTimeMillis() - rideMs),
            distanceM = distanceM,
            rideMs = rideMs,
            movingMs = min(movingMs, rideMs),
            averageSpeedMps = averageSpeedMps,
            topSpeedMps = topSpeedMps,
            climbM = climbM.takeIf { climbKnown },
        )
        if (startedAtMs <= 0L) startedAtMs = record.startedAtMs
        pastRides = (listOf(record) + pastRides).take(RideHistoryStore.MAX_RIDES)
        historyStore.save(pastRides)
    }

    /**
     * Adds what the height tracker counted as climbing since the last reading.
     * The tracker keeps its own running total (which the altitude tile can set
     * back to zero), so only the growth is taken.
     */
    private fun countClimb() {
        if (phase != RideSessionPhase.RUNNING) return
        if (altitude.current) climbKnown = true
        val total = altitude.climbM
        val seen = climbSeen
        if (seen != null && total > seen) climbM += total - seen
        climbSeen = total
    }

    /** Clears everything, back to "no ride". */
    fun reset() {
        distanceM = 0.0
        movingMs = 0L
        topSpeedMps = 0f
        climbM = 0.0
        climbKnown = false
        startedAtMs = 0L
        bankedMs = 0L
        pendingGap = null
        forgetPosition()
        phase = RideSessionPhase.IDLE
        runCatching { prefs.edit { clear() } }
    }

    override fun close() {
        job.cancel()
        services.needsBackground(BACKGROUND_KEY, null)
        if (phase == RideSessionPhase.RUNNING && pendingGap == null) save()
    }

    /**
     * Settles the time the app was away as not ridden: the clock is put back to
     * where it stood at the last save, and the ride waits, paused, for the rider.
     */
    private fun treatGapAsStopped() {
        val gap = pendingGap ?: return
        pendingGap = null
        if (phase != RideSessionPhase.RUNNING) return
        bankedMs += (gap.savedWall - gap.stretchWall).coerceAtLeast(0L)
        forgetPosition()
        phase = RideSessionPhase.PAUSED
        save()
    }

    /**
     * Looks at the first good position after a gap: still near where the ride was
     * last seen means the bike went nowhere, so the gap is left out. Returns true
     * when that paused the ride.
     */
    private fun settleGap(fix: Fix, accuracy: Float): Boolean {
        val from = anchor
        if (from == null || from.simulated != fix.simulated) {
            // Nothing to compare with (the demo ride was switched on or off): carry on as before.
            pendingGap = null
            return false
        }
        val moved = distanceMeters(from.point, fix.point)
        if (moved <= max(GAP_STILL_M, accuracy * 3.0)) {
            treatGapAsStopped()
            return true
        }
        // Somewhere else now: the gap was ridden, and the straight line to here is counted as usual.
        pendingGap = null
        return false
    }

    private fun forgetPosition() {
        anchor = null
        lastSeen = null
        previousSpeed = null
        previousSpeedReported = false
        rejected = 0
        // Height changes while paused aren't part of the ride either.
        climbSeen = null
    }

    /**
     * Adds one position reading to the ride.
     *
     * Distance is counted from an anchor, the last spot it was counted up to,
     * and only once the rider is clearly somewhere else. Adding up every
     * reading instead would also add up GPS wobble: a phone lying still
     * "travels" a kilometre or two an hour that way.
     */
    private fun onFix(fix: Fix) {
        if (phase != RideSessionPhase.RUNNING) return
        if (fix.ageMs > FRESH_MS) return // left over from before, not a new reading
        val accuracy = fix.accuracyM ?: 0f
        if (accuracy > MAX_ACCURACY_M) return
        if (pendingGap != null && settleGap(fix, accuracy)) return
        val seen = lastSeen
        if (seen != null && fix.elapsedRealtimeMs <= seen.atMs) return

        val now = Sample(fix.point, fix.elapsedRealtimeMs, fix.simulated)
        val from = anchor
        if (from == null || from.simulated != now.simulated) {
            // The first reading of this stretch, or the demo ride was switched on
            // or off and the position leapt across the world: measure from here.
            startFrom(now)
            return
        }
        val previous = seen ?: from
        val sincePreviousMs = now.atMs - previous.atMs
        if (sincePreviousMs <= 0L) return
        val moved = distanceMeters(from.point, now.point)

        if (sincePreviousMs > GAP_MS) {
            // Nothing was heard for a while: the app was in the background, or the
            // sky was hidden. A straight line from the last known spot is the best
            // guess at what was ridden in between.
            val speedOverGap = moved / (sincePreviousMs / 1000.0)
            if (speedOverGap > MAX_GAP_SPEED_MPS) {
                reject(now)
            } else {
                if (moved >= max(STOPPED_STEP_M, accuracy.toDouble())) {
                    distanceM += moved
                    // How long of the gap was spent moving isn't known (it may hold a lunch
                    // stop). Count what the distance took at the ride's own pace, or at least
                    // at a brisk pace, and never more than the gap itself.
                    val pace = max(averageSpeedMps.toDouble(), GAP_MIN_PACE_MPS)
                    movingMs += min(sincePreviousMs, (moved / pace * 1000).toLong())
                    anchor = now
                }
                rejected = 0
            }
            previousSpeed = null
            lastSeen = now
            return
        }

        val reported = fix.speedMps != null
        val speed = fix.speedMps ?: derivedSpeed(previous, now, accuracy)
        val moving = speed >= MOVING_MPS
        if (moving) movingMs += sincePreviousMs

        // Standing still, GPS wanders by metres, out and back, and none of that is riding. The
        // spot distance is measured from stays where the rider stopped until they move off.
        val step = max(MOVING_STEP_M, accuracy * 0.3)
        if (moving && moved >= step) {
            val sinceAnchorS = max(0.001, (now.atMs - from.atMs) / 1000.0)
            val implied = moved / sinceAnchorS
            // A leap far beyond what the speed readings allow is a glitch, not riding.
            val allowed = min(MAX_SPEED_MPS, max(speed, previousSpeed ?: 0f) * 3.0 + 10.0)
            if (implied <= allowed) {
                distanceM += moved
                anchor = now
                rejected = 0
            } else {
                reject(now)
            }
        }

        // Only speeds the phone measured count for the top speed. One worked out from two
        // positions jumps whenever a position does (indoors, say), and would set a wild record.
        val before = previousSpeed
        if (before != null && reported && previousSpeedReported) {
            val held = min(speed, before)
            if (held > topSpeedMps && held <= MAX_SPEED_MPS) topSpeedMps = held
        }
        previousSpeed = speed
        previousSpeedReported = reported
        lastSeen = now
    }

    private fun startFrom(sample: Sample) {
        anchor = sample
        lastSeen = sample
        previousSpeed = null
        previousSpeedReported = false
        rejected = 0
    }

    /**
     * Ignores an unbelievable leap. If the readings keep insisting, the rider
     * really is somewhere else, so carry on from there without counting the leap.
     */
    private fun reject(sample: Sample) {
        rejected++
        if (rejected >= REJECTS_BEFORE_MOVING_ANCHOR) {
            anchor = sample
            rejected = 0
        }
    }

    /** Speed worked out from two positions, for phones that don't report one. */
    private fun derivedSpeed(previous: Sample, now: Sample, accuracy: Float): Float {
        val seconds = (now.atMs - previous.atMs) / 1000.0
        if (seconds < 0.3) return previousSpeed ?: 0f
        val hop = distanceMeters(previous.point, now.point)
        return if (hop < max(2.0, accuracy * 0.5)) 0f else (hop / seconds).toFloat()
    }

    private fun save() {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val position = anchor.takeIf { phase == RideSessionPhase.RUNNING }
        runCatching {
            prefs.edit {
                putString(KEY_PHASE, phase.name)
                putLong(KEY_BANKED_MS, bankedMs)
                // Stored as time of day: the elapsedRealtime clock starts again at every reboot.
                putLong(KEY_STRETCH_WALL, nowWall - (nowElapsed - stretchStartedAt))
                putLong(KEY_DISTANCE, distanceM.toRawBits())
                putLong(KEY_MOVING_MS, movingMs)
                putFloat(KEY_TOP_SPEED, topSpeedMps)
                putLong(KEY_CLIMB, climbM.toRawBits())
                putBoolean(KEY_CLIMB_KNOWN, climbKnown)
                putLong(KEY_STARTED_AT, startedAtMs)
                putLong(KEY_SAVED_WALL, nowWall)
                if (position != null) {
                    putLong(KEY_ANCHOR_LAT, position.point.lat.toRawBits())
                    putLong(KEY_ANCHOR_LON, position.point.lon.toRawBits())
                    putLong(KEY_ANCHOR_WALL, nowWall - (nowElapsed - position.atMs))
                    putBoolean(KEY_ANCHOR_SIMULATED, position.simulated)
                } else {
                    remove(KEY_ANCHOR_LAT)
                    remove(KEY_ANCHOR_LON)
                    remove(KEY_ANCHOR_WALL)
                    remove(KEY_ANCHOR_SIMULATED)
                }
            }
        }
    }

    private fun restore() {
        runCatching {
            val name = prefs.getString(KEY_PHASE, null) ?: return
            val saved = RideSessionPhase.entries.firstOrNull { it.name == name } ?: return
            if (saved == RideSessionPhase.IDLE) return

            bankedMs = prefs.getLong(KEY_BANKED_MS, 0L).coerceAtLeast(0L)
            distanceM = Double.fromBits(prefs.getLong(KEY_DISTANCE, 0L)).let { if (it.isFinite() && it >= 0.0) it else 0.0 }
            movingMs = prefs.getLong(KEY_MOVING_MS, 0L).coerceAtLeast(0L)
            topSpeedMps = prefs.getFloat(KEY_TOP_SPEED, 0f).let { if (it.isFinite() && it >= 0f) it else 0f }
            climbM = Double.fromBits(prefs.getLong(KEY_CLIMB, 0L)).let { if (it.isFinite() && it >= 0.0) it else 0.0 }
            climbKnown = prefs.getBoolean(KEY_CLIMB_KNOWN, false)
            startedAtMs = prefs.getLong(KEY_STARTED_AT, 0L).coerceAtLeast(0L)
            if (saved != RideSessionPhase.RUNNING) {
                phase = saved
                return
            }

            val nowWall = System.currentTimeMillis()
            val nowElapsed = SystemClock.elapsedRealtime()
            val stretchWall = prefs.getLong(KEY_STRETCH_WALL, nowWall)
            val savedWall = prefs.getLong(KEY_SAVED_WALL, nowWall)
            val sane = stretchWall <= savedWall && savedWall <= nowWall
            if (sane && nowWall - savedWall <= ABANDONED_AFTER_MS) {
                // Still the same ride. Its clock kept running while the app was away.
                stretchStartedAt = nowElapsed - (nowWall - stretchWall)
                restoreAnchor(nowWall, nowElapsed)
                phase = RideSessionPhase.RUNNING
                if (nowWall - savedWall > GAP_CHECK_FROM_MS) {
                    // Away long enough that it matters whether the bike was ridden. Without a
                    // last position there is nothing to tell by, so it is treated as not ridden.
                    if (anchor != null) {
                        pendingGap = PendingGap(savedWall = savedWall, stretchWall = stretchWall)
                    } else {
                        bankedMs += savedWall - stretchWall
                        phase = RideSessionPhase.PAUSED
                    }
                }
            } else {
                // The phone's clock was changed, or the ride was left running for half
                // a day. Keep what was measured up to the last save and let the rider
                // decide whether to carry on.
                bankedMs += (savedWall - stretchWall).coerceAtLeast(0L)
                phase = RideSessionPhase.PAUSED
            }
        }
    }

    /** Puts back the last counted position, so distance covered while the app was away can be added. */
    private fun restoreAnchor(nowWall: Long, nowElapsed: Long) {
        if (!prefs.contains(KEY_ANCHOR_WALL)) return
        val anchorWall = prefs.getLong(KEY_ANCHOR_WALL, nowWall)
        val lat = Double.fromBits(prefs.getLong(KEY_ANCHOR_LAT, 0L))
        val lon = Double.fromBits(prefs.getLong(KEY_ANCHOR_LON, 0L))
        if (anchorWall > nowWall || !lat.isFinite() || !lon.isFinite()) return
        anchor = Sample(
            point = GeoPoint(lat, lon),
            atMs = nowElapsed - (nowWall - anchorWall),
            simulated = prefs.getBoolean(KEY_ANCHOR_SIMULATED, false),
        )
    }

    /** A position and when it was taken, on the SystemClock.elapsedRealtime clock. */
    private class Sample(val point: GeoPoint, val atMs: Long, val simulated: Boolean)

    /** The last save before a gap, and when the stretch then running began, both as time of day. */
    private class PendingGap(val savedWall: Long, val stretchWall: Long)

    companion object {
        private const val BACKGROUND_KEY = "ride"

        /** True when a ride was still running as the app last closed. */
        fun savedAsRunning(context: Context): Boolean = runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PHASE, null) ==
                RideSessionPhase.RUNNING.name
        }.getOrDefault(false)

        /** True when a ride was running or paused, not yet ended, as the app last closed. */
        fun savedInProgress(context: Context): Boolean = runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PHASE, null) in
                setOf(RideSessionPhase.RUNNING.name, RideSessionPhase.PAUSED.name)
        }.getOrDefault(false)

        private const val PREFS = "ride_session"
        private const val KEY_PHASE = "phase"
        private const val KEY_BANKED_MS = "banked_ms"
        private const val KEY_STRETCH_WALL = "stretch_started_wall"
        private const val KEY_DISTANCE = "distance_m_bits"
        private const val KEY_MOVING_MS = "moving_ms"
        private const val KEY_TOP_SPEED = "top_speed_mps"
        private const val KEY_SAVED_WALL = "saved_wall"
        private const val KEY_ANCHOR_LAT = "anchor_lat_bits"
        private const val KEY_ANCHOR_LON = "anchor_lon_bits"
        private const val KEY_ANCHOR_WALL = "anchor_wall"
        private const val KEY_ANCHOR_SIMULATED = "anchor_simulated"
        private const val KEY_CLIMB = "climb_m_bits"
        private const val KEY_CLIMB_KNOWN = "climb_known"
        private const val KEY_STARTED_AT = "started_at_wall"

        /** A ride shorter than both of these isn't added to the list of past rides. */
        private const val MIN_KEPT_DISTANCE_M = 100.0
        private const val MIN_KEPT_MS = 60_000L

        private const val FRESH_MS = 3_000L
        private const val MAX_ACCURACY_M = 30f

        /** Slower than this counts as standing: GPS reports small speeds even at rest. */
        private const val MOVING_MPS = 0.8f
        private const val MOVING_STEP_M = 3.0
        private const val STOPPED_STEP_M = 10.0

        /** The slowest pace (about 11 km/h) assumed for distance covered while nothing was heard. */
        private const val GAP_MIN_PACE_MPS = 3.0

        /** About 320 km/h. Nothing on a road is faster, so a faster reading is a fault. */
        private const val MAX_SPEED_MPS = 90.0

        /** Readings further apart than this are treated as a gap rather than as riding. */
        private const val GAP_MS = 10_000L
        private const val MAX_GAP_SPEED_MPS = 70.0
        private const val REJECTS_BEFORE_MOVING_ANCHOR = 3

        private const val MIN_MOVING_FOR_AVERAGE_MS = 3_000L
        private const val SAVE_EVERY_MS = 5_000L
        private const val ABANDONED_AFTER_MS = 12 * 60 * 60 * 1000L

        /** Away longer than this, a running ride waits for a position to tell whether the time was ridden. */
        private const val GAP_CHECK_FROM_MS = 2 * 60 * 1000L

        /** How long to wait for that position before leaving the time away out. */
        private const val GAP_CHECK_TIMEOUT_MS = 60_000L

        /** Back within this of where the ride was last seen (or three times the reading's error) is "went nowhere". */
        private const val GAP_STILL_M = 200.0
    }
}

/**
 * Picks up a ride that was still running when the app last closed, straight away,
 * so it goes on recording (and keeps GPS on with the screen off) even when the
 * layout on screen has no ride tile.
 */
internal fun resumeRunningRide(services: RideServices) {
    if (RideSession.savedAsRunning(services.appContext)) services.service { RideSession(services) }
}

/** Pauses the ride if one is running: the app is closing, and nothing will record what follows. */
internal fun pauseRunningRide(services: RideServices) {
    services.existing(RideSession::class.java)?.pause()
}
