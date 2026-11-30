package com.blazebaal.vega.ai

import android.content.Context
import android.net.ConnectivityManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Errore restituito da Gemini, con il codice HTTP per decidere se riprovare o cambiare modello. */
class GeminiException(val code: Int, val status: String, val detail: String) : IOException(detail) {
    val badKey: Boolean
        get() = code == 401 || status == "UNAUTHENTICATED" ||
            detail.contains("API key", ignoreCase = true) || detail.contains("API_KEY", ignoreCase = true)

    /** Sovraccarico o errore temporaneo: ha senso riprovare. */
    val transient: Boolean get() = code == 500 || code == 502 || code == 503 || code == 504

    /** Quota finita per questo modello: si passa al successivo. */
    val quota: Boolean get() = code == 429

    /** Modello inesistente, non disponibile per il piano gratuito o che non accetta un'opzione. */
    val modelUnavailable: Boolean get() = !badKey && (code == 404 || code == 403 || code == 400)
}

/** Problema di connessione (nessuna rete, DNS, connessione rifiutata): inutile provare altri modelli. */
class NetworkException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Accesso REST all'API Gemini.
 * - Ogni richiesta prova una catena di modelli (sovraccarico, quota, modello non disponibile → il successivo).
 * - I problemi di rete invece falliscono subito, senza minuti di tentativi inutili.
 */
class GeminiApi(private val context: Context, private val key: () -> String) {

