package com.example.myapplication.core

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.example.myapplication.modules.instruments.SenseWhileStarted
import kotlin.math.roundToInt

/**
 * How bright the screen is while the dashboard is up. Only this app's own
 * window changes, never the phone's setting: that needs no permission, and
 * the phone's own brightness comes back by itself the moment the app leaves
 * the screen, whatever happens to it.
 *
 * Kept in memory only, so every start begins with the phone's own brightness.
 * A level picked in the midday sun would blind the rider on a night ride.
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
            Mode.LEVEL -> step / LEVELS.lastIndex.toFloat()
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
        /** From night to full, each step about the same change to the eye. */
        private val LEVELS = floatArrayOf(0.01f, 0.02f, 0.04f, 0.08f, 0.15f, 0.27f, 0.45f, 0.7f, 1f)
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
 * True while it is bright enough outside that the phone's own automatic
 * brightness, if the rider uses it, would go brighter than "full". The light
 * sensor only runs while this is asked and the app is on screen.
 */
@Composable
private fun sunBrighterThanFull(): Boolean {
    val context = LocalContext.current.applicationContext
    val automatic = remember(context) { phoneUsesAutoBrightness(context) }
    var bright by remember { mutableStateOf(false) }
    if (!automatic) return false
    val sensors = remember(context) { context.getSystemService(SensorManager::class.java) }
    val listener = remember {
        object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val lux = event.values.firstOrNull() ?: return
                // Apart, so the screen doesn't flicker between the two around one value.
                if (!bright && lux > HAND_BACK_FROM_LUX) bright = true
                if (bright && lux < TAKE_BACK_BELOW_LUX) bright = false
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
    }
    SenseWhileStarted(
        key = sensors,
        onStart = {
            sensors?.getDefaultSensor(Sensor.TYPE_LIGHT)?.let {
                sensors.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL)
            }
        },
        onStop = { sensors?.unregisterListener(listener) },
    )
    return bright
}

private fun phoneUsesAutoBrightness(context: Context): Boolean = runCatching {
    Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE) ==
        Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
}.getOrDefault(false)

/** Direct sunlight; an overcast day is around 1,000 lux, full sun 30,000 and more. */
private const val HAND_BACK_FROM_LUX = 20_000f
private const val TAKE_BACK_BELOW_LUX = 12_000f
