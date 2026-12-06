package com.example.myapplication.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.altitude.AltitudeConverter
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import com.example.myapplication.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One position reading.
 *
 * @property speedMps speed over the ground in metres per second; null when the phone didn't report one.
 * @property bearingDeg direction of travel, 0..360 with 0 = north; null when unknown, which is
 *   normal while standing still.
 * @property altitudeM height above mean sea level in metres; null when unknown. Where Android gives
 *   only the height above the GPS ellipsoid (13 and older, or when its own sea-level data is
 *   missing), the bundled EGM96 grid ([GeoidGrid]) turns it into height above sea level.
 * @property accuracyM horizontal accuracy radius in metres; null when unknown.
 * @property verticalAccuracyM how far off [altitudeM] may be, in metres, as the phone rates it; null
 *   when unknown, as always before Android 8. GPS height wanders more than position does.
 * @property elapsedRealtimeMs when the reading was taken, on the [SystemClock.elapsedRealtime] clock.
 *   The newest fix stays in [LocationHub.fix] when signal is lost, so check [ageMs] before trusting it.
 * @property simulated true for made-up readings from the demo ride.
 */
data class Fix(
    val point: GeoPoint,
    val speedMps: Float?,
    val bearingDeg: Float?,
    val altitudeM: Double?,
    val accuracyM: Float?,
    val elapsedRealtimeMs: Long,
    val simulated: Boolean = false,
    val verticalAccuracyM: Float? = null,
) {
    /** How long ago this reading was taken. */
    val ageMs: Long get() = SystemClock.elapsedRealtime() - elapsedRealtimeMs
}

/**
 * The single source of the rider's position for the whole app: the map, the
 * speedometer, the ride tracker and navigation all read [fix]. One GPS
 * request is shared between them, and the demo ride can swap in made-up
 * positions for all of them at once.
 *
 * Use from the main thread. Updates only run between [start] and [stop].
 */
class LocationHub(context: Context) {

    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(LocationManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _permissionGranted = MutableStateFlow(hasPermission())
    private val _precise = MutableStateFlow(hasPrecisePermission())
    private val _locationOn = MutableStateFlow(isLocationOn())
    private val _fix = MutableStateFlow<Fix?>(null)
    private val _simulating = MutableStateFlow(false)

    /** Whether the rider has allowed this app to see the phone's location. */
    val permissionGranted: StateFlow<Boolean> = _permissionGranted.asStateFlow()

    /**
     * False when the rider allowed only an approximate location. That is off by a
     * kilometre or more: no use for following a road or measuring a ride.
     */
    val precise: StateFlow<Boolean> = _precise.asStateFlow()

    /**
     * False while the phone's own Location switch is off, when no app gets a position at all.
     * Also false while Location is on with GPS off (the "battery saving" mode of Android 8 and
     * older) on phones where this app listens to GPS alone: no position would ever come there.
     */
    val locationOn: StateFlow<Boolean> = _locationOn.asStateFlow()

    /** The newest reading, or null before the first one. */
    val fix: StateFlow<Fix?> = _fix.asStateFlow()

    /** True while [fix] is fed by the demo ride instead of GPS. */
    val simulating: StateFlow<Boolean> = _simulating.asStateFlow()

    private var started = false
    private var listening = false
    private var lastReal: Fix? = null

    private var simulation: Simulation? = null
    private var simulationJob: Job? = null

    // Sea level sits above or below the GPS reference surface by an amount that
    // changes slowly from place to place, so it is looked up once per area.
    private var seaLevelOffsetM: Double? = null
    private var seaLevelOffsetAt: GeoPoint? = null
    private var seaLevelLookupRunning = false
    private var seaLevelUnavailable = false

    // The bundled sea-level grid, for when Android has no sea-level data of its own. Read once, off the main thread.
    private var geoid: GeoidGrid? = null
    private var geoidLoading = false
    private var geoidUnavailable = false

    private val listener = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) = onRealLocation(location)