    private val _lastError = MutableStateFlow<String?>(null)
    /** Ultimo errore tecnico (per la diagnostica). */
    val lastError: StateFlow<String?> = _lastError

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
        } catch (e: IOException) {
            throw classify(e)
        } finally {
            conn.disconnect()
        }
    }

    /** Chiamata in streaming (Server-Sent Events): [onChunk] riceve ogni pezzo appena arriva. */
    fun stream(model: String, body: JSONObject, isCancelled: () -> Boolean, timeoutMs: Int = 10_000, onChunk: (JSONObject) -> Unit) {
        val conn = open("$BASE/models/$model:streamGenerateContent?alt=sse", timeoutMs)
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
        } catch (e: IOException) {
            throw classify(e)
        } finally {
            conn.disconnect()
        }
    }

    /** Modelli "in pausa" dopo un errore (sovraccarico, quota): saltati per un po' invece di riprovarli ogni volta. */
    private val cooldown = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val quotaUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val _usage = MutableStateFlow<Map<String, Int>>(emptyMap())
    /** Richieste fatte oggi (ora del Pacifico, come conta Google) per modello. */
    val usage: StateFlow<Map<String, Int>> = _usage
    private var usageDay = ""

    private fun countRequest(model: String) {
        val day = java.time.LocalDate.now(PACIFIC).toString()
        synchronized(this) {
            if (day != usageDay) {
                usageDay = day
                _usage.value = emptyMap()
            }
            _usage.value = _usage.value + (model to ((_usage.value[model] ?: 0) + 1))
        }
    }

    /** Fino a quando un modello ha la quota esaurita (null se è disponibile). */
    fun quotaResetAt(model: String): Long? = quotaUntil[model]?.takeIf { it > System.currentTimeMillis() }

    /** Quando la quota finisce, Google dice quanto aspettare; se è quella giornaliera si resetta a mezzanotte del Pacifico. */
    private fun quotaPause(e: GeminiException): Long {
        Regex("""retry in ([0-9.]+)s""", RegexOption.IGNORE_CASE).find(e.detail)?.let {
            return (it.groupValues[1].toDouble() * 1000).toLong().coerceIn(5_000, 24 * 3_600_000L)
        }
        val daily = e.detail.contains("PerDay", true) || e.detail.contains("per day", true) || e.detail.contains("free_tier_requests", true)
        return if (daily) nextPacificMidnight() - System.currentTimeMillis() else 60_000L
    }

    /**
     * Prova i modelli in ordine e restituisce il risultato insieme al modello che ha risposto.
     * - Se un modello è pieno passa SUBITO al successivo e lo salta per qualche minuto.
     * - Se tutti hanno finito la quota non fa nessuna richiesta (non spreca tempo né tentativi).
     * [trace] raccoglie cosa è successo (mostrato sotto la risposta).
     */
    suspend fun <T> withFallback(
        models: List<String>,
        trace: MutableList<String>? = null,
        block: suspend (model: String) -> T,
    ): Pair<T, String> {
        if (!hasKey()) throw GeminiException(401, "NO_KEY", "Manca la chiave Gemini")
        val now = System.currentTimeMillis()
        val notExhausted = models.filter { (quotaUntil[it] ?: 0L) < now }
        if (notExhausted.isEmpty()) {
            val reset = models.mapNotNull { quotaUntil[it] }.minOrNull() ?: now
            throw GeminiException(429, "QUOTA_EXHAUSTED", "Quota gratuita finita fino alle ${hhmm(reset)}")
        }
        val available = notExhausted.filter { (cooldown[it] ?: 0L) < now }.ifEmpty { notExhausted }
        var last: Exception? = null
        for ((index, model) in available.withIndex()) {
            val isLast = index == available.lastIndex
            for (attempt in 0..1) {
                val started = System.currentTimeMillis()
                try {
                    countRequest(model)
                    val result = block(model)
                    _lastError.value = null
                    cooldown.remove(model)
                    return result to model
                } catch (e: CancellationException) {
                    throw e
                } catch (e: GeminiException) {
                    last = e
                    val ms = System.currentTimeMillis() - started
                    _lastError.value = "$model → HTTP ${e.code} ${e.status}: ${e.detail.take(200)}"
                    when {
                        e.badKey -> throw e
                        e.quota -> {
                            val until = System.currentTimeMillis() + quotaPause(e)
                            quotaUntil[model] = until
                            trace?.add("${shortName(model)}: quota finita fino alle ${hhmm(until)}")
                            break
                        }
                        e.modelUnavailable -> { pause(model, 60 * 60_000L); trace?.add("${shortName(model)}: non disponibile"); break }
                        e.transient -> {
                            pause(model, 3 * 60_000L)
                            trace?.add("${shortName(model)}: pieno (${ms / 100 / 10.0} s)")
                            if (!isLast || attempt == 1) break
                            delay(800)
                        }
                        else -> throw e
                    }
                } catch (e: NetworkException) {
                    _lastError.value = "$model → rete: ${e.message}"
                    if (attempt == 0) delay(500) else throw e
                } catch (e: java.net.SocketTimeoutException) {
                    last = e
                    pause(model, 3 * 60_000L)
                    trace?.add("${shortName(model)}: troppo lento")
                    break
                } catch (e: IOException) {
                    last = e
                    _lastError.value = "$model → ${e.javaClass.simpleName}: ${e.message}"
                    break
                }
            }
        }
        throw last ?: IOException("Nessun modello disponibile")
    }

    private fun pause(model: String, ms: Long) {
        cooldown[model] = System.currentTimeMillis() + ms
    }

    private fun open(url: String, timeoutMs: Int): HttpURLConnection {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val network = cm.activeNetwork ?: throw NetworkException("nessuna rete attiva")
        // Apre la connessione esplicitamente sulla rete attiva del telefono.
        val conn = network.openConnection(URL(url)) as HttpURLConnection
        return conn.apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = timeoutMs
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", key().trim())
        }
    }

    private fun classify(e: IOException): IOException = when (e) {
        is GeminiException, is NetworkException -> e
        is UnknownHostException -> NetworkException("impossibile trovare il server di Google (DNS): ${e.message}", e)
        is ConnectException, is NoRouteToHostException -> NetworkException("connessione rifiutata: ${e.message}", e)
        is SSLException -> NetworkException("errore di sicurezza della connessione: ${e.message}", e)
        else -> e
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

        /**
         * Modelli per livello di difficoltà. Nel piano gratuito i Flash-Lite hanno molte più richieste al giorno
         * dei Flash "grandi", quindi vengono prima; 3.8 Flash si usa per le cose complesse.
         */
        val LIGHT_MODELS = listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemini-3.6-flash")
        val CHAT_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash")
        val DEEP_MODELS = listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite")

        val TRANSCRIBE_MODELS = listOf("gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.6-flash")
        val TTS_MODELS = listOf("gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts", "gemini-3.1-flash-tts-preview")

        val ALL_MODELS = listOf(
            "gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash",
            "gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts",
        )

        private val PACIFIC: java.time.ZoneId = java.time.ZoneId.of("America/Los_Angeles")

        /** Le quote giornaliere gratuite ripartono a mezzanotte del Pacifico (le 9 di mattina in Italia). */
        fun nextPacificMidnight(): Long =
            java.time.ZonedDateTime.now(PACIFIC).toLocalDate().plusDays(1).atStartOfDay(PACIFIC).toInstant().toEpochMilli()

        fun hhmm(millis: Long): String =
            java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()))

        /** Modelli selezionabili nelle impostazioni. */
        val SELECTABLE = listOf(
            "auto" to "Automatico: sceglie in base alla richiesta (consigliato)",
            "gemini-3.1-flash-lite" to "Sempre 3.1 Flash-Lite (più richieste gratuite)",
            "gemini-3.5-flash-lite" to "Sempre 3.5 Flash-Lite",
            "gemini-3.8-flash" to "Sempre 3.8 Flash (più bravo, poche richieste gratuite)",
        )

        fun shortName(model: String): String = model
            .removePrefix("gemini-")
            .replace("-preview", "")
            .replace("flash-lite", "Flash-Lite")
            .replace("flash", "Flash")
            .replace("pro", "Pro")
            .replace("argon", "Argon")
            .replace("-", " ")

        /** Messaggio comprensibile (e pronunciabile) per l'utente. */
        fun friendly(e: Throwable): String = when {
            e is GeminiException && e.status == "NO_KEY" ->
                "Mi manca la chiave Gemini. Aprimi le impostazioni e incollala lì."
            e is GeminiException && e.badKey ->
                "La chiave Gemini non viene accettata. Controlla di averla copiata tutta nelle impostazioni."
            e is GeminiException && e.status == "QUOTA_EXHAUSTED" ->
                "Ho finito le richieste gratuite di Gemini. ${e.detail}."
            e is GeminiException && e.quota ->
                "Ho finito le richieste gratuite di Gemini per adesso."
            e is GeminiException && e.transient ->
                "I server di Gemini sono pieni in questo momento. Riprova tra poco."
            e is NetworkException ->
                "Non riesco a raggiungere Gemini. Controlla la connessione o apri la diagnostica nelle impostazioni."
            e is SocketTimeoutException -> "Ci sta mettendo troppo a rispondere. Riprova."
            e is ProviderException && e.kind == ProviderException.Kind.NETWORK ->
                "Non riesco a raggiungere il servizio. Controlla la connessione."
            e is ProviderException && e.message?.startsWith("Tutti") == true ->
                "Ho finito le richieste su tutti gli account AI. Riprova più tardi o aggiungi un altro account nelle impostazioni."
            e is ProviderException && e.kind == ProviderException.Kind.AUTH ->
                "Una chiave AI non viene accettata. Controllala nelle impostazioni."
            e is ProviderException && e.kind == ProviderException.Kind.QUOTA ->
                "Ho finito le richieste di questo account (${e.message})."
            e is ProviderException -> "Il servizio AI ha dato un errore: ${e.message}."
            else -> "Qualcosa è andato storto."
        }

        /** Dettaglio tecnico da mostrare sotto il messaggio (non viene letto ad alta voce). */
        fun technical(e: Throwable): String = when (e) {
            is GeminiException -> "HTTP ${e.code} ${e.status} · ${e.detail.take(160)}"
            is ProviderException -> "${e.kind} · ${e.message?.take(160)}"
            else -> "${e.javaClass.simpleName}: ${e.message?.take(160) ?: ""}"
        }
    }
}
