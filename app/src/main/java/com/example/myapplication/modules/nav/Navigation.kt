package com.example.myapplication.modules.nav

import com.example.myapplication.core.RideServices
import com.example.myapplication.core.RouteSource

/*
 * Turn-by-turn navigation.
 *
 *   Navigation.kt        the two entry points the rest of the app uses
 *   NavigationEngine.kt  state, following the rider along the route, rerouting
 *   NavApi.kt            the routing and place-search web services
 *   RouteMatcher.kt      where on the route a GPS position falls
 *   VoiceGuide.kt        spoken instructions
 *   NavStore.kt          recent destinations and the voice switch
 *   NavigationModule.kt  the dashboard tile
 *   SearchPage.kt        the full-screen "Where to?" page, and "Choose on map"
 *   SharedPlace.kt       reading places shared from other apps (Google Maps, WhatsApp, geo: links)
 *   TurnArrow.kt         the arrow drawings
 */

/**
 * The app's navigation, created on first use and shared from then on. It is
 * registered with [services] so that it is shut down with the activity.
 */
fun createNavigation(services: RideServices): RouteSource = navigationEngine(services)

/** The one engine behind both the [RouteSource] the map reads and the navigation tile. */
internal fun navigationEngine(services: RideServices): NavigationEngine =
    services.service { NavigationEngine(services) }

/**
 * Takes the rider to a place another app shared with RideDeck, or to a map
 * link opened with it. [text] is the shared text or the link.
 */
fun openSharedPlace(services: RideServices, text: String) {
    services.navigation // makes sure the app-wide set-up has run
    navigationEngine(services).openShared(text)
}
