package com.blazebaal.vega.ai

import com.blazebaal.vega.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Quanto è impegnativa una richiesta: decide modello e livello di ragionamento. */
enum class Tier(val label: String) { LIGHT("veloce"), NORMAL("bilanciato"), DEEP("ragionamento") }

data class Reply(
    val text: String,
    val model: String?,
    val tier: Tier,
    val elapsedMs: Long = 0,
    val trace: List<String> = emptyList(),
)

/**
 * Conversazione con l'intelligenza artificiale usando gli strumenti del telefono.
 * Il "cervello" può essere Gemini, Claude o OpenAI: [ModelRouter] sceglie l'account disponibile
 * in ordine di priorità, e la conversazione resta la stessa anche se a metà cambia servizio.
 */
class ChatEngine(private val api: GeminiApi, private val prefs: Prefs, private val router: ModelRouter) {

    fun reset() {}

    /** Sceglie il livello della richiesta con regole veloci (nessuna chiamata in più). */
    fun classify(text: String): Tier {
        val t = text.lowercase().trim()
        val deep = DEEP_HINTS.any { t.contains(it) } || t.length > 240
        if (deep) return Tier.DEEP
        val words = t.split(Regex("\\s+")).filter { it.isNotBlank() }
        val needsTools = TOOL_HINTS.any { t.contains(it) }
        val smallTalk = SMALL_TALK.any { t.startsWith(it) || t == it }
        return if (!needsTools && (smallTalk || words.size <= 4) && t.length < 60) Tier.LIGHT else Tier.NORMAL
    }

    suspend fun converse(
        history: MutableList<Msg>,
        systemPrompt: String,
        tools: JSONArray,
        tier: Tier,
        execute: suspend (name: String, args: JSONObject) -> JSONObject,
    ): Reply = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val trace = mutableListOf<String>()
        var answer: String? = null
        var usedModel: String? = null
        for (step in 0 until MAX_STEPS) {
            val (turn, _) = router.generate(history, systemPrompt, tools, tier, trace)
            usedModel = turn.model
            if (turn.blocked) {
                answer = turn.text
                break
            }
            history += Msg.Assistant(turn.text, turn.calls, turn.geminiRaw, turn.model)
            if (turn.calls.isEmpty()) {
                answer = turn.text.ifEmpty { "Fatto." }
                break
            }
            val results = turn.calls.map { call ->
                val result = try {
                    execute(call.name, call.args)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    JSONObject().put("ok", false).put("error", e.message ?: e.toString())
                }
                ToolResult(call.id, call.name, result, call.geminiId)
            }
            history += Msg.Tools(results)
        }
        Reply(
            answer ?: "Ci ho messo troppi passaggi. Prova a chiedermelo in un altro modo.",
            usedModel, tier, System.currentTimeMillis() - started, trace.distinct(),
        )
    }

    /** Chiamata singola con risposta JSON (valutazione dei messaggi): solo Gemini gratis, per non spendere crediti. */
    suspend fun jsonTask(prompt: String, tier: Tier = Tier.LIGHT): JSONObject = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("contents", JSONArray().put(userText(prompt)))
            .put("generationConfig", JSONObject().put("temperature", 0.2).put("responseMimeType", "application/json"))
        val models = if (tier == Tier.LIGHT) GeminiApi.LIGHT_MODELS else GeminiApi.CHAT_MODELS
        val (response, _) = api.withFallback(models) { model -> api.generate(model, body, 30_000) }
        JSONObject(extractText(response).trim().removePrefix("```json").removeSuffix("```").trim())
    }

    @Volatile
    private var searchUnavailableUntil = 0L

    /**
     * Ricerca sul web con Google Search integrato in Gemini. Nel piano gratuito spesso non è disponibile:
     * in quel caso lo ricorda e risponde con quello che sa, senza sprecare altre richieste.
     */
    suspend fun webAnswer(query: String): String = withContext(Dispatchers.IO) {
        val prompt = "Rispondi in italiano, in modo conciso e con i dati concreti (numeri, orari, nomi). Domanda: $query"
        if (System.currentTimeMillis() > searchUnavailableUntil && api.hasKey()) {
            val body = JSONObject()
                .put("contents", JSONArray().put(userText(prompt)))
                .put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
            try {
                val (response, _) = api.withFallback(GeminiApi.CHAT_MODELS.take(2)) { model -> api.generate(model, body, 30_000) }
                return@withContext extractText(response).trim()
            } catch (e: GeminiException) {
                if (e.badKey) throw e
                searchUnavailableUntil = System.currentTimeMillis() + 6 * 3_600_000L
            }
        }
        "RICERCA WEB NON DISPONIBILE: rispondi con quello che sai, dicendo che potrebbe non essere aggiornato, oppure usa open_web per aprire la ricerca nel browser."
    }

    /** Scrive un testo lungo e curato (documenti, presentazioni) con il modello più bravo disponibile. */
    suspend fun writeLong(instructions: String): String = withContext(Dispatchers.IO) {
        val (turn, _) = router.generate(
            listOf(Msg.User(instructions)),
            "Sei un autore esperto. Scrivi in italiano, con contenuti accurati e ben organizzati.",
            JSONArray(), Tier.DEEP, mutableListOf(),
        )
        turn.text
    }

    companion object {
        private const val MAX_STEPS = 14

        private val DEEP_HINTS = listOf(
            "presentazione", "slide", "documento", "relazione", "ricerca su", "fai una ricerca", "approfond",
            "analizza", "confronta", "pianifica", "organizzami", "programma di", "itinerario", "riassumi",
            "spiegami bene", "dettagliat", "scrivimi un", "scrivimi una", "crea un", "crea una", "creami",
            "tema su", "saggio", "business plan", "strategia", "risolvi", "dimostra", "esercizio",
        )
        private val TOOL_HINTS = listOf(
            "messagg", "rispondi", "scrivi a", "timer", "svegli", "calendario", "agenda", "domani", "oggi",
            "musica", "canzone", "volume", "torcia", "chiama", "apri", "meteo", "tempo fa", "compiti",
            "verific", "ricorda", "promemoria", "batteria", "portami", "naviga", "cerca",
        )
        private val SMALL_TALK = listOf(
            "ciao", "ehi", "hey", "come va", "come stai", "grazie", "buongiorno", "buonasera", "buonanotte",
            "ok", "perfetto", "chi sei", "che fai", "bravo", "brava", "va bene",
        )

        fun userText(text: String): JSONObject =
            JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))

        fun extractText(response: JSONObject): String {
            val parts = response.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                ?: return ""
            return buildString {
                for (i in 0 until parts.length()) {
                    val p = parts.getJSONObject(i)
                    if (p.has("text") && !p.optBoolean("thought")) append(p.getString("text"))
                }
            }
        }
    }
}
