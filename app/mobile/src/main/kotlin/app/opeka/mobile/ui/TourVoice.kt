package app.opeka.mobile.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Reads the tour aloud (UI-18). */
interface TourVoice {
    /** Until it has said [text]. False if this device has no voice. */
    suspend fun say(text: String): Boolean
    fun hush()
    fun close()
}

/** A test has none. */
val LocalTourVoice = staticCompositionLocalOf<(Context) -> TourVoice> { ::AndroidVoice }

/** The voice that comes with Android. It works without a network, and nothing of mine goes through it: only the texts of the tour. */
class AndroidVoice(context: Context) : TourVoice {
    private val ready = CompletableDeferred<Boolean>()
    private val audio = context.getSystemService(AudioManager::class.java)
    private var saying: CompletableDeferred<Unit>? = null
    private val sound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    /** Music gets quieter meanwhile. */
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(sound).build()
    private val speech = TextToSpeech(context.applicationContext) { status -> ready.complete(status == TextToSpeech.SUCCESS) }

    override suspend fun say(text: String): Boolean {
        if (withTimeoutOrNull(START_MS) { ready.await() } != true || !hasLanguage) return false
        val end = CompletableDeferred<Unit>()
        saying = end
        audio.requestAudioFocus(focus)
        try {
            if (speech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "tour") != TextToSpeech.SUCCESS) return false
            // Should the engine never say that it is done.
            withTimeoutOrNull(MOST_MS) { end.await() }
            return true
        } finally {
            audio.abandonAudioFocusRequest(focus)
        }
    }

    private val hasLanguage: Boolean by lazy {
        speech.setAudioAttributes(sound)
        speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = finish()
            @Deprecated("Android still asks for it")
            override fun onError(utteranceId: String?) = finish()
            override fun onStop(utteranceId: String?, interrupted: Boolean) = Unit
        })
        speech.setLanguage(Locale.US) >= TextToSpeech.LANG_AVAILABLE
    }

    private fun finish() {
        saying?.complete(Unit)
    }

    override fun hush() {
        speech.stop()
    }

    override fun close() {
        speech.stop()
        speech.shutdown()
    }

    private companion object {
        const val START_MS = 4_000L
        const val MOST_MS = 60_000L
    }
}
