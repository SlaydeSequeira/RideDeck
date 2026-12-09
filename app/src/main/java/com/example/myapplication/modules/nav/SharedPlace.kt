package com.example.myapplication.modules.nav

import com.example.myapplication.core.GeoPoint
import java.net.URLDecoder

/**
 * What another app shared with RideDeck, read as somewhere to ride to: a
 * Google Maps link, a WhatsApp location, a `geo:` link or plain text.
 */
internal sealed interface SharedPlace {
    /** An exact spot, with its name when the share gave one. */
    data class At(val point: GeoPoint, val label: String?) : SharedPlace

    /**
     * A Google Maps link that only says where it leads once followed: a short link, or a
     * place page whose address holds no position. [name] is from the text around it.
     */
    data class ShortLink(val url: String, val name: String?) : SharedPlace

    /** No position, only a name or an address to search for. */
    data class Named(val query: String) : SharedPlace

    /** Nothing usable. */
    data object Unusable : SharedPlace
}

private val LINK = Regex("""(?:https?://|geo:)\S+""", RegexOption.IGNORE_CASE)

/** Google's own short links for places. */
private val SHORT_LINK = Regex("""^https?://(maps\.app\.goo\.gl/|goo\.gl/maps/)""", RegexOption.IGNORE_CASE)

/**
 * "19.0760,72.8777", also with a space after the comma, as Google Maps writes positions in its links.
 * Only for the body of a `geo:` link, which may go on with an altitude ("geo:lat,lon,alt").
 */
private val NUMBERS = Regex("""^\s*(?:loc:)?\s*(-?\d{1,2}(?:\.\d+)?)\s*[, ]\s*(-?\d{1,3}(?:\.\d+)?)""")

/**
 * The same, as the whole of a text, or followed by a name in brackets: "12.97,77.59 (Cafe)".
 * A text that goes on after the numbers is an address starting with a house number,
 * "12, 3rd Cross Road" or "45 100 Feet Road", and must be searched, not read as a position.
 */
private val POSITION_TEXT = Regex("""^\s*(?:loc:)?\s*(-?\d{1,2}(?:\.\d+)?)\s*[, ]\s*(-?\d{1,3}(?:\.\d+)?)(?=\s*(?:\(|$))""")

/** The place itself in a Google Maps link: "!3d<lat>!4d<lon>". */
private val PLACE_MARK = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")

/** A stop of a Google Maps directions link, in the order of the route: "!1d<lon>!2d<lat>", longitude first. */
private val ROUTE_STOP = Regex("""!1d(-?\d+(?:\.\d+)?)!2d(-?\d+(?:\.\d+)?)""")

/** What was searched for in a Google Maps search link: "/maps/search/<words or position>/". */
private val SEARCHED = Regex("""/maps/search/([^/@?#]*)""", RegexOption.IGNORE_CASE)

private const val DIRECTIONS_PATH = "/maps/dir/"

/** The middle of the map in a Google Maps link: "@<lat>,<lon>,17z". Only where the link has nothing better. */
private val MAP_CENTRE = Regex("""@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)""")

/** The query parameters that may hold the position, most telling first. */
private val POSITION_PARAMETERS = listOf("q", "query", "destination", "daddr", "ll")

/** Reads [text] shared by another app, or a link opened with RideDeck. Never touches the network. */
internal fun readSharedPlace(text: String): SharedPlace {
    val links = LINK.findAll(text).map { it.value.trimEnd('.', ',', ')', '"', '\'') }.toList()
    for (link in links) readLink(link)?.let { return it }
    // Words outside the links: Google Maps puts the place's name (and address) before its link.
    val words = text.lines()
        .map { LINK.replace(it, " ").replace(Regex("""\s+"""), " ").trim() }
        .firstOrNull { it.length >= 2 }
        ?.take(100)
    links.firstOrNull { SHORT_LINK.containsMatchIn(it) }?.let { return SharedPlace.ShortLink(it, words) }
    // A full link to a place page with no position in it: its page still says where.
    links.firstOrNull { isPlacePage(it) }?.let { return SharedPlace.ShortLink(it, words ?: nameInLink(it)) }
    for (link in links) nameInLink(link)?.let { return SharedPlace.Named(it) }
    return if (words != null) SharedPlace.Named(words) else SharedPlace.Unusable
}

/** The spot a single link points at, or null when it doesn't say. */
internal fun readLink(link: String): SharedPlace.At? {
    if (link.startsWith("geo:", ignoreCase = true)) return readGeo(link)
    val stops = directionStops(link)
    // Directions name several places; a lone place mark in one is no sign of where the route ends.
    if (stops == null) {
        PLACE_MARK.find(link)?.let { m -> point(m.groupValues[1], m.groupValues[2])?.let { return SharedPlace.At(it, nameInLink(link)) } }
    }
    val parameters = parametersOf(link)
    for (key in POSITION_PARAMETERS) {
        val value = parameters[key] ?: continue
        positionIn(value)?.let { return SharedPlace.At(it, null) }
    }
    // The map view of directions shows the whole route, and that of a search all the matches:
    // its middle is somewhere between them, not the place. Such links are read for the place
    // itself, or else left for its name to be searched.
    if (stops != null) return rideEnd(link, stops)
    SEARCHED.find(link)?.let { m -> return positionIn(decode(m.groupValues[1]))?.let { SharedPlace.At(it, null) } }
    MAP_CENTRE.find(link)?.let { m -> point(m.groupValues[1], m.groupValues[2])?.let { return SharedPlace.At(it, nameInLink(link)) } }
    return null
}

