package com.example.myapplication.modules.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import androidx.camera.camera2.interop.cameraId
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ConcurrentCamera
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import com.example.myapplication.core.RideServices
import com.example.myapplication.modules.CameraLens
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max

/** Why a camera isn't showing a picture. [short] is the same thing said for a tile too narrow for [message]. */
internal enum class CameraProblem(val message: String, val short: String, val canRetry: Boolean) {
    IN_USE("Another app is using this camera.", "In use by another app.", true),
    TOO_MANY_OPEN("Too many cameras are open on this phone.", "Too many cameras open.", true),

    /**
     * Turned off for the whole phone: by the "Camera access" switch (Android 12 and later, on
     * phones whose camera can't send a blank picture instead), the phone maker's own privacy
     * settings, or an administrator. The rider can turn the first two back on in a moment, but
     * Android doesn't reopen the camera by itself after this, so the tile offers to try again.
     */
    SWITCHED_OFF("The camera is switched off on this phone.", "Camera is switched off.", true),
    DO_NOT_DISTURB("Do Not Disturb is blocking the camera.", "Blocked by Do Not Disturb.", true),
    DISCONNECTED("This camera was disconnected.", "Camera disconnected.", true),
    STOPPED("The camera stopped working.", "Camera stopped working.", true),
    WOULD_NOT_START("The camera couldn't be started.", "Camera couldn't start.", true),
}

/** What a camera tile should be showing. */
internal sealed interface LensState {
    /** Nobody has asked for this camera. */
    data object Off : LensState

    /** The camera is being opened. */
    data object Starting : LensState

    /** The camera is open and sending its picture to the tile. */
    data object Live : LensState

    /** Both tiles are on screen, this phone can run only one camera, and the other tile has it. */
    data object Waiting : LensState

    /** The phone has no camera on this side. */
    data object Missing : LensState

    /**
     * Another app, a dashcam say, already had this camera when the tile asked for it. It is
     * left alone, because opening it anyway would stop that app (and its recording) without a
     * word. The tile starts by itself once the other app lets go, or when the rider says so.
     */
    data object HeldElsewhere : LensState

    data class Failed(val problem: CameraProblem) : LensState
}

/**
 * Works out which cameras another app is holding, from what Android says about every camera
 * ([available], [unavailable]) and what this app opens and lets go of ([opened], [released]).
 *
 * Android reports this app's own cameras as well, so a camera going unavailable counts as
 * another app's only while this app neither has it open nor is still closing it. Closing
 * takes a moment after the app lets go, which is why a tile that is moved (let go of and
 * asked for again straight away) doesn't look like another app taking its camera.
 */
internal class CameraClaims {
    /** Cameras Android currently says are unavailable, whoever has them. */
    private val taken = HashSet<String>()

    /** Cameras this app has asked to have open. */
    private val ours = HashSet<String>()

    /** Cameras this app let go of that Android hasn't yet called free. */
    private val closing = HashSet<String>()

    /** Cameras another app has. */
    private val others = HashSet<String>()

    fun heldElsewhere(id: String?): Boolean = id != null && id in others

    /**
     * Android says camera [id] is now in use. [inForeground] is whether this app is on screen:
     * out of sight it keeps none of its cameras open, so then even one of its own is another app's.
     * Returns true when this changes what [heldElsewhere] says.
     */
    fun unavailable(id: String, inForeground: Boolean): Boolean {
        taken += id
        if (id in closing) return false
        if (id in ours && inForeground) return false
        return others.add(id)
    }

    /** Android says camera [id] is free. Returns true when this changes what [heldElsewhere] says. */
    fun available(id: String): Boolean {
        taken -= id
        closing -= id
        return others.remove(id)
    }

    fun opened(ids: Collection<String>) {
        ours += ids
    }

    /** This app let go of every camera it had. */
    fun released() {
        // Only a camera Android still calls unavailable has any closing left to do. Waiting for
        // one that is free already (bound while out of sight, never opened) would wait forever.
        ours.filterTo(closing) { it in taken && it !in others }
        ours.clear()
    }
}

/**
 * Opens the phone's cameras for the camera tiles, and closes them again.
 *
 * A tile says when it comes on screen ([attach]) and when it leaves
 * ([detach]); the hub works out what to run. One tile: that camera. Both
 * tiles: the two cameras together where the phone can do that, otherwise one
 * of them, with the other tile offering to take over. No tile: every camera
 * is closed, so nothing is filming while nobody can see the picture.
 *
 * A camera another app is using (a dashcam recording the road, say) is left
 * alone until that app lets go of it or the rider chooses to take it ([takeOver]).
 *
 * CameraX also closes the cameras by itself whenever the app leaves the screen.
 *
 * One instance is shared through [RideServices.service]. Main thread only.
 */
