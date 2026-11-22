package com.example.newmessage

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class TTSManager(private val context: Context, onInitSuccess: () -> Unit) {

    private var tts: TextToSpeech? = null
    private var isInitialized = false

    companion object {
        var isVoiceSessionActive = false
    }

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val locale = Locale("en", "IN")
                val result = tts?.setLanguage(locale)
                if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setSpeechRate(0.8f)

                    tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            context.sendBroadcast(android.content.Intent("com.example.APP_SPEECH_FINISHED").apply {
                                setPackage("com.example.interactive")
                            })
                        }
                        override fun onError(utteranceId: String?) {}
                    })
                    
                    isInitialized = true
                    onInitSuccess()
                }
            }
        }
    }

    fun speak(text: String) {
        android.util.Log.d("TTSManager", "speak() check: '$text', isVoiceSessionActive=$isVoiceSessionActive")
        if (isVoiceSessionActive) {
            android.util.Log.d("TTSManager", "CRITICAL: Redirecting '$text' to interACTIVE")
            context.sendBroadcast(android.content.Intent("com.example.READ_TEXT").apply {
                putExtra("TEXT", text)
                setPackage("com.example.interactive")
                addFlags(android.content.Intent.FLAG_RECEIVER_FOREGROUND)
            })
            return
        }
        if (isInitialized) {
            val formatted = formatText(text)
            tts?.speak(formatted, TextToSpeech.QUEUE_FLUSH, null, "message_utterance")
        }
    }

    fun speakQueue(text: String) {
        if (isVoiceSessionActive) {
            speak(text)
            return
        }
        if (isInitialized) {
            val formatted = formatText(text)
            tts?.speak(formatted, TextToSpeech.QUEUE_ADD, null, "message_utterance")
        }
    }

    fun speakSegments(segments: List<Pair<String, Boolean>>, queueMode: Int = TextToSpeech.QUEUE_FLUSH) {
        if (isVoiceSessionActive) {
            val combined = segments.joinToString(", ") { it.first }
            speak(combined)
            return
        }
        if (isInitialized) {
            val combined = segments.joinToString(", ") { (text, isNatural) ->
                if (isNatural) text else formatText(text)
            }
            tts?.speak(combined, queueMode, null, "message_utterance")
        }
    }

    private fun formatText(text: String): String {
        // Replace each digit with the digit followed by a space to force digit-by-digit reading
        // If the text is purely digits (like a phone number), ensure it's fully spelled
        return text.map { if (it.isDigit()) "$it " else it.toString() }.joinToString("").trim()
    }

    fun stop() {
        if (isInitialized) {
            tts?.stop()
        }
    }

    fun setSessionActive(active: Boolean) {
        isVoiceSessionActive = active
        if (active) stop()
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
    }
}
