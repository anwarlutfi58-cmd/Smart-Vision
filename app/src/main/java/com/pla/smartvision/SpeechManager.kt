package com.pla.smartvision

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Suara aplikasi berbahasa Indonesia. Ucapan biasa memotong ucapan
 * lama supaya hasil terbaru langsung terdengar. Ucapan penting
 * (foto tersimpan, galat) mengantre sesudah ucapan yang sedang
 * berjalan supaya tidak hilang tertimpa pesan berkala.
 *
 * Bila mesin suara gagal, [onUnavailable] dipanggil sekali supaya
 * layar dapat mengumumkan lewat pembaca layar; aplikasi tidak
 * diam tanpa penjelasan.
 */
class SpeechManager(
    context: Context,
    private val onUnavailable: (() -> Unit)? = null
) {
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var closed = false
    @Volatile private var failed = false
    private val pending = ArrayDeque<Pair<String, Boolean>>()

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            synchronized(this) {
                if (closed) return@synchronized
                if (status == TextToSpeech.SUCCESS) {
                    val res = tts?.setLanguage(Locale("id", "ID"))
                    if (res == TextToSpeech.LANG_MISSING_DATA ||
                        res == TextToSpeech.LANG_NOT_SUPPORTED
                    ) {
                        tts?.language = Locale.US
                    }
                    tts?.setSpeechRate(0.95f)
                    ready = true
                    val antre = pending.toList()
                    pending.clear()
                    antre.forEach { (teks, penting) -> ucap(teks, penting) }
                } else if (!failed) {
                    failed = true
                    pending.clear()
                    onUnavailable?.invoke()
                }
            }
        }
    }

    @Synchronized
    fun speak(text: String) = kirim(text, false)

    @Synchronized
    fun speakImportant(text: String) = kirim(text, true)

    private fun kirim(text: String, penting: Boolean) {
        if (closed || text.isBlank()) return
        if (!ready) {
            if (!failed) {
                // Simpan beberapa ucapan awal, bukan hanya yang
                // terakhir, supaya pengumuman versi/mode tidak
                // tertimpa hasil pertama.
                if (pending.size >= 4) pending.removeFirst()
                pending.addLast(text to penting)
            }
            return
        }
        ucap(text, penting)
    }

    private fun ucap(text: String, penting: Boolean) {
        val hasil = tts?.speak(
            text,
            if (penting) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH,
            null,
            "pla-${System.nanoTime()}"
        )
        if (hasil == TextToSpeech.ERROR && !failed) {
            failed = true
            onUnavailable?.invoke()
        }
    }

    @Synchronized
    fun shutdown() {
        closed = true
        ready = false
        pending.clear()
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
