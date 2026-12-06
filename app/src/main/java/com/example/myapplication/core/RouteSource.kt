package com.example.myapplication.core

import kotlinx.coroutines.flow.StateFlow

/**
 * What the rest of the app needs to know about turn-by-turn navigation: where
 * the rider is being taken and the line to draw on the map. The navigation
 * module implements this; the map and the layouts only read it.
 *
 * Call everything from the main thread.
 */
interface RouteSource {

    /**
     * The whole route being followed, from where it was worked out to the
     * destination. Empty when there is no route (yet). A new list is published
     * only when a route is calculated, recalculated or cleared, never just
     * because the rider has moved along it.
     */
    val routeLine: StateFlow<List<GeoPoint>>

    /**
     * Where the rider asked to go. Set as soon as [navigateTo] is called, so it
     * is non-null while a route is being worked out, ridden, has failed or has
     * been completed, and null again after [stopNavigation].
     */
    val destination: StateFlow<GeoPoint?>

    /** Starts guiding the rider to [point]. [label] is a name to show, if one is known. */
    fun navigateTo(point: GeoPoint, label: String? = null)

    /** Ends guidance and clears the route. */
    fun stopNavigation()

    /** Opens the full-screen "where to?" search. */
    fun openSearch()
}
