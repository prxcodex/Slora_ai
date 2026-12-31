package com.slora.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Explicit foreground opt-in. Android speech service availability varies. No background service. */
class WakeListener(private val context: Context, private val heard: () -> Unit, private val status: (String) -> Unit) : RecognitionListener {
    private var recognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var enabled = false
    fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { status("Speech recognition unavailable"); return }
        enabled = true
        if (recognizer == null) recognizer = SpeechRecognizer.createSpeechRecognizer(context).also { it.setRecognitionListener(this) }
        listen()
    }
    private fun listen() {
        if (!enabled) return
        try { recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")) } catch (_: Exception) { status("Wake recognition unavailable"); stop() }
    }
    private fun again() { if(enabled) handler.postDelayed({ listen() }, 700) }
    fun stop() { enabled = false; handler.removeCallbacksAndMessages(null); recognizer?.cancel(); recognizer?.destroy(); recognizer = null }
    override fun onReadyForSpeech(params: Bundle?) { status("Listening for Hey SLORA") }
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onError(error: Int) { if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS || error == SpeechRecognizer.ERROR_CLIENT) { status("Wake listener stopped: $error"); stop() } else again() }
    override fun onResults(results: Bundle?) {
        val phrases = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        val matched = phrases.any { it.lowercase().replace(Regex("[^a-z ]"), "").contains(Regex("hey\\s+(slora|slowra|slorra)")) }
        if (matched) { stop(); heard() } else again()
    }
    override fun onPartialResults(partialResults: Bundle?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
}
