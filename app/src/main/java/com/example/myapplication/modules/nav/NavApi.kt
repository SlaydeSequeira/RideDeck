package com.example.myapplication.modules.nav

import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.Vehicle
import com.example.myapplication.core.angleDifference
import com.example.myapplication.core.bearingDegrees
import com.example.myapplication.core.decodePolyline
import com.example.myapplication.core.distanceMeters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.roundToInt

/** A route could not be had. [message] is already written for the rider. */
internal class RoutingFailure(message: String) : Exception(message)

/**
 * The two public web services navigation relies on, neither of which needs an
 * account or a key:
 *  - Valhalla, run by the German OpenStreetMap association, works out routes;
 *  - Photon, run by komoot, turns typed text into places.
 * Both get only what the request itself needs: two positions for a route, the
 * typed text and a rough area for a search.
 */
internal object NavApi {

    private const val ROUTE_URL = "https://valhalla1.openstreetmap.de/route"
    private const val SEARCH_URL = "https://photon.komoot.io/api/"
    private const val REVERSE_URL = "https://photon.komoot.io/reverse"
    private const val USER_AGENT = "RideDeck/1.0 (Android)"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    private const val NO_ROUTE = "No route between these places."

    private const val MAX_RESULTS = 10
    private const val SAME_PLACE_M = 50.0
    private val SETTLEMENTS = setOf("city", "county", "state", "country")

    // Following a short link: a few quick hops at most.
    private const val MAX_HOPS = 5
    private const val LINK_TIMEOUT_MS = 6_000

    /**
     * Google Maps place pages no longer carry the position in their address, only the
     * place's name and Google's own id for it. The page's link preview (the map picture
     * a chat app shows under a shared link) still marks the place, but Google only writes
     * it into the page for chat apps it knows, so the page is asked for as one of them.
     */
    private const val PREVIEW_AGENT = "WhatsApp/2.24.1 A"

    /** The preview is in the page's head: the first few kilobytes are plenty. */
    private const val PREVIEW_BYTES = 32 * 1024

    /**
     * The place's pin in the preview's map picture: "markers=<lat>%2C<lon>". Not its
     * "center=", which on a page that isn't about one place is where the phone's
     * internet connection seems to be.
     */
    private val PREVIEW_MARKER = Regex("""markers=(-?\d{1,2}\.\d+)(?:%2C|,)(-?\d{1,3}\.\d+)""", RegexOption.IGNORE_CASE)

