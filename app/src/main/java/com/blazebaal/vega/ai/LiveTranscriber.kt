package com.blazebaal.vega.ai

import android.content.Context
import android.net.ConnectivityManager
import android.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Trascrizione in tempo reale con il modello dedicato di Google (gemini-3.5-transcribe-live):
 * l'audio parte mentre parli e le parole tornano subito indietro, come la dettatura dei grandi assistenti.
 *
 * Uso: start() → send() per ogni pezzo di audio → finish() quando hai smesso di parlare.
 * Se qualcosa va storto finish() restituisce null e Vega usa la trascrizione normale.
 */
class LiveTranscriber(
    context: Context,
    private val apiKey: String,
    private val vocabulary: List<String>,
    private val onText: (String) -> Unit,
) : WebSocketListener() {

    private val client: OkHttpClient
    private var socket: WebSocket? = null

    private val lock = Any()
    private val pending = ArrayList<String>()
    @Volatile private var ready = false
    @Volatile private var failed = false
    @Volatile private var ended = false

    private val chunk = ByteArray(CHUNK_BYTES)
    private var chunkSize = 0

    private val finals = StringBuilder()
    @Volatile private var interim = ""
    @Volatile private var lastEventAt = 0L
    private val done = CompletableDeferred<Unit>()

    init {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork
        val builder = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
        if (network != null) {
            builder.socketFactory(network.socketFactory)
            builder.dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = network.getAllByName(hostname).toList()
            })
        }
        client = builder.build()
    }

    fun start() {
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=" +
            URLEncoder.encode(apiKey.trim(), "UTF-8")
        socket = client.newWebSocket(Request.Builder().url(url).build(), this)
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        val transcription = JSONObject()
            .put("languageCodes", JSONArray().put("it-IT"))
            .put("mode", "SMART")
        if (vocabulary.isNotEmpty()) transcription.put("customVocabulary", JSONArray(vocabulary.take(150)))
        val setup = JSONObject().put(
            "setup",
            JSONObject()
                .put("model", "models/$MODEL")
                .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("TEXT")))
                .put("inputAudioTranscription", transcription),
        )
        webSocket.send(setup.toString())
    }

    override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())

    private fun handle(raw: String) {
        val msg = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (msg.has("setupComplete")) {
            val toSend = synchronized(lock) {
                ready = true
                ArrayList(pending).also { pending.clear() }
            }
            toSend.forEach { socket?.send(it) }
            if (ended) socket?.send(END_MESSAGE)
        }
        val content = msg.optJSONObject("serverContent") ?: return
        content.optJSONObject("interimInputTranscription")?.optString("text")?.let {
            interim = it
            lastEventAt = System.currentTimeMillis()
        }
        content.optJSONObject("inputTranscription")?.optString("text")?.let { piece ->
            if (piece.isNotBlank()) {
                synchronized(finals) {
                    if (finals.isNotEmpty() && !finals.endsWith(" ") && !piece.startsWith(" ")) finals.append(' ')
                    finals.append(piece)
                }
                interim = ""
                lastEventAt = System.currentTimeMillis()
            }
        }
        onText(currentText())
        if (ended && (content.optBoolean("turnComplete") || content.has("inputTranscription"))) done.complete(Unit)
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        failed = true
        done.complete(Unit)
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        if (code != 1000) failed = true
        done.complete(Unit)
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        if (code != 1000) failed = true
        done.complete(Unit)
    }

    fun currentText(): String = synchronized(finals) { (finals.toString() + " " + interim).trim() }

    /** Riceve l'audio dal microfono (16 kHz, 16 bit) e lo spedisce a pezzi da 100 ms. */
    fun send(frame: ShortArray, n: Int) {
        if (failed || ended) return
        for (i in 0 until n) {
            val s = frame[i].toInt()
            chunk[chunkSize++] = (s and 0xFF).toByte()
            chunk[chunkSize++] = ((s shr 8) and 0xFF).toByte()
            if (chunkSize == CHUNK_BYTES) flushChunk()
        }
    }

    private fun flushChunk() {
        if (chunkSize == 0) return
        val data = Base64.encodeToString(chunk, 0, chunkSize, Base64.NO_WRAP)
        chunkSize = 0
        val message = JSONObject().put(
            "realtimeInput",
            JSONObject().put("audio", JSONObject().put("data", data).put("mimeType", "audio/pcm;rate=16000")),
        ).toString()
        val sendNow = synchronized(lock) {
            if (ready) true else {
                if (pending.size < 400) pending.add(message)
                false
            }
        }
        if (sendNow) socket?.send(message)
    }

    /** Hai finito di parlare: aspetta il testo definitivo (al massimo [timeoutMs]) e chiude. */
    suspend fun finish(timeoutMs: Long = 1_400): String? {
        flushChunk()
        ended = true
        if (ready) socket?.send(END_MESSAGE)
        if (!failed) {
            // Se il testo definitivo è già arrivato basta un attimo; altrimenti aspetta un po' di più.
            val alreadyFinal = synchronized(finals) { finals.isNotEmpty() } && interim.isBlank()
            withTimeoutOrNull(if (alreadyFinal) 350 else timeoutMs) { done.await() }
        }
        socket?.close(1000, null)
        client.dispatcher.executorService.shutdown()
        if (failed && finals.isEmpty()) return null
        return currentText().ifBlank { null }
    }

    fun cancel() {
        failed = true
        socket?.cancel()
        client.dispatcher.executorService.shutdown()
    }

    val isFailed: Boolean get() = failed

    companion object {
        const val MODEL = "gemini-3.5-transcribe-live"
        private const val CHUNK_BYTES = 3_200 // 100 ms a 16 kHz
        private const val END_MESSAGE = "{\"realtimeInput\":{\"audioStreamEnd\":true}}"
    }
}
