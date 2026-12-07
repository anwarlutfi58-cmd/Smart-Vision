package com.pla.smartvision

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Wrapper TTS sederhana, default Bahasa Indonesia, fallback ke English
 * bila bahasa Indonesia tidak tersedia.
 */
class SpeechManager(context: Context) {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pendingText: String? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale("id", "ID"))
                if (res == TextToSpeech.LANG_MISSING_DATA ||
                    res == TextToSpeech.LANG_NOT_SUPPORTED
                ) {
                    tts?.language = Locale.US
                }
                tts?.setSpeechRate(0.95f)
                ready = true
                pendingText?.let { speak(it) }
                pendingText = null
            }
        }
    }

    @Synchronized
    fun speak(text: String) {
        if (!ready) {
            pendingText = text
            return
        }
        tts?.speak(
            text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "smartvision-${System.currentTimeMillis()}"
        )
    }

    @Synchronized
    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }
}