    /** The page's title for link previews: "<name> · <address>". */
    private val PREVIEW_TITLE = Regex("""<meta content="([^"]*)" property="og:title"""")

    private fun unescapeHtml(text: String): String = text
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    // Valhalla's numbering of instruction types.
    private const val TYPE_ROUNDABOUT_ENTER = 26
    private const val TYPE_ROUNDABOUT_EXIT = 27

    /**
     * Two decimal numbers, e.g. "52.5163, 13.3777": a position typed in by hand.
     * The decimal points are required so that "12 34" stays an ordinary search.
     */
    private val COORDINATES = Regex("""^\s*(-?\d{1,2}\.\d+)\s*[,;\s]\s*(-?\d{1,3}\.\d+)\s*$""")

    private val worker = Dispatchers.IO.asExecutor()

    /**
     * Asks for a route from [from] to [to]. [headingDeg] is the direction the
     * rider is moving in, when known, so the route doesn't begin with a U-turn.
     *
     * @throws RoutingFailure when there is no route to show, with a message for the rider.
     *   Those messages are kept short: they have to fit two lines of a small tile.
     */
    suspend fun route(from: GeoPoint, headingDeg: Float?, to: GeoPoint, vehicle: Vehicle, units: UnitSystem): Route {
        val start = JSONObject().put("lat", from.lat).put("lon", from.lon)
        if (headingDeg != null && headingDeg.isFinite()) {
            start.put("heading", ((headingDeg.roundToInt() % 360) + 360) % 360).put("heading_tolerance", 60)
        }
        val request = JSONObject()
            .put("locations", JSONArray().put(start).put(JSONObject().put("lat", to.lat).put("lon", to.lon)))
            .put(
                "costing",
                when (vehicle) {
                    Vehicle.MOTORCYCLE -> "motorcycle"
                    Vehicle.BICYCLE -> "bicycle"
                    Vehicle.CAR -> "auto"
                },
            )
            // Also decides whether the spoken instructions talk in kilometres or miles.
            .put("units", if (units == UnitSystem.METRIC) "kilometers" else "miles")
            .put("language", "en-US")

        val answer = try {
            http(ROUTE_URL, request.toString())
        } catch (e: CancellationException) {
            throw e
        } catch (_: UnknownHostException) {
            throw RoutingFailure("No internet connection.")
        } catch (_: SocketTimeoutException) {
            throw RoutingFailure("The routing service didn't answer.")
        } catch (_: Exception) {
            throw RoutingFailure("Can't reach the routing service.")
        }
        if (answer.code !in 200..299) throw RoutingFailure(describeRefusal(answer))
        return try {
            // A long route is a big answer: read it off the main thread.
            withContext(Dispatchers.Default) { parseRoute(answer.body) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RoutingFailure) {
            throw e
        } catch (_: Exception) {
            throw RoutingFailure("The routing service gave a garbled answer.")
        }
    }

    /**
     * Looks up places matching [query]. [near] makes nearby matches come first;
     * only a rounded version of it (about a kilometre) leaves the phone.
     *
     * With a position, two requests go out at once. Photon ranks partly by how
     * well known a place is, so on its usual settings a small shop round the
     * corner loses to namesakes hundreds of kilometres away. The first request
     * all but ignores fame and keeps to about 2 km round the rider, fading out
     * over some 25 km; the second uses Photon's usual settings, so that a town
     * typed by name ("Hamburg" from Berlin) still comes first instead of being
     * crowded out by nearby "Hamburger ..." streets.
     *
     * @throws IOException when the search service can't be reached or refuses.
     */
    suspend fun search(query: String, near: GeoPoint?): List<Place> {
        typedCoordinates(query)?.let { return listOf(it) }
        if (near == null) return searchPhoton(query, null, nearby = false).map { it.place }
        return coroutineScope {
            // Each request keeps its own failure. Thrown out of its async block, a refusal or
            // timeout of one cancelled the other and threw away what it had already found.
            val close = async { attempt { searchPhoton(query, near, nearby = true) } }
            val known = async { attempt { searchPhoton(query, near, nearby = false) } }
            val closeResult = close.await()
            val knownResult = known.await()
            if (closeResult.isFailure && knownResult.isFailure) {
                val errors = listOfNotNull(closeResult.exceptionOrNull(), knownResult.exceptionOrNull())
                // "Busy" tells the rider more than a timeout does.
                throw errors.firstOrNull { it is SearchRefused } ?: errors.first()
            }
            mergeResults(closeResult.getOrDefault(emptyList()), knownResult.getOrDefault(emptyList()))
        }
    }

    /** Runs [block], keeping a failure as a result. Cancellation still goes through. */
    private inline fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** Nearby matches first; a town or region that is the best known match goes above them. */
    private fun mergeResults(close: List<Found>, known: List<Found>): List<Place> {
        val town = known.firstOrNull()?.takeIf { it.settlement }
        val all = listOfNotNull(town) + close + known
        val places = ArrayList<Place>()
        for (found in all) {
            val place = found.place
            if (places.none { it.name == place.name && distanceMeters(it.point, place.point) < SAME_PLACE_M }) places += place
            if (places.size == MAX_RESULTS) break
        }
        return places
    }

    private suspend fun searchPhoton(query: String, near: GeoPoint?, nearby: Boolean): List<Found> {
        val url = buildString {
            append(SEARCH_URL).append("?q=").append(URLEncoder.encode(query, "UTF-8")).append("&limit=8&lang=en")
            if (near != null) {
                append("&lat=").append(String.format(Locale.US, "%.2f", near.lat))
                append("&lon=").append(String.format(Locale.US, "%.2f", near.lon))
                // zoom 14: full weight within about 2.3 km, half at about 26 km. Fame counts for a tenth.
                if (nearby) append("&zoom=14&location_bias_scale=0.1")
            }
        }
        val answer = http(url, null)
        if (answer.code !in 200..299) throw SearchRefused(answer.code)
        return try {
            parsePlaces(answer.body)
        } catch (e: Exception) {
            throw IOException("Place search sent an unreadable answer", e)
        }
    }

    /**
     * Where a short Google Maps link ("maps.app.goo.gl/...") leads. The
     * redirects are followed one at a time, and only as far as Google's own
     * addresses, so the full link can be read for the place's position or name.
     * Returns the last address reached, or null when the link couldn't be followed.
     */
    suspend fun followLink(link: String): String? = withContext(Dispatchers.IO) {
        var current = link
        repeat(MAX_HOPS) {
            val next = runCatching {
                val connection = URL(current).openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = LINK_TIMEOUT_MS
                    connection.readTimeout = LINK_TIMEOUT_MS
                    connection.setRequestProperty("User-Agent", USER_AGENT)
                    if (connection.responseCode !in 300..399) return@withContext current
                    connection.getHeaderField("Location")
                } finally {
                    connection.disconnect()
                }
            }.getOrNull() ?: return@withContext if (current == link) null else current
            var target = URL(URL(current), next).toString()
            // Europe gets Google's cookie question first; the real address rides along in "continue".
            if (target.contains("consent.google.", ignoreCase = true)) {
                target = Regex("""[?&]continue=([^&]+)""").find(target)?.groupValues?.get(1)
                    ?.let { URLDecoder.decode(it, "UTF-8") } ?: return@withContext current
            }
            // Read as soon as the address says where; no need to load Google Maps itself.
            if (readLink(target) != null) return@withContext target
            current = target
        }
        current
    }

    /** What a Google Maps place page's link preview says: the pin, when it shows a map, and the place's name and address. */
    internal data class PagePlace(val point: GeoPoint?, val name: String?, val address: String?)

    /**
     * Reads a Google Maps place page's link preview, or null when the page couldn't be
     * had. Google shows either a little map with the place pinned or a photo of the place,
     * so [PagePlace.point] is often missing; the title with the name and address is
     * always there. Only Google's own address is asked; nothing about the rider is sent.
     */
    suspend fun placeOnPage(link: String): PagePlace? = withContext(Dispatchers.IO) {
        if (!isGoogleMaps(link)) return@withContext null
        // The tracking parameters a shared link picks up ("utm_source", "g_ep", ...) make
        // Google shorten the address in the title to the town; the bare place page has it all.
        val page = if (link.contains("/maps/place/", ignoreCase = true)) link.substringBefore('?') else link
        runCatching {
            val connection = URL(page).openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = true
                connection.connectTimeout = LINK_TIMEOUT_MS
                connection.readTimeout = LINK_TIMEOUT_MS
                connection.setRequestProperty("User-Agent", PREVIEW_AGENT)
                connection.setRequestProperty("Accept-Language", "en")
                if (connection.responseCode !in 200..299) return@runCatching null
                val head = connection.inputStream.use { input ->
                    val bytes = ByteArray(PREVIEW_BYTES)
                    var read = 0
                    while (read < bytes.size) {
                        val n = input.read(bytes, read, bytes.size - read)
                        if (n < 0) break
                        read += n
                    }
                    String(bytes, 0, read, Charsets.UTF_8)
                }
                readPreview(head)
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    /** The preview in a page's head; null when it isn't about one place. */
    internal fun readPreview(page: String): PagePlace? {
        val title = PREVIEW_TITLE.find(page)?.groupValues?.get(1)?.let(::unescapeHtml)?.trim()
        val point = previewMarker(page)
        // "Google Maps" is the title of a page that isn't about any one place.
        if (point == null && (title == null || title == "Google Maps")) return null
        val name = title?.substringBefore(" · ")?.trim()?.takeIf { it.isNotEmpty() && it != "Google Maps" }
        val address = title?.substringAfter(" · ", "")?.trim()?.takeIf { it.length >= 3 }
        return PagePlace(point, name, address)
    }

    /** The pin in a page's link preview; see [PREVIEW_MARKER]. */
    internal fun previewMarker(page: String): GeoPoint? {
        val m = PREVIEW_MARKER.find(page) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) return null
        return GeoPoint(lat, lon)
    }

    /** True for an https address of Google Maps itself, the only pages [placeOnPage] reads. */
    internal fun isGoogleMaps(link: String): Boolean {
        val url = runCatching { URL(link) }.getOrNull() ?: return false
        if (!url.protocol.equals("https", ignoreCase = true)) return false
        val host = url.host.lowercase(Locale.ROOT)
        val google = Regex("""^(www\.|maps\.)?google\.[a-z.]{2,6}$""").matches(host)
        return google && (host.startsWith("maps.") || url.path.startsWith("/maps"))
    }

    /**
     * Fuel stations within about [radiusKm] of [near], from OpenStreetMap
     * through Photon. Only a rounded position (about a kilometre) leaves the
     * phone; the caller sorts them by the real distance.
     *
     * @throws IOException when the search service can't be reached or refuses.
     */
    suspend fun nearbyFuel(near: GeoPoint, radiusKm: Int = 10): List<Place> {
        val url = String.format(
            Locale.US,
            "%s?lat=%.2f&lon=%.2f&radius=%d&limit=15&lang=en&osm_tag=amenity:fuel",
            REVERSE_URL,
            near.lat,
            near.lon,
            radiusKm,
        )
        val answer = http(url, null)
        if (answer.code !in 200..299) throw SearchRefused(answer.code)
        return try {
            parsePlaces(answer.body).map { it.place }
        } catch (e: Exception) {
            throw IOException("Place search sent an unreadable answer", e)
        }
    }

    private fun typedCoordinates(query: String): Place? {
        val match = COORDINATES.matchEntire(query) ?: return null
        val lat = match.groupValues[1].toDoubleOrNull() ?: return null
        val lon = match.groupValues[2].toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return Place("Map position", String.format(Locale.US, "%.5f, %.5f", lat, lon), GeoPoint(lat, lon))
    }

    private fun describeRefusal(answer: HttpAnswer): String {
        val errorCode = runCatching { JSONObject(answer.body).optInt("error_code", 0) }.getOrDefault(0)
        return when {
            errorCode == 154 -> "That is too far for the routing service."
            errorCode == 171 -> "There is no road near that spot."
            errorCode == 170 || errorCode == 442 -> NO_ROUTE
            answer.code == 429 || answer.code >= 500 -> "The routing service is busy."
            else -> "Couldn't work out a route."
        }
    }

    // ---------------------------------------------------------------- Valhalla

    private class RawStep(val json: JSONObject, val shapeOffset: Int)

    private fun parseRoute(body: String): Route {
        val legs = JSONObject(body).getJSONObject("trip").getJSONArray("legs")
        val points = ArrayList<GeoPoint>()
        val steps = ArrayList<RawStep>()
        for (l in 0 until legs.length()) {
            val leg = legs.getJSONObject(l)
            val shape = decodePolyline(leg.getString("shape"), precision = 6)
            if (shape.isEmpty()) continue
            // Each leg starts where the one before ended, so drop the repeated point.
            val offset = if (points.isEmpty()) 0 else points.size - 1
            points += if (points.isEmpty()) shape else shape.subList(1, shape.size)
            val legSteps = leg.optJSONArray("maneuvers") ?: continue
            for (m in 0 until legSteps.length()) steps += RawStep(legSteps.getJSONObject(m), offset)
        }
        if (points.size < 2 || steps.isEmpty()) throw RoutingFailure(NO_ROUTE)

        val lastPoint = points.lastIndex
        fun RawStep.beginIndex() = (json.optInt("begin_shape_index", 0) + shapeOffset).coerceIn(0, lastPoint)

        val maneuvers = ArrayList<Maneuver>(steps.size)
        for ((i, step) in steps.withIndex()) {
            val json = step.json
            val type = json.optInt("type", 0)
            val instruction = json.text("instruction") ?: "Continue"

            var exit: Int? = null
            var exitAngle = 0f
            var clockwise = false
            var exitStreet: String? = null
            if (type == TYPE_ROUNDABOUT_ENTER || type == TYPE_ROUNDABOUT_EXIT) {
                // A roundabout comes as two steps, "enter" then "exit". Both get the
                // same picture, so it stays put while the rider is going round.
                val enter = if (type == TYPE_ROUNDABOUT_ENTER) step
                else steps.getOrNull(i - 1)?.takeIf { it.json.optInt("type") == TYPE_ROUNDABOUT_ENTER }
                val leave = if (type == TYPE_ROUNDABOUT_EXIT) step
                else steps.getOrNull(i + 1)?.takeIf { it.json.optInt("type") == TYPE_ROUNDABOUT_EXIT }
                exit = enter?.json?.optInt("roundabout_exit_count", 0)?.takeIf { it > 0 }
                // What matters on a roundabout is the road you leave by, not the roundabout's own name.
                exitStreet = leave?.json?.firstText("street_names")
                val wayIn = enter?.json?.bearing("bearing_before")
                val wayOut = leave?.json?.bearing("bearing_after") ?: enter?.json?.bearing("bearing_after")
                if (wayIn != null && wayOut != null) exitAngle = angleDifference(wayIn, wayOut).toFloat()
                clockwise = roundaboutIsClockwise(
                    enter = enter?.json,
                    points = points,
                    from = enter?.beginIndex() ?: step.beginIndex(),
                    to = leave?.beginIndex() ?: step.beginIndex(),
                )
            }

            maneuvers += Maneuver(
                index = i,
                kind = turnKind(type),
                instruction = instruction,
                street = exitStreet ?: json.firstText("begin_street_names") ?: json.firstText("street_names"),
                spokenEarly = json.text("verbal_transition_alert_instruction"),
                spokenNow = json.text("verbal_pre_transition_instruction"),
                spokenAfter = json.text("verbal_post_transition_instruction"),
                beginIndex = step.beginIndex(),
                seconds = json.optDouble("time", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
                roundaboutExit = exit,
                exitAngle = exitAngle,
                clockwise = clockwise,
            )
        }
        return Route(points, maneuvers)
    }

    /**
     * Which way traffic circles. Where people drive on the right you swing
     * right to join a roundabout and go round anticlockwise; where they drive
     * on the left it is the mirror image. If the way in is too straight to
     * tell, the bend of the ring itself decides.
     */
    private fun roundaboutIsClockwise(enter: JSONObject?, points: List<GeoPoint>, from: Int, to: Int): Boolean {
        val before = enter?.bearing("bearing_before")
        val after = enter?.bearing("bearing_after")
        if (before != null && after != null) {
            val swing = angleDifference(before, after)
            if (abs(swing) >= 8.0) return swing < 0
        }
        if (to - from < 2) return false
        var total = 0.0
        var previous: Double? = null
        for (i in from until to) {
            if (points[i] == points[i + 1]) continue
            val bearing = bearingDegrees(points[i], points[i + 1])
            if (previous != null) total += angleDifference(previous, bearing)
            previous = bearing
        }
        return total > 20.0
    }

    private fun turnKind(type: Int): TurnKind = when (type) {
        4, 5, 6 -> TurnKind.DESTINATION
        9, 18, 20 -> TurnKind.SLIGHT_RIGHT // slight right, ramp right, exit right
        10 -> TurnKind.RIGHT
        11 -> TurnKind.SHARP_RIGHT
        12 -> TurnKind.UTURN_RIGHT
        13 -> TurnKind.UTURN_LEFT
        14 -> TurnKind.SHARP_LEFT
        15 -> TurnKind.LEFT
        16, 19, 21 -> TurnKind.SLIGHT_LEFT // slight left, ramp left, exit left
        23 -> TurnKind.KEEP_RIGHT
        24 -> TurnKind.KEEP_LEFT
        25, 38 -> TurnKind.MERGE_LEFT
        37 -> TurnKind.MERGE_RIGHT
        TYPE_ROUNDABOUT_ENTER, TYPE_ROUNDABOUT_EXIT -> TurnKind.ROUNDABOUT
        else -> TurnKind.STRAIGHT // start, continue, "becomes", stay straight, ferries
    }

    // ------------------------------------------------------------------ Photon

    /** A search result, and whether it is a whole town, county, state or country rather than a spot in one. */
    private class Found(val place: Place, val settlement: Boolean)

    private fun parsePlaces(body: String): List<Found> {
        val features = JSONObject(body).optJSONArray("features") ?: return emptyList()
        val places = ArrayList<Found>()
        for (i in 0 until features.length()) {
            val feature = features.optJSONObject(i) ?: continue
            val coordinates = feature.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            val lon = coordinates.optDouble(0)
            val lat = coordinates.optDouble(1)
            if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            val properties = feature.optJSONObject("properties") ?: continue

            val street = listOfNotNull(properties.text("street"), properties.text("housenumber"))
                .joinToString(" ").takeIf { it.isNotEmpty() }
            val town = properties.text("city") ?: properties.text("town") ?: properties.text("village")
                ?: properties.text("county")
            val name = properties.text("name") ?: street ?: town ?: properties.text("state")
                ?: properties.text("country") ?: continue
            val detail = listOfNotNull(street, properties.text("district"), town, properties.text("state"), properties.text("country"))
                .filter { it != name }
                .distinct()
                .joinToString(", ")
                .takeIf { it.isNotEmpty() }

            val place = Place(name, detail, GeoPoint(lat, lon))
            val settlement = properties.text("type") in SETTLEMENTS
            if (places.none { it.place.name == place.name && it.place.detail == place.detail }) places += Found(place, settlement)
        }
        return places
    }

    // -------------------------------------------------------------------- HTTP

    private class HttpAnswer(val code: Int, val body: String)

    /**
     * One request, off the main thread. Cancelling the caller closes the
     * connection, so an answer nobody is waiting for is not downloaded.
     * Sends [jsonBody] with POST when given, otherwise uses GET.
     */
    private suspend fun http(url: String, jsonBody: String?): HttpAnswer = suspendCancellableCoroutine { continuation ->
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            continuation.resumeWithException(e)
            return@suspendCancellableCoroutine
        }
        continuation.invokeOnCancellation { runCatching { connection.disconnect() } }
        worker.execute {
            try {
                connection.connectTimeout = CONNECT_TIMEOUT_MS
                connection.readTimeout = READ_TIMEOUT_MS
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.setRequestProperty("Accept", "application/json")
                if (jsonBody != null) {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    connection.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                continuation.resume(HttpAnswer(code, body))
            } catch (e: Throwable) {
                // Also reached when a cancel closed the connection under us; then nobody is listening.
                if (continuation.isActive) continuation.resumeWithException(e)
            } finally {
                runCatching { connection.disconnect() }
            }
        }
    }

    // -------------------------------------------------------------------- JSON

    /** The text at [name], or null when it is missing, null or blank. */
    private fun JSONObject.text(name: String): String? =
        if (isNull(name)) null else optString(name).trim().takeIf { it.isNotEmpty() }

    private fun JSONObject.firstText(name: String): String? {
        val array = optJSONArray(name) ?: return null
        if (array.length() == 0 || array.isNull(0)) return null
        return array.optString(0).trim().takeIf { it.isNotEmpty() }
    }

    private fun JSONObject.bearing(name: String): Double? =
        if (isNull(name)) null else optDouble(name).takeIf { it.isFinite() }
}

/** The place search could be reached but turned the request down, with this HTTP [code]. */
internal class SearchRefused(val code: Int) : IOException("Place search answered HTTP $code")