        // Called when the rider flips the phone's Location switch, from the quick settings too.
        // (Without these overrides old Android versions crash when a provider is switched off.)
        override fun onProviderEnabled(provider: String) {
            _locationOn.value = isLocationOn()
        }

        override fun onProviderDisabled(provider: String) {
            _locationOn.value = isLocationOn()
        }
    }

    /** Call from Activity.onStart. */
    fun start() {
        started = true
        refreshPermission()
        simulation?.let(::runSimulation)
    }

    /** Call from Activity.onStop. */
    fun stop() {
        started = false
        stopListening()
        simulationJob?.cancel()
        simulationJob = null
    }

    /** Call after a permission prompt, and whenever the app returns to the screen. */
    fun refreshPermission() {
        val wasPrecise = _precise.value
        _permissionGranted.value = hasPermission()
        _precise.value = hasPrecisePermission()
        _locationOn.value = isLocationOn()
        // Android keeps serving a request at the precision it was made with: after the rider
        // switches to precise location, ask again so the sharp positions start coming.
        if (_precise.value && !wasPrecise) stopListening()
        if (_permissionGranted.value) startListening() else stopListening()
    }

    /**
     * Replaces GPS with made-up readings that travel along [path] at about
     * [cruiseMps], slowing for corners. With [loop] the ride starts over at the
     * end (pass a path that ends where it begins); otherwise it stops there.
     */
    fun startSimulation(path: List<GeoPoint>, cruiseMps: Double = 13.0, loop: Boolean = false) {
        if (path.size < 2) return
        val next = Simulation(path, cruiseMps, loop)
        simulation = next
        _simulating.value = true
        if (started) runSimulation(next)
    }

    /** Goes back to real GPS. */
    fun stopSimulation() {
        simulationJob?.cancel()
        simulationJob = null
        simulation = null
        _simulating.value = false
        _fix.value = lastReal
    }

    private fun hasPermission() = PERMISSIONS.any {
        ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasPrecisePermission() =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun isLocationOn() = runCatching {
        LocationManagerCompat.isLocationEnabled(manager) &&
            // Android 8 and older count Location as on in "battery saving" mode, which turns GPS off.
            // Listening to GPS alone, the tiles would then say "Searching" for ever; reported as off,
            // they offer the Location settings page, where the mode is changed.
            (pickProvider() != LocationManager.GPS_PROVIDER || manager.isProviderEnabled(LocationManager.GPS_PROVIDER))
    }.getOrDefault(true)

    @SuppressLint("MissingPermission") // only reached once hasPermission() is true
    private fun startListening() {
        if (listening || !started) return
        val provider = pickProvider() ?: return
        try {
            LocationManagerCompat.requestLocationUpdates(
                manager,
                provider,
                // High accuracy on purpose: the default "balanced" quality may mean
                // Wi-Fi and cell positions only, far too coarse to follow a road.
                LocationRequestCompat.Builder(UPDATE_MS)
                    .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
                    .setMinUpdateIntervalMillis(FASTEST_UPDATE_MS)
                    .build(),
                listener,
                Looper.getMainLooper(),
            )
            listening = true
        } catch (_: SecurityException) {
            return // permission was withdrawn between the check and the request
        } catch (_: IllegalArgumentException) {
            return // the provider disappeared
        }
        // Show the last known spot straight away rather than nothing, if it is recent.
        if (_fix.value == null) {
            val recent = manager.getProviders(true)
                .mapNotNull { name -> runCatching { manager.getLastKnownLocation(name) }.getOrNull() }
                .maxByOrNull { LocationCompat.getElapsedRealtimeMillis(it) }
            if (recent != null && SystemClock.elapsedRealtime() - LocationCompat.getElapsedRealtimeMillis(recent) < LAST_KNOWN_MAX_AGE_MS) {
                onRealLocation(recent)
            }
        }
    }

    private fun stopListening() {
        if (!listening) return
        listening = false
        try {
            LocationManagerCompat.removeUpdates(manager, listener)
        } catch (_: SecurityException) {
            // The permission was taken away first; the system has already dropped the request.
        }
    }

    /** The system's fused provider mixes GPS with other sensors; older Android only has raw GPS. */
    private fun pickProvider(): String? {
        val all = manager.allProviders
        return when {
            Build.VERSION.SDK_INT >= 31 && FUSED in all -> FUSED
            LocationManager.GPS_PROVIDER in all -> LocationManager.GPS_PROVIDER
            LocationManager.NETWORK_PROVIDER in all -> LocationManager.NETWORK_PROVIDER
            else -> null
        }
    }

    private fun onRealLocation(location: Location) {
        // Android passes on whatever a mock-location app sets (external GPS receivers use one), even
        // numbers that aren't numbers, and rounding one for a tile or handing it to the map crashes
        // the app. Such a position is dropped; such a speed, course, height or accuracy counts as unknown.
        if (!location.latitude.isFinite() || !location.longitude.isFinite() || abs(location.latitude) > 90.0) return
        val fix = Fix(
            point = GeoPoint(location.latitude, location.longitude),
            speedMps = location.speed.takeIf { location.hasSpeed() && it.isFinite() },
            bearingDeg = location.bearing.takeIf { location.hasBearing() && it.isFinite() },
            altitudeM = seaLevelAltitude(location),
            accuracyM = location.accuracy.takeIf { location.hasAccuracy() && it.isFinite() },
            elapsedRealtimeMs = LocationCompat.getElapsedRealtimeMillis(location),
            verticalAccuracyM = if (LocationCompat.hasVerticalAccuracy(location)) {
                LocationCompat.getVerticalAccuracyMeters(location).takeIf { it.isFinite() && it >= 0f }
            } else {
                null
            },
        )
        lastReal = fix
        if (simulation == null) _fix.value = fix
    }

    private fun seaLevelAltitude(location: Location): Double? {
        // A height that isn't a number would also make the sea-level lookup below fail for good.
        if (!location.hasAltitude() || !location.altitude.isFinite()) return null
        if (LocationCompat.hasMslAltitude(location)) return LocationCompat.getMslAltitudeMeters(location).takeIf { it.isFinite() }
        if (Build.VERSION.SDK_INT >= 34 && !seaLevelUnavailable) {
            val here = GeoPoint(location.latitude, location.longitude)
            val lookedUpAt = seaLevelOffsetAt
            if (lookedUpAt == null || distanceMeters(lookedUpAt, here) > SEA_LEVEL_REFRESH_M) lookUpSeaLevel(location)
            // Until Android's first answer, no height, rather than one that moves when it comes.
            return seaLevelOffsetM?.let { location.altitude + it }
        }
        // Android 13 and older, or Android has no sea-level data here: the height is above the GPS
        // ellipsoid, tens of metres off sea level (about 86 m too low in Bangalore, 45 m too high in
        // Munich), so the bundled grid corrects it. Until that is read, no height rather than one
        // that jumps by that much, which the climb count would take for a hill.
        val grid = geoid
        if (grid == null) {
            if (geoidUnavailable) return location.altitude
            loadGeoid()
            return null
        }
        // GPS height is sea level's height plus the height above it, so taking sea level's off leaves the latter.
        return location.altitude - grid.heightM(location.latitude, location.longitude)
    }

    private fun loadGeoid() {
        if (geoidLoading) return
        geoidLoading = true
        scope.launch {
            val grid = withContext(Dispatchers.IO) {
                runCatching { appContext.resources.openRawResource(R.raw.egm96_1deg).use { GeoidGrid.read(it) } }.getOrNull()
            }
            geoidLoading = false
            if (grid == null) geoidUnavailable = true else geoid = grid
        }
    }

    @RequiresApi(34)
    private fun lookUpSeaLevel(location: Location) {
        if (seaLevelLookupRunning) return
        seaLevelLookupRunning = true
        val probe = Location(location)
        scope.launch {
            // Reads a data file on first use, so it must stay off the main thread.
            val offset = withContext(Dispatchers.IO) {
                runCatching {
                    AltitudeConverter().addMslAltitudeToLocation(appContext, probe)
                    if (probe.hasMslAltitude()) probe.mslAltitudeMeters - probe.altitude else null
                }.getOrNull()
            }
            seaLevelLookupRunning = false
            if (offset == null) {
                seaLevelUnavailable = true
            } else {
                seaLevelOffsetM = offset
                seaLevelOffsetAt = GeoPoint(probe.latitude, probe.longitude)
            }
        }
    }

    private fun runSimulation(simulation: Simulation) {
        simulationJob?.cancel()
        simulationJob = scope.launch {
            var previous = SystemClock.elapsedRealtime()
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                simulation.advance(((now - previous) / 1000.0).coerceIn(0.0, 2.0))
                previous = now
                _fix.value = simulation.fix(now)
                delay(SIMULATION_TICK_MS)
            }
        }
    }

    private companion object {
        val PERMISSIONS = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        )
        const val FUSED = "fused" // LocationManager.FUSED_PROVIDER, which only exists as a constant from API 31
        const val UPDATE_MS = 1_000L
        const val FASTEST_UPDATE_MS = 500L
        const val LAST_KNOWN_MAX_AGE_MS = 120_000L
        const val SEA_LEVEL_REFRESH_M = 2_000.0
        const val SIMULATION_TICK_MS = 500L
    }
}