internal class CameraHub(private val services: RideServices) : AutoCloseable {

    private val appContext = services.appContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Whether the rider has allowed this app to use the camera. */
    var permissionGranted by mutableStateOf(hasPermission())
        private set

    /**
     * True once Android has refused even to show its permission prompt, which
     * it does after the rider has said no twice. From then on only the phone's
     * settings can turn the camera on.
     */
    var promptBlocked by mutableStateOf(false)
        private set

    private val states = CameraLens.entries.associateWith { mutableStateOf<LensState>(LensState.Off) }

    /** The tiles on screen and the view each one draws into. */
    private val tiles = LinkedHashMap<CameraLens, PreviewView>()

    /** When each of those tiles asked for its camera, on the [SystemClock.elapsedRealtime] clock. */
    private val askedAt = HashMap<CameraLens, Long>()

    private var provider: ProcessCameraProvider? = null
    private var providerLoading = false
    private var pendingApply: Job? = null
    private var running: Plan? = null
    private val watches = ArrayList<Watch>()

    /** Set when running both cameras was tried with the current tiles and didn't work. */
    private var togetherFailed = false

    /** The camera the rider chose to keep when only one can run. Remembered between launches. */
    private var favourite: CameraLens? =
        prefs.getString(KEY_FAVOURITE, null)?.let { name -> CameraLens.entries.firstOrNull { it.name == name } }

    private var closed = false

    /** Which cameras other apps hold, so that a tile doesn't take one from, say, a dashcam that is recording. */
    private val claims = CameraClaims()

    /** Cameras the rider chose to take even though another app had them. Until the app closes. */
    private val takenOver = HashSet<CameraLens>()

