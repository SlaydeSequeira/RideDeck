package com.example.myapplication.modules.nav

import android.os.SystemClock
import com.example.myapplication.core.Fix
import com.example.myapplication.core.GeoPoint
import com.example.myapplication.core.RideServices
import com.example.myapplication.core.RouteSource
import com.example.myapplication.core.UnitSystem
import com.example.myapplication.core.distanceMeters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Turn-by-turn navigation: fetches a route, follows the rider along it, says
 * the instructions out loud and fetches a new route when the rider leaves it.
 *
 * It lives for as long as the activity (see [RideServices.service]), so a
 * route keeps going when the navigation tile is not on screen or the rider
 * switches layouts. Everything here runs on the main thread; only the web
 * requests are made elsewhere.
 */
internal class NavigationEngine(private val services: RideServices) : RouteSource, AutoCloseable {

    private val store = NavStore(services.appContext)
    private val voice = VoiceGuide(services.appContext).also { it.muted = store.muted }

    private val _routeLine = MutableStateFlow<List<GeoPoint>>(emptyList())
    private val _destination = MutableStateFlow<GeoPoint?>(null)
    private val _state = MutableStateFlow<NavState>(NavState.Idle)
    private val _guidance = MutableStateFlow<Guidance?>(null)
    private val _destinationName = MutableStateFlow("")
    private val _muted = MutableStateFlow(store.muted)
    private val _recents = MutableStateFlow(store.loadRecents())

    override val routeLine: StateFlow<List<GeoPoint>> = _routeLine.asStateFlow()
    override val destination: StateFlow<GeoPoint?> = _destination.asStateFlow()

    val state: StateFlow<NavState> = _state.asStateFlow()

    /** The live numbers; null whenever there is no route being ridden. */
    val guidance: StateFlow<Guidance?> = _guidance.asStateFlow()

    /** What to call the place the rider is heading for. Kept after the route ends. */
    val destinationName: StateFlow<String> = _destinationName.asStateFlow()

    val muted: StateFlow<Boolean> = _muted.asStateFlow()

    /** False when this phone can't speak, so the voice button can say so. */
    val voiceAvailable: StateFlow<Boolean> get() = voice.available

    /** Places the rider navigated to before, newest first. */
    val recents: StateFlow<List<Place>> = _recents.asStateFlow()

    private var route: Route? = null
    private var matcher: RouteMatcher? = null

    /** Index of the next instruction still ahead of the rider. Only ever moves forward. */
    private var nextCursor = 0
    private var lastFixAt = 0L
    private var offRouteFixes = 0

    /** Whether "Rerouting" has been said since the rider last left the route. */
    private var rerouteAnnounced = false
    private var lastRouteRequestAt = 0L
    private var rerouteWaitMs = REROUTE_WAIT_MS
    private val earlyCallsMade = HashSet<Int>()
    private val finalCallsMade = HashSet<Int>()

    /** Whether this route has said why it has no position to start from. */
    private var positionProblemSaid = false

    private var fixJob: Job? = null
    private var routeJob: Job? = null

    init {
        // A route being found or followed carries on with the screen off or another app in front.
        services.scope.launch {
            combine(_state, _destinationName) { state, name ->
                val active = state == NavState.WaitingForFix || state == NavState.Routing ||
                    state == NavState.Guiding || state == NavState.Rerouting
                when {
                    !active -> null
                    name.isEmpty() || name == DROPPED_PIN -> "Navigating"
                    else -> "Navigating to $name"
                }
            }.collect { text -> services.needsBackground(BACKGROUND_KEY, text) }
        }
    }

    // ------------------------------------------------------------ RouteSource

    override fun navigateTo(point: GeoPoint, label: String?) {
        val name = label?.trim()?.takeIf { it.isNotEmpty() }
        if (!begin(point, name ?: DROPPED_PIN)) return
        if (name != null) remember(Place(name, null, point))
    }

    override fun stopNavigation() {
        fixJob?.cancel()
        fixJob = null
        clearRoute()
        voice.hush()
        _destination.value = null
        _state.value = NavState.Idle
    }

    override fun openSearch() {
        val engine = this
        services.overlay.show { SearchPage(services, engine) }
    }

    /**
     * Takes the rider to what another app shared. A position in the text starts the route
     * straight away, as picking a search result does; anything else (a short link to follow,
     * a name to look up, or nothing usable) opens the search page to deal with it.
     */
    fun openShared(text: String) {
        val found = readSharedPlace(text)
        if (found is SharedPlace.At) {
            go(found)
            services.overlay.dismiss()
            return
        }
        val engine = this
        val request = SharedRequest(found)
        services.overlay.show { SearchPage(services, engine, request) }
    }

