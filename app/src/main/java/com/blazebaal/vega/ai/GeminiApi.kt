package com.blazebaal.vega.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** Errore restituito da Gemini, con il codice HTTP per decidere se riprovare o cambiare modello. */
class GeminiException(val code: Int, val status: String, message: String) : IOException(message) {
    /** Sovraccarico o errore temporaneo: ha senso riprovare. */
    val transient: Boolean get() = code == 500 || code == 502 || code == 503 || code == 504
    /** Quota finita per questo modello: si passa al modello successivo. */
    val quota: Boolean get() = code == 429
    /** Modello inesistente o non disponibile per questa chiave. */
    val modelUnavailable: Boolean get() = code == 404 || (code == 400 && message.contains("model", ignoreCase = true) && message.contains("not", ignoreCase = true))
    val badKey: Boolean get() = code == 401 || code == 403 || message.contains("API key", ignoreCase = true) || status == "UNAUTHENTICATED"
}

/**
 * Accesso REST all'API Gemini.
 *
 * Il problema di prima (errore 503 "high demand") nasceva dall'usare un solo modello:
 * ora ogni richiesta prova una catena di modelli, riprovando quelli sovraccarichi.
 */
class GeminiApi(private val key: () -> String) {

    fun hasKey(): Boolean = key().isNotBlank()

    /** Chiamata normale (bloccante: va usata su Dispatchers.IO). */
    fun generate(model: String, body: JSONObject, timeoutMs: Int = 60_000): JSONObject {
        val conn = open("$BASE/models/$model:generateContent", timeoutMs)
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) throw errorFrom(code, conn)
            val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return JSONObject(raw)
        } finally {
            conn.disconnect()
        }
    }

    /** Chiamata in streaming (Server-Sent Events): [onChunk] riceve ogni pezzo appena arriva. */
    fun stream(model: String, body: JSONObject, isCancelled: () -> Boolean, onChunk: (JSONObject) -> Unit) {
        val conn = open("$BASE/models/$model:streamGenerateContent?alt=sse", 60_000)
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) throw errorFrom(code, conn)
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (!isCancelled()) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val payload = line.removePrefix("data:").trim()
                    if (payload.isEmpty()) continue
                    onChunk(JSONObject(payload))
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Prova i modelli in ordine. Su sovraccarico (5xx) riprova lo stesso modello una volta,
     * su quota finita (429) o modello inesistente passa subito al successivo.
     * Restituisce il risultato e il modello che ha risposto.
     */
    suspend fun <T> withFallback(models: List<String>, block: suspend (model: String) -> T): Pair<T, String> {
        if (!hasKey()) throw GeminiException(401, "NO_KEY", "Manca la chiave Gemini")
        var last: Exception? = null
        for (model in models) {
            for (attempt in 0..1) {
                try {
                    return block(model) to model
                } catch (e: CancellationException) {
                    throw e
                } catch (e: GeminiException) {
                    last = e
                    when {
                        e.badKey -> throw e
                        e.quota || e.modelUnavailable -> break
                        e.transient -> delay(700L + attempt * 900L)
                        else -> throw e
                    }
                } catch (e: IOException) {
                    last = e
                    if (e is UnknownHostException) throw e
                    delay(500)
                }
            }
        }
        throw last ?: IOException("Nessun modello disponibile")
    }

    private fun open(url: String, timeoutMs: Int): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = timeoutMs
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", key().trim())
        }

    private fun errorFrom(code: Int, conn: HttpURLConnection): GeminiException {
        val raw = runCatching { conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } }.getOrNull().orEmpty()
        val error = runCatching { JSONObject(raw).getJSONObject("error") }.getOrNull()
        val message = error?.optString("message").orEmpty().ifBlank { raw.take(300) }
        val status = error?.optString("status").orEmpty()
        return GeminiException(code, status, message)
    }

    companion object {
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta"

        /** Catena per la conversazione: dal più bravo al più leggero. */
        val CHAT_MODELS = listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite")

        /** Catena per trascrivere l'audio: prima i modelli veloci. */
        val TRANSCRIBE_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash")

        val TTS_MODELS = listOf("gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts", "gemini-3.1-flash-tts-preview")

        /** Modelli selezionabili nelle impostazioni. */
        val SELECTABLE = listOf(
            "auto" to "Automatico (consigliato)",
            "gemini-3.8-flash" to "Gemini 3.8 Flash",
            "gemini-3.6-flash" to "Gemini 3.6 Flash",
            "gemini-3.5-flash-lite" to "Gemini 3.5 Flash-Lite (più veloce)",
            "gemini-4-argon" to "Gemini 4 Argon (il più intelligente, se disponibile)",
        )

        /** Messaggio comprensibile (e pronunciabile) per l'utente. */
        fun friendly(e: Throwable): String = when {
            e is GeminiException && e.status == "NO_KEY" ->
                "Mi manca la chiave Gemini. Aprimi le impostazioni e incollala lì."
            e is GeminiException && e.badKey ->
                "La chiave Gemini non funziona. Controlla di averla copiata tutta nelle impostazioni."
            e is GeminiException && e.quota ->
                "Ho finito le richieste gratuite di Gemini per adesso. Riprova tra un minuto."
            e is GeminiException && e.transient ->
                "I server di Gemini sono pieni in questo momento. Riprova tra poco."
            e is UnknownHostException -> "Non sono connessa a internet."
            e is SocketTimeoutException -> "Gemini ci sta mettendo troppo a rispondere. Riprova."
            else -> "Qualcosa è andato storto: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