    private val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val availability = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) {
            if (!closed && claims.available(cameraId)) applySoon() // the other app let go: start the tile
        }

        override fun onCameraUnavailable(cameraId: String) {
            if (!closed && claims.unavailable(cameraId, inForeground())) applySoon()
        }
    }

    /** False until Android has said which cameras are in use. Nothing is opened before that. */
    private var availabilityKnown = false

    init {
        val manager = cameraManager
        if (manager == null) {
            availabilityKnown = true // can't tell, so open cameras without checking
        } else {
            try {
                manager.registerAvailabilityCallback(availability, mainHandler)
                // Android queues the state of every camera on the handler while registering, so
                // by the time this runs the callbacks above have heard about all of them.
                mainHandler.post {
                    availabilityKnown = true
                    if (!closed && tiles.isNotEmpty()) applySoon()
                }
            } catch (_: Exception) {
                availabilityKnown = true
            }
        }
    }

    /** Compose state: a tile that reads this redraws when it changes. */
    fun state(lens: CameraLens): LensState = states.getValue(lens).value

    /** A tile for [lens] is on screen and draws into [view]. */
    fun attach(lens: CameraLens, view: PreviewView) {
        tiles[lens] = view
        askedAt[lens] = SystemClock.elapsedRealtime()
        togetherFailed = false
        if (state(lens) == LensState.Off) set(lens, LensState.Starting)
        applySoon()
    }

    /** The tile for [lens] that drew into [view] has left the screen. */
    fun detach(lens: CameraLens, view: PreviewView) {
        if (tiles[lens] !== view) return // a newer tile for this camera has already taken its place
        tiles.remove(lens)
        askedAt.remove(lens)
        applySoon()
    }

    /** The rider wants [lens] to be the camera that runs when the phone can only run one. */
    fun prefer(lens: CameraLens) {
        favourite = lens
        prefs.edit { putString(KEY_FAVOURITE, lens.name) }
        applySoon()
    }

    /**
     * The rider wants [lens] even though another app has it. Opening it stops that app using
     * it, so this happens only when asked, and is remembered until the app closes.
     */
    fun takeOver(lens: CameraLens) {
        takenOver += lens
        if (lens in tiles) set(lens, LensState.Starting)
        applySoon()
    }

    /** Closes everything and starts again, after a failure. */
    fun retry() {
        togetherFailed = false
        release()
        tiles.keys.forEach { set(it, LensState.Starting) }
        applySoon()
    }

    /** Call when the app returns to the screen: the rider may have changed the permission in the phone's settings. */
    fun refreshPermission() {
        val granted = hasPermission()
        if (granted) {
            promptBlocked = false
            // Should the rider take it back later, Android starts counting refusals afresh.
            if (prefs.getBoolean(KEY_REFUSED_ONCE, false)) prefs.edit { remove(KEY_REFUSED_ONCE) }
        }
        if (granted == permissionGranted) return
        permissionGranted = granted
        applySoon()
    }

    /**
     * Call with the outcome of asking for the camera permission: whether it was
     * [granted], whether the answer came back too [instant]ly for the rider to
     * have seen a prompt, and whether Android would still show its prompt
     * ([mayAskAgain]). Returns true when Android answered by itself, so the
     * rider's tap did nothing visible and they should be sent to the settings.
     */
    fun onPermissionAnswer(granted: Boolean, instant: Boolean, mayAskAgain: Boolean): Boolean {
        // After a first "no" Android lets the app ask once more, and says so. Remembered so
        // that the second "no", after which Android says nothing, can be told apart from a
        // prompt the rider simply closed without answering.
        if (!granted && mayAskAgain) prefs.edit { putBoolean(KEY_REFUSED_ONCE, true) }
        val refusedOnce = prefs.getBoolean(KEY_REFUSED_ONCE, false)
        promptBlocked = !granted && !mayAskAgain && (instant || refusedOnce)
        refreshPermission()
        return promptBlocked && instant
    }

    /** Called when the activity is destroyed. */
    override fun close() {
        closed = true
        pendingApply?.cancel()
        runCatching { cameraManager?.unregisterAvailabilityCallback(availability) }
        mainHandler.removeCallbacksAndMessages(null)
        release()
        tiles.clear()
        askedAt.clear()
    }

    private fun hasPermission() =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun set(lens: CameraLens, state: LensState) {
        states.getValue(lens).value = state
    }

    /**
     * Tiles come and go in bursts: a layout with both cameras adds two in the
     * same instant, and moving a tile removes and re-adds it. Waiting a moment
     * turns each burst into a single trip to the camera.
     */
    private fun applySoon() {
        pendingApply?.cancel()
        pendingApply = services.scope.launch {
            delay(SETTLE_MS)
            apply()
        }
    }

    /** Makes the cameras match the tiles that are on screen right now. */
    private fun apply() {
        if (closed) return
        if (tiles.isEmpty() || !permissionGranted) {
            release()
            states.values.forEach { it.value = LensState.Off }
            return
        }
        val provider = provider
        if (provider == null) {
            loadProvider() // comes back here when it is ready
            return
        }
        if (!availabilityKnown) return // comes back here once Android has said which cameras are in use

        val wanted = tiles.keys.toList()
        CameraLens.entries.filter { it !in wanted }.forEach { set(it, LensState.Off) }
        val present = wanted.filter { hasCamera(provider, it) }
        wanted.filter { it !in present }.forEach { set(it, LensState.Missing) }
        // Opening a camera another app has would take it from that app, and the screen beats a
        // dashcam's background service, so its recording would stop without a word.
        val busy = present.filter { heldElsewhere(it, cameraIdOf(provider, it)) }
        busy.forEach { set(it, LensState.HeldElsewhere) }
        val free = present - busy.toSet()

        val pair = if (free.size == 2 && !togetherFailed) findPair(provider) else null
        val plan = when {
            free.isEmpty() -> null
            pair != null -> Plan(free.associateWith { tiles.getValue(it) }, together = true)
            else -> {
                val winner = pickOne(free)
                Plan(mapOf(winner to tiles.getValue(winner)), together = false)
            }
        }
        free.filter { plan == null || it !in plan.views }.forEach { set(it, LensState.Waiting) }

        if (plan == running) return
        release()
        if (plan == null) return

        try {
            if (pair != null) bindBoth(provider, plan, pair) else bindOne(provider, plan)
            running = plan
        } catch (_: Exception) {
            // CameraX refuses in several ways: a camera it can't resolve, streams
            // the phone can't provide, an activity that is already going away.
            release()
            if (plan.together) {
                togetherFailed = true
                apply() // settle for one camera
            } else {
                plan.views.keys.forEach { set(it, LensState.Failed(CameraProblem.WOULD_NOT_START)) }
            }
        }
    }

    /**
     * Which of [present] runs when the phone can only run one camera: the
     * rider's choice if they have made one, otherwise the tile that asked most
     * recently. Tiles that arrive together, as they do when a layout holding
     * both opens, didn't ask in any real order, so then the road wins.
     */
    private fun pickOne(present: List<CameraLens>): CameraLens {
        favourite?.takeIf { it in present }?.let { return it }
        if (present.size < 2) return present.first()
        val (older, newer) = present.sortedBy { askedAt[it] ?: 0L }
        val arrivedTogether = (askedAt[newer] ?: 0L) - (askedAt[older] ?: 0L) < SAME_MOMENT_MS
        return if (arrivedTogether) CameraLens.BACK else newer
    }

    private fun bindOne(provider: ProcessCameraProvider, plan: Plan) {
        val (lens, view) = plan.views.entries.first()
        val camera = withSizeFallback(provider) { modest ->
            provider.bindToLifecycle(services.lifecycleOwner, selector(lens), preview(view, modest))
        }
        claims.opened(listOfNotNull(idOf(camera.cameraInfo)))
        watch(lens, camera, together = false)
    }

    private fun bindBoth(provider: ProcessCameraProvider, plan: Plan, pair: Map<CameraLens, CameraInfo>) {
        val cameras = withSizeFallback(provider) { modest ->
            // Back first: CameraX treats the first camera as the main one of the two.
            val configs = CameraLens.entries.map { lens ->
                val group = UseCaseGroup.Builder().addUseCase(preview(plan.views.getValue(lens), modest)).build()
                ConcurrentCamera.SingleCameraConfig(pair.getValue(lens).cameraSelector, group, services.lifecycleOwner)
            }
            provider.bindToLifecycle(configs).cameras
        }
        claims.opened(cameras.mapNotNull { idOf(it.cameraInfo) })
        cameras.forEachIndexed { index, camera ->
            val lens = lensOf(camera.cameraInfo) ?: CameraLens.entries.getOrNull(index) ?: return@forEachIndexed
            watch(lens, camera, together = true)
        }
    }

    /**
     * Runs [bind] asking for a modest picture size and, should this phone not
     * accept that request, once more leaving the size to CameraX.
     */
    private fun <T> withSizeFallback(provider: ProcessCameraProvider, bind: (modest: Boolean) -> T): T = try {
        bind(true)
    } catch (_: IllegalArgumentException) {
        unbind(provider)
        bind(false)
    }

    private fun preview(view: PreviewView, modest: Boolean): Preview {
        val builder = Preview.Builder()
        if (modest) {
            // A tile is small, so a small picture will do, and a small picture keeps the
            // camera and the phone cooler. Only a tile that fills most of the screen gets more.
            val large = max(view.width, view.height) > LARGE_TILE_PX
            builder.setResolutionSelector(if (large) LARGE_PICTURE else SMALL_PICTURE)
        }
        // No rotation is set here on purpose. Left alone, PreviewView keeps the picture
        // upright by following the screen, which matters because turning the phone
        // doesn't restart this app.
        return builder.build().also { it.setSurfaceProvider(view.surfaceProvider) }
    }

    /** Mirrors what a camera reports about itself into the state its tile shows. */
    private fun watch(lens: CameraLens, camera: Camera, together: Boolean) {
        set(lens, LensState.Starting)
        val data = camera.cameraInfo.cameraState
        val observer = Observer<CameraState> { state -> onCameraState(lens, state, together) }
        data.observe(services.lifecycleOwner, observer)
        watches += Watch(data, observer)
    }

    private fun onCameraState(lens: CameraLens, state: CameraState, together: Boolean) {
        val error = state.error
        if (error == null) {
            set(lens, if (state.type == CameraState.Type.OPEN) LensState.Live else LensState.Starting)
            return
        }
        // A phone that says it can run both cameras doesn't always manage it. Settle for one.
        // (Deferred, because this can be called while the cameras are still being set up.)
        if (together && (error.code == CameraState.ERROR_STREAM_CONFIG || error.code == CameraState.ERROR_MAX_CAMERAS_IN_USE)) {
            togetherFailed = true
            applySoon()
            return
        }
        val problem = when (error.code) {
            CameraState.ERROR_CAMERA_IN_USE -> CameraProblem.IN_USE
            CameraState.ERROR_MAX_CAMERAS_IN_USE -> CameraProblem.TOO_MANY_OPEN
            CameraState.ERROR_CAMERA_DISABLED -> CameraProblem.SWITCHED_OFF
            CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> CameraProblem.DO_NOT_DISTURB
            CameraState.ERROR_CAMERA_REMOVED -> CameraProblem.DISCONNECTED
            else -> CameraProblem.STOPPED
        }
        // For the problems that clear up by themselves (another app letting go of the
        // camera, say) CameraX reopens the camera and the state above returns to Live.
        set(lens, LensState.Failed(problem))
    }

    /** Stops every camera and stops listening to them. Afterwards nothing is open. */
    private fun release() {
        watches.forEach { it.data.removeObserver(it.observer) }
        watches.clear()
        provider?.let(::unbind)
        claims.released()
        running = null
    }

    private fun unbind(provider: ProcessCameraProvider) {
        runCatching { provider.unbindAll() }
    }

    /** CameraX needs a moment to look at the phone's cameras the first time it is used. */
    private fun loadProvider() {
        if (providerLoading) return
        providerLoading = true
        val future = try {
            ProcessCameraProvider.getInstance(appContext)
        } catch (_: Exception) {
            providerLoading = false
            failAll()
            return
        }
        future.addListener(
            {
                providerLoading = false
                if (!closed) {
                    try {
                        provider = future.get() // already finished, so this doesn't wait
                        apply()
                    } catch (_: Exception) {
                        failAll()
                    }
                }
            },
            ContextCompat.getMainExecutor(appContext),
        )
    }

    private fun failAll() {
        tiles.keys.forEach { set(it, LensState.Failed(CameraProblem.WOULD_NOT_START)) }
    }

    private fun hasCamera(provider: ProcessCameraProvider, lens: CameraLens): Boolean = try {
        provider.hasCamera(selector(lens))
    } catch (_: Exception) {
        true // can't tell, so try to open it and report what happens
    }

    /** A back and a front camera that this phone can run at the same time, if it has such a pair. */
    private fun findPair(provider: ProcessCameraProvider): Map<CameraLens, CameraInfo>? = try {
        provider.availableConcurrentCameraInfos.firstNotNullOfOrNull { group ->
            val back = group.firstOrNull { lensOf(it) == CameraLens.BACK }
            val front = group.firstOrNull { lensOf(it) == CameraLens.FRONT }
            when {
                back == null || front == null -> null
                // The pair needn't be the cameras each tile would open alone, so check these as well.
                heldElsewhere(CameraLens.BACK, idOf(back)) || heldElsewhere(CameraLens.FRONT, idOf(front)) -> null
                else -> mapOf(CameraLens.BACK to back, CameraLens.FRONT to front)
            }
        }
    } catch (_: Exception) {
        null
    }

    /** Whether another app has the camera [id] that [lens] would open, and the rider hasn't chosen to take it anyway. */
    private fun heldElsewhere(lens: CameraLens, id: String?): Boolean = lens !in takenOver && claims.heldElsewhere(id)

    /** Android's name for the camera that [lens] opens on its own, or null if that can't be told. */
    private fun cameraIdOf(provider: ProcessCameraProvider, lens: CameraLens): String? = try {
        idOf(provider.getCameraInfo(selector(lens)))
    } catch (_: Exception) {
        null
    }

    private fun idOf(info: CameraInfo): String? = try {
        info.cameraId
    } catch (_: Exception) {
        null
    }

    private fun inForeground(): Boolean =
        services.lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun selector(lens: CameraLens): CameraSelector =
        if (lens == CameraLens.BACK) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA

    private fun lensOf(info: CameraInfo): CameraLens? = when (info.lensFacing) {
        CameraSelector.LENS_FACING_BACK -> CameraLens.BACK
        CameraSelector.LENS_FACING_FRONT -> CameraLens.FRONT
        else -> null
    }

    /** Which cameras run and where each draws. Two plans are equal when nothing would need re-opening. */
    private data class Plan(val views: Map<CameraLens, PreviewView>, val together: Boolean)

    private class Watch(val data: LiveData<CameraState>, val observer: Observer<CameraState>)

    private companion object {
        const val PREFS = "ride_camera"
        const val KEY_FAVOURITE = "favourite"
        const val KEY_REFUSED_ONCE = "refused_once"
        const val SETTLE_MS = 120L

        /** Requests closer together than this came from one change of layout, not from two decisions. */
        const val SAME_MOMENT_MS = 1_000L

        /** A tile whose longer side is beyond this many pixels covers most of a phone's screen. */
        const val LARGE_TILE_PX = 1300

        val SMALL_PICTURE: ResolutionSelector = pictureOfAbout(1280, 960)
        val LARGE_PICTURE: ResolutionSelector = pictureOfAbout(1920, 1440)

        /** Asks for the given size, or the nearest size the camera has. */
        fun pictureOfAbout(width: Int, height: Int): ResolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(Size(width, height), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
            )
            .build()
    }
}
