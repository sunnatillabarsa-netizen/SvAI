package com.sv.edgeai

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceSpeaker(context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ready = false

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            tts?.setSpeechRate(1.05f)
            tts?.setPitch(0.95f)
            // Prefer Uzbek -> Russian -> default
            val uz = Locale("uz", "UZ")
            val ru = Locale("ru", "RU")
            val resUz = tts?.isLanguageAvailable(uz) ?: TextToSpeech.LANG_NOT_SUPPORTED
            when {
                resUz >= TextToSpeech.LANG_AVAILABLE -> tts?.language = uz
                (tts?.isLanguageAvailable(ru) ?: -1) >= TextToSpeech.LANG_AVAILABLE -> tts?.language = ru
                else -> tts?.language = Locale.getDefault()
            }
        }
    }

    fun speak(text: String) {
        if (!ready || text.isBlank()) return
        val clean = text
            .replace(Regex("[*_`#~]"), "")
            .replace(Regex("[\uD83C-\uDBFF\uDC00-\uDFFF]+"), "")
            .trim()
        if (clean.isEmpty()) return
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "jarvis_${System.currentTimeMillis()}")
    }

    fun stop() {
        tts?.stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
