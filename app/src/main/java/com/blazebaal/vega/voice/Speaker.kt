package com.blazebaal.vega.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Base64
import com.blazebaal.vega.Prefs
import com.blazebaal.vega.ai.GeminiApi
import com.blazebaal.vega.ai.GeminiException
import com.blazebaal.vega.ai.NetworkException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * La voce di Vega.
 * - Principale: le voci neurali di Gemini (molto più naturali), in streaming così inizia a parlare subito.
 * - Riserva: la sintesi vocale del telefono, se manca internet o finisce la quota gratuita.
 * Mentre parla abbassa la musica invece di metterla in pausa.
 */
class Speaker(context: Context, private val prefs: Prefs, private val api: GeminiApi) {
    private val appContext = context.applicationContext
    private val audio = appContext.getSystemService(AudioManager::class.java)

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attributes)
        .build()

    private val _level = MutableStateFlow(0f)
    /** Volume della voce mentre parla (fa muovere l'orb). */
    val level: StateFlow<Float> = _level

    private val _lastError = MutableStateFlow<String?>(null)
    /** Perché la voce Gemini non ha funzionato l'ultima volta (mostrato nelle impostazioni). */
    val lastError: StateFlow<String?> = _lastError

    private val _engineInUse = MutableStateFlow("")
    /** "Gemini · Achird" oppure "Voce del telefono": mostrato nelle impostazioni. */
    val engineInUse: StateFlow<String> = _engineInUse

    @Volatile private var stopRequested = false
    @Volatile private var speakingNow = false
    @Volatile private var lastSpokeAt = 0L

    /** true mentre parla e per [tailMs] dopo (l'eco nella stanza dura ancora un attimo). */
    fun isActive(tailMs: Long = 700): Boolean = speakingNow || System.currentTimeMillis() - lastSpokeAt < tailMs
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var geminiPausedUntil = 0L
    @Volatile private var legacyFormat = false

    // --- Voce di sistema (riserva) ---
    private val ttsReady = CompletableDeferred<Boolean>()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val tts = TextToSpeech(appContext) { status -> ttsReady.complete(status == TextToSpeech.SUCCESS) }
    @Volatile private var ttsConfigured = false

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

    suspend fun speak(text: String, voiceOverride: String? = null, phoneVoice: Boolean = false) {
        val clean = cleanForSpeech(text)
        if (clean.isEmpty()) return
        stopRequested = false
        speakingNow = true
        audio.requestAudioFocus(focusRequest)
        try {
            val useGemini = !phoneVoice && prefs.voiceEngine.value == Prefs.ENGINE_GEMINI &&
                api.hasKey() && (voiceOverride != null || System.currentTimeMillis() > geminiPausedUntil)
            val spoken = if (useGemini) {
                try {
                    speakGemini(clean, voiceOverride ?: prefs.geminiVoice.value)
                    _lastError.value = null
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Quota finita o problemi di rete: per un po' usa la voce del telefono, senza attese inutili.
                    _lastError.value = GeminiApi.technical(e)
                    val pauseMs = when {
                        e is GeminiException && (e.quota || e.badKey) -> 10 * 60_000L
                        e is NetworkException -> 2 * 60_000L
                        else -> 0L
                    }
                    geminiPausedUntil = System.currentTimeMillis() + pauseMs
                    false
                }
            } else false
            if (!spoken && !stopRequested) speakSystem(clean)
        } finally {
            speakingNow = false
            if (!stopRequested) lastSpokeAt = System.currentTimeMillis()
            _level.value = 0f
            audio.abandonAudioFocusRequest(focusRequest)
        }
    }

    fun stop() {
        stopRequested = true
        speakingNow = false
        lastSpokeAt = 0L
        activeTrack?.let { runCatching { it.pause(); it.flush() } }
        tts.stop()
        pending.values.forEach { it.complete(Unit) }
        pending.clear()
        _level.value = 0f
    }

    // ---------------- Gemini TTS ----------------

    private suspend fun speakGemini(text: String, voice: String) = withContext(Dispatchers.IO) {
        val scope = currentCoroutineContext()
        var track: AudioTrack? = null
        var framesWritten = 0L
        var sampleRate = 24_000
        try {
            GeminiApi.TTS_MODELS.let { models ->
                api.withFallback(models) { model ->
                    if (framesWritten > 0) return@withFallback // ha già iniziato a parlare: non ricominciare
                    val legacy = legacyFormat || model.contains("3.1")
                    try {
                        api.stream(model, ttsBody(text, voice, legacy), isCancelled = { stopRequested || !scope.isActive }) { chunk ->
                            val parts = chunk.optJSONArray("candidates")?.optJSONObject(0)
                                ?.optJSONObject("content")?.optJSONArray("parts") ?: return@stream
                            for (i in 0 until parts.length()) {
                                val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                                var bytes = Base64.decode(inline.optString("data"), Base64.DEFAULT)
                                var offset = 0
                                Wav.header(bytes)?.let { (dataStart, rate) ->
                                    offset = dataStart
                                    sampleRate = rate
                                } ?: run {
                                    Regex("rate=(\\d+)").find(inline.optString("mimeType"))?.let { sampleRate = it.groupValues[1].toInt() }
                                }
                                if (offset > 0) bytes = bytes.copyOfRange(offset, bytes.size)
                                if (stopRequested) return@stream
                                val t = track ?: createTrack(sampleRate).also {
                                    track = it
                                    activeTrack = it
                                    it.play()
                                    _engineInUse.value = "Gemini · $voice"
                                }
                                framesWritten += writeWithLevel(t, bytes)
                            }
                        }
                    } catch (e: GeminiException) {
                        // Il formato nuovo della voce non è accettato: riprova con quello classico.
                        if (e.code == 400 && !legacy && framesWritten == 0L) {
                            legacyFormat = true
                            api.stream(model, ttsBody(text, voice, true), isCancelled = { stopRequested }) { chunk ->
                                val parts = chunk.optJSONArray("candidates")?.optJSONObject(0)
                                    ?.optJSONObject("content")?.optJSONArray("parts") ?: return@stream
                                for (i in 0 until parts.length()) {
                                    val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                                    var bytes = Base64.decode(inline.optString("data"), Base64.DEFAULT)
                                    Wav.header(bytes)?.let { (dataStart, rate) ->
                                        sampleRate = rate
                                        bytes = bytes.copyOfRange(dataStart, bytes.size)
                                    }
                                    if (stopRequested) return@stream
                                    val t = track ?: createTrack(sampleRate).also {
                                        track = it
                                        activeTrack = it
                                        it.play()
                                        _engineInUse.value = "Gemini · $voice"
                                    }
                                    framesWritten += writeWithLevel(t, bytes)
                                }
                            }
                        } else throw e
                    }
                }
            }
            if (framesWritten == 0L) throw IllegalStateException("Nessun audio ricevuto")
            // Aspetta che finisca di suonare quello che è nel buffer.
            val t = track!!
            val deadline = System.currentTimeMillis() + framesWritten * 1000 / sampleRate + 1500
            while (!stopRequested && scope.isActive && t.playbackHeadPosition < framesWritten && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
        } finally {
            _level.value = 0f
            track?.let { runCatching { it.stop() }; it.release() }
            activeTrack = null
        }
    }

    private fun ttsBody(text: String, voice: String, legacy: Boolean): JSONObject {
        val style = prefs.voiceStyle.value.ifBlank { "naturale e amichevole" }
        val part = JSONObject()
        if (legacy) {
            part.put("text", "Leggi in italiano, con tono $style: $text")
        } else {
            part.put("text", text)
            part.put("speech_metadata", JSONObject().put("style", "in italiano, $style"))
        }
        val voiceConfig = if (legacy) {
            JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))
        } else {
            JSONObject().put("voice", voice)
        }
        return JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(part))))
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put("speechConfig", JSONObject().put("voiceConfig", voiceConfig)),
            )
    }

    private fun createTrack(rate: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(max(minBuf, rate / 4 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    /** Scrive l'audio a pezzetti da ~40 ms aggiornando il livello per l'animazione. Ritorna i frame scritti. */
    private fun writeWithLevel(track: AudioTrack, pcm: ByteArray): Long {
        val slice = 1920 // 40 ms a 24 kHz
        var pos = 0
        var frames = 0L
        while (pos < pcm.size - 1 && !stopRequested) {
            val len = minOf(slice, (pcm.size - pos) and 1.inv())
            if (len <= 0) break
            var sum = 0.0
            var i = pos
            while (i + 1 < pos + len) {
                val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toDouble()
                sum += s * s
                i += 2
            }
            val rms = sqrt(sum / (len / 2))
            val db = 20 * log10(max(rms, 1.0) / 32768.0)
            _level.value = ((db + 50) / 40).toFloat().coerceIn(0f, 1f)
            val written = track.write(pcm, pos, len)
            if (written <= 0) break
            pos += written
            frames += written / 2
        }
        return frames
    }

    // ---------------- Voce del telefono ----------------

    private suspend fun speakSystem(text: String) {
        if (!ttsReady.await()) return
        if (!ttsConfigured) {
            ttsConfigured = true
            tts.language = Locale.ITALIAN
            val best = runCatching {
                tts.voices
                    ?.filter { it.locale.language == "it" && !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                    ?.maxWithOrNull(compareBy<Voice> { it.quality }.thenBy { it.isNetworkConnectionRequired })
            }.getOrNull()
            if (best != null) tts.voice = best
        }
        tts.setSpeechRate(prefs.systemRate.value)
        _engineInUse.value = "Voce del telefono"
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        pending[id] = done
        try {
            tts.speak(text.take(3900), TextToSpeech.QUEUE_FLUSH, null, id)
            withTimeoutOrNull(text.length * 120L + 10_000L) { done.await() }
        } catch (e: CancellationException) {
            tts.stop()
            throw e
        } finally {
            pending.remove(id)
        }
    }

    private fun cleanForSpeech(text: String): String =
        text.replace(Regex("""\[(.*?)]\(.*?\)"""), "$1")
            .replace(Regex("[*_#`>|]"), "")
            .replace(Regex("""https?://\S+"""), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    companion object {
        /** Voci di Gemini con descrizione in italiano (le più adatte a un assistente in alto). */
        val VOICES = listOf(
            "Achird" to "Amichevole",
            "Kore" to "Decisa",
            "Aoede" to "Leggera",
            "Sulafat" to "Calda",
            "Puck" to "Allegra",
            "Charon" to "Informativa",
            "Zephyr" to "Luminosa",
            "Leda" to "Giovane",
            "Orus" to "Ferma",
            "Fenrir" to "Energica",
            "Callirrhoe" to "Rilassata",
            "Despina" to "Morbida",
            "Algieba" to "Vellutata",
            "Iapetus" to "Chiara",
            "Achernar" to "Soffice",
            "Vindemiatrix" to "Gentile",
            "Sadachbia" to "Vivace",
            "Gacrux" to "Matura",
            "Zubenelgenubi" to "Informale",
            "Enceladus" to "Sussurrata",
        )
    }
}
