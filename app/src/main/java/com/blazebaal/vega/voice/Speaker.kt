package com.blazebaal.vega.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Sintesi vocale. Mentre parla abbassa la musica (ducking) invece di metterla in pausa,
 * così con le cuffie senti il messaggio sopra la canzone.
 */
class Speaker(context: Context) {
    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    private val ready = CompletableDeferred<Boolean>()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    private val tts = TextToSpeech(appContext) { status ->
        ready.complete(status == TextToSpeech.SUCCESS)
    }

    @Volatile
    private var configured = false

    init {
        tts.setAudioAttributes(attributes)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finish(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finish(utteranceId)
            override fun onError(utteranceId: String?, errorCode: Int) = finish(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)
        })
    }

    private fun finish(id: String?) {
        if (id != null) pending.remove(id)?.complete(Unit)
    }

    suspend fun speak(text: String) {
        val clean = text.replace(Regex("[*_#`>]"), "").trim().take(3900)
        if (clean.isEmpty() || !ready.await()) return
        configure()

        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        pending[id] = done
        audio.requestAudioFocus(focusRequest)
        try {
            tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, id)
            withTimeoutOrNull(clean.length * 120L + 10_000L) { done.await() }
        } catch (e: CancellationException) {
            tts.stop()
            throw e
        } finally {
            pending.remove(id)
            audio.abandonAudioFocusRequest(focusRequest)
        }
    }

    fun stop() {
        tts.stop()
        pending.values.forEach { it.complete(Unit) }
        pending.clear()
    }

    /** Sceglie la voce italiana migliore installata (le voci "network" di Google sono le più naturali). */
    private fun configure() {
        if (configured) return
        configured = true
        tts.language = Locale.ITALIAN
        tts.setSpeechRate(1.05f)
        val best = runCatching {
            tts.voices
                ?.filter { it.locale.language == "it" && !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                ?.maxWithOrNull(compareBy<Voice> { it.quality }.thenBy { it.isNetworkConnectionRequired })
        }.getOrNull()
        if (best != null) tts.voice = best
    }
}