    /** Starts the route to a shared spot. One without a name is treated like a pin dropped on the map. */
    fun go(spot: SharedPlace.At) {
        if (spot.label != null) navigateTo(Place(spot.label, null, spot.point)) else navigateTo(spot.point, null)
    }

    // ------------------------------------------------- for the module's own UI

    fun navigateTo(place: Place) {
        if (begin(place.point, place.name)) remember(place)
    }

    /** Asks for the route again after a failure. */
    fun retry() {
        if (_destination.value != null && _state.value is NavState.Failed) requestRoute(reroute = false)
    }

    fun setMuted(muted: Boolean) {
        _muted.value = muted
        store.muted = muted
        voice.muted = muted
        if (!muted) voice.say("Voice guidance on.", urgent = true)
    }

    fun clearRecents() {
        _recents.value = emptyList()
        store.saveRecents(emptyList())
    }

    /**
     * Works out where a shared short link leads: a spot, or failing that the place's name
     * (from the link, or the words shared with it) to search for.
     */
    suspend fun resolve(link: SharedPlace.ShortLink): SharedPlace {
        val full = NavApi.followLink(link.url) ?: return link.name?.let { SharedPlace.Named(it) } ?: SharedPlace.Unusable
        readLink(full)?.let { return if (it.label == null && link.name != null) it.copy(label = link.name) else it }
        val name = link.name ?: nameInLink(full)
        // Google's place links have stopped carrying the position. The place's page has it
        // when its preview is a map; when it is a photo, the page still gives the address,
        // which finds the street even where the place itself isn't on OpenStreetMap.
        if (isPlacePage(full)) {
            val page = NavApi.placeOnPage(full)
            page?.point?.let { return SharedPlace.At(it, name ?: page.name) }
            page?.address?.let { return SharedPlace.Named(it) }
        }
        return if (name != null) SharedPlace.Named(name) else SharedPlace.Unusable
    }

    /** Looks up places for the search page. Throws when the search service can't be reached. */
    suspend fun search(query: String): List<Place> = NavApi.search(query, services.location.fix.value?.point)

    override fun close() {
        fixJob?.cancel()
        routeJob?.cancel()
        voice.close()
        services.needsBackground(BACKGROUND_KEY, null)
    }

    // ---------------------------------------------------------------- routing

    private fun begin(point: GeoPoint, name: String): Boolean {
        if (!point.lat.isFinite() || !point.lon.isFinite()) return false
        clearRoute()
        _destination.value = point
        _destinationName.value = name
        voice.prepare()
        if (fixJob == null) {
            fixJob = services.scope.launch {
                services.location.fix.collect { fix -> if (fix != null) onFix(fix) }
            }
        }
        requestRoute(reroute = false)
        return true
    }

    private fun clearRoute() {
        routeJob?.cancel()
        routeJob = null
        route = null
        matcher = null
        nextCursor = 0
        lastFixAt = 0L
        offRouteFixes = 0
        rerouteAnnounced = false
        rerouteWaitMs = REROUTE_WAIT_MS
        positionProblemSaid = false
        earlyCallsMade.clear()
        finalCallsMade.clear()
        _guidance.value = null
        _routeLine.value = emptyList()
    }

    private fun requestRoute(reroute: Boolean) {
        val target = _destination.value ?: return
        // An old reading (the phone was asleep) or a vague one (approximate location, or
        // Wi-Fi indoors) would start the route somewhere the rider isn't.
        val fix = services.location.fix.value?.takeIf { it.ageMs <= ROUTE_FROM_MAX_AGE_MS && routable(it) }
        if (fix == null) {
            // A first route waits here and is asked for as soon as a good position arrives, see
            // onFix. A reroute just tries again with a later reading.
            if (!reroute) {
                _state.value = NavState.WaitingForFix
                sayWhyNoPosition()
            }
            return
        }
        routeJob?.cancel()
        lastRouteRequestAt = SystemClock.elapsedRealtime()
        _state.value = if (reroute) NavState.Rerouting else NavState.Routing

        // Tell the router which way the rider is already moving, so it doesn't
        // start the route with "make a U-turn". Standing still, the direction is noise.
        val heading = fix.bearingDeg?.takeIf { (fix.speedMps ?: 0f) > HEADING_FROM_MPS && fix.ageMs < STALE_FIX_MS }
        val vehicle = services.settings.vehicle
        val units = services.settings.units
        routeJob = services.scope.launch {
            try {
                install(NavApi.route(fix.point, heading, target, vehicle, units), reroute)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                routeFailed(e, reroute)
            }
        }
    }

