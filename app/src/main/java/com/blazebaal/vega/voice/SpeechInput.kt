package com.blazebaal.vega.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Riconoscimento vocale con il motore di sistema (su Samsung/Android è quello di Google).
 * Un solo ascolto alla volta: la wake word e le domande si danno il turno.
 */
class SpeechInput(private val context: Context) {
    private val mutex = Mutex()
    private val main = Handler(Looper.getMainLooper())

    private val _partial = MutableStateFlow("")
    /** Quello che sta capendo mentre parli (per i sottotitoli dal vivo). */
    val partial: StateFlow<String> = _partial

    private val _level = MutableStateFlow(0f)
    /** Volume della voce 0..1, fa pulsare l'orb. */
    val level: StateFlow<Float> = _level

    @Volatile
    private var activeCancel: (() -> Unit)? = null

    /** Interrompe l'ascolto in corso (per esempio la wake word quando tocchi l'orb). */
    fun cancelCurrent() {
        activeCancel?.invoke()
    }

    suspend fun listen(
        silenceMs: Long = 1400,
        maxMs: Long = 15_000,
        preferOffline: Boolean = false,
    ): String? = mutex.withLock {
        withContext(Dispatchers.Main) {
            withTimeoutOrNull(maxMs) { recognizeOnce(silenceMs, preferOffline) }
        }
    }

    private suspend fun recognizeOnce(silenceMs: Long, preferOffline: Boolean): String? =
        suspendCancellableCoroutine { cont ->
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                cont.resume(null)
                return@suspendCancellableCoroutine
            }

            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            val closed = AtomicBoolean(false)

            fun close(result: String?) {
                if (!closed.compareAndSet(false, true)) return
                activeCancel = null
                _level.value = 0f
                _partial.value = ""
                main.post {
                    runCatching {
                        recognizer.cancel()
                        recognizer.destroy()
                    }
                }
                if (cont.isActive) cont.resume(result)
            }

            activeCancel = { main.post { close(null) } }
            cont.invokeOnCancellation { close(null) }

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    _level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onError(error: Int) = close(null)
                override fun onResults(results: Bundle?) {
                    close(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.let { _partial.value = it }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "it-IT")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, silenceMs)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOffline)
            }
            recognizer.startListening(intent)
        }
}