/** A pretend ride along a fixed line, with believable speed changes. */
private class Simulation(points: List<GeoPoint>, private val cruiseMps: Double, private val loop: Boolean) {

    private val points = points.toList()

    /** Metres from the start of the line to each of its points. */
    private val cumulative = DoubleArray(this.points.size).also { sums ->
        for (i in 1 until sums.size) sums[i] = sums[i - 1] + distanceMeters(this.points[i - 1], this.points[i])
    }
    private val length = cumulative.last()

    private var travelled = 0.0
    private var speed = 0.0
    private var bearing = bearingAt(0.0)

    fun advance(seconds: Double) {
        if (length <= 0.0) return
        val turnAhead = abs(angleDifference(bearingAt(travelled + 4.0), bearingAt(travelled + 32.0)))
        var target = cruiseMps * (0.92 + 0.08 * sin(travelled / 350.0)) * (1.0 - 0.6 * min(1.0, turnAhead / 75.0))
        if (!loop) target = min(target, sqrt(2 * BRAKING * (length - travelled))) // come to rest at the end
        speed = max(0.0, speed + (target - speed).coerceIn(-BRAKING * seconds, ACCELERATION * seconds))
        travelled += speed * seconds
        when {
            travelled < length - 1.5 -> bearing = bearingAt(travelled)
            loop -> {
                travelled = (travelled - length).coerceAtLeast(0.0)
                bearing = bearingAt(travelled)
            }
            else -> {
                travelled = length
                speed = 0.0
            }
        }
    }