    /** Sharp enough to tell which road the rider is on. */
    private fun routable(fix: Fix): Boolean =
        (fix.accuracyM?.takeIf { it.isFinite() } ?: DEFAULT_ACCURACY_M) <= USELESS_ACCURACY_M

    private fun install(fresh: Route, reroute: Boolean) {
        route = fresh
        matcher = RouteMatcher(fresh)
        // The first instruction ("Ride north on ...") is where the rider already is.
        nextCursor = min(1, fresh.maneuvers.lastIndex)
        lastFixAt = 0L
        offRouteFixes = 0
        if (reroute) {
            // Should this route not fit either (the rider is parked off the road, or on a track
            // the router won't use), wait longer before the next try, and say nothing more.
            rerouteWaitMs = min(rerouteWaitMs * 2, REROUTE_WAIT_MAX_MS)
        } else {
            rerouteAnnounced = false
            rerouteWaitMs = REROUTE_WAIT_MS
        }
        earlyCallsMade.clear()
        finalCallsMade.clear()
        _routeLine.value = fresh.points
        _state.value = NavState.Guiding
        if (!reroute) {
            val first = fresh.maneuvers.first()
            voice.say(listOfNotNull(first.spokenNow ?: first.instruction, first.spokenAfter).joinToString(" "), urgent = false)
        }
        // Something to show straight away, then the real position if there is a fresh one.
        showProgress(fresh, alongM = 0.0, speakAfterTurns = false)
        services.location.fix.value?.let(::follow)
    }

    private fun routeFailed(error: Exception, reroute: Boolean) {
        if (reroute && route != null) {
            // The old route stays on screen, still marked "Rerouting…" because the rider is off
            // it, and follow() tries again later, a little less eagerly each time.
            rerouteWaitMs = min(rerouteWaitMs * 2, REROUTE_WAIT_MAX_MS)
            return
        }
        val message = (error as? RoutingFailure)?.message ?: "Couldn't work out a route."
        _state.value = NavState.Failed(message)
        // Said as well as shown: a route started from a share, in a layout with no navigation or
        // map tile, fails with nothing on screen, and the rider would ride off waiting for turns.
        voice.say("Couldn't start the route. $message", urgent = true)
    }

    /**
     * Says, once a route, when no position will come by itself: without precise location, or with
     * the phone's Location switched off. The navigation tile shows why, but a layout may have none.
     */
    private fun sayWhyNoPosition() {
        if (positionProblemSaid) return
        val location = services.location
        val problem = when {
            !location.permissionGranted.value || !location.precise.value ->
                "Navigation needs precise location. Open RideDeck to allow it."
            !location.locationOn.value -> "Navigation needs location. Turn on Location in the phone's settings."
            else -> return
        }
        positionProblemSaid = true
        voice.say(problem, urgent = true)
    }

    // --------------------------------------------------------------- guidance

    private fun onFix(fix: Fix) {
        when (_state.value) {
            NavState.WaitingForFix -> requestRoute(reroute = false)
            NavState.Guiding, NavState.Rerouting -> follow(fix)
            else -> Unit
        }
    }

