package com.example.myapplication.modules.instruments

import android.content.Context
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/** One finished ride, as the ride page lists it. */
internal data class RideRecord(
    /** When the ride was started, as time of day (System.currentTimeMillis). */
    val startedAtMs: Long,
    val distanceM: Double,
    /** Riding time, not counting pauses. */
    val rideMs: Long,
    /** Time spent actually moving, which the average speed is measured over. */
    val movingMs: Long,
    val averageSpeedMps: Float,
    val topSpeedMps: Float,
    /** Metres climbed, or null when the phone gave no usable height during the ride. */
    val climbM: Double?,
)

/**
 * The last few finished rides, newest first, kept between launches. Stored as
 * JSON in its own preferences file, apart from the ride in progress, so that
 * clearing the ride tile never wipes the history.
 */
internal class RideHistoryStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("ride_history", Context.MODE_PRIVATE)

    /** Newest first. A damaged entry is skipped rather than losing the whole list. */
    fun load(): List<RideRecord> {
        val saved = runCatching { prefs.getString(KEY_RIDES, null) }.getOrNull() ?: return emptyList()
        val rides = ArrayList<RideRecord>()
        try {
            val array = JSONArray(saved)
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val started = item.optLong("started", -1L)
                val distance = item.optDouble("distance_m")
                val rideMs = item.optLong("ride_ms", -1L)
                if (started <= 0L || !distance.isFinite() || distance < 0.0 || rideMs < 0L) continue
                val climb = if (item.has("climb_m")) item.optDouble("climb_m").takeIf { it.isFinite() && it >= 0.0 } else null
                rides += RideRecord(
                    startedAtMs = started,
                    distanceM = distance,
                    rideMs = rideMs,
                    movingMs = item.optLong("moving_ms", 0L).coerceIn(0L, rideMs),
                    averageSpeedMps = item.optDouble("avg_mps", 0.0).toFloat().takeIf { it.isFinite() && it >= 0f } ?: 0f,
                    topSpeedMps = item.optDouble("top_mps", 0.0).toFloat().takeIf { it.isFinite() && it >= 0f } ?: 0f,
                    climbM = climb,
                )
            }
        } catch (_: Exception) {
            // Unreadable: carry on with whatever was read so far.
        }
        return rides
    }

    fun save(rides: List<RideRecord>) {
        val array = JSONArray()
        for (ride in rides.take(MAX_RIDES)) {
            val item = JSONObject()
                .put("started", ride.startedAtMs)
                .put("distance_m", ride.distanceM)
                .put("ride_ms", ride.rideMs)
                .put("moving_ms", ride.movingMs)
                .put("avg_mps", ride.averageSpeedMps.toDouble())
                .put("top_mps", ride.topSpeedMps.toDouble())
            if (ride.climbM != null) item.put("climb_m", ride.climbM)
            array.put(item)
        }
        runCatching { prefs.edit { putString(KEY_RIDES, array.toString()) } }
    }

    companion object {
        /** Older rides than the newest this many drop off the end of the list. */
        const val MAX_RIDES = 50
        private const val KEY_RIDES = "rides"
    }
}
