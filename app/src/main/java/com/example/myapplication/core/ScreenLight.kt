package com.example.myapplication.core

import android.content.Context
import android.database.ContentObserver
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.myapplication.modules.instruments.SenseWhileStarted
import kotlin.math.roundToInt

/**
 * How bright the screen is while the dashboard is up. Only this app's own
 * window changes, never the phone's setting: that needs no permission, and
 * the phone's own brightness comes back by itself the moment the app leaves
 * the screen, whatever happens to it.
 *
 * Kept in memory only, and dropped when the app comes back after a long time
 * out of sight, so every ride begins with the phone's own brightness. A level
 * picked in the midday sun would blind the rider on a night ride.
 */
class ScreenLight {

    enum class Mode {
        /** The phone decides, as it does for every other app. */
        AUTO,

        /** One of [LEVELS], picked by the rider. */
        LEVEL,

        /** As bright as the screen goes, for direct sunlight. */
        SUN,
    }

    var mode: Mode by mutableStateOf(Mode.AUTO)
        private set

    /** Which of [LEVELS] shows in [Mode.LEVEL]. */
    var step: Int by mutableIntStateOf(LEVELS.size / 2)
        private set

    fun brighter() {
        when (mode) {
            // Asking for "brighter" from automatic usually means the screen is hard to read: go well up.
            Mode.AUTO -> pick(FROM_AUTO_BRIGHTER)
            Mode.LEVEL -> if (step < LEVELS.lastIndex) step++ else mode = Mode.SUN
            Mode.SUN -> Unit
        }
    }

    fun dimmer() {
        when (mode) {
            // And "dimmer" from automatic usually means it glares in the dark: go well down.
            Mode.AUTO -> pick(FROM_AUTO_DIMMER)
            Mode.LEVEL -> if (step > 0) step--
            Mode.SUN -> pick(LEVELS.lastIndex)
        }
    }

    /**
     * From the phone's own brightness to full sunlight, and from anything else
     * back to the phone's own: the two a rider switches between most.
     */
    fun toggle() {
        mode = if (mode == Mode.AUTO) Mode.SUN else Mode.AUTO
    }

    val canDim: Boolean get() = !(mode == Mode.LEVEL && step == 0)

    val canBrighten: Boolean get() = mode != Mode.SUN

    fun auto() {
        mode = Mode.AUTO
    }

    private fun pick(index: Int) {
        step = index.coerceIn(0, LEVELS.lastIndex)
        mode = Mode.LEVEL
    }

    /** Where the brightness sits from 0 to 1, for a level bar; null while the phone decides. */
    val fraction: Float?
        get() = when (mode) {
            Mode.AUTO -> null
            // Sun is the step above the top level, so the bar still moves between the two.
            Mode.LEVEL -> step / LEVELS.size.toFloat()
            Mode.SUN -> 1f
        }

    /** "Auto", "Sun", "Night" or a percentage. */
    val label: String
        get() = when (mode) {
            Mode.AUTO -> "Auto"
            Mode.SUN -> "Sun"
            Mode.LEVEL -> if (step == 0) "Night" else "${(LEVELS[step] * 100).roundToInt()}%"
        }

    /**
     * How strongly the dimmest step darkens the whole picture on top of the
     * lowest backlight, to go below what the phone itself allows; 0 otherwise.
     */
    val veil: Float get() = if (mode == Mode.LEVEL && step == 0) NIGHT_VEIL else 0f

    internal val windowLevel: Float
        get() = when (mode) {
            Mode.AUTO -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            Mode.LEVEL -> LEVELS[step]
            Mode.SUN -> 1f
        }

    companion object {
        /**
         * From night to bright, each step about the same change to the eye. Full brightness
         * is left to [Mode.SUN] alone: were it a level too, Brighter from the top level and
         * Dimmer from Sun would change the label but not the screen.
         */
        private val LEVELS = floatArrayOf(0.01f, 0.02f, 0.04f, 0.08f, 0.15f, 0.27f, 0.45f, 0.7f)
        private const val FROM_AUTO_BRIGHTER = 7
        private const val FROM_AUTO_DIMMER = 2
        private const val NIGHT_VEIL = 0.45f
    }
}

/**
 * Puts [light] into effect on the activity's window. Belongs once, high up in
 * the app, so it applies whatever is on screen.
 */