    private fun follow(fix: Fix) {
        val route = route ?: return
        val matcher = matcher ?: return
        if (fix.elapsedRealtimeMs == lastFixAt) return // the same reading delivered again
        // The newest reading stays around when signal is lost: don't steer by old news.
        if (fix.ageMs > STALE_FIX_MS) return
        val accuracy = (fix.accuracyM?.takeIf { it.isFinite() } ?: DEFAULT_ACCURACY_M).toDouble()
        if (accuracy > USELESS_ACCURACY_M) return

        val seconds = if (lastFixAt == 0L) 0.0 else ((fix.elapsedRealtimeMs - lastFixAt) / 1000.0).coerceIn(0.0, MAX_GAP_S)
        lastFixAt = fix.elapsedRealtimeMs
        val speed = fix.speedMps?.takeIf { it.isFinite() }?.toDouble()?.coerceAtLeast(0.0) ?: 0.0
        val offLimit = max(OFF_ROUTE_M, 2.0 * accuracy)
        val match = matcher.match(fix.point, speed, seconds, offLimit)
        val nearTarget = _destination.value?.let { distanceMeters(fix.point, it) <= ARRIVE_M } == true

        if (match.offM > offLimit) {
            // Off the line but at the destination itself: the rider came in another way, or turned
            // off the road into it. Left running, the route would "reroute" back here once they ride on.
            if (nearTarget && accuracy <= TRUSTED_ACCURACY_M) {
                arrive()
                return
            }
            // A vague reading far from the line proves nothing; a sharp one counts.
            if (accuracy <= TRUSTED_ACCURACY_M) offRouteFixes++
            val waited = SystemClock.elapsedRealtime() - lastRouteRequestAt
            // Standing still off the route (a fuel stop, a car park) needs no new route yet.
            val moving = speed >= REROUTE_FROM_MPS
            val requestRunning = routeJob?.isActive == true
            if (offRouteFixes >= OFF_ROUTE_FIXES && moving && !requestRunning && waited >= rerouteWaitMs) {
                if (!rerouteAnnounced) {
                    rerouteAnnounced = true
                    voice.say("Rerouting.", urgent = false)
                }
                requestRoute(reroute = true)
            }
            return // the last good guidance stays on screen meanwhile
        }
        offRouteFixes = 0
        rerouteAnnounced = false
        rerouteWaitMs = REROUTE_WAIT_MS
        // Back on the line after a reroute that failed: the old route is good again.
        if (_state.value == NavState.Rerouting && routeJob?.isActive != true) _state.value = NavState.Guiding

        val along = match.alongM
        val remainingM = (route.lengthM - along).coerceAtLeast(0.0)
        if (remainingM <= ARRIVE_M || (nearTarget && remainingM <= ARRIVE_STRETCH_M)) {
            arrive()
            return
        }

        val shown = showProgress(route, along, speakAfterTurns = true)
        announce(shown.next, shown.distanceToNextM, speed)
    }

    /**
     * Publishes the numbers for a rider [alongM] metres into [route], moving
     * on to the following instruction when one has been carried out.
     */
    private fun showProgress(route: Route, alongM: Double, speakAfterTurns: Boolean): Guidance {
        val maneuvers = route.maneuvers
        while (nextCursor < maneuvers.lastIndex && route.distanceTo(maneuvers[nextCursor]) <= alongM + PASSED_M) {
            val done = maneuvers[nextCursor]
            nextCursor++
            // After a turn onto a long stretch, say so: the rider can relax for a while.
            val stretch = route.distanceTo(maneuvers[nextCursor]) - alongM
            if (speakAfterTurns && stretch >= LONG_STRETCH_M) done.spokenAfter?.let { voice.say(it, urgent = false) }
        }
        val next = maneuvers[nextCursor]
        val remainingS = route.secondsLeft(alongM, next)
        val later = ArrayList<Upcoming>(LATER_SHOWN)
        for (i in nextCursor + 1..min(nextCursor + LATER_SHOWN, maneuvers.lastIndex)) {
            later += Upcoming(maneuvers[i], (route.distanceTo(maneuvers[i]) - alongM).coerceAtLeast(0.0))
        }
        return Guidance(
            next = next,
            distanceToNextM = (route.distanceTo(next) - alongM).coerceAtLeast(0.0),
            later = later,
            remainingM = (route.lengthM - alongM).coerceAtLeast(0.0),
            remainingS = remainingS,
            arrivalAtMs = System.currentTimeMillis() + (remainingS * 1000).toLong(),
            progress = if (route.lengthM > 0.0) (alongM / route.lengthM).toFloat().coerceIn(0f, 1f) else 1f,
        ).also { _guidance.value = it }
    }

    private fun arrive() {
        routeJob?.cancel()
        routeJob = null
        _guidance.value = null
        _state.value = NavState.Arrived
        val name = _destinationName.value
        voice.say(if (name.isEmpty() || name == DROPPED_PIN) "You have arrived." else "You have arrived at $name.", urgent = false)
    }

