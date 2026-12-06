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

    /** A short Google Maps link, which only says where it leads once followed. [name] is from the text around it. */
    data class ShortLink(val url: String, val name: String?) : SharedPlace

    /** No position, only a name or an address to search for. */
    data class Named(val query: String) : SharedPlace

    /** Nothing usable. */
    data object Unusable : SharedPlace
}

private val LINK = Regex("""(?:https?://|geo:)\S+""", RegexOption.IGNORE_CASE)

/** Google's own short links for places. */
private val SHORT_LINK = Regex("""^https?://(maps\.app\.goo\.gl/|goo\.gl/maps/)""", RegexOption.IGNORE_CASE)

/** "19.0760,72.8777", also with a space after the comma, as Google Maps writes positions in its links. */
private val NUMBERS = Regex("""^\s*(?:loc:)?\s*(-?\d{1,2}(?:\.\d+)?)\s*[, ]\s*(-?\d{1,3}(?:\.\d+)?)""")

/** The place itself in a Google Maps link: "!3d<lat>!4d<lon>". */
private val PLACE_MARK = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")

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
    for (link in links) nameInLink(link)?.let { return SharedPlace.Named(it) }
    return if (words != null) SharedPlace.Named(words) else SharedPlace.Unusable
}

/** The spot a single link points at, or null when it doesn't say. */
internal fun readLink(link: String): SharedPlace.At? {
    if (link.startsWith("geo:", ignoreCase = true)) return readGeo(link)
    PLACE_MARK.find(link)?.let { m -> point(m.groupValues[1], m.groupValues[2])?.let { return SharedPlace.At(it, nameInLink(link)) } }
    val parameters = parametersOf(link)
    for (key in POSITION_PARAMETERS) {
        val value = parameters[key] ?: continue
        NUMBERS.find(value)?.let { m -> point(m.groupValues[1], m.groupValues[2])?.let { return SharedPlace.At(it, null) } }
    }
    MAP_CENTRE.find(link)?.let { m -> point(m.groupValues[1], m.groupValues[2])?.let { return SharedPlace.At(it, nameInLink(link)) } }
    return null
}

/**
 * "geo:lat,lon", "geo:lat,lon?q=name" and "geo:0,0?q=lat,lon(name)". A text
 * query with no position ("geo:0,0?q=some+street") is left for [nameInLink].
 */
private fun readGeo(link: String): SharedPlace.At? {
    val body = link.substringAfter(':')
    val query = parametersOf(link)["q"]
    if (query != null) {
        val label = query.substringAfter('(', "").substringBeforeLast(')').trim().takeIf { it.isNotEmpty() }
        NUMBERS.find(query)?.let { m -> point(m.groupValues[1], m.groupValues[2])?.let { return SharedPlace.At(it, label) } }
    }
    val m = NUMBERS.find(body.substringBefore('?').substringBefore(';')) ?: return null
    val spot = point(m.groupValues[1], m.groupValues[2]) ?: return null
    return SharedPlace.At(spot, query?.trim()?.takeIf { it.isNotEmpty() && NUMBERS.find(it) == null })
}

/** A place name or address a link carries in place of a position: "/maps/place/<name>/", "q=<address>". */
internal fun nameInLink(link: String): String? {
    val path = Regex("""/maps/(?:place|search)/([^/@?#]+)""").find(link)?.groupValues?.get(1)?.let(::decode)
    val query = parametersOf(link).let { p -> p["q"] ?: p["query"] ?: p["destination"] ?: p["daddr"] }
    return listOfNotNull(path, query)
        .map { it.trim() }
        .firstOrNull { it.length >= 2 && NUMBERS.find(it) == null }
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
