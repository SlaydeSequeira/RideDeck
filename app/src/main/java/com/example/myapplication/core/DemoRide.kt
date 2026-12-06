package com.example.myapplication.core

import kotlinx.coroutines.launch

/**
 * A pretend ride for trying the app at a desk. With a route on screen it rides
 * that route; otherwise it laps the Tiergarten park in Berlin, a fixed public
 * place chosen so that the demo never has anything to do with where the rider
 * really is.
 */
object DemoRide {

    // About 5 km around the park, starting and ending on Straße des 17. Juni.
    // Encoded-polyline text with five decimal places.
    private const val LAP =
        """e`p_Is|rpAJlEPhGFjB?L?N@\@^?D@F?DJbE@PZfM@T@RVrJDtBRtHPzGBbABh@@p@@RFnB@h@XdKF|BTjJ@P?RVrJDrA@L?j@?LALCXE^Gb@Gb@GFGHKPKTGTGXCXAJAL?X?XBXBVDRDNJXHNJNHHJFHFFBRBJ@NALEJCFGROJOJSHUFWBK@KBY@[?[Aa@CK?IGYCMEMGKEKGIGIGIIGMGMEMCO?M@ODMFKFGFOESGOGKGGKEGEGYa@a@w@So@K_@Qg@EQ}@mCm@kBa@qAQXINAHCJWn@GPADM^EJ_@bAGNk@w@k@u@l@_BvAlBL_@@EFQVo@BK@IHOPYOc@Q[IIMOOMGEGAA?MADY@M@KHy@B_@Di@FoADwBAqBI}ACy@QsBK_A[{Be@kDK{@EWIkAGw@Ey@?QAs@?k@B_B@eA@S?[@[@K@s@X_OK?WLiCjAKJCX?Z@xC?d@AlBFVPLrB|@D@LB@s@X_OF}CDsBHiF@]?WAOOYk@mAS_@ES?IAO?c@?Y?i@?G?a@?a@?w@?U?{@@aG?cA?E?}@?sB@g@?]?e@?Y?eB?{E?G?]?O?KRKBAxAk@d@ONARAD@D@FDDD@@DJFPDJFJHJHFDBB@H@B@J??L?B@N?HHvCL`FFvBF|BB|@"""

    private val lap by lazy { decodePolyline(LAP, precision = 5) }

    fun start(services: RideServices) = ride(services, services.navigation.routeLine.value)

    fun stop(services: RideServices) = services.location.stopSimulation()

    /** While a demo is running, keeps it on whatever route [navigation] is showing. */
    internal fun follow(services: RideServices, navigation: RouteSource) {
        services.scope.launch {
            navigation.routeLine.collect { route ->
                if (services.location.simulating.value) ride(services, route)
            }
        }
    }

    private fun ride(services: RideServices, route: List<GeoPoint>) {
        if (route.size >= 2) services.location.startSimulation(route)
        else services.location.startSimulation(lap, loop = true)
    }
}