    fun fix(nowMs: Long) = Fix(
        point = pointAt(travelled),
        speedMps = speed.toFloat(),
        bearingDeg = bearing.toFloat(),
        altitudeM = 40.0 + 18.0 * sin(travelled / 500.0),
        accuracyM = 4f,
        elapsedRealtimeMs = nowMs,
        simulated = true,
    )

    private fun pointAt(distance: Double): GeoPoint {
        val d = wrap(distance)
        var index = cumulative.binarySearch(d)
        if (index < 0) index = -index - 2 // the point just before d
        index = index.coerceIn(0, points.size - 2)
        val span = cumulative[index + 1] - cumulative[index]
        val fraction = if (span > 0.0) ((d - cumulative[index]) / span).coerceIn(0.0, 1.0) else 0.0
        return interpolate(points[index], points[index + 1], fraction)
    }

    /** Direction of the line around [distance], measured across a few metres to smooth out kinks. */
    private fun bearingAt(distance: Double): Double {
        val from = pointAt(distance - 3.0)
        val to = pointAt(distance + 3.0)
        return if (from == to) bearing else bearingDegrees(from, to)
    }

    private fun wrap(distance: Double): Double =
        if (loop) ((distance % length) + length) % length else distance.coerceIn(0.0, length)

    private companion object {
        const val ACCELERATION = 2.2 // m/s²
        const val BRAKING = 3.5
    }
}
