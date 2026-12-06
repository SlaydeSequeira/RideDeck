package com.example.myapplication.modules.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Speaks the turn instructions with the phone's own text-to-speech.
 *
 * While it talks it asks Android for "may duck" audio focus, which makes
 * Spotify lower its volume for a moment instead of pausing, and gives the
 * focus back as soon as the sentence is over.
 *
 * Use from the main thread.
 */
internal class VoiceGuide(context: Context) : AutoCloseable {

    private val appContext = context.applicationContext
    private val audio: AudioManager? = appContext.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    // Nothing to do when focus changes: a sentence that gets talked over is simply lost.
    private val focusListener = AudioManager.OnAudioFocusChangeListener { }
    private var focusRequest: AudioFocusRequest? = null
    private var holdingFocus = false

    private var engine: TextToSpeech? = null
    private var ready = false
    private var closed = false

    /** The speech engine's app to use; null for the phone's default. Set when the default has no English voice. */
    private var enginePackage: String? = null

    /** Speech engines found to have no English voice, so not to be tried again. */
    private val withoutEnglish = HashSet<String>()

    /** The newest sentence asked for while the speech engine was still starting. */
    private var waiting: String? = null
    private var sequence = 0
    private var lastUtterance: String? = null

    private val _available = MutableStateFlow(true)

    /** False once it is known that this phone has no working text-to-speech. */
    val available: StateFlow<Boolean> = _available.asStateFlow()

    /** While true nothing is spoken. Setting it stops a sentence in progress. */
    var muted = false
        set(value) {
            field = value
            if (value) hush()
        }

    /** Starts the speech engine if it isn't running yet, so the first instruction isn't late. */
    fun prepare() {
        if (engine != null || closed || !_available.value) return
        engine = try {
            // The engine may report back from inside its own constructor, before
            // `engine` is assigned; posting the answer avoids that trap.
            val listener = TextToSpeech.OnInitListener { status -> main.post { onEngineStarted(status) } }
            val chosen = enginePackage
            if (chosen == null) TextToSpeech(appContext, listener) else TextToSpeech(appContext, listener, chosen)
        } catch (_: Exception) {
            _available.value = false
            null
        }
    }

    /**
     * Speaks [text]. An [urgent] sentence interrupts whatever is being said;
     * others wait their turn.
     */
    fun say(text: String, urgent: Boolean) {
        if (muted || closed || text.isBlank() || !_available.value) return
        prepare()
        if (!ready) {
            waiting = text
            return
        }
        speak(text, urgent)
    }

    /** Stops talking at once. */
    fun hush() {
        waiting = null
        runCatching { engine?.stop() }
        releaseFocus()
    }

    override fun close() {
        closed = true
        hush()
        runCatching { engine?.shutdown() }
        engine = null
        ready = false
    }

    private fun onEngineStarted(status: Int) {
        val tts = engine ?: return
        if (closed) return
        if (status != TextToSpeech.SUCCESS) {
            giveUp()
            return
        }
        try {
            tts.setAudioAttributes(attributes)
            // The instructions are written in English, so look for an English voice first: the
            // rider's own when it is English (an Indian or British voice picked for the phone says
            // local street names the way riders there do), then the common ones.
            val own = listOfNotNull(runCatching { tts.defaultVoice?.locale }.getOrNull(), Locale.getDefault())
                .filter { it.language == "en" || it.language == "eng" }
            val english = (own + ENGLISH_VOICES).any { tts.setLanguage(it) >= TextToSpeech.LANG_AVAILABLE }
            if (!english) {
                // Some phones' own engine has only the phone's language, and would read "turn left
                // onto MG Road" in a Korean or Chinese voice. Another engine on the phone (usually
                // Google's) may have English; with none, better no voice than gibberish.
                tryAnotherEngine(tts)
                return
            }
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = finished(utteranceId)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
                override fun onError(utteranceId: String?, errorCode: Int) = finished(utteranceId)

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finished(utteranceId)
            })
        } catch (_: Exception) {
            giveUp()
            return
        }
        ready = true
        waiting?.let { text ->
            waiting = null
            if (!muted) speak(text, urgent = true)
        }
    }

    /** Swaps [tts], which has no English voice, for another speech engine on the phone, or gives up. */
    private fun tryAnotherEngine(tts: TextToSpeech) {
        (enginePackage ?: runCatching { tts.defaultEngine }.getOrNull())?.let { withoutEnglish += it }
        val next = runCatching { tts.engines.mapNotNull { it.name } }.getOrDefault(emptyList())
            .filter { it !in withoutEnglish }
            .sortedByDescending { it == GOOGLE_TTS }
            .firstOrNull()
        if (next == null) {
            giveUp()
            return
        }
        runCatching { tts.shutdown() }
        engine = null
        ready = false
        enginePackage = next
        // Any sentence waiting for the engine stays waiting for this one.
        prepare()
    }

    private fun giveUp() {
        runCatching { engine?.shutdown() }
        engine = null
        ready = false
        waiting = null
        _available.value = false
    }

    private fun speak(text: String, urgent: Boolean) {
        val tts = engine ?: return
        // No focus usually means a phone call is in progress: stay quiet.
        if (!takeFocus()) return
        val id = "nav-${++sequence}"
        val result = try {
            tts.speak(text, if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
        } catch (_: Exception) {
            TextToSpeech.ERROR
        }
        if (result == TextToSpeech.SUCCESS) {
            lastUtterance = id
            return
        }
        // Turned down: the speech engine has gone away. When its app is updated the connection
        // ends for good and Android never makes it again, so every later sentence would fail too
        // while the voice button still says it's on. The next sentence starts a new engine.
        runCatching { tts.shutdown() }
        engine = null
        ready = false
        releaseFocus()
    }

    /** Called by the speech engine on one of its own threads when a sentence ends, however it ends. */
    private fun finished(utteranceId: String?) {
        main.post {
            // Only the newest sentence ending means everything has been said.
            if (utteranceId == lastUtterance) releaseFocus()
        }
    }

    private fun takeFocus(): Boolean {
        if (holdingFocus) return true
        val manager = audio ?: return true // no audio service to ask: just speak
        val answer = try {
            if (Build.VERSION.SDK_INT >= 26) {
                val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
                    .also { focusRequest = it }
                manager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                manager.requestAudioFocus(
                    focusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                )
            }
        } catch (_: Exception) {
            AudioManager.AUDIOFOCUS_REQUEST_FAILED
        }
        holdingFocus = answer == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return holdingFocus
    }

    private fun releaseFocus() {
        if (!holdingFocus) return
        holdingFocus = false
        val manager = audio ?: return
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                focusRequest?.let { manager.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                manager.abandonAudioFocus(focusListener)
            }
        } catch (_: Exception) {
            // Nothing useful to do: the system drops the focus when the app goes away.
        }
    }

    private companion object {
        const val GOOGLE_TTS = "com.google.android.tts"

        val ENGLISH_VOICES = listOf(
            Locale.US,
            Locale.UK,
            Locale.forLanguageTag("en-IN"),
            Locale.ENGLISH,
        )
    }
}