    /**
     * Two calls per instruction, both timed by how fast the rider is going
     * rather than by fixed distances: an early one with the distance, and a
     * final one just before the turn.
     */
    private fun announce(next: Maneuver, distanceM: Double, speedMps: Double) {
        val pace = max(speedMps, MIN_PACE_MPS)
        val finalAt = max(FINAL_CALL_S * pace, FINAL_CALL_MIN_M)
        if (distanceM <= finalAt) {
            if (finalCallsMade.add(next.index)) {
                earlyCallsMade.add(next.index)
                // At the destination itself arrive() does the talking, once the rider is there.
                if (next.kind != TurnKind.DESTINATION) voice.say(next.spokenNow ?: next.instruction, urgent = true)
            }
            return
        }
        val earlyAt = (EARLY_CALL_S * pace).coerceIn(EARLY_CALL_FLOOR_M, EARLY_CALL_MAX_M)
        // Skipped when the final call would follow within a few seconds anyway.
        if (distanceM <= earlyAt && distanceM >= EARLY_CALL_MIN_M && distanceM >= 2 * finalAt && earlyCallsMade.add(next.index)) {
            val what = next.spokenEarly ?: next.spokenNow ?: next.instruction
            voice.say("In ${spokenDistance(distanceM)}, ${what.replaceFirstChar { it.lowercase(Locale.US) }}", urgent = false)
        }
    }

    /** A distance as it should be said aloud, rounded the way a person would say it. */
    private fun spokenDistance(meters: Double): String {
        if (services.settings.units == UnitSystem.METRIC) {
            if (meters < 950) return "${(meters / 50).roundToInt().coerceAtLeast(1) * 50} meters"
            return countOf(meters / 1000, "kilometer")
        }
        val feet = meters * FEET_PER_METER
        if (feet < 950) return "${(feet / 100).roundToInt().coerceAtLeast(1) * 100} feet"
        return countOf(meters / METERS_PER_MILE, "mile")
    }

    /** "1 mile", "1.5 miles", "12 miles". */
    private fun countOf(amount: Double, unit: String): String {
        if (amount >= 9.95) return "${amount.roundToInt()} ${unit}s"
        val tenths = (amount * 10).roundToInt()
        return when {
            tenths == 10 -> "1 $unit"
            tenths % 10 == 0 -> "${tenths / 10} ${unit}s"
            else -> String.format(Locale.US, "%.1f %ss", tenths / 10.0, unit)
        }
    }

    private fun remember(place: Place) {
        val others = _recents.value.filterNot { it.name == place.name && distanceMeters(it.point, place.point) < SAME_PLACE_M }
        val updated = (listOf(place) + others).take(MAX_RECENTS)
        _recents.value = updated
        store.saveRecents(updated)
    }

    companion object {
        /** The name shown for a destination picked by long-pressing the map. */
        const val DROPPED_PIN = "Dropped pin"
        private const val BACKGROUND_KEY = "navigation"

        private const val MAX_RECENTS = 8
        private const val SAME_PLACE_M = 50.0
        private const val LATER_SHOWN = 3

        private const val STALE_FIX_MS = 5_000L
        private const val DEFAULT_ACCURACY_M = 15f
        private const val USELESS_ACCURACY_M = 100.0
        private const val TRUSTED_ACCURACY_M = 50.0
        private const val MAX_GAP_S = 600.0
        private const val HEADING_FROM_MPS = 3f

        /** An instruction counts as carried out once the rider is within this of it. */
        private const val PASSED_M = 3.0

        private const val OFF_ROUTE_M = 40.0
        private const val OFF_ROUTE_FIXES = 3
        private const val REROUTE_WAIT_MS = 10_000L
        private const val REROUTE_WAIT_MAX_MS = 60_000L

        /** Slower than this (about 5 km/h) an off-route rider is stopped, not lost. */
        private const val REROUTE_FROM_MPS = 1.5

        /** A position older than this is no place to start a route from. */
        private const val ROUTE_FROM_MAX_AGE_MS = 30_000L

        private const val ARRIVE_M = 30.0

        /** Being next to the destination only counts once this little of the route is left. */
        private const val ARRIVE_STRETCH_M = 150.0

        // Announcements. Slower than walking pace is treated as walking pace, so
        // a rider crawling in traffic still gets the calls in good time.
        private const val MIN_PACE_MPS = 3.0
        private const val FINAL_CALL_S = 7.0
        private const val FINAL_CALL_MIN_M = 35.0
        private const val EARLY_CALL_S = 25.0
        private const val EARLY_CALL_MIN_M = 150.0

        /**
         * The early call is due from this far out at the least. It has to be clearly more than
         * [EARLY_CALL_MIN_M]: below about 22 km/h, 25 seconds of riding is under 150 m, and with both
         * limits at 150 m the call was only due at exactly 150 m, which no reading ever lands on.
         */
        private const val EARLY_CALL_FLOOR_M = 200.0
        private const val EARLY_CALL_MAX_M = 1_500.0
        private const val LONG_STRETCH_M = 1_500.0

        private const val FEET_PER_METER = 3.28084
        private const val METERS_PER_MILE = 1609.344
    }
}