/**
 * The stops a Google Maps directions link names, start first, as in
 * "/maps/dir/Home/Cafe+X/@12.95,77.62,13z/data=...". An empty one is the
 * rider's own position. Null when [link] isn't a directions link.
 */
private fun directionStops(link: String): List<String>? {
    val start = link.indexOf(DIRECTIONS_PATH, ignoreCase = true)
    if (start < 0) return null
    val rest = link.substring(start + DIRECTIONS_PATH.length)
    val end = listOf(rest.indexOf('@'), rest.indexOf('?'), rest.indexOf('#'), rest.indexOf("/data="))
        .filter { it >= 0 }
        .minOrNull() ?: rest.length
    // Google writes the rider's own position as '' as well as leaving the stop empty.
    return rest.substring(0, end).removeSuffix("/").split('/').map { decode(it).trim().trim('\'', '"').trim() }
}

/** Where a directions link ends: its last stop, when that is a position or the link says where it is. */
private fun rideEnd(link: String, stops: List<String>): SharedPlace.At? {
    val last = stops.last()
    if (last.isEmpty()) return null
    positionIn(last)?.let { return SharedPlace.At(it, null) }
    // The data part holds "!1d<lon>!2d<lat>" for each stop Google knows the position of, in order.
    // When some stop has none, there is no telling which, so the place is searched by name instead.
    val known = ROUTE_STOP.findAll(link).toList()
    if (known.isEmpty() || known.size < stops.count { it.isNotEmpty() }) return null
    val m = known.last()
    return point(m.groupValues[2], m.groupValues[1])?.let { SharedPlace.At(it, nameInLink(link)) }
}

/** The position [text] is, when it is nothing but one (with perhaps a name in brackets after it). */
private fun positionIn(text: String): GeoPoint? =
    POSITION_TEXT.find(text)?.let { m -> point(m.groupValues[1], m.groupValues[2]) }

/**
 * "geo:lat,lon", "geo:lat,lon?q=name" and "geo:0,0?q=lat,lon(name)". A text
 * query with no position ("geo:0,0?q=some+street") is left for [nameInLink].
 */
private fun readGeo(link: String): SharedPlace.At? {
    val body = link.substringAfter(':')
    val query = parametersOf(link)["q"]
    if (query != null) {
        val label = query.substringAfter('(', "").substringBeforeLast(')').trim().takeIf { it.isNotEmpty() }
        positionIn(query)?.let { return SharedPlace.At(it, label) }
    }
    val m = NUMBERS.find(body.substringBefore('?').substringBefore(';')) ?: return null
    val spot = point(m.groupValues[1], m.groupValues[2]) ?: return null
    return SharedPlace.At(spot, query?.trim()?.takeIf { it.isNotEmpty() && POSITION_TEXT.find(it) == null })
}

/**
 * A place name or address a link carries in place of a position: "/maps/place/<name>/",
 * the last stop of "/maps/dir/.../<name>/", "q=<address>".
 */
internal fun nameInLink(link: String): String? {
    val path = Regex("""/maps/(?:place|search)/([^/@?#]+)""", RegexOption.IGNORE_CASE).find(link)?.groupValues?.get(1)?.let(::decode)
        ?: directionStops(link)?.last()
    val query = parametersOf(link).let { p -> p["q"] ?: p["query"] ?: p["destination"] ?: p["daddr"] }
    return listOfNotNull(path, query)
        .map { it.trim() }
        .firstOrNull { it.length >= 2 && POSITION_TEXT.find(it) == null }
        ?.take(100)
}

/** The query parameters of [link], decoded. */
private fun parametersOf(link: String): Map<String, String> {
    val query = link.substringAfter('?', "").substringBefore('#')
    if (query.isEmpty()) return emptyMap()
    return query.split('&').mapNotNull { pair ->
        val key = pair.substringBefore('=').lowercase()
        if (key.isEmpty() || !pair.contains('=')) null else key to decode(pair.substringAfter('='))
    }.toMap()
}

private fun decode(text: String): String = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)

private fun point(lat: String, lon: String): GeoPoint? {
    val a = lat.toDoubleOrNull() ?: return null
    val b = lon.toDoubleOrNull() ?: return null
    // 0,0 is what a link without a position says ("geo:0,0?q=..."), not a place anyone rides to.
    if (a !in -90.0..90.0 || b !in -180.0..180.0 || (a == 0.0 && b == 0.0)) return null
    return GeoPoint(a, b)
}

/**
 * A Google Maps page about one place ("/maps/place/<name>/..." or "?q=<name>&ftid=..."),
 * as opposed to a search or a route, whose link preview may pin something else.
 */
internal fun isPlacePage(link: String): Boolean {
    if (!NavApi.isGoogleMaps(link)) return false
    if (link.contains("/maps/place/", ignoreCase = true)) return true
    val parameters = parametersOf(link)
    return "ftid" in parameters || "cid" in parameters
}
