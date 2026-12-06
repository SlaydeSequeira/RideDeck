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
 *   SearchPage.kt        the full-screen "Where to?" page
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
