package au.taximeter.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Speaks short messages to the driver with the phone's text-to-speech engine, in Australian English
 * where the engine has it. Uses the on-device voice, so it works without mobile data. Messages sent
 * before the engine is ready are held and spoken once it is. If the device has no text-to-speech,
 * messages are dropped and the meter carries on silently.
 */
class VoiceAnnouncer(context: Context) {
    private val pending = mutableListOf<String>()
    private var ready = false
    private var failed = false
    private var nextId = 0

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) onReady() else failed = true
    }

    private fun onReady() {
        val australian = Locale("en", "AU")
        val result = tts.setLanguage(australian)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale.getDefault())
        }
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        ready = true
        pending.forEach(::speakNow)
        pending.clear()
    }

    /** Queues [text] after anything already being said. */
    fun say(text: String) {
        when {
            failed -> Unit
            ready -> speakNow(text)
            else -> pending += text
        }
    }

    private fun speakNow(text: String) {
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, "announcement-${nextId++}")
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
