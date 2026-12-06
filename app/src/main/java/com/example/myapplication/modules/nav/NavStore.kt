package com.example.myapplication.modules.nav

import android.content.Context
import androidx.core.content.edit
import com.example.myapplication.core.GeoPoint
import org.json.JSONArray
import org.json.JSONObject

/** What navigation remembers between launches: recent destinations and the voice switch. */
internal class NavStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("ride_nav", Context.MODE_PRIVATE)

    var muted: Boolean
        get() = prefs.getBoolean(KEY_MUTED, false)
        set(value) = prefs.edit { putBoolean(KEY_MUTED, value) }

    /** Newest first. A damaged entry is skipped rather than losing the whole list. */
    fun loadRecents(): List<Place> {
        val saved = prefs.getString(KEY_RECENTS, null) ?: return emptyList()
        val places = ArrayList<Place>()
        try {
            val array = JSONArray(saved)
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val name = item.optString("name").trim()
                val lat = item.optDouble("lat")
                val lon = item.optDouble("lon")
                if (name.isEmpty() || !lat.isFinite() || !lon.isFinite()) continue
                val detail = if (item.isNull("detail")) null else item.optString("detail").trim().takeIf { it.isNotEmpty() }
                places += Place(name, detail, GeoPoint(lat, lon))
            }
        } catch (_: Exception) {
            // Unreadable: start again with whatever was read so far.
        }
        return places
    }

    fun saveRecents(places: List<Place>) {
        val array = JSONArray()
        for (place in places) {
            val item = JSONObject().put("name", place.name).put("lat", place.point.lat).put("lon", place.point.lon)
            if (place.detail != null) item.put("detail", place.detail)
            array.put(item)
        }
        prefs.edit { putString(KEY_RECENTS, array.toString()) }
    }

    private companion object {
        const val KEY_MUTED = "muted"
        const val KEY_RECENTS = "recents"
    }
}
