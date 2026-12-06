package com.example.myapplication.map

import android.app.PendingIntent
import android.location.Location
import android.os.Looper
import com.example.myapplication.core.Fix
import com.example.myapplication.core.LocationHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.maplibre.android.location.engine.LocationEngine
import org.maplibre.android.location.engine.LocationEngineCallback
import org.maplibre.android.location.engine.LocationEngineRequest
import org.maplibre.android.location.engine.LocationEngineResult

/**
 * Feeds the map's position marker from the app's [LocationHub] instead of
 * letting the map ask Android for its own positions. The map then shows
 * exactly what every other tile sees, including the demo ride.
 */
class HubLocationEngine(private val hub: LocationHub) : LocationEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val feeds = HashMap<LocationEngineCallback<LocationEngineResult>, Job>()
    private var heading = 0f

    override fun getLastLocation(callback: LocationEngineCallback<LocationEngineResult>) {
        val fix = hub.fix.value
        if (fix != null) {
            callback.onSuccess(LocationEngineResult.create(fix.toLocation()))
        } else {
            callback.onFailure(IllegalStateException("No location fix yet"))
        }
    }

    override fun requestLocationUpdates(
        request: LocationEngineRequest,
        callback: LocationEngineCallback<LocationEngineResult>,
        looper: Looper?,
    ) {
        feeds.remove(callback)?.cancel()
        // The hub hands its newest fix to every new listener, and keeps it when signal is lost.
        // Passed on as a live reading, an old one would make the marker look current again each
        // time the map restarts; the map still gets it, as the last known position.
        val replayed = hub.fix.value
        feeds[callback] = scope.launch {
            hub.fix.filterNotNull().collect {
                if (it === replayed && it.ageMs > REPLAY_MAX_AGE_MS) return@collect
                callback.onSuccess(LocationEngineResult.create(it.toLocation()))
            }
        }
    }

    override fun removeLocationUpdates(callback: LocationEngineCallback<LocationEngineResult>) {
        feeds.remove(callback)?.cancel()
    }

    // Background delivery through a PendingIntent is never used by this app.
    override fun requestLocationUpdates(request: LocationEngineRequest, pendingIntent: PendingIntent?) =
        throw UnsupportedOperationException("Background location updates are not supported")

    override fun removeLocationUpdates(pendingIntent: PendingIntent?) = Unit

    private fun Fix.toLocation(): Location {
        // GPS gives no direction, or a random one, while standing still. Keep the
        // last trustworthy heading so the arrow doesn't spin at every red light.
        val reported = bearingDeg
        val speed = speedMps
        if (reported != null && (speed == null || speed > MIN_HEADING_SPEED_MPS)) heading = reported

        val location = Location(if (simulated) "demo" else "hub")
        location.latitude = point.lat
        location.longitude = point.lon
        location.bearing = heading
        if (speed != null) location.speed = speed
        altitudeM?.let { location.altitude = it }
        accuracyM?.let { location.accuracy = it }
        location.time = System.currentTimeMillis()
        location.elapsedRealtimeNanos = elapsedRealtimeMs * 1_000_000L
        return location
    }

    private companion object {
        const val MIN_HEADING_SPEED_MPS = 1f

        // How old a fix may be when the map starts listening and still count as live.
        const val REPLAY_MAX_AGE_MS = 5_000L
    }
}
