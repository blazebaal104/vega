package com.blazebaal.vega.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import com.blazebaal.vega.Access
import com.blazebaal.vega.assistant.WakeWord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import org.vosk.Recognizer
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Una frase registrata: l'audio grezzo e il testo capito offline (usato come riserva). */
class Utterance(val pcm: ShortArray, val localText: String)

/**
 * Il "microfono" di Vega. Un solo flusso audio continuo, senza il riconoscitore di sistema
 * (era lui a fare quel bip-bip discendente ogni volta che si chiudeva).
 *
 * - In attesa: passa l'audio al modello offline per sentire "Ehi Vega".
 * - In registrazione: salva la frase, mostra i sottotitoli dal vivo e capisce da solo
 *   quando hai finito di parlare (pausa di silenzio).
 */
class VoiceEngine(
    private val context: Context,
    private val models: VoskModels,
    private val wakePhrase: () -> String,
    private val wakeAliases: () -> List<String>,
    private val wakeSensitivity: () -> Float,
    /** true mentre Vega sta parlando (e per un attimo dopo): in quel momento il microfono sentirebbe Vega stessa. */
    private val outputActive: () -> Boolean,
    /** Se in questo momento è permesso ascoltare la parola d'attivazione (schermo, blocco, cuffie). */
    private val wakeAllowed: () -> Boolean,
) {
    @Volatile private var allowedCache = true
    @Volatile private var allowedCheckedAt = 0L

    /** Controlla le condizioni al massimo una volta al secondo. */
    private fun wakeActive(): Boolean {
        if (!wakeEnabled) return false
        val now = System.currentTimeMillis()
        if (now - allowedCheckedAt > 1_000) {
            allowedCache = runCatching { wakeAllowed() }.getOrDefault(true)
            allowedCheckedAt = now
        }
        return allowedCache
    }

    /** Da chiamare quando cambia qualcosa (schermo acceso/spento, sblocco, cuffie, impostazioni). */
    fun refreshWake() {
        allowedCheckedAt = 0L
        _listeningForWake.value = wakeEnabled && wakeActive()
        ensureThread()
    }
    private val _wakeInfo = MutableStateFlow("")
    /** Stato del riconoscimento mirato della parola d'attivazione (mostrato nelle impostazioni). */
    val wakeInfo: StateFlow<String> = _wakeInfo


    private val _level = MutableStateFlow(0f)
    /** Volume del microfono 0..1, fa pulsare l'orb. */
    val level: StateFlow<Float> = _level

    private val _caption = MutableStateFlow("")
    /** Sottotitoli dal vivo mentre parli. */
    val caption: StateFlow<String> = _caption

    private val _wake = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val wakeEvents: SharedFlow<Unit> = _wake

    private val _listeningForWake = MutableStateFlow(false)
    val listeningForWake: StateFlow<Boolean> = _listeningForWake

    @Volatile
    private var wakeEnabled = false

    /** Testo dalla trascrizione in tempo reale: se c'è, sostituisce i sottotitoli offline. */
    @Volatile
    private var liveCaption: String? = null

    fun setLiveCaption(text: String) {
        if (text.isBlank()) return
        liveCaption = text
        _caption.value = text
    }

    private val lock = Any()
    private var thread: Thread? = null
    private var request: Request? = null

    // Pre-registrazione: gli ultimi 2 secondi, così "Ehi Vega che ore sono" detto tutto d'un fiato non perde parole.
    private val ring = ShortArray(RATE * 2)
    private var ringPos = 0
    private var ringFilled = 0

    private var noiseFloor = 150.0
    private var lastWakeAt = 0L

    private class Request(
        val preRollMs: Int,
        val maxMs: Int,
        val noSpeechMs: Int,
        val endPauseMs: Int,
        val onAudio: ((ShortArray, Int) -> Unit)?,
        /** Tieni premuto per parlare: finisce solo quando rilasci (niente rilevamento automatico). */
        @Volatile var manual: Boolean,
    ) {
        @Volatile var stopRequested = false
        val result = CompletableDeferred<Utterance?>()
        var data = ShortArray(RATE * 8)
        var size = 0
        var initialized = false
        var started = false
        var loudFrames = 0
        var silenceMs = 0
        var elapsedMs = 0
        var localEndpoint = false
        var lastPartialLength = 0
        var mutedMs = 0
        val finalText = StringBuilder()

        fun append(src: ShortArray, n: Int) {
            if (size + n > data.size) data = data.copyOf(max(data.size * 2, size + n))
            System.arraycopy(src, 0, data, size, n)
            size += n
        }
    }

    fun setWakeEnabled(enabled: Boolean) {
        wakeEnabled = enabled
        refreshWake()
    }

    /**
     * Registra una frase e ritorna quando hai finito di parlare.
     * @param preRollMs quanta audio "precedente" includere (dopo "Ehi Vega").
     * @return null se non hai detto niente o se è stata annullata.
     */
    suspend fun record(
        preRollMs: Int,
        endPauseMs: Int,
        maxMs: Int = 25_000,
        noSpeechMs: Int = 7_000,
        onAudio: ((ShortArray, Int) -> Unit)? = null,
        manual: Boolean = false,
    ): Utterance? {
        if (!Access.microphone(context)) return null
        liveCaption = null
        val req = Request(preRollMs, if (manual) 60_000 else maxMs, noSpeechMs, endPauseMs, onAudio, manual)
        synchronized(lock) {
            request?.result?.complete(null)
            request = req
            if (manual && pendingAction != 0 && System.currentTimeMillis() - pendingAt < 1_500) {
                if (pendingAction == 1) req.stopRequested = true else req.manual = false
            }
            pendingAction = 0
        }
        ensureThread()
        return try {
            req.result.await()
        } finally {
            synchronized(lock) { if (request === req) request = null }
            req.result.complete(null)
            liveCaption = null
            _caption.value = ""
        }
    }

    // Se rilasci prima che la registrazione sia davvero partita, l'azione viene applicata appena parte.
    @Volatile private var pendingAction = 0
    @Volatile private var pendingAt = 0L

    /** Hai rilasciato il pulsante: la frase finisce qui. */
    fun finishManual() {
        synchronized(lock) {
            val req = request
            if (req != null && req.manual) req.stopRequested = true else {
                pendingAction = 1
                pendingAt = System.currentTimeMillis()
            }
        }
    }

    /** Tocco breve invece di tenere premuto: da qui in poi capisce da solo quando hai finito. */
    fun switchToAuto() {
        synchronized(lock) {
            val req = request
            if (req != null && req.manual) req.manual = false else {
                pendingAction = 2
                pendingAt = System.currentTimeMillis()
            }
        }
    }

    fun cancelRecording() {
        synchronized(lock) {
            request?.result?.complete(null)
            request = null
        }
    }

    private fun ensureThread() {
        synchronized(lock) {
            if (thread != null) return
            if (!wakeActive() && request == null) return
            if (!Access.microphone(context)) return
            thread = Thread({ runLoop() }, "vega-audio").also { it.start() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun runLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, RATE),
            )
        } catch (t: Throwable) {
            null
        }
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            record?.release()
            synchronized(lock) {
                request?.result?.complete(null)
                request = null
                thread = null
            }
            return
        }
        val suppressor = if (NoiseSuppressor.isAvailable()) {
            runCatching { NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        // Guadagno automatico: alza la voce quando parli piano.
        val gain = if (AutomaticGainControl.isAvailable()) {
            runCatching { AutomaticGainControl.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        // Cancellazione dell'eco: toglie dal microfono la voce di Vega che esce dall'altoparlante.
        val echo = if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
            runCatching { android.media.audiofx.AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null

        var wakeRec: Recognizer? = null
        var capRec: Recognizer? = null
        var recModel: Any? = null
        val frame = ShortArray(FRAME)

        try {
            record.startRecording()
            while (true) {
                val n = record.read(frame, 0, FRAME)
                if (n <= 0) {
                    Thread.sleep(40)
                } else {
                    val rms = rms(frame, n)
                    _level.value = toLevel(rms)
                    pushRing(frame, n)

                    val model = models.model
                    val phraseNow = wakePhrase()
                    if (model !== recModel || phraseNow != grammarPhrase) {
                        if (model !== recModel) {
                            runCatching { wakeRec?.close() }
                            runCatching { capRec?.close() }
                            wakeRec = null
                            capRec = null
                        }
                        runCatching { grammarRec?.close() }
                        grammarRec = null
                        grammarTried = false
                        grammarPhrase = phraseNow
                        recModel = model
                    }

                    val req = synchronized(lock) { request }
                    if (outputActive() && req?.manual != true) {
                        // Vega sta parlando: ignora quello che sente, altrimenti si ascolterebbe da sola.
                        runCatching { wakeRec?.reset() }
                        runCatching { grammarRec?.reset() }
                        if (req != null) req.mutedMs += n * 1000 / RATE
                    } else if (req != null) {
                        if (model != null && capRec == null) capRec = runCatching { Recognizer(model, RATE.toFloat()) }.getOrNull()
                        handleRecording(req, frame, n, rms, capRec)
                    } else {
                        updateNoise(rms)
                        trackEnergy(rms)
                        if (wakeActive() && model != null) {
                            if (wakeRec == null) wakeRec = runCatching { Recognizer(model, RATE.toFloat()) }.getOrNull()
                            if (grammarRec == null && !grammarTried) {
                                grammarTried = true
                                grammarRec = buildGrammar(model)
                            }
                            wakeRec?.let { detectWake(it, frame, n) }
                            grammarRec?.let { detectGrammar(it, frame, n) }
                        }
                    }
                }
                synchronized(lock) {
                    if (!wakeActive() && request == null) {
                        // Niente da ascoltare: spegne il microfono (sparisce anche il pallino verde).
                        thread = null
                        _listeningForWake.value = false
                        return
                    }
                }
            }
        } catch (t: Throwable) {
            synchronized(lock) {
                request?.result?.complete(null)
                request = null
                thread = null
            }
        } finally {
            runCatching { record.stop() }
            record.release()
            suppressor?.release()
            gain?.release()
            echo?.release()
            runCatching { wakeRec?.close() }
            runCatching { capRec?.close() }
            runCatching { grammarRec?.close() }
            grammarRec = null
            grammarTried = false
            _level.value = 0f
        }
    }

    // Riconoscitore "mirato": conosce solo la frase d'attivazione (e "[unk]" per tutto il resto),
    // quindi non la confonde con parole più comuni. Scatta solo se è abbastanza sicuro.
    private var grammarRec: Recognizer? = null
    private var grammarPhrase: String? = null
    private var grammarTried = false
    private var grammarKeyword = "vega"

    private fun buildGrammar(model: org.vosk.Model): Recognizer? {
        val phrase = WakeWord.normalize(wakePhrase()).ifBlank { "ehi vega" }
        val keyword = phrase.split(" ").last()
        grammarKeyword = keyword
        val variants = linkedSetOf(phrase, keyword)
        if (keyword == "vega") variants += listOf("ehi vega", "hey vega", "ei vega", "e vega", "ok vega")
        val vocab = runCatching { models.vocabulary() }.getOrDefault(emptySet())
        val valid = if (vocab.isEmpty()) variants.toList() else variants.filter { v -> v.split(" ").all { it in vocab } }
        _wakeInfo.value = when {
            valid.isEmpty() -> "«$keyword» non è nel vocabolario offline: uso il riconoscimento libero e le varianti allenate."
            vocab.isEmpty() -> "Riconoscimento mirato attivo."
            else -> "Riconoscimento mirato attivo per: ${valid.joinToString(", ")}"
        }
        if (valid.isEmpty()) return null
        val grammar = org.json.JSONArray(valid + "[unk]").toString()
        return runCatching { Recognizer(model, RATE.toFloat(), grammar).apply { setWords(true) } }.getOrNull()
    }

    private fun detectGrammar(g: Recognizer, frame: ShortArray, n: Int) {
        if (!g.acceptWaveForm(frame, n)) return
        val res = runCatching { JSONObject(g.result) }.getOrNull() ?: return
        if (!res.optString("text").contains(grammarKeyword)) return
        val words = res.optJSONArray("result") ?: return
        if (words.length() == 0) return
        // La frase deve aprire il discorso: se prima c'erano altre parole stavi parlando d'altro.
        if (words.getJSONObject(0).optString("word") == "[unk]") return
        var sum = 0.0
        var count = 0
        for (i in 0 until words.length()) {
            val w = words.getJSONObject(i)
            if (w.optString("word") == "[unk]") continue
            sum += w.optDouble("conf", 0.0)
            count++
        }
        val confidence = if (count > 0) sum / count else 0.0
        // "vega" da sola è più facile da confondere: serve più sicurezza.
        val needed = if (count == 1) maxOf(wakeSensitivity().toDouble(), 0.88) else wakeSensitivity().toDouble()
        if (confidence >= needed) {
            grammarHitAt = System.currentTimeMillis()
            decideWake()
        }
    }

    // Due "orecchie" indipendenti: il riconoscitore libero e quello mirato devono essere d'accordo.
    private var freeHitAt = 0L
    private var strongFreeHitAt = 0L
    private var grammarHitAt = 0L
    private val keywordPattern = Regex("""\b(vega|vegas|wega|bega)\b""")

    private fun detectWake(r: Recognizer, frame: ShortArray, n: Int) {
        val isFinal = r.acceptWaveForm(frame, n)
        val text = if (isFinal) field(r.result, "text") else field(r.partialResult, "partial")
        if (text.isEmpty()) return
        val norm = WakeWord.normalize(text)
        val keyword = WakeWord.normalize(wakePhrase()).split(" ").lastOrNull().orEmpty()
        val now = System.currentTimeMillis()
        if (keywordPattern.containsMatchIn(norm) || (keyword.isNotEmpty() && norm.split(" ").contains(keyword))) freeHitAt = now
        if (WakeWord.detect(text, wakePhrase(), wakeAliases())) {
            freeHitAt = now
            strongFreeHitAt = now
            r.reset()
        }
        if (freeHitAt == now) decideWake()
        if (isFinal) r.reset()
    }

    /** Energia della voce negli ultimi 1,5 secondi: una frase detta vicino al telefono, non un rumore lontano. */
    private val recentRms = DoubleArray(30)
    private var recentIndex = 0

    private fun trackEnergy(rms: Double) {
        recentRms[recentIndex] = rms
        recentIndex = (recentIndex + 1) % recentRms.size
    }

    private fun decideWake() {
        val now = System.currentTimeMillis()
        val loudEnough = (recentRms.maxOrNull() ?: 0.0) > max(noiseFloor * 2.5, 300.0)
        if (!loudEnough) return
        val relaxed = wakeSensitivity() <= 0.56f
        val agree = grammarRec != null &&
            now - grammarHitAt < 2_500 && now - freeHitAt < 2_500
        val fire = when {
            agree -> true
            // Senza riconoscitore mirato (parola non nel vocabolario) basta la frase esatta all'inizio.
            grammarRec == null && now - strongFreeHitAt < 300 -> true
            // Sensibilità alta: basta uno dei due, purché sicuro.
            relaxed && (now - strongFreeHitAt < 300 || now - grammarHitAt < 300) -> true
            else -> false
        }
        if (fire) {
            grammarHitAt = 0
            freeHitAt = 0
            strongFreeHitAt = 0
            fireWake()
        }
    }

    private fun fireWake() {
        val now = System.currentTimeMillis()
        if (now - lastWakeAt > 2000) {
            lastWakeAt = now
            runCatching { grammarRec?.reset() }
            _wake.tryEmit(Unit)
        }
    }

    private fun handleRecording(req: Request, frame: ShortArray, n: Int, rms: Double, cap: Recognizer?) {
        if (!req.initialized) {
            req.initialized = true
            cap?.reset()
            if (req.preRollMs > 0) {
                val pre = ringTail(RATE * req.preRollMs / 1000)
                req.append(pre, pre.size)
                runCatching { req.onAudio?.invoke(pre, pre.size) }
            }
        }
        req.append(frame, n)
        runCatching { req.onAudio?.invoke(frame, n) }
        req.elapsedMs += n * 1000 / RATE

        var heardWords = false
        if (cap != null) {
            if (cap.acceptWaveForm(frame, n)) {
                val t = field(cap.result, "text")
                if (t.isNotBlank()) {
                    req.finalText.append(t).append(' ')
                    req.localEndpoint = true
                }
                _caption.value = liveCaption ?: req.finalText.toString().trim()
            } else {
                val partial = field(cap.partialResult, "partial")
                // Parole nuove contano come voce solo se c'è anche un po' di volume (non rumore di fondo).
                if (partial.length > req.lastPartialLength && rms > noiseFloor * 1.5) heardWords = true
                req.lastPartialLength = partial.length
                _caption.value = liveCaption ?: (req.finalText.toString() + partial).trim()
            }
        }

        // Rilevamento voce: soglia adattiva sul rumore di fondo, abbastanza bassa da sentire anche chi parla piano.
        // Conta come voce anche quando il riconoscitore offline sta capendo nuove parole.
        val threshold = speechThreshold()
        if (rms > threshold || heardWords) {
            req.loudFrames++
            req.silenceMs = 0
            req.localEndpoint = false
            // Inizio voce: almeno 200 ms di suono sopra la soglia (un rumore secco non basta).
            if (req.loudFrames >= 4 || (heardWords && req.loudFrames >= 2)) req.started = true
        } else {
            req.loudFrames = 0
            if (req.started) req.silenceMs += n * 1000 / RATE else updateNoise(rms)
        }

        if (req.manual) {
            if (req.stopRequested || req.elapsedMs >= req.maxMs) {
                val text = (req.finalText.toString() + field(cap?.finalResult, "text")).trim()
                complete(req, if (req.size > RATE / 3) Utterance(req.data.copyOf(req.size), text) else null)
            }
            return
        }
        val finished = when {
            req.started && req.silenceMs >= req.endPauseMs -> true
            req.started && req.localEndpoint && req.silenceMs >= 450 -> true
            req.elapsedMs >= req.maxMs -> true
            else -> false
        }
        if (finished) {
            val text = (req.finalText.toString() + field(cap?.finalResult, "text")).trim()
            complete(req, Utterance(req.data.copyOf(req.size), text))
        } else if (!req.started && req.elapsedMs >= req.noSpeechMs + req.mutedMs) {
            complete(req, null)
        }
    }

    private fun complete(req: Request, result: Utterance?) {
        synchronized(lock) { if (request === req) request = null }
        req.result.complete(result)
    }

    private fun pushRing(frame: ShortArray, n: Int) {
        for (i in 0 until n) {
            ring[ringPos] = frame[i]
            ringPos = (ringPos + 1) % ring.size
        }
        ringFilled = minOf(ring.size, ringFilled + n)
    }

    private fun ringTail(samples: Int): ShortArray {
        val count = minOf(samples, ringFilled)
        val out = ShortArray(count)
        var idx = (ringPos - count + ring.size) % ring.size
        for (i in 0 until count) {
            out[i] = ring[idx]
            idx = (idx + 1) % ring.size
        }
        return out
    }

    private fun speechThreshold(): Double = max(noiseFloor * 2.2, 160.0)

    /** Aggiorna il rumore di fondo solo con l'audio che NON è voce, così parlare non alza la soglia. */
    private fun updateNoise(rms: Double) {
        if (rms > speechThreshold()) return
        noiseFloor = (noiseFloor * 0.97 + rms * 0.03).coerceIn(40.0, 2500.0)
    }

    private fun rms(frame: ShortArray, n: Int): Double {
        var sum = 0.0
        for (i in 0 until n) {
            val v = frame[i].toDouble()
            sum += v * v
        }
        return sqrt(sum / n)
    }

    private fun toLevel(rms: Double): Float {
        val db = 20 * log10(max(rms, 1.0) / 32768.0) // -90..0
        return ((db + 55) / 45).toFloat().coerceIn(0f, 1f)
    }

    private fun field(json: String?, key: String): String =
        if (json.isNullOrBlank()) "" else runCatching { JSONObject(json).optString(key) }.getOrDefault("").trim()

    companion object {
        const val RATE = 16_000
        private const val FRAME = 800 // 50 ms
    }
}