@Composable
fun ApplyScreenLight(light: ScreenLight) {
    val activity = LocalActivity.current ?: return
    ForgetWhenLongAway(light)
    // In strong sun a phone's automatic brightness can go brighter than any level an app may
    // ask for (its outdoor boost only runs in automatic mode). So in full sun, Sun hands back.
    val handBack = light.mode == ScreenLight.Mode.SUN && sunBrighterThanFull()
    val target = if (handBack) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else light.windowLevel
    SideEffect {
        val window = activity.window
        val params = window.attributes
        if (params.screenBrightness != target) {
            params.screenBrightness = target
            window.attributes = params
        }
    }
}

/**
 * Goes back to the phone's own brightness when the app returns to the screen
 * after [FORGET_AFTER_MS] or more out of sight. The app usually lives on in the
 * background between rides, so without this a level picked at midday would
 * still be set on the night ride after it. A short stop keeps the rider's choice.
 */
@Composable
private fun ForgetWhenLongAway(light: ScreenLight) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, light) {
        var hiddenAt = -1L
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) hiddenAt = SystemClock.elapsedRealtime()
            if (event == Lifecycle.Event.ON_START) {
                if (hiddenAt >= 0 && SystemClock.elapsedRealtime() - hiddenAt >= FORGET_AFTER_MS) light.auto()
                hiddenAt = -1L
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

/**
 * True while it is bright enough outside that the phone's own automatic
 * brightness, if the rider uses it, would go brighter than "full". The light
 * sensor only runs while this is asked and the app is on screen.
 */
@Composable
private fun sunBrighterThanFull(): Boolean {
    val context = LocalContext.current.applicationContext
    var automatic by remember(context) { mutableStateOf(phoneUsesAutoBrightness(context)) }
    // Followed while Sun is on: the rider may switch the phone's automatic brightness on or off
    // from the quick settings, which doesn't take the app off the screen.
    DisposableEffect(context) {
        val resolver = context.contentResolver
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                automatic = phoneUsesAutoBrightness(context)
            }
        }
        val registered = runCatching {
            resolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE),
                false,
                observer,
            )
        }.isSuccess
        onDispose { if (registered) resolver.unregisterContentObserver(observer) }
    }
    var bright by remember { mutableStateOf(false) }
    if (!automatic) return false
    val sensors = remember(context) { context.getSystemService(SensorManager::class.java) }
    val lightSensor = remember(sensors) { sensors?.getDefaultSensor(Sensor.TYPE_LIGHT) }
    val listener = remember(lightSensor) {
        val from = handBackFromLux(lightSensor?.maximumRange ?: Float.NaN)
        val below = from * (TAKE_BACK_BELOW_LUX / HAND_BACK_FROM_LUX)
        object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val lux = event.values.firstOrNull() ?: return
                // Apart, so the screen doesn't flicker between the two around one value.
                if (!bright && lux > from) bright = true
                if (bright && lux < below) bright = false
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
    }
    SenseWhileStarted(
        key = sensors,
        onStart = {
            lightSensor?.let { sensors?.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL) }
        },
        onStop = { sensors?.unregisterListener(listener) },
    )
    return bright
}

/**
 * The light from which Sun hands back to the phone. Light sensors differ a lot:
 * some count past 100,000 lux, some stop near 10,000. One that stops short of
 * [HAND_BACK_FROM_LUX] would never get there, so for it, light near the top of
 * its own scale counts as sun.
 */
internal fun handBackFromLux(sensorTopLux: Float): Float =
    if (sensorTopLux >= LEAST_SENSOR_TOP_LUX && sensorTopLux * NEAR_SENSOR_TOP < HAND_BACK_FROM_LUX) {
        sensorTopLux * NEAR_SENSOR_TOP
    } else {
        HAND_BACK_FROM_LUX
    }

private fun phoneUsesAutoBrightness(context: Context): Boolean = runCatching {
    Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE) ==
        Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
}.getOrDefault(false)

/** Direct sunlight; an overcast day is around 1,000 lux, full sun 30,000 and more. */
private const val HAND_BACK_FROM_LUX = 20_000f
private const val TAKE_BACK_BELOW_LUX = 12_000f

/** How near the top of its scale a short-ranged light sensor must read for sun. */
private const val NEAR_SENSOR_TOP = 0.9f

/** A sensor whose scale stops below this can't tell shade from sun, and never hands back. */
private const val LEAST_SENSOR_TOP_LUX = 5_000f

/** Out of sight this long, the rider's level is dropped: longer than a fuel or tea stop. */
private const val FORGET_AFTER_MS = 30 * 60 * 1000L